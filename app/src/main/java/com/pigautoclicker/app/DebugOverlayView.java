package com.pigautoclicker.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.View;

import java.util.Collections;
import java.util.List;

/**
 * Full-screen transparent overlay showing detected pigs.
 * Uses pure bright green (#00E676) and cyan (#00E5FF) so it never triggers
 * a pink-body or dark-slot false positive on the next screenshot.
 */
public final class DebugOverlayView extends View {

    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private volatile List<PigDetector.PigMatch> matches = Collections.emptyList();
    private volatile boolean enabled = true;
    private volatile long lastUpdateMs = 0L;

    public DebugOverlayView(Context context) {
        super(context);
        float density = context.getResources().getDisplayMetrics().density;

        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setColor(Color.parseColor("#00E676"));
        ringPaint.setStrokeWidth(Math.max(3f, 2.2f * density));

        arrowPaint.setStyle(Paint.Style.STROKE);
        arrowPaint.setColor(Color.parseColor("#00E5FF"));
        arrowPaint.setStrokeCap(Paint.Cap.ROUND);
        arrowPaint.setStrokeWidth(Math.max(3f, 2.0f * density));

        dotPaint.setStyle(Paint.Style.FILL);
        dotPaint.setColor(Color.parseColor("#00E676"));

        textPaint.setColor(Color.parseColor("#00E676"));
        textPaint.setTextSize(11f * density);
        textPaint.setFakeBoldText(true);
        textPaint.setTextAlign(Paint.Align.CENTER);

        bgPaint.setStyle(Paint.Style.FILL);
        bgPaint.setColor(Color.argb(175, 10, 28, 18));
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

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!enabled) return;
        List<PigDetector.PigMatch> list = this.matches;
        if (list.isEmpty()) return;
        // Fade/auto-clear stale boxes after 2.5s.
        if (System.currentTimeMillis() - lastUpdateMs > 2500L) return;

        float density = getResources().getDisplayMetrics().density;
        for (int i = 0; i < list.size(); i++) {
            PigDetector.PigMatch m = list.get(i);
            float r = m.bodyRadius;
            // Draw ring slightly larger than the pig body so it never occludes pink body or coin slot.
            canvas.drawCircle(m.x, m.y, r * 1.05f, ringPaint);

            // Tiny cyan head-direction tick outside the ring.
            float ax0 = m.x + (float) Math.cos(m.headAngleRad) * (r * 0.88f);
            float ay0 = m.y + (float) Math.sin(m.headAngleRad) * (r * 0.88f);
            float ax1 = m.x + (float) Math.cos(m.headAngleRad) * (r * 1.24f);
            float ay1 = m.y + (float) Math.sin(m.headAngleRad) * (r * 1.24f);
            canvas.drawLine(ax0, ay0, ax1, ay1, arrowPaint);

            // Small green crosshair dot at tap center (pure green fails dark-slot check!).
            canvas.drawCircle(m.x, m.y, 4.0f * density, dotPaint);

            String label = String.format("#%d %.0f%%", i + 1, m.confidence * 100f);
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
