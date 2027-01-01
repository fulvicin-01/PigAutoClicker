package com.pigautoclicker.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Full-screen interactive region-of-interest (ROI) editor displayed via
 * TYPE_ACCESSIBILITY_OVERLAY (zero extra permissions).
 * Users can drag the 4 corners, 4 edges, or inside the rectangle to move/resize it.
 */
public final class RoiEditorView extends FrameLayout {

    public interface Callback {
        void onSave(float left, float top, float right, float bottom);
        void onResetFull();
        void onCancel();
    }

    private final RectCanvasView canvasView;
    private final TextView infoText;

    private float leftFrac;
    private float topFrac;
    private float rightFrac;
    private float bottomFrac;

    public RoiEditorView(Context context, float[] initialRoi, final Callback callback) {
        super(context);
        this.leftFrac = initialRoi[0];
        this.topFrac = initialRoi[1];
        this.rightFrac = initialRoi[2];
        this.bottomFrac = initialRoi[3];

        canvasView = new RectCanvasView(context);
        addView(canvasView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // Floating top toolbar
        LinearLayout bar = new LinearLayout(context);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(12), dp(8), dp(10), dp(8));

        GradientDrawable barBg = new GradientDrawable();
        barBg.setColor(Color.parseColor("#E6141A16"));
        barBg.setCornerRadius(dp(18));
        barBg.setStroke(dp(1), Color.parseColor("#6600E676"));
        bar.setBackground(barBg);

        infoText = new TextView(context);
        infoText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        infoText.setTextColor(Color.parseColor("#F0FAF4"));
        infoText.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        infoLp.setMarginEnd(dp(10));
        bar.addView(infoText, infoLp);

        TextView btnFull = makeBarButton("全屏", "#2A332E", "#DCEAE2");
        btnFull.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (callback != null) callback.onResetFull();
            }
        });
        LinearLayout.LayoutParams b1Lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        b1Lp.setMarginEnd(dp(6));
        bar.addView(btnFull, b1Lp);

        TextView btnCancel = makeBarButton("取消", "#3A2626", "#FFD0CC");
        btnCancel.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (callback != null) callback.onCancel();
            }
        });
        LinearLayout.LayoutParams b2Lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        b2Lp.setMarginEnd(dp(6));
        bar.addView(btnCancel, b2Lp);

        TextView btnSave = makeBarButton("保存", "#00E676", "#08170E");
        btnSave.setTypeface(null, Typeface.BOLD);
        btnSave.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (callback != null) {
                    callback.onSave(leftFrac, topFrac, rightFrac, bottomFrac);
                }
            }
        });
        bar.addView(btnSave);

        LayoutParams barLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        barLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        barLp.topMargin = dp(42);
        addView(bar, barLp);

        updateInfoText();
    }

    private void updateInfoText() {
        int wPct = Math.round((rightFrac - leftFrac) * 100f);
        int hPct = Math.round((bottomFrac - topFrac) * 100f);
        infoText.setText("区域 " + wPct + "%×" + hPct + "%");
    }

    private TextView makeBarButton(String label, String bgHex, String textHex) {
        TextView tv = new TextView(getContext());
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setTextColor(Color.parseColor(textHex));
        tv.setPadding(dp(11), dp(6), dp(11), dp(6));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(bgHex));
        bg.setCornerRadius(dp(12));
        tv.setBackground(bg);
        return tv;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private final class RectCanvasView extends View {
        private static final int MODE_NONE = 0;
        private static final int MODE_MOVE = 1;
        private static final int MODE_L = 2;
        private static final int MODE_R = 4;
        private static final int MODE_T = 8;
        private static final int MODE_B = 16;

        private static final float MIN_SIZE_FRAC = 0.08f;

        private final Paint dimPaint = new Paint();
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint handlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint hintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint hintBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        private int dragMode = MODE_NONE;
        private float downX, downY;
        private float initL, initT, initR, initB;

        RectCanvasView(Context context) {
            super(context);
            float d = getResources().getDisplayMetrics().density;

            dimPaint.setStyle(Paint.Style.FILL);
            dimPaint.setColor(Color.argb(145, 0, 0, 0));

            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setColor(Color.WHITE);
            borderPaint.setStrokeWidth(Math.max(3f, 2.0f * d));
            borderPaint.setPathEffect(new DashPathEffect(new float[]{10f * d, 6f * d}, 0f));

            handlePaint.setStyle(Paint.Style.STROKE);
            handlePaint.setColor(Color.parseColor("#00E676"));
            handlePaint.setStrokeCap(Paint.Cap.ROUND);
            handlePaint.setStrokeWidth(Math.max(6f, 4.5f * d));

            hintPaint.setColor(Color.WHITE);
            hintPaint.setTextSize(13f * d);
            hintPaint.setFakeBoldText(true);
            hintPaint.setTextAlign(Paint.Align.CENTER);

            hintBgPaint.setColor(Color.argb(165, 12, 20, 15));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;

            float l = leftFrac * w;
            float t = topFrac * h;
            float r = rightFrac * w;
            float b = bottomFrac * h;

            // Dim outside region using 4 clean strips (avoids clipPath hardware overhead).
            canvas.drawRect(0f, 0f, w, t, dimPaint);
            canvas.drawRect(0f, b, w, h, dimPaint);
            canvas.drawRect(0f, t, l, b, dimPaint);
            canvas.drawRect(r, t, w, b, dimPaint);

            // Dashed border around clear active area.
            canvas.drawRect(l, t, r, b, borderPaint);

            // Green L-shaped corner handles + edge midpoint bars.
            float d = getResources().getDisplayMetrics().density;
            float arm = Math.min(26f * d, Math.min(r - l, b - t) * 0.28f);
            // Top-left
            canvas.drawLine(l, t, l + arm, t, handlePaint);
            canvas.drawLine(l, t, l, t + arm, handlePaint);
            // Top-right
            canvas.drawLine(r, t, r - arm, t, handlePaint);
            canvas.drawLine(r, t, r, t + arm, handlePaint);
            // Bottom-left
            canvas.drawLine(l, b, l + arm, b, handlePaint);
            canvas.drawLine(l, b, l, b - arm, handlePaint);
            // Bottom-right
            canvas.drawLine(r, b, r - arm, b, handlePaint);
            canvas.drawLine(r, b, r, b - arm, handlePaint);

            // Edge midpoint bars
            float midX = (l + r) * 0.5f;
            float midY = (t + b) * 0.5f;
            float barHalf = Math.min(16f * d, Math.min(r - l, b - t) * 0.16f);
            canvas.drawLine(midX - barHalf, t, midX + barHalf, t, handlePaint);
            canvas.drawLine(midX - barHalf, b, midX + barHalf, b, handlePaint);
            canvas.drawLine(l, midY - barHalf, l, midY + barHalf, handlePaint);
            canvas.drawLine(r, midY - barHalf, r, midY + barHalf, handlePaint);

            // Center guidance label
            String tip = "拖动边框缩放 · 拖动内部移动";
            float tw = hintPaint.measureText(tip);
            float padX = 12f * d;
            float padY = 6f * d;
            if (r - l > tw + padX * 2 && b - t > 44f * d) {
                canvas.drawRoundRect(
                        midX - tw * 0.5f - padX,
                        midY - hintPaint.getTextSize() * 0.7f - padY,
                        midX + tw * 0.5f + padX,
                        midY + hintPaint.getTextSize() * 0.45f + padY,
                        10f * d, 10f * d, hintBgPaint);
                canvas.drawText(tip, midX, midY + hintPaint.getTextSize() * 0.2f, hintPaint);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return false;

            float x = event.getX();
            float y = event.getY();
            float hit = 28f * getResources().getDisplayMetrics().density;

            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    float l = leftFrac * w;
                    float t = topFrac * h;
                    float r = rightFrac * w;
                    float b = bottomFrac * h;

                    dragMode = MODE_NONE;
                    boolean nearL = Math.abs(x - l) <= hit && y >= t - hit && y <= b + hit;
                    boolean nearR = Math.abs(x - r) <= hit && y >= t - hit && y <= b + hit;
                    boolean nearT = Math.abs(y - t) <= hit && x >= l - hit && x <= r + hit;
                    boolean nearB = Math.abs(y - b) <= hit && x >= l - hit && x <= r + hit;

                    if (nearL) dragMode |= MODE_L;
                    if (nearR) dragMode |= MODE_R;
                    if (nearT) dragMode |= MODE_T;
                    if (nearB) dragMode |= MODE_B;

                    if (dragMode == MODE_NONE && x >= l && x <= r && y >= t && y <= b) {
                        dragMode = MODE_MOVE;
                    }
                    // If tapping outside, still consume so underlying game isn't accidentally tapped.
                    downX = x;
                    downY = y;
                    initL = leftFrac;
                    initT = topFrac;
                    initR = rightFrac;
                    initB = bottomFrac;
                    return true;

                case MotionEvent.ACTION_MOVE:
                    if (dragMode == MODE_NONE) return true;
                    float dx = (x - downX) / w;
                    float dy = (y - downY) / h;

                    if (dragMode == MODE_MOVE) {
                        float rw = initR - initL;
                        float rh = initB - initT;
                        leftFrac = clamp(initL + dx, 0f, 1f - rw);
                        topFrac = clamp(initT + dy, 0f, 1f - rh);
                        rightFrac = leftFrac + rw;
                        bottomFrac = topFrac + rh;
                    } else {
                        if ((dragMode & MODE_L) != 0) {
                            leftFrac = clamp(initL + dx, 0f, initR - MIN_SIZE_FRAC);
                        }
                        if ((dragMode & MODE_R) != 0) {
                            rightFrac = clamp(initR + dx, initL + MIN_SIZE_FRAC, 1f);
                        }
                        if ((dragMode & MODE_T) != 0) {
                            topFrac = clamp(initT + dy, 0f, initB - MIN_SIZE_FRAC);
                        }
                        if ((dragMode & MODE_B) != 0) {
                            bottomFrac = clamp(initB + dy, initT + MIN_SIZE_FRAC, 1f);
                        }
                    }
                    updateInfoText();
                    invalidate();
                    return true;

                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    dragMode = MODE_NONE;
                    return true;

                default:
                    return false;
            }
        }

        private float clamp(float v, float min, float max) {
            return Math.max(min, Math.min(max, v));
        }
    }
}
