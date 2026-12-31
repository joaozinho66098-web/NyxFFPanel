package com.nyx.ffpanel;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.util.DisplayMetrics;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public final class ScreenScanner {

    private static final int CELL = 6;

    private final MediaProjection projection;
    private final int screenW;
    private final int screenH;
    private final int sampleW;
    private final int sampleH;
    private final int gridW;
    private final int gridH;
    private final ImageReader reader;
    private final VirtualDisplay virtualDisplay;

    private final int[] cellCount;
    private final int[] cellMinX;
    private final int[] cellMaxX;
    private final int[] cellMinY;
    private final int[] cellMaxY;
    private final int[] visited;
    private final int[] queue;
    private byte[] pixels;

    private boolean calibrated = false;
    private float targetHue;
    private boolean lastMuzzleFlash = false;

    public ScreenScanner(Context context, MediaProjection projection) {
        this.projection = projection;
        DisplayMetrics dm = context.getResources().getDisplayMetrics();
        this.screenW = dm.widthPixels;
        this.screenH = dm.heightPixels;
        this.sampleW = Math.max(160, screenW / 3);
        this.sampleH = Math.max(280, screenH / 3);
        this.gridW = (sampleW + CELL - 1) / CELL;
        this.gridH = (sampleH + CELL - 1) / CELL;
        int cells = gridW * gridH;
        this.cellCount = new int[cells];
        this.cellMinX = new int[cells];
        this.cellMaxX = new int[cells];
        this.cellMinY = new int[cells];
        this.cellMaxY = new int[cells];
        this.visited = new int[cells];
        this.queue = new int[cells];
        this.pixels = new byte[sampleW * sampleH * 4];

        this.reader = ImageReader.newInstance(sampleW, sampleH, PixelFormat.RGBA_8888, 2);
        this.virtualDisplay = projection.createVirtualDisplay(
                "nyx_screen_scan", sampleW, sampleH,
                Math.max(72, dm.densityDpi / 2),
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.getSurface(), null, null);
    }

    public int screenWidth() { return screenW; }
    public int screenHeight() { return screenH; }
    public boolean isCalibrated() { return calibrated; }
    public boolean lastMuzzleFlash() { return lastMuzzleFlash; }

    public void close() {
        try { virtualDisplay.release(); } catch (Throwable ignored) {}
        try { reader.close(); } catch (Throwable ignored) {}
        try { projection.stop(); } catch (Throwable ignored) {}
    }

    public boolean calibrateAt(float screenX, float screenY) {
        if (pixels.length == 0) return false;
        int x = Math.max(0, Math.min(sampleW - 1, (int) (screenX * sampleW / screenW)));
        int y = Math.max(0, Math.min(sampleH - 1, (int) (screenY * sampleH / screenH)));
        int o = (y * sampleW + x) * 4;
        int r = pixels[o] & 255;
        int g = pixels[o + 1] & 255;
        int b = pixels[o + 2] & 255;
        float[] hsv = new float[3];
        Color.RGBToHSV(r, g, b, hsv);
        if (hsv[1] < 0.18f) return false;
        targetHue = hsv[0] * 360f;
        calibrated = true;
        return true;
    }

    private boolean grab() {
        Image image = reader.acquireLatestImage();
        if (image == null) return false;
        try {
            Image.Plane plane = image.getPlanes()[0];
            ByteBuffer buffer = plane.getBuffer();
            if (buffer.remaining() < pixels.length) return false;
            buffer.get(pixels, 0, pixels.length);
            return true;
        } finally {
            image.close();
        }
    }

    private boolean isTarget(int r, int g, int b) {
        if (calibrated) {
            float[] hsv = new float[3];
            Color.RGBToHSV(r, g, b, hsv);
            if (hsv[1] < 0.22f || hsv[2] < 0.28f) return false;
            float hue = hsv[0] * 360f;
            float diff = Math.abs(hue - targetHue);
            if (diff > 180f) diff = 360f - diff;
            return diff < 28f;
        }
        return r >= 140 && r > g * 1.32f && r > b * 1.32f && (r - g) > 40;
    }

    private static boolean isMuzzle(int r, int g, int b) {
        return r > 225 && g > 160 && b > 95 && r > b * 1.35f;
    }

    public int scan(float[] out, int maxTargets) {
        if (!grab()) return 0;
        Arrays.fill(cellCount, 0);
        Arrays.fill(visited, 0);

        int flash = 0;
        int mx0 = sampleW * 38 / 100, mx1 = sampleW * 80 / 100;
        int my0 = sampleH * 40 / 100, my1 = sampleH * 80 / 100;

        for (int y = 0; y < sampleH; y += 2) {
            int row = y * sampleW * 4;
            int cy = y / CELL;
            boolean inFlashY = y >= my0 && y < my1;
            for (int x = 0; x < sampleW; x += 2) {
                int o = row + x * 4;
                int r = pixels[o] & 255;
                int g = pixels[o + 1] & 255;
                int b = pixels[o + 2] & 255;
                if (inFlashY && x >= mx0 && x < mx1
                        && isMuzzle(r, g, b) && ++flash > 40) {
                    lastMuzzleFlash = true;
                }
                if (!isTarget(r, g, b)) continue;
                int idx = cy * gridW + (x / CELL);
                if (cellCount[idx] == 0) {
                    cellMinX[idx] = x;
                    cellMaxX[idx] = x;
                    cellMinY[idx] = y;
                    cellMaxY[idx] = y;
                } else {
                    if (x < cellMinX[idx]) cellMinX[idx] = x;
                    if (x > cellMaxX[idx]) cellMaxX[idx] = x;
                    if (y < cellMinY[idx]) cellMinY[idx] = y;
                    if (y > cellMaxY[idx]) cellMaxY[idx] = y;
                }
                cellCount[idx]++;
            }
        }
        lastMuzzleFlash = flash > 40;

        float scaleX = (float) screenW / sampleW;
        float scaleY = (float) screenH / sampleH;
        float cxScreen = screenW * 0.5f;
        float cyScreen = screenH * 0.5f;
        List<float[]> blobs = new ArrayList<>();
        int cells = gridW * gridH;
        int stamp = 1;

        for (int i = 0; i < cells; i++) {
            if (cellCount[i] == 0 || visited[i] == stamp) continue;
            int head = 0, tail = 0;
            queue[tail++] = i;
            visited[i] = stamp;
            int count = 0, minX = sampleW, maxX = 0, minY = sampleH, maxY = 0;
            while (head < tail) {
                int c = queue[head++];
                count += cellCount[c];
                if (cellMinX[c] < minX) minX = cellMinX[c];
                if (cellMaxX[c] > maxX) maxX = cellMaxX[c];
                if (cellMinY[c] < minY) minY = cellMinY[c];
                if (cellMaxY[c] > maxY) maxY = cellMaxY[c];
                int gx = c % gridW;
                int gy = c / gridW;
                for (int dy = -1; dy <= 1; dy++) {
                    int ny = gy + dy;
                    if (ny < 0 || ny >= gridH) continue;
                    for (int dx = -1; dx <= 1; dx++) {
                        int nx = gx + dx;
                        if (nx < 0 || nx >= gridW) continue;
                        int n = ny * gridW + nx;
                        if (cellCount[n] > 0 && visited[n] != stamp) {
                            visited[n] = stamp;
                            queue[tail++] = n;
                        }
                    }
                }
            }
            int bwSample = maxX - minX;
            int bhSample = maxY - minY;
            if (count < 8 || bwSample < 4 || bhSample < 6) continue;
            if (bwSample > sampleW * 0.4f || bhSample > sampleH * 0.4f) continue;

            float x = (minX + bwSample * 0.5f) * scaleX;
            float y = maxY * scaleY;
            float w = bwSample * scaleX;
            float h = bhSample * scaleY;
            float dist = (float) Math.hypot(x - cxScreen, y - cyScreen);
            blobs.add(new float[] { x, y, w, h, 100f, dist });
            stamp++;
            if (stamp == Integer.MAX_VALUE) {
                Arrays.fill(visited, 0);
                stamp = 1;
            }
        }

        Collections.sort(blobs, new Comparator<float[]>() {
            @Override public int compare(float[] a, float[] b) {
                return Float.compare(a[5], b[5]);
            }
        });

        int n = Math.min(maxTargets, blobs.size());
        for (int i = 0; i < n; i++) {
            System.arraycopy(blobs.get(i), 0, out, i * 6, 6);
        }
        return n;
    }
}
