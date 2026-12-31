package com.nyx.ffpanel;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

public final class EspOverlayView extends View {

    private static final int MAX_TARGETS = 64;
    private final float[] buffer = new float[MAX_TARGETS * 6];
    private int targetCount = 0;
    private int fov = 90;
    private boolean espEnabled = true;
    private boolean fovCircle = true;

    private final Paint boxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint healthPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fovPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint crossPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public EspOverlayView(Context context) {
        this(context, null);
    }

    public EspOverlayView(Context context, AttributeSet attrs) {
        super(context, attrs);
        boxPaint.setColor(Color.parseColor("#FF3D3D"));
        boxPaint.setStyle(Paint.Style.STROKE);
        boxPaint.setStrokeWidth(2f);
        healthPaint.setColor(Color.parseColor("#69F0AE"));
        healthPaint.setStyle(Paint.Style.FILL);
        fovPaint.setColor(Color.parseColor("#55FFFFFF"));
        fovPaint.setStyle(Paint.Style.STROKE);
        fovPaint.setStrokeWidth(1f);
        crossPaint.setColor(Color.parseColor("#AAFFFFFF"));
        crossPaint.setStrokeWidth(1.5f);
    }

    public void update(int count, int fovValue, boolean espOn, boolean showFov) {
        this.targetCount = count;
        this.fov = fovValue;
        this.espEnabled = espOn;
        this.fovCircle = showFov;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w == 0 || h == 0) return;

        float cx = w * 0.5f;
        float cy = h * 0.5f;

        if (fovCircle) {
            float radius = fov * 0.01f * Math.min(w, h);
            canvas.drawCircle(cx, cy, radius, fovPaint);
        }
        canvas.drawLine(cx - 10, cy, cx + 10, cy, crossPaint);
        canvas.drawLine(cx, cy - 10, cx, cy + 10, crossPaint);

        if (!espEnabled || targetCount <= 0) return;
        for (int i = 0; i < targetCount; i++) {
            int o = i * 6;
            float x = buffer[o];
            float y = buffer[o + 1];
            float bw = buffer[o + 2];
            float bh = buffer[o + 3];
            float hp = buffer[o + 4];

            float left = x - bw * 0.5f;
            float top = y - bh;
            float right = x + bw * 0.5f;
            float bottom = y;
            canvas.drawRect(left, top, right, bottom, boxPaint);

            if (hp > 0f) {
                float barW = bw;
                float pct = Math.min(1f, hp / 100f);
                canvas.drawRect(left, top - 6f, left + barW * pct, top - 3f, healthPaint);
            }
        }
    }

    public float[] buffer() {
        return buffer;
    }

    public static int maxTargets() {
        return MAX_TARGETS;
    }
}
