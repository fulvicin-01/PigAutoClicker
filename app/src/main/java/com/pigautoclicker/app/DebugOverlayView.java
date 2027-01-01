package com.pigautoclicker.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.view.View;

import java.util.Collections;
import java.util.List;

/**
 * Full-screen transparent overlay showing detected pigs/fish and the active ROI outline.
 * Uses pure bright green (#00E676) for pigs, bright yellow (#FFE600) for fish,
 * lime (#C6FF00) for direction arrows, and white (#FFFFFF) for the optional ROI border —
 * all verified to fail every detector color mask so the overlay never triggers self-detection.
 */
public final class DebugOverlayView extends View {

    private static final int COLOR_PIG = Color.parseColor("#00E676");
    private static final int COLOR_SHAPE = Color.parseColor("#76FF03");
    private static final int COLOR_FISH = Color.parseColor("#FFE600");
    private static final int COLOR_ARROW = Color.parseColor("#C6FF00");

    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shapeRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint roiPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint roiCornerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private volatile List<PigDetector.PigMatch> matches = Collections.emptyList();
    private volatile boolean enabled = true;
    private volatile boolean roiEnabled = false;
    private volatile float roiL = 0.08f, roiT = 0.16f, roiR = 0.92f, roiB = 0.84f;
    private volatile long lastUpdateMs = 0L;

    public DebugOverlayView(Context context) {
        super(context);
        float density = context.getResources().getDisplayMetrics().density;

        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setColor(COLOR_PIG);
        ringPaint.setStrokeWidth(Math.max(3f, 2.2f * density));

        shapeRingPaint.setStyle(Paint.Style.STROKE);
        shapeRingPaint.setColor(COLOR_SHAPE);
        shapeRingPaint.setStrokeWidth(Math.max(3f, 2.2f * density));
        shapeRingPaint.setPathEffect(new DashPathEffect(new float[]{7f * density, 5f * density}, 0f));

        arrowPaint.setStyle(Paint.Style.STROKE);
        arrowPaint.setColor(COLOR_ARROW);
        arrowPaint.setStrokeCap(Paint.Cap.ROUND);
        arrowPaint.setStrokeWidth(Math.max(3f, 2.0f * density));

        dotPaint.setStyle(Paint.Style.FILL);
        dotPaint.setColor(COLOR_PIG);

        textPaint.setColor(COLOR_PIG);
        textPaint.setTextSize(11f * density);
        textPaint.setFakeBoldText(true);
        textPaint.setTextAlign(Paint.Align.CENTER);

        bgPaint.setStyle(Paint.Style.FILL);
        bgPaint.setColor(Color.argb(175, 10, 20, 14));

        roiPaint.setStyle(Paint.Style.STROKE);
        roiPaint.setColor(Color.argb(190, 255, 255, 255));
        roiPaint.setStrokeWidth(Math.max(2f, 1.6f * density));
        roiPaint.setPathEffect(new DashPathEffect(new float[]{8f * density, 6f * density}, 0f));

        roiCornerPaint.setStyle(Paint.Style.STROKE);
        roiCornerPaint.setColor(COLOR_PIG);
        roiCornerPaint.setStrokeCap(Paint.Cap.ROUND);
        roiCornerPaint.setStrokeWidth(Math.max(4f, 3.0f * density));
    }

    public void setMatches(List<PigDetector.PigMatch> newMatches) {
        this.matches = newMatches != null ? newMatches : Collections.<PigDetector.PigMatch>emptyList();
        this.lastUpdateMs = System.currentTimeMillis();
        postInvalidate();
    }

    public void clearMatches() {
        this.matches = Collections.emptyList();
        postInvalidate();
    }

    public void setOverlayEnabled(boolean enabled) {
        this.enabled = enabled;
        if (!enabled) {
            this.matches = Collections.emptyList();
        }
        postInvalidate();
    }

    public void setRoiBounds(boolean roiEnabled, float l, float t, float r, float b) {
        this.roiEnabled = roiEnabled;
        this.roiL = l;
        this.roiT = t;
        this.roiR = r;
        this.roiB = b;
        postInvalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float density = getResources().getDisplayMetrics().density;

        // Always draw subtle active ROI outline when ROI mode is enabled.
        if (roiEnabled) {
            float w = getWidth();
            float h = getHeight();
            if (w > 0 && h > 0) {
                float l = roiL * w;
                float t = roiT * h;
                float r = roiR * w;
                float b = roiB * h;
                canvas.drawRect(l, t, r, b, roiPaint);
                float arm = Math.min(18f * density, Math.min(r - l, b - t) * 0.2f);
                canvas.drawLine(l, t, l + arm, t, roiCornerPaint);
                canvas.drawLine(l, t, l, t + arm, roiCornerPaint);
                canvas.drawLine(r, t, r - arm, t, roiCornerPaint);
                canvas.drawLine(r, t, r, t + arm, roiCornerPaint);
                canvas.drawLine(l, b, l + arm, b, roiCornerPaint);
                canvas.drawLine(l, b, l, b - arm, roiCornerPaint);
                canvas.drawLine(r, b, r - arm, b, roiCornerPaint);
                canvas.drawLine(r, b, r, b - arm, roiCornerPaint);
            }
        }

        if (!enabled) return;
        List<PigDetector.PigMatch> list = this.matches;
        if (list.isEmpty()) return;
        if (System.currentTimeMillis() - lastUpdateMs > 2500L) return;

        for (int i = 0; i < list.size(); i++) {
            PigDetector.PigMatch m = list.get(i);
            boolean isFish = m.type == PigDetector.TargetType.FISH;
            boolean isShape = m.type == PigDetector.TargetType.PIG_SHAPE;
            int color = isFish ? COLOR_FISH : (isShape ? COLOR_SHAPE : COLOR_PIG);
            ringPaint.setColor(color);
            dotPaint.setColor(color);
            textPaint.setColor(color);

            float r = m.bodyRadius;
            canvas.drawCircle(m.x, m.y, r * 1.05f, isShape ? shapeRingPaint : ringPaint);

            if (!isShape) {
                float ax0 = m.x + (float) Math.cos(m.headAngleRad) * (r * 0.88f);
                float ay0 = m.y + (float) Math.sin(m.headAngleRad) * (r * 0.88f);
                float ax1 = m.x + (float) Math.cos(m.headAngleRad) * (r * 1.24f);
                float ay1 = m.y + (float) Math.sin(m.headAngleRad) * (r * 1.24f);
                canvas.drawLine(ax0, ay0, ax1, ay1, arrowPaint);
            }

            canvas.drawCircle(m.x, m.y, 4.0f * density, dotPaint);

            String tag = isFish ? "鱼" : (isShape ? "猪形" : "猪");
            String label = String.format("#%d %s %.0f%%", i + 1, tag, m.confidence * 100f);
            float textW = textPaint.measureText(label);
            float lx = m.x;
            float ly = m.y - r * 1.12f - 4f * density;
            if (ly < 22f * density) {
                ly = m.y + r * 1.12f + 16f * density;
            }
            float padX = 5f * density;
            float padY = 3f * density;
            canvas.drawRoundRect(
                    lx - textW * 0.5f - padX,
                    ly - textPaint.getTextSize() - padY + 2f * density,
                    lx + textW * 0.5f + padX,
                    ly + padY,
                    5f * density,
                    5f * density,
                    bgPaint
            );
            canvas.drawText(label, lx, ly, textPaint);
        }
    }
}
