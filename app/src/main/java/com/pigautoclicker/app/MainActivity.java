package com.pigautoclicker.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;

/**
 * Main control panel for the Pig Auto Clicker app.
 * Provides one-tap jump to Accessibility Settings, live service telemetry,
 * sensitivity/timing sliders, optional MediaProjection high-speed mode,
 * and an interactive self-test viewer for verifying pig detection.
 */
public final class MainActivity extends Activity implements PigAccessibilityService.StatusListener {

    private static final int REQ_MEDIA_PROJECTION = 2001;
    private static final int REQ_PICK_IMAGE = 2002;

    private SettingsStore settings;

    private View accDot;
    private TextView accStatusText;
    private TextView liveStatsText;
    private TextView statusMessageText;
    private Button btnAccessibility;
    private Button btnStartStop;
    private Button btnMpAuth;

    private TextView[] sensButtons = new TextView[3];
    private TextView btnModeAcc;
    private TextView btnModeMp;
    private TextView btnClickBatch;
    private TextView btnClickSingle;
    private TextView roiStatusText;
    private Switch roiSwitch;

    private ImageView testImageView;
    private TextView testResultText;
    private String lastSampleAsset = "sample_pigs.jpg";
    private String lastSampleLabel = "小猪示例图";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        settings = new SettingsStore(this);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            getWindow().setDecorFitsSystemWindows(false);
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#121010"));
        scroll.setFillViewport(true);

        final LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(28));

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT_WATCH) {
            scroll.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
                @Override
                public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                    int top = insets.getSystemWindowInsetTop();
                    int bottom = insets.getSystemWindowInsetBottom();
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        android.graphics.Insets sys = insets.getInsets(WindowInsets.Type.systemBars());
                        top = sys.top;
                        bottom = sys.bottom;
                    }
                    root.setPadding(dp(16), Math.max(dp(16), top + dp(10)), dp(16), Math.max(dp(24), bottom + dp(16)));
                    return insets;
                }
            });
        }

        buildHeader(root);
        buildStatusCard(root);
        buildRoiCard(root);
        buildCaptureModeCard(root);
        buildSettingsCard(root);
        buildSelfTestCard(root);
        buildGuideCard(root);

        scroll.addView(root);
        setContentView(scroll);

        // Run bundled sample image test immediately so user sees detector in action!
        runLastSampleTest();
    }

    @Override
    protected void onResume() {
        super.onResume();
        PigAccessibilityService.setStatusListener(this);
        refreshUi();
    }

    @Override
    protected void onPause() {
        PigAccessibilityService.setStatusListener(null);
        super.onPause();
    }

    @Override
    public void onStatusChanged() {
        refreshUi();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_MEDIA_PROJECTION) {
            if (resultCode == RESULT_OK && data != null) {
                Intent svc = new Intent(this, CaptureForegroundService.class);
                svc.setAction(CaptureForegroundService.ACTION_START);
                svc.putExtra(CaptureForegroundService.EXTRA_RESULT_CODE, resultCode);
                svc.putExtra(CaptureForegroundService.EXTRA_DATA_INTENT, data);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(svc);
                } else {
                    startService(svc);
                }
                Toast.makeText(this, "高速投屏截图已授权", Toast.LENGTH_SHORT).show();
                btnMpAuth.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        refreshUi();
                    }
                }, 400);
            } else {
                Toast.makeText(this, "未授予投屏权限", Toast.LENGTH_SHORT).show();
            }
        } else if (requestCode == REQ_PICK_IMAGE) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                runGalleryImageTest(data.getData());
            }
        }
    }

    private void buildHeader(LinearLayout parent) {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, 0, 0, dp(14));

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_launcher);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(48), dp(48));
        iconLp.setMarginEnd(dp(12));
        header.addView(icon, iconLp);

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);

        TextView title = new TextView(this);
        title.setText("小猪自动点击");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f);
        title.setTextColor(Color.parseColor("#F5EEEE"));
        title.setTypeface(null, Typeface.BOLD);
        titles.addView(title);

        TextView sub = new TextView(this);
        sub.setText("纯本地视觉识别 · 旋转/重叠均可命中 · 无障碍自动点击");
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        sub.setTextColor(Color.parseColor("#B2A4A2"));
        titles.addView(sub);

        header.addView(titles);
        parent.addView(header);
    }

    private void buildStatusCard(LinearLayout parent) {
        LinearLayout card = makeCard();

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        accDot = new View(this);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(11), dp(11));
        dotLp.setMarginEnd(dp(8));
        topRow.addView(accDot, dotLp);

        accStatusText = new TextView(this);
        accStatusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        accStatusText.setTypeface(null, Typeface.BOLD);
        accStatusText.setTextColor(Color.parseColor("#F5EEEE"));
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        topRow.addView(accStatusText, stLp);

        TextView resetBtn = new TextView(this);
        resetBtn.setText("清零");
        resetBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        resetBtn.setTextColor(Color.parseColor("#B2A4A2"));
        resetBtn.setPadding(dp(10), dp(4), dp(10), dp(4));
        resetBtn.setBackground(roundRect("#2C2525", 10, "#403535"));
        resetBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                PigAccessibilityService.requestResetCounter();
                refreshUi();
            }
        });
        topRow.addView(resetBtn);
        card.addView(topRow);

        liveStatsText = new TextView(this);
        liveStatsText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        liveStatsText.setTextColor(Color.parseColor("#00E676"));
        liveStatsText.setPadding(0, dp(8), 0, dp(2));
        card.addView(liveStatsText);

        statusMessageText = new TextView(this);
        statusMessageText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        statusMessageText.setTextColor(Color.parseColor("#B2A4A2"));
        statusMessageText.setPadding(0, 0, 0, dp(12));
        card.addView(statusMessageText);

        btnAccessibility = new Button(this);
        btnAccessibility.setText("前往开启无障碍权限");
        btnAccessibility.setAllCaps(false);
        btnAccessibility.setTextColor(Color.parseColor("#F5EEEE"));
        btnAccessibility.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        btnAccessibility.setBackground(roundRect("#322626", 12, "#5E4340"));
        btnAccessibility.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                } catch (Throwable t) {
                    Toast.makeText(MainActivity.this, "无法打开无障碍设置，请手动在系统设置中开启", Toast.LENGTH_LONG).show();
                }
            }
        });
        LinearLayout.LayoutParams b1Lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        b1Lp.bottomMargin = dp(10);
        card.addView(btnAccessibility, b1Lp);

        btnStartStop = new Button(this);
        btnStartStop.setAllCaps(false);
        btnStartStop.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        btnStartStop.setTypeface(null, Typeface.BOLD);
        btnStartStop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!PigAccessibilityService.isServiceConnected()) {
                    Toast.makeText(MainActivity.this, "请先开启无障碍权限", Toast.LENGTH_SHORT).show();
                    try {
                        startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                    } catch (Throwable ignored) {}
                    return;
                }
                if (PigAccessibilityService.isRunning()) {
                    PigAccessibilityService.requestStop();
                } else {
                    boolean needMp = settings.isUseMediaProjection() || Build.VERSION.SDK_INT < Build.VERSION_CODES.R;
                    if (needMp && !ScreenCaptureHolder.isReady()) {
                        requestMediaProjection();
                        return;
                    }
                    PigAccessibilityService.requestStart();
                }
                refreshUi();
            }
        });
        LinearLayout.LayoutParams b2Lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        card.addView(btnStartStop, b2Lp);

        parent.addView(card);
    }

    private void buildCaptureModeCard(LinearLayout parent) {
        LinearLayout card = makeCard();
        card.addView(makeSectionTitle("截图识别模式"));

        LinearLayout seg = makeSegmentRow();
        btnModeAcc = makeSegmentItem("无障碍截图 (免弹窗)", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                    Toast.makeText(MainActivity.this, "当前系统低于 Android 11，需使用高速投屏模式", Toast.LENGTH_SHORT).show();
                    return;
                }
                settings.setUseMediaProjection(false);
                stopMediaProjectionService();
                refreshUi();
            }
        });
        btnModeMp = makeSegmentItem("高速投屏 (低延迟)", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                settings.setUseMediaProjection(true);
                refreshUi();
            }
        });
        seg.addView(btnModeAcc);
        seg.addView(btnModeMp);
        card.addView(seg);

        TextView modeTip = new TextView(this);
        modeTip.setText(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                ? "默认「无障碍截图」仅需无障碍权限即可工作；若觉得系统截图频率略慢，可切至「高速投屏」模式。"
                : "检测到系统低于 Android 11，将使用「高速投屏」模式捕获画面并配合无障碍自动点击。");
        modeTip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        modeTip.setTextColor(Color.parseColor("#9A8E8C"));
        modeTip.setPadding(0, dp(8), 0, dp(6));
        card.addView(modeTip);

        btnMpAuth = new Button(this);
        btnMpAuth.setText("授权 / 启动高速投屏");
        btnMpAuth.setAllCaps(false);
        btnMpAuth.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        btnMpAuth.setTextColor(Color.parseColor("#F5EEEE"));
        btnMpAuth.setBackground(roundRect("#2B342E", 10, "#466E56"));
        btnMpAuth.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestMediaProjection();
            }
        });
        LinearLayout.LayoutParams mpLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        card.addView(btnMpAuth, mpLp);

        parent.addView(card);
    }

    private void buildRoiCard(LinearLayout parent) {
        LinearLayout card = makeCard();
        card.addView(makeSectionTitle("规划识别区域（仅区内识别和点击）"));

        LinearLayout swRow = new LinearLayout(this);
        swRow.setOrientation(LinearLayout.HORIZONTAL);
        swRow.setGravity(Gravity.CENTER_VERTICAL);
        swRow.setPadding(0, 0, 0, dp(6));

        TextView swLabel = new TextView(this);
        swLabel.setText("启用区域限制");
        swLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        swLabel.setTextColor(Color.parseColor("#DDD3D1"));
        swRow.addView(swLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        roiSwitch = new Switch(this);
        roiSwitch.setChecked(settings.isRoiEnabled());
        roiSwitch.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                if (!buttonView.isPressed()) return;
                settings.setRoiEnabled(isChecked);
                PigAccessibilityService.notifySettingsChanged();
                updateRoiStatusText();
                runLastSampleTest();
            }
        });
        swRow.addView(roiSwitch);
        card.addView(swRow);

        addSwitch(card, "区域内猪形匹配（识别木桶/彩虹/帽子等所有猪）", settings.isDetectPigShapesInRoi(), new SwitchChanged() {
            @Override
            public void onChanged(boolean checked) {
                settings.setDetectPigShapesInRoi(checked);
                PigAccessibilityService.notifySettingsChanged();
                runLastSampleTest();
            }
        });

        roiStatusText = new TextView(this);
        roiStatusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        roiStatusText.setTextColor(Color.parseColor("#FFE600"));
        roiStatusText.setPadding(0, 0, 0, dp(10));
        card.addView(roiStatusText);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);

        Button btnEditRoi = new Button(this);
        btnEditRoi.setText("拖动规划区域");
        btnEditRoi.setAllCaps(false);
        btnEditRoi.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        btnEditRoi.setTextColor(Color.parseColor("#0B1610"));
        btnEditRoi.setTypeface(null, Typeface.BOLD);
        btnEditRoi.setBackground(roundRect("#FFE600", 10, null));
        btnEditRoi.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!PigAccessibilityService.isServiceConnected()) {
                    Toast.makeText(MainActivity.this, "请先开启无障碍权限后再框选区域", Toast.LENGTH_SHORT).show();
                    try {
                        startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                    } catch (Throwable ignored) {}
                    return;
                }
                PigAccessibilityService.requestOpenRoiEditor();
            }
        });
        LinearLayout.LayoutParams eLp = new LinearLayout.LayoutParams(0, dp(42), 1.4f);
        eLp.setMarginEnd(dp(8));
        btnRow.addView(btnEditRoi, eLp);

        Button btnResetRoi = new Button(this);
        btnResetRoi.setText("恢复全屏");
        btnResetRoi.setAllCaps(false);
        btnResetRoi.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        btnResetRoi.setTextColor(Color.parseColor("#F5EEEE"));
        btnResetRoi.setBackground(roundRect("#2B2424", 10, "#4C3E3E"));
        btnResetRoi.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                settings.resetRoiToFull();
                PigAccessibilityService.notifySettingsChanged();
                refreshUi();
                runLastSampleTest();
            }
        });
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        btnRow.addView(btnResetRoi, rLp);

        card.addView(btnRow);

        TextView tip = new TextView(this);
        tip.setText("也可以在游戏中直接点悬浮条上的「区」按钮框选；保存后只在该框内识别和点击，框外完全忽略。");
        tip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tip.setTextColor(Color.parseColor("#9A8E8C"));
        tip.setPadding(0, dp(8), 0, 0);
        card.addView(tip);

        parent.addView(card);
        updateRoiStatusText();
    }

    private void updateRoiStatusText() {
        if (roiStatusText == null) return;
        if (!settings.isRoiEnabled()) {
            roiStatusText.setText("当前范围：全屏识别");
            roiStatusText.setTextColor(Color.parseColor("#9A8E8C"));
        } else {
            float[] r = settings.getRoiNormalized();
            roiStatusText.setText(String.format("当前范围：左 %d%% / 上 %d%% / 右 %d%% / 下 %d%%（%d%%×%d%%）",
                    Math.round(r[0] * 100f), Math.round(r[1] * 100f),
                    Math.round(r[2] * 100f), Math.round(r[3] * 100f),
                    Math.round((r[2] - r[0]) * 100f), Math.round((r[3] - r[1]) * 100f)));
            roiStatusText.setTextColor(Color.parseColor("#FFE600"));
        }
    }

    private void buildSettingsCard(LinearLayout parent) {
        LinearLayout card = makeCard();
        card.addView(makeSectionTitle("识别与点击参数"));

        // Target switches
        addSwitch(card, "识别小猪（绿色圆环标记）", settings.isDetectPigs(), new SwitchChanged() {
            @Override
            public void onChanged(boolean checked) {
                settings.setDetectPigs(checked);
                PigAccessibilityService.notifySettingsChanged();
                refreshUi();
                runLastSampleTest();
            }
        });
        addSwitch(card, "识别小鱼（黄色圆环标记）", settings.isDetectFish(), new SwitchChanged() {
            @Override
            public void onChanged(boolean checked) {
                settings.setDetectFish(checked);
                PigAccessibilityService.notifySettingsChanged();
                refreshUi();
                runLastSampleTest();
            }
        });

        // Sensitivity selector
        TextView sensLabel = makeFieldLabel("识别灵敏度");
        sensLabel.setPadding(0, dp(10), 0, dp(6));
        card.addView(sensLabel);
        LinearLayout sensRow = makeSegmentRow();
        String[] sensNames = {"严格 (防误点)", "标准 (推荐)", "宽松 (暗光)"};
        final PigDetector.Sensitivity[] sensVals = {
                PigDetector.Sensitivity.STRICT,
                PigDetector.Sensitivity.BALANCED,
                PigDetector.Sensitivity.SENSITIVE
        };
        for (int i = 0; i < 3; i++) {
            final PigDetector.Sensitivity val = sensVals[i];
            sensButtons[i] = makeSegmentItem(sensNames[i], new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    settings.setSensitivity(val);
                    PigAccessibilityService.notifySettingsChanged();
                    refreshUi();
                    runLastSampleTest();
                }
            });
            sensRow.addView(sensButtons[i]);
        }
        card.addView(sensRow);

        // Click mode selector
        TextView cmLabel = makeFieldLabel("每次识别点击策略");
        cmLabel.setPadding(0, dp(12), 0, dp(6));
        card.addView(cmLabel);
        LinearLayout cmRow = makeSegmentRow();
        btnClickBatch = makeSegmentItem("批量点全部小猪", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                settings.setBatchClickAll(true);
                refreshUi();
            }
        });
        btnClickSingle = makeSegmentItem("每次仅点 1 只", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                settings.setBatchClickAll(false);
                refreshUi();
            }
        });
        cmRow.addView(btnClickBatch);
        cmRow.addView(btnClickSingle);
        card.addView(cmRow);

        // Sliders
        addSlider(card, "扫描间隔", settings.getScanIntervalMs(), 150, 1500, 50, "ms", new OnSliderChanged() {
            @Override
            public void onChanged(int value) {
                settings.setScanIntervalMs(value);
            }
        });
        addSlider(card, "连点间隔", settings.getClickDelayMs(), 30, 350, 10, "ms", new OnSliderChanged() {
            @Override
            public void onChanged(int value) {
                settings.setClickDelayMs(value);
            }
        });
        addSlider(card, "点击按压时长", settings.getClickDurationMs(), 20, 120, 5, "ms", new OnSliderChanged() {
            @Override
            public void onChanged(int value) {
                settings.setClickDurationMs(value);
            }
        });
        addSlider(card, "同位置冷却 (防重复点消失动画)", settings.getCooldownMs(), 0, 1000, 50, "ms", new OnSliderChanged() {
            @Override
            public void onChanged(int value) {
                settings.setCooldownMs(value);
            }
        });

        // Switches
        addSwitch(card, "眼睛特征校验（避免误点粉色按钮）", settings.isRequireEyes(), new SwitchChanged() {
            @Override
            public void onChanged(boolean checked) {
                settings.setRequireEyes(checked);
                runLastSampleTest();
            }
        });
        addSwitch(card, "显示实时绿色识别框与朝向箭头", settings.isShowDebugBoxes(), new SwitchChanged() {
            @Override
            public void onChanged(boolean checked) {
                settings.setShowDebugBoxes(checked);
                PigAccessibilityService.notifySettingsChanged();
            }
        });
        addSwitch(card, "点击位置微随机偏移 (±3px)", settings.isRandomJitter(), new SwitchChanged() {
            @Override
            public void onChanged(boolean checked) {
                settings.setRandomJitter(checked);
            }
        });

        parent.addView(card);
    }

    private void buildSelfTestCard(LinearLayout parent) {
        LinearLayout card = makeCard();
        card.addView(makeSectionTitle("实图识别自测"));

        testResultText = new TextView(this);
        testResultText.setText("正在测试内置示例图…");
        testResultText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        testResultText.setTextColor(Color.parseColor("#00E676"));
        testResultText.setPadding(0, 0, 0, dp(8));
        card.addView(testResultText);

        testImageView = new ImageView(this);
        testImageView.setAdjustViewBounds(true);
        testImageView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        testImageView.setBackground(roundRect("#141212", 10, "#332B2B"));
        LinearLayout.LayoutParams ivLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(240));
        ivLp.bottomMargin = dp(10);
        card.addView(testImageView, ivLp);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);

        Button btnSampleReal22 = new Button(this);
        btnSampleReal22.setText("22猪实图");
        btnSampleReal22.setAllCaps(false);
        btnSampleReal22.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        btnSampleReal22.setTextColor(Color.parseColor("#76FF03"));
        btnSampleReal22.setBackground(roundRect("#1F2B16", 10, "#4F7A22"));
        btnSampleReal22.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runBundledAssetTest("sample_real22.jpg", "22猪实图");
            }
        });
        LinearLayout.LayoutParams r0 = new LinearLayout.LayoutParams(0, dp(42), 1f);
        r0.setMarginEnd(dp(5));
        btnRow.addView(btnSampleReal22, r0);

        Button btnSamplePig = new Button(this);
        btnSamplePig.setText("小猪图");
        btnSamplePig.setAllCaps(false);
        btnSamplePig.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        btnSamplePig.setTextColor(Color.parseColor("#00E676"));
        btnSamplePig.setBackground(roundRect("#203025", 10, "#3C6B49"));
        btnSamplePig.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runBundledAssetTest("sample_pigs.jpg", "小猪示例图");
            }
        });
        LinearLayout.LayoutParams r1 = new LinearLayout.LayoutParams(0, dp(42), 0.9f);
        r1.setMarginEnd(dp(5));
        btnRow.addView(btnSamplePig, r1);

        Button btnSampleFish = new Button(this);
        btnSampleFish.setText("小鱼图");
        btnSampleFish.setAllCaps(false);
        btnSampleFish.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        btnSampleFish.setTextColor(Color.parseColor("#FFE600"));
        btnSampleFish.setBackground(roundRect("#2E2B18", 10, "#6E6528"));
        btnSampleFish.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runBundledAssetTest("sample_fish.jpg", "小鱼示例图");
            }
        });
        LinearLayout.LayoutParams r2 = new LinearLayout.LayoutParams(0, dp(42), 0.9f);
        r2.setMarginEnd(dp(5));
        btnRow.addView(btnSampleFish, r2);

        Button btnPick = new Button(this);
        btnPick.setText("相册");
        btnPick.setAllCaps(false);
        btnPick.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        btnPick.setTextColor(Color.parseColor("#0B1610"));
        btnPick.setTypeface(null, Typeface.BOLD);
        btnPick.setBackground(roundRect("#F0988A", 10, null));
        btnPick.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
                    pick.setType("image/*");
                    startActivityForResult(Intent.createChooser(pick, "选择游戏截图"), REQ_PICK_IMAGE);
                } catch (Throwable t) {
                    Toast.makeText(MainActivity.this, "无法打开相册", Toast.LENGTH_SHORT).show();
                }
            }
        });
        LinearLayout.LayoutParams r3 = new LinearLayout.LayoutParams(0, dp(42), 0.8f);
        btnRow.addView(btnPick, r3);

        card.addView(btnRow);
        parent.addView(card);
    }

    private void buildGuideCard(LinearLayout parent) {
        LinearLayout card = makeCard();
        card.addView(makeSectionTitle("使用步骤与提示"));
        TextView guide = new TextView(this);
        guide.setText(
                "1. 点击上方「前往开启无障碍权限」，找到「小猪自动点击」并开启。\n"
                + "2. Android 13/14/15/16 侧载安装若提示「受限设置」，请先打开：\n"
                + "   系统设置 → 应用 → 小猪自动点击 → 右上角菜单 ⋮ → 允许受限设置。\n"
                + "3. 开启无障碍后屏幕左上角会出现半透明悬浮条（免悬浮窗权限），可拖动位置。\n"
                + "4. 切回游戏画面，点击悬浮条上的「开始」即可自动识别并点击小猪与小鱼！\n"
                + "提示：绿色框为小猪、黄色框为小鱼、亮黄绿箭头为朝向，均不会干扰识别；若护眼模式较黄，可将灵敏度调至「宽松」。"
        );
        guide.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        guide.setLineSpacing(dp(3), 1.0f);
        guide.setTextColor(Color.parseColor("#B2A4A2"));
        card.addView(guide);
        parent.addView(card);
    }

    private void refreshUi() {
        boolean connected = PigAccessibilityService.isServiceConnected();
        boolean active = PigAccessibilityService.isRunning();
        boolean useMp = settings.isUseMediaProjection() || Build.VERSION.SDK_INT < Build.VERSION_CODES.R;

        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        if (!connected) {
            dot.setColor(Color.parseColor("#FF5C5C"));
            accStatusText.setText("无障碍服务：未开启");
            btnAccessibility.setText("前往开启无障碍权限");
        } else if (active) {
            dot.setColor(Color.parseColor("#00E676"));
            accStatusText.setText("运行中 · 正在自动识别小猪/小鱼");
            btnAccessibility.setText("管理无障碍权限 (已开启)");
        } else {
            dot.setColor(Color.parseColor("#FFB74D"));
            accStatusText.setText("无障碍服务：已开启 (待启动)");
            btnAccessibility.setText("管理无障碍权限 (已开启)");
        }
        accDot.setBackground(dot);

        liveStatsText.setText(String.format("最近识别 猪 %d / 鱼 %d  |  累计点击 %d 次  |  耗时 %d ms",
                PigAccessibilityService.getLastPigCount(),
                PigAccessibilityService.getLastFishCount(),
                PigAccessibilityService.getTotalClickCount(),
                PigAccessibilityService.getLastDetectMs()));
        statusMessageText.setText("状态：" + PigAccessibilityService.getLastStatusText());

        if (active) {
            btnStartStop.setText("⏸ 停止自动点击");
            btnStartStop.setTextColor(Color.WHITE);
            btnStartStop.setBackground(roundRect("#D94A4A", 14, null));
        } else {
            btnStartStop.setText(connected ? "▶ 启动自动点击" : "开启无障碍后即可启动");
            btnStartStop.setTextColor(Color.parseColor("#09160E"));
            btnStartStop.setBackground(roundRect(connected ? "#00E676" : "#55685C", 14, null));
        }

        styleSegment(btnModeAcc, !useMp);
        styleSegment(btnModeMp, useMp);
        btnMpAuth.setVisibility(useMp ? View.VISIBLE : View.GONE);
        if (useMp) {
            boolean ready = ScreenCaptureHolder.isReady();
            btnMpAuth.setText(ready ? "高速投屏已就绪 (点击重新授权)" : "授权 / 启动高速投屏");
        }

        PigDetector.Sensitivity s = settings.getSensitivity();
        styleSegment(sensButtons[0], s == PigDetector.Sensitivity.STRICT);
        styleSegment(sensButtons[1], s == PigDetector.Sensitivity.BALANCED);
        styleSegment(sensButtons[2], s == PigDetector.Sensitivity.SENSITIVE);

        styleSegment(btnClickBatch, settings.isBatchClickAll());
        styleSegment(btnClickSingle, !settings.isBatchClickAll());

        if (roiSwitch != null) {
            roiSwitch.setChecked(settings.isRoiEnabled());
        }
        updateRoiStatusText();
    }

    private void requestMediaProjection() {
        try {
            MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
            if (mpm != null) {
                startActivityForResult(mpm.createScreenCaptureIntent(), REQ_MEDIA_PROJECTION);
            }
        } catch (Throwable t) {
            Toast.makeText(this, "当前设备不支持投屏授权", Toast.LENGTH_SHORT).show();
        }
    }

    private void stopMediaProjectionService() {
        try {
            Intent svc = new Intent(this, CaptureForegroundService.class);
            svc.setAction(CaptureForegroundService.ACTION_STOP);
            startService(svc);
        } catch (Throwable ignored) {}
        ScreenCaptureHolder.stop();
    }

    private void runLastSampleTest() {
        runBundledAssetTest(lastSampleAsset, lastSampleLabel);
    }

    private void runBundledAssetTest(final String assetName, final String label) {
        lastSampleAsset = assetName;
        lastSampleLabel = label;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try (InputStream is = getAssets().open(assetName)) {
                    Bitmap bmp = BitmapFactory.decodeStream(is);
                    if (bmp != null) {
                        annotateAndShow(bmp, label);
                    }
                } catch (Throwable t) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            testResultText.setText("读取示例图失败");
                        }
                    });
                }
            }
        }).start();
    }

    private void runGalleryImageTest(final Uri uri) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try (InputStream is = getContentResolver().openInputStream(uri)) {
                    BitmapFactory.Options opts = new BitmapFactory.Options();
                    Bitmap raw = BitmapFactory.decodeStream(is, null, opts);
                    if (raw == null) return;
                    int maxSide = 1440;
                    Bitmap work = raw;
                    if (Math.max(raw.getWidth(), raw.getHeight()) > maxSide) {
                        float f = (float) maxSide / Math.max(raw.getWidth(), raw.getHeight());
                        work = Bitmap.createScaledBitmap(raw,
                                Math.round(raw.getWidth() * f),
                                Math.round(raw.getHeight() * f), true);
                        raw.recycle();
                    }
                    annotateAndShow(work, "相册截图");
                } catch (Throwable t) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            testResultText.setText("读取所选图片失败");
                        }
                    });
                }
            }
        }).start();
    }

    private void annotateAndShow(Bitmap source, final String label) {
        int w = source.getWidth();
        int h = source.getHeight();
        int[] argb = new int[w * h];
        source.getPixels(argb, 0, w, 0, 0, w, h);

        PigDetector det = new PigDetector();
        PigDetector.Config cfg = new PigDetector.Config();
        cfg.sensitivity = settings.getSensitivity();
        cfg.detectPigs = settings.isDetectPigs();
        cfg.detectFish = settings.isDetectFish();
        cfg.detectPigShapesInRoi = settings.isDetectPigShapesInRoi();
        cfg.requireEyes = settings.isRequireEyes();
        boolean useRoi = settings.isRoiEnabled();
        float[] roi = settings.getRoiNormalized();
        if (useRoi) {
            cfg.hasRoiRect = true;
            cfg.roiLeft = Math.round(roi[0] * w);
            cfg.roiTop = Math.round(roi[1] * h);
            cfg.roiRight = Math.round(roi[2] * w);
            cfg.roiBottom = Math.round(roi[3] * h);
        }
        final PigDetector.DetectionResult res = det.detect(argb, w, h, cfg);

        final Bitmap out = source.copy(Bitmap.Config.ARGB_8888, true);
        if (out != source) source.recycle();
        Canvas canvas = new Canvas(out);

        if (useRoi) {
            float rl = roi[0] * w;
            float rt = roi[1] * h;
            float rr = roi[2] * w;
            float rb = roi[3] * h;
            Paint dim = new Paint();
            dim.setColor(Color.argb(125, 0, 0, 0));
            canvas.drawRect(0f, 0f, w, rt, dim);
            canvas.drawRect(0f, rb, w, h, dim);
            canvas.drawRect(0f, rt, rl, rb, dim);
            canvas.drawRect(rr, rt, w, rb, dim);

            Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
            border.setStyle(Paint.Style.STROKE);
            border.setColor(Color.WHITE);
            border.setStrokeWidth(Math.max(2f, w * 0.004f));
            border.setPathEffect(new android.graphics.DashPathEffect(new float[]{12f, 8f}, 0f));
            canvas.drawRect(rl, rt, rr, rb, border);
        }

        int pigColor = Color.parseColor("#00E676");
        int shapeColor = Color.parseColor("#76FF03");
        int fishColor = Color.parseColor("#FFE600");
        int arrowColor = Color.parseColor("#C6FF00");

        Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(Math.max(3f, w * 0.005f));

        Paint shapeRing = new Paint(Paint.ANTI_ALIAS_FLAG);
        shapeRing.setStyle(Paint.Style.STROKE);
        shapeRing.setColor(shapeColor);
        shapeRing.setStrokeWidth(Math.max(3f, w * 0.005f));
        shapeRing.setPathEffect(new android.graphics.DashPathEffect(new float[]{10f, 6f}, 0f));

        Paint arrow = new Paint(Paint.ANTI_ALIAS_FLAG);
        arrow.setStyle(Paint.Style.STROKE);
        arrow.setColor(arrowColor);
        arrow.setStrokeWidth(Math.max(3f, w * 0.0045f));
        arrow.setStrokeCap(Paint.Cap.ROUND);

        Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        dot.setStyle(Paint.Style.FILL);

        Paint txt = new Paint(Paint.ANTI_ALIAS_FLAG);
        txt.setTextSize(Math.max(16f, w * 0.028f));
        txt.setFakeBoldText(true);
        txt.setTextAlign(Paint.Align.CENTER);

        Paint txtBg = new Paint(Paint.ANTI_ALIAS_FLAG);
        txtBg.setColor(Color.argb(190, 8, 14, 10));

        int pigs = 0;
        int shapes = 0;
        int fish = 0;
        for (int i = 0; i < res.matches.size(); i++) {
            PigDetector.PigMatch m = res.matches.get(i);
            boolean isFish = m.type == PigDetector.TargetType.FISH;
            boolean isShape = m.type == PigDetector.TargetType.PIG_SHAPE;
            if (isFish) fish++;
            else if (isShape) shapes++;
            else pigs++;
            int c = isFish ? fishColor : (isShape ? shapeColor : pigColor);
            ring.setColor(c);
            dot.setColor(c);
            txt.setColor(c);

            float r = m.bodyRadius;
            canvas.drawCircle(m.x, m.y, r, isShape ? shapeRing : ring);
            if (!isShape) {
                float ax = m.x + (float) Math.cos(m.headAngleRad) * r * 0.92f;
                float ay = m.y + (float) Math.sin(m.headAngleRad) * r * 0.92f;
                canvas.drawLine(m.x, m.y, ax, ay, arrow);
            }
            canvas.drawCircle(m.x, m.y, Math.max(4f, w * 0.0065f), dot);

            String tag = String.format("#%d %s %.0f%%", i + 1, isFish ? "鱼" : (isShape ? "猪形" : "猪"), m.confidence * 100f);
            float tw = txt.measureText(tag);
            float ly = m.y - r - 6f;
            if (ly < txt.getTextSize() + 8f) ly = m.y + r + txt.getTextSize() + 4f;
            canvas.drawRoundRect(m.x - tw * 0.5f - 6f, ly - txt.getTextSize(), m.x + tw * 0.5f + 6f, ly + 6f, 6f, 6f, txtBg);
            canvas.drawText(tag, m.x, ly, txt);
        }

        final int fPigs = pigs;
        final int fShapes = shapes;
        final int fFish = fish;
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                testImageView.setImageBitmap(out);
                testResultText.setText(String.format("%s：粉猪 %d · 猪形 %d · 小鱼 %d  |  耗时 %d ms",
                        label, fPigs, fShapes, fFish, res.elapsedMs));
            }
        });
    }

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(15), dp(14), dp(15), dp(14));
        card.setBackground(roundRect("#1E1A1A", 16, "#332B2B"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        card.setLayoutParams(lp);
        return card;
    }

    private TextView makeSectionTitle(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        tv.setTextColor(Color.parseColor("#F5EEEE"));
        tv.setTypeface(null, Typeface.BOLD);
        tv.setPadding(0, 0, 0, dp(10));
        return tv;
    }

    private TextView makeFieldLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setTextColor(Color.parseColor("#C2B5B3"));
        tv.setPadding(0, 0, 0, dp(6));
        return tv;
    }

    private LinearLayout makeSegmentRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(3), dp(3), dp(3), dp(3));
        row.setBackground(roundRect("#151212", 12, "#2E2626"));
        return row;
    }

    private TextView makeSegmentItem(String text, View.OnClickListener listener) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setGravity(Gravity.CENTER);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        tv.setPadding(dp(6), dp(9), dp(6), dp(9));
        tv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tv.setOnClickListener(listener);
        return tv;
    }

    private void styleSegment(TextView tv, boolean selected) {
        if (tv == null) return;
        if (selected) {
            tv.setTextColor(Color.parseColor("#0B1610"));
            tv.setTypeface(null, Typeface.BOLD);
            tv.setBackground(roundRect("#00E676", 9, null));
        } else {
            tv.setTextColor(Color.parseColor("#B2A4A2"));
            tv.setTypeface(null, Typeface.NORMAL);
            tv.setBackground(null);
        }
    }

    private interface OnSliderChanged {
        void onChanged(int value);
    }

    private void addSlider(LinearLayout parent, final String label, int initial,
                           final int min, int max, final int step, final String unit,
                           final OnSliderChanged callback) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(12), 0, dp(2));

        TextView left = new TextView(this);
        left.setText(label);
        left.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        left.setTextColor(Color.parseColor("#C2B5B3"));
        row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView right = new TextView(this);
        right.setText(initial + " " + unit);
        right.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        right.setTextColor(Color.parseColor("#00E676"));
        right.setTypeface(null, Typeface.BOLD);
        row.addView(right);
        parent.addView(row);

        SeekBar sb = new SeekBar(this);
        sb.setMax((max - min) / step);
        sb.setProgress(Math.max(0, (initial - min) / step));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int val = min + progress * step;
                right.setText(val + " " + unit);
                if (fromUser) callback.onChanged(val);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        parent.addView(sb);
    }

    private interface SwitchChanged {
        void onChanged(boolean checked);
    }

    private void addSwitch(LinearLayout parent, String label, boolean initial, final SwitchChanged callback) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(2));

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tv.setTextColor(Color.parseColor("#DDD3D1"));
        row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Switch sw = new Switch(this);
        sw.setChecked(initial);
        sw.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                callback.onChanged(isChecked);
            }
        });
        row.addView(sw);
        parent.addView(row);
    }

    private GradientDrawable roundRect(String fillHex, int radiusDp, String strokeHex) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(Color.parseColor(fillHex));
        d.setCornerRadius(dp(radiusDp));
        if (strokeHex != null) {
            d.setStroke(dp(1), Color.parseColor(strokeHex));
        }
        return d;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
