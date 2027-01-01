package com.pigautoclicker.app;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.ColorSpace;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Executor;

/**
 * AccessibilityService that captures the screen (Android 11+ takeScreenshot by default,
 * or optional MediaProjection backend), detects piggy banks via PigDetector, and
 * automatically taps them with dispatchGesture.
 *
 * Uses TYPE_ACCESSIBILITY_OVERLAY for the floating control pill and green target rings,
 * so NO extra SYSTEM_ALERT_WINDOW permission is required.
 */
public final class PigAccessibilityService extends AccessibilityService {

    public interface StatusListener {
        void onStatusChanged();
    }

    private static volatile PigAccessibilityService instance;
    private static volatile StatusListener statusListener;

    private static volatile boolean running = false;
    private static volatile int lastDetectedCount = 0;
    private static volatile int lastPigCount = 0;
    private static volatile int lastFishCount = 0;
    private static volatile int totalClickCount = 0;
    private static volatile long lastDetectMs = 0L;
    private static volatile String lastStatusText = "就绪（点击开始即可识别）";

    private SettingsStore settings;
    private PigDetector detector;
    private Random random;

    private WindowManager windowManager;
    private DebugOverlayView debugOverlayView;
    private View floatingPillView;
    private WindowManager.LayoutParams pillParams;
    private View statusDotView;
    private TextView btnToggleView;
    private TextView statsTextView;
    private TextView btnDebugView;

    private Handler mainHandler;
    private HandlerThread workerThread;
    private Handler workerHandler;
    private Executor workerExecutor;

    private int[] pixelBuffer = new int[0];
    private volatile boolean captureInFlight = false;
    private volatile int adaptiveBackoffMs = 0;
    private volatile int loopGeneration = 0;

    private static final class RecentClick {
        final float x;
        final float y;
        final long timeMs;

        RecentClick(float x, float y, long timeMs) {
            this.x = x;
            this.y = y;
            this.timeMs = timeMs;
        }
    }

    private final List<RecentClick> recentClicks = new ArrayList<>();

    public static boolean isServiceConnected() {
        return instance != null;
    }

    public static boolean isRunning() {
        return running && instance != null;
    }

    public static int getLastDetectedCount() {
        return lastDetectedCount;
    }

    public static int getLastPigCount() {
        return lastPigCount;
    }

    public static int getLastFishCount() {
        return lastFishCount;
    }

    public static int getTotalClickCount() {
        return totalClickCount;
    }

    public static long getLastDetectMs() {
        return lastDetectMs;
    }

    public static String getLastStatusText() {
        return lastStatusText;
    }

    public static void setStatusListener(StatusListener listener) {
        statusListener = listener;
    }

    public static void requestStart() {
        PigAccessibilityService svc = instance;
        if (svc != null) {
            svc.startAutoClick();
        }
    }

    public static void requestStop() {
        PigAccessibilityService svc = instance;
        if (svc != null) {
            svc.stopAutoClick();
        }
    }

    public static void requestResetCounter() {
        totalClickCount = 0;
        lastDetectedCount = 0;
        lastPigCount = 0;
        lastFishCount = 0;
        PigAccessibilityService svc = instance;
        if (svc != null) {
            svc.recentClicks.clear();
            svc.updateFloatingUi();
        }
        notifyListener();
    }

    public static void notifySettingsChanged() {
        PigAccessibilityService svc = instance;
        if (svc != null && svc.debugOverlayView != null) {
            svc.debugOverlayView.setOverlayEnabled(svc.settings.isShowDebugBoxes());
            svc.updateFloatingUi();
        }
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        settings = new SettingsStore(this);
        detector = new PigDetector();
        random = new Random();
        mainHandler = new Handler(Looper.getMainLooper());
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);

        workerThread = new HandlerThread("PigDetectorWorker");
        workerThread.start();
        workerHandler = new Handler(workerThread.getLooper());
        workerExecutor = new Executor() {
            @Override
            public void execute(Runnable command) {
                if (workerHandler != null) {
                    workerHandler.post(command);
                }
            }
        };

        lastStatusText = "无障碍已连接，点击开始";
        attachOverlays();
        notifyListener();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // Detection runs on a scheduled screenshot loop; no window text scraping needed.
    }

    @Override
    public void onInterrupt() {
        stopAutoClick();
    }

    @Override
    public boolean onUnbind(Intent intent) {
        cleanup();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        cleanup();
        super.onDestroy();
    }

    private void cleanup() {
        running = false;
        loopGeneration++;
        captureInFlight = false;
        removeOverlays();
        if (workerThread != null) {
            workerThread.quitSafely();
            workerThread = null;
            workerHandler = null;
        }
        instance = null;
        lastStatusText = "无障碍服务已断开";
        notifyListener();
    }

    private void startAutoClick() {
        if (running) return;

        boolean useMp = settings.isUseMediaProjection() || Build.VERSION.SDK_INT < Build.VERSION_CODES.R;
        if (useMp && !ScreenCaptureHolder.isReady()) {
            lastStatusText = Build.VERSION.SDK_INT < Build.VERSION_CODES.R
                    ? "Android 10 及以下请先开启高速投屏授权"
                    : "请先在主界面授权高速投屏，或切换为无障碍截图";
            updateFloatingUi();
            notifyListener();
            return;
        }

        running = true;
        adaptiveBackoffMs = 0;
        loopGeneration++;
        final int myGen = loopGeneration;
        lastStatusText = "正在识别屏幕上的小猪…";
        updateFloatingUi();
        notifyListener();

        if (workerHandler != null) {
            workerHandler.post(new Runnable() {
                @Override
                public void run() {
                    scheduleNextScan(myGen, 120);
                }
            });
        }
    }

    private void stopAutoClick() {
        running = false;
        loopGeneration++;
        captureInFlight = false;
        lastStatusText = "已暂停";
        if (debugOverlayView != null) {
            debugOverlayView.clearMatches();
        }
        updateFloatingUi();
        notifyListener();
    }

    private void scheduleNextScan(final int gen, long delayMs) {
        if (!running || gen != loopGeneration || workerHandler == null) {
            return;
        }
        long wait = Math.max(40L, delayMs);
        workerHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!running || gen != loopGeneration) return;
                captureAndProcess(gen);
            }
        }, wait);
    }

    private void captureAndProcess(final int gen) {
        if (!running || gen != loopGeneration || captureInFlight) {
            return;
        }

        boolean useMp = settings.isUseMediaProjection() || Build.VERSION.SDK_INT < Build.VERSION_CODES.R;
        if (useMp) {
            Bitmap bmp = ScreenCaptureHolder.grabLatestBitmap();
            if (bmp == null) {
                if (!ScreenCaptureHolder.isReady()) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            lastStatusText = "投屏已停止，请重新授权";
                            stopAutoClick();
                        }
                    });
                    return;
                }
                scheduleNextScan(gen, Math.max(80, settings.getScanIntervalMs() / 2));
                return;
            }
            try {
                processBitmap(bmp, gen);
            } finally {
                bmp.recycle();
            }
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            captureInFlight = true;
            try {
                takeScreenshot(Display.DEFAULT_DISPLAY, workerExecutor, new TakeScreenshotCallback() {
                    @Override
                    public void onSuccess(ScreenshotResult screenshot) {
                        captureInFlight = false;
                        if (!running || gen != loopGeneration) {
                            closeBufferQuietly(screenshot.getHardwareBuffer());
                            return;
                        }
                        HardwareBuffer hb = screenshot.getHardwareBuffer();
                        Bitmap hwBmp = null;
                        Bitmap swBmp = null;
                        try {
                            ColorSpace cs = screenshot.getColorSpace();
                            hwBmp = Bitmap.wrapHardwareBuffer(hb, cs);
                            if (hwBmp != null) {
                                swBmp = hwBmp.copy(Bitmap.Config.ARGB_8888, false);
                            }
                        } catch (Throwable t) {
                            lastStatusText = "截图解析失败: " + t.getClass().getSimpleName();
                        } finally {
                            if (hwBmp != null) hwBmp.recycle();
                            closeBufferQuietly(hb);
                        }

                        if (swBmp != null) {
                            // Slowly decay any rate-limit backoff once screenshots succeed.
                            if (adaptiveBackoffMs > 0) {
                                adaptiveBackoffMs = Math.max(0, adaptiveBackoffMs - 20);
                            }
                            try {
                                processBitmap(swBmp, gen);
                            } finally {
                                swBmp.recycle();
                            }
                        } else {
                            scheduleNextScan(gen, settings.getScanIntervalMs() + adaptiveBackoffMs);
                        }
                    }

                    @Override
                    public void onFailure(int errorCode) {
                        captureInFlight = false;
                        if (!running || gen != loopGeneration) return;

                        if (errorCode == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
                            adaptiveBackoffMs = Math.min(800, adaptiveBackoffMs + 100);
                            lastStatusText = "系统截图限流中，自动降频至 "
                                    + (settings.getScanIntervalMs() + adaptiveBackoffMs) + "ms";
                            scheduleNextScan(gen, settings.getScanIntervalMs() + adaptiveBackoffMs);
                        } else if (errorCode == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW) {
                            lastStatusText = "当前窗口受安全保护(防截图)";
                            scheduleNextScan(gen, Math.max(600, settings.getScanIntervalMs()));
                        } else {
                            lastStatusText = "截图暂不可用 (code=" + errorCode + ")";
                            scheduleNextScan(gen, Math.max(500, settings.getScanIntervalMs()));
                        }
                        updateFloatingUi();
                        notifyListener();
                    }
                });
            } catch (Throwable t) {
                captureInFlight = false;
                lastStatusText = "调用无障碍截图异常";
                scheduleNextScan(gen, 700);
                updateFloatingUi();
                notifyListener();
            }
        }
    }

    private void processBitmap(Bitmap bmp, final int gen) {
        if (!running || gen != loopGeneration) return;

        final int bw = bmp.getWidth();
        final int bh = bmp.getHeight();
        int needed = bw * bh;
        if (pixelBuffer.length < needed) {
            pixelBuffer = new int[needed];
        }
        bmp.getPixels(pixelBuffer, 0, bw, 0, 0, bw, bh);

        DisplayMetrics dm = new DisplayMetrics();
        if (windowManager != null) {
            windowManager.getDefaultDisplay().getRealMetrics(dm);
        }
        float mapX = (dm.widthPixels > 0 && bw > 0) ? ((float) dm.widthPixels / (float) bw) : 1f;
        float mapY = (dm.heightPixels > 0 && bh > 0) ? ((float) dm.heightPixels / (float) bh) : 1f;

        PigDetector.Config cfg = new PigDetector.Config();
        cfg.sensitivity = settings.getSensitivity();
        cfg.requireEyes = settings.isRequireEyes();

        // Exclude the floating control pill region so we never click our own Pause button!
        View pill = floatingPillView;
        if (pill != null && pill.getWidth() > 0 && pill.getHeight() > 0) {
            int[] loc = new int[2];
            pill.getLocationOnScreen(loc);
            int pad = dp(8);
            cfg.hasExcludeRect = true;
            cfg.excludeLeft = (int) ((loc[0] - pad) / mapX);
            cfg.excludeTop = (int) ((loc[1] - pad) / mapY);
            cfg.excludeRight = (int) ((loc[0] + pill.getWidth() + pad) / mapX);
            cfg.excludeBottom = (int) ((loc[1] + pill.getHeight() + pad) / mapY);
        }

        PigDetector.DetectionResult result = detector.detect(pixelBuffer, bw, bh, cfg);
        lastDetectMs = result.elapsedMs;

        // Map coordinates to physical display coordinates for overlay & dispatchGesture.
        List<PigDetector.PigMatch> screenMatches = new ArrayList<>(result.matches.size());
        for (PigDetector.PigMatch m : result.matches) {
            screenMatches.add(new PigDetector.PigMatch(
                    m.x * mapX,
                    m.y * mapY,
                    m.slotLength * mapX,
                    m.slotWidth * mapX,
                    m.bodyRadius * ((mapX + mapY) * 0.5f),
                    m.headAngleRad,
                    m.pinkScore,
                    m.eyeScore,
                    m.confidence
            ));
        }

        // Filter out spots clicked very recently if cooldown > 0.
        int cooldown = settings.getCooldownMs();
        long now = System.currentTimeMillis();
        pruneRecentClicks(now, cooldown);

        List<PigDetector.PigMatch> toClick = new ArrayList<>();
        for (PigDetector.PigMatch m : screenMatches) {
            if (cooldown > 0 && isInCooldown(m.x, m.y, m.bodyRadius * 0.65f)) {
                continue;
            }
            toClick.add(m);
            if (!settings.isBatchClickAll()) {
                break;
            }
        }

        lastDetectedCount = screenMatches.size();
        lastStatusText = screenMatches.isEmpty()
                ? "扫描中，暂未发现小猪"
                : ("发现 " + screenMatches.size() + " 只小猪，准备点击 " + toClick.size() + " 只");

        if (debugOverlayView != null) {
            if (settings.isShowDebugBoxes()) {
                debugOverlayView.setMatches(screenMatches);
            } else {
                debugOverlayView.clearMatches();
            }
        }
        updateFloatingUi();
        notifyListener();

        if (toClick.isEmpty()) {
            scheduleNextScan(gen, settings.getScanIntervalMs() + adaptiveBackoffMs);
            return;
        }

        dispatchClicksSequentially(toClick, 0, gen);
    }

    private void dispatchClicksSequentially(final List<PigDetector.PigMatch> targets,
                                            final int index,
                                            final int gen) {
        if (!running || gen != loopGeneration) return;

        if (index >= targets.size()) {
            long wait = Math.max(80L, settings.getScanIntervalMs() + adaptiveBackoffMs);
            scheduleNextScan(gen, wait);
            return;
        }

        PigDetector.PigMatch target = targets.get(index);
        float tapX = target.x;
        float tapY = target.y;
        if (settings.isRandomJitter()) {
            tapX += (random.nextFloat() * 2f - 1f) * Math.min(5f, target.slotWidth * 0.35f);
            tapY += (random.nextFloat() * 2f - 1f) * Math.min(5f, target.slotWidth * 0.35f);
        }
        tapX = Math.max(1f, tapX);
        tapY = Math.max(1f, tapY);

        Path path = new Path();
        path.moveTo(tapX, tapY);
        long dur = settings.getClickDurationMs();
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, dur))
                .build();

        final float finalTapX = tapX;
        final float finalTapY = tapY;
        boolean dispatched = false;
        try {
            dispatched = dispatchGesture(gesture, new GestureResultCallback() {
                @Override
                public void onCompleted(GestureDescription gestureDescription) {
                    if (settings.getCooldownMs() > 0) {
                        synchronized (recentClicks) {
                            recentClicks.add(new RecentClick(finalTapX, finalTapY, System.currentTimeMillis()));
                        }
                    }
                    totalClickCount++;
                    updateFloatingUi();
                    notifyListener();
                    scheduleNextClickOrScan(targets, index + 1, gen);
                }

                @Override
                public void onCancelled(GestureDescription gestureDescription) {
                    scheduleNextClickOrScan(targets, index + 1, gen);
                }
            }, workerHandler);
        } catch (Throwable t) {
            dispatched = false;
        }

        if (!dispatched) {
            scheduleNextClickOrScan(targets, index + 1, gen);
        }
    }

    private void scheduleNextClickOrScan(List<PigDetector.PigMatch> targets, int nextIdx, int gen) {
        if (!running || gen != loopGeneration || workerHandler == null) return;
        if (nextIdx < targets.size()) {
            long delay = settings.getClickDelayMs();
            workerHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    dispatchClicksSequentially(targets, nextIdx, gen);
                }
            }, delay);
        } else {
            scheduleNextScan(gen, settings.getScanIntervalMs() + adaptiveBackoffMs);
        }
    }

    private void pruneRecentClicks(long now, int cooldownMs) {
        synchronized (recentClicks) {
            Iterator<RecentClick> it = recentClicks.iterator();
            while (it.hasNext()) {
                RecentClick rc = it.next();
                if (now - rc.timeMs >= cooldownMs) {
                    it.remove();
                }
            }
        }
    }

    private boolean isInCooldown(float x, float y, float radius) {
        float r2 = radius * radius;
        synchronized (recentClicks) {
            for (RecentClick rc : recentClicks) {
                float dx = x - rc.x;
                float dy = y - rc.y;
                if (dx * dx + dy * dy <= r2) {
                    return true;
                }
            }
        }
        return false;
    }

    private void attachOverlays() {
        if (windowManager == null) return;
        removeOverlays();

        // 1. Full-screen transparent green debug overlay.
        debugOverlayView = new DebugOverlayView(this);
        debugOverlayView.setOverlayEnabled(settings.isShowDebugBoxes());
        WindowManager.LayoutParams debugParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
        );
        debugParams.gravity = Gravity.TOP | Gravity.START;
        try {
            windowManager.addView(debugOverlayView, debugParams);
        } catch (Throwable ignored) {
            debugOverlayView = null;
        }

        // 2. Draggable floating control pill (dark slate + green accent, zero pink pixels!).
        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        int padH = dp(10);
        int padV = dp(7);
        pill.setPadding(padH, padV, padH, padV);

        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(Color.parseColor("#E6141A16"));
        pillBg.setCornerRadius(dp(22));
        pillBg.setStroke(dp(1), Color.parseColor("#5500E676"));
        pill.setBackground(pillBg);

        // Status dot
        statusDotView = new View(this);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(9), dp(9));
        dotLp.setMarginEnd(dp(7));
        pill.addView(statusDotView, dotLp);

        // Toggle Start/Pause button
        btnToggleView = new TextView(this);
        btnToggleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        btnToggleView.setTextColor(Color.parseColor("#0B1610"));
        btnToggleView.setPadding(dp(10), dp(4), dp(10), dp(4));
        btnToggleView.setTypeface(null, android.graphics.Typeface.BOLD);
        LinearLayout.LayoutParams toggleLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        toggleLp.setMarginEnd(dp(8));
        btnToggleView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (running) {
                    stopAutoClick();
                } else {
                    startAutoClick();
                }
            }
        });
        pill.addView(btnToggleView, toggleLp);

        // Compact live counter
        statsTextView = new TextView(this);
        statsTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        statsTextView.setTextColor(Color.parseColor("#DCEAE2"));
        LinearLayout.LayoutParams statsLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        statsLp.setMarginEnd(dp(8));
        pill.addView(statsTextView, statsLp);

        // Debug boxes quick toggle
        btnDebugView = makeMiniButton("框");
        btnDebugView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean next = !settings.isShowDebugBoxes();
                settings.setShowDebugBoxes(next);
                if (debugOverlayView != null) {
                    debugOverlayView.setOverlayEnabled(next);
                }
                updateFloatingUi();
                notifyListener();
            }
        });
        LinearLayout.LayoutParams dbgLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        dbgLp.setMarginEnd(dp(5));
        pill.addView(btnDebugView, dbgLp);

        // Open main app button
        TextView btnHome = makeMiniButton("设置");
        btnHome.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent i = new Intent(PigAccessibilityService.this, MainActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                startActivity(i);
            }
        });
        pill.addView(btnHome);

        pillParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
        );
        pillParams.gravity = Gravity.TOP | Gravity.START;
        pillParams.x = dp(12);
        pillParams.y = dp(90);

        // Make entire pill background draggable without eating child button taps.
        pill.setOnTouchListener(new View.OnTouchListener() {
            int initX, initY;
            float downX, downY;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initX = pillParams.x;
                        initY = pillParams.y;
                        downX = event.getRawX();
                        downY = event.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        pillParams.x = initX + Math.round(event.getRawX() - downX);
                        pillParams.y = initY + Math.round(event.getRawY() - downY);
                        try {
                            windowManager.updateViewLayout(floatingPillView, pillParams);
                        } catch (Throwable ignored) {}
                        return true;
                    default:
                        return false;
                }
            }
        });

        floatingPillView = pill;
        try {
            windowManager.addView(floatingPillView, pillParams);
        } catch (Throwable ignored) {
            floatingPillView = null;
        }
        updateFloatingUi();
    }

    private TextView makeMiniButton(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        tv.setPadding(dp(7), dp(4), dp(7), dp(4));
        tv.setTextColor(Color.parseColor("#CBEAD8"));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#24362B"));
        bg.setCornerRadius(dp(12));
        tv.setBackground(bg);
        return tv;
    }

    private void removeOverlays() {
        if (windowManager == null) return;
        if (debugOverlayView != null) {
            try { windowManager.removeView(debugOverlayView); } catch (Throwable ignored) {}
            debugOverlayView = null;
        }
        if (floatingPillView != null) {
            try { windowManager.removeView(floatingPillView); } catch (Throwable ignored) {}
            floatingPillView = null;
        }
    }

    private void updateFloatingUi() {
        if (mainHandler == null) return;
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (floatingPillView == null) return;

                GradientDrawable dotBg = new GradientDrawable();
                dotBg.setShape(GradientDrawable.OVAL);
                dotBg.setColor(running ? Color.parseColor("#00E676") : Color.parseColor("#7E8A84"));
                statusDotView.setBackground(dotBg);

                GradientDrawable toggleBg = new GradientDrawable();
                toggleBg.setCornerRadius(dp(14));
                if (running) {
                    btnToggleView.setText("暂停");
                    btnToggleView.setTextColor(Color.WHITE);
                    toggleBg.setColor(Color.parseColor("#D94A4A"));
                } else {
                    btnToggleView.setText("开始");
                    btnToggleView.setTextColor(Color.parseColor("#09150E"));
                    toggleBg.setColor(Color.parseColor("#00E676"));
                }
                btnToggleView.setBackground(toggleBg);

                statsTextView.setText("猪:" + lastPigCount + " 鱼:" + lastFishCount + " 点:" + totalClickCount);

                GradientDrawable dbgBg = new GradientDrawable();
                dbgBg.setCornerRadius(dp(12));
                if (settings.isShowDebugBoxes()) {
                    btnDebugView.setTextColor(Color.parseColor("#00E676"));
                    dbgBg.setColor(Color.parseColor("#203D2D"));
                } else {
                    btnDebugView.setTextColor(Color.parseColor("#8A948E"));
                    dbgBg.setColor(Color.parseColor("#262B28"));
                }
                btnDebugView.setBackground(dbgBg);
            }
        });
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static void closeBufferQuietly(HardwareBuffer hb) {
        if (hb != null) {
            try {
                hb.close();
            } catch (Throwable ignored) {}
        }
    }

    private static void notifyListener() {
        final StatusListener listener = statusListener;
        if (listener == null) return;
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                listener.onStatusChanged();
            }
        });
    }
}
