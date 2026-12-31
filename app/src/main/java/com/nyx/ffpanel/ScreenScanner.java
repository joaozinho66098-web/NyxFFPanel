package com.nyx.ffpanel;

import android.content.Context;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.util.DisplayMetrics;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public final class ScreenScanner {

    private static final int CELL = 8;

    private final Context context;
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

    public ScreenScanner(Context context, MediaProjection projection) {
        this.context = context;
        this.projection = projection;
        DisplayMetrics dm = context.getResources().getDisplayMetrics();
        this.screenW = dm.widthPixels;
        this.screenH = dm.heightPixels;
        this.sampleW = Math.max(180, screenW / 2);
        this.sampleH = Math.max(320, screenH / 2);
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
                "nyx_screen_scan", sampleW, sampleH, dm.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.getSurface(), null, null);
    }

    public int screenWidth() { return screenW; }
    public int screenHeight() { return screenH; }

    public void close() {
        try { virtualDisplay.release(); } catch (Throwable ignored) {}
        try { reader.close(); } catch (Throwable ignored) {}
        try { projection.stop(); } catch (Throwable ignored) {}
    }

    private boolean grab() {
        Image image = reader.acquireLatestImage();
        if (image == null) return false;
        try {
            Image.Plane plane = image.getPlanes()[0];
            ByteBuffer buffer = plane.getBuffer();
            int needed = pixels.length;
            if (buffer.remaining() < needed) return false;
            buffer.get(pixels, 0, needed);
            return true;
        } finally {
            image.close();
        }
    }

    private static boolean isEnemyRed(int r, int g, int b) {
        return r >= 140 && r > g * 1.32f && r > b * 1.32f && (r - g) > 40;
    }

    private static boolean isMuzzle(int r, int g, int b) {
        return r > 225 && g > 160 && b > 95 && r > b * 1.35f;
    }

    public boolean muzzleFlash() {
        int flash = 0;
        int x0 = sampleW * 35 / 100, x1 = sampleW * 78 / 100;
        int y0 = sampleH * 38 / 100, y1 = sampleH * 78 / 100;
        for (int y = y0; y < y1; y += 2) {
            int row = y * sampleW * 4;
            for (int x = x0; x < x1; x += 2) {
                int o = row + x * 4;
                if (isMuzzle(pixels[o] & 255, pixels[o + 1] & 255, pixels[o + 2] & 255)) {
                    flash++;
                    if (flash > 60) return true;
                }
            }
        }
        return false;
    }

    public int scan(float[] out, int maxTargets) {
        if (!grab()) return 0;
        int cells = gridW * gridH;
        java.util.Arrays.fill(cellCount, 0);
        java.util.Arrays.fill(visited, 0);

        for (int y = 0; y < sampleH; y += 2) {
            int row = y * sampleW * 4;
            int cy = y / CELL;
            for (int x = 0; x < sampleW; x += 2) {
                int o = row + x * 4;
                int r = pixels[o] & 255;
                int g = pixels[o + 1] & 255;
                int b = pixels[o + 2] & 255;
                if (!isEnemyRed(r, g, b)) continue;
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

        float scaleX = (float) screenW / sampleW;
        float scaleY = (float) screenH / sampleH;
        float cxScreen = screenW * 0.5f;
        float cyScreen = screenH * 0.5f;
        List<float[]> blobs = new ArrayList<>();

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
            if (count < 14 || bwSample < 6 || bhSample < 10) continue;
            if (bwSample > sampleW * 0.45f || bhSample > sampleH * 0.45f) continue;

            float x = (minX + bwSample * 0.5f) * scaleX;
            float y = maxY * scaleY;
            float w = bwSample * scaleX;
            float h = bhSample * scaleY;
            float dist = (float) Math.hypot(x - cxScreen, y - cyScreen);
            blobs.add(new float[] { x, y, w, h, 100f, dist });
            stamp++;
            if (stamp == Integer.MAX_VALUE) {
                java.util.Arrays.fill(visited, 0);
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
            float[] b = blobs.get(i);
            System.arraycopy(b, 0, out, i * 6, 6);
        }
        return n;
    }
}
