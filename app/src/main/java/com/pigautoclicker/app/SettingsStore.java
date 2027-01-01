package com.pigautoclicker.app;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Persistent preferences for detection sensitivity, timing, and overlay options.
 */
public final class SettingsStore {

    private static final String PREFS_NAME = "pig_auto_clicker_prefs";

    private static final String KEY_SENSITIVITY = "sensitivity";
    private static final String KEY_DETECT_PIGS = "detect_pigs";
    private static final String KEY_DETECT_FISH = "detect_fish";
    private static final String KEY_REQUIRE_EYES = "require_eyes";
    private static final String KEY_BATCH_CLICK_ALL = "batch_click_all";
    private static final String KEY_SHOW_DEBUG_BOXES = "show_debug_boxes";
    private static final String KEY_RANDOM_JITTER = "random_jitter";
    private static final String KEY_SCAN_INTERVAL_MS = "scan_interval_ms";
    private static final String KEY_CLICK_DELAY_MS = "click_delay_ms";
    private static final String KEY_CLICK_DURATION_MS = "click_duration_ms";
    private static final String KEY_COOLDOWN_MS = "cooldown_ms";
    private static final String KEY_USE_MEDIA_PROJECTION = "use_media_projection";

    private final SharedPreferences prefs;

    public SettingsStore(Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public boolean isDetectPigs() {
        return prefs.getBoolean(KEY_DETECT_PIGS, true);
    }

    public void setDetectPigs(boolean v) {
        prefs.edit().putBoolean(KEY_DETECT_PIGS, v).apply();
    }

    public boolean isDetectFish() {
        return prefs.getBoolean(KEY_DETECT_FISH, true);
    }

    public void setDetectFish(boolean v) {
        prefs.edit().putBoolean(KEY_DETECT_FISH, v).apply();
    }

    public PigDetector.Sensitivity getSensitivity() {
        int v = prefs.getInt(KEY_SENSITIVITY, 1);
        if (v == 0) return PigDetector.Sensitivity.STRICT;
        if (v == 2) return PigDetector.Sensitivity.SENSITIVE;
        return PigDetector.Sensitivity.BALANCED;
    }

    public void setSensitivity(PigDetector.Sensitivity s) {
        int v = 1;
        if (s == PigDetector.Sensitivity.STRICT) v = 0;
        else if (s == PigDetector.Sensitivity.SENSITIVE) v = 2;
        prefs.edit().putInt(KEY_SENSITIVITY, v).apply();
    }

    public boolean isRequireEyes() {
        return prefs.getBoolean(KEY_REQUIRE_EYES, true);
    }

    public void setRequireEyes(boolean v) {
        prefs.edit().putBoolean(KEY_REQUIRE_EYES, v).apply();
    }

    public boolean isBatchClickAll() {
        return prefs.getBoolean(KEY_BATCH_CLICK_ALL, true);
    }

    public void setBatchClickAll(boolean v) {
        prefs.edit().putBoolean(KEY_BATCH_CLICK_ALL, v).apply();
    }

    public boolean isShowDebugBoxes() {
        return prefs.getBoolean(KEY_SHOW_DEBUG_BOXES, true);
    }

    public void setShowDebugBoxes(boolean v) {
        prefs.edit().putBoolean(KEY_SHOW_DEBUG_BOXES, v).apply();
    }

    public boolean isRandomJitter() {
        return prefs.getBoolean(KEY_RANDOM_JITTER, true);
    }

    public void setRandomJitter(boolean v) {
        prefs.edit().putBoolean(KEY_RANDOM_JITTER, v).apply();
    }

    public int getScanIntervalMs() {
        return prefs.getInt(KEY_SCAN_INTERVAL_MS, 450);
    }

    public void setScanIntervalMs(int v) {
        prefs.edit().putInt(KEY_SCAN_INTERVAL_MS, clamp(v, 150, 2000)).apply();
    }

    public int getClickDelayMs() {
        return prefs.getInt(KEY_CLICK_DELAY_MS, 80);
    }

    public void setClickDelayMs(int v) {
        prefs.edit().putInt(KEY_CLICK_DELAY_MS, clamp(v, 30, 500)).apply();
    }

    public int getClickDurationMs() {
        return prefs.getInt(KEY_CLICK_DURATION_MS, 45);
    }

    public void setClickDurationMs(int v) {
        prefs.edit().putInt(KEY_CLICK_DURATION_MS, clamp(v, 20, 150)).apply();
    }

    public int getCooldownMs() {
        return prefs.getInt(KEY_COOLDOWN_MS, 0);
    }

    public void setCooldownMs(int v) {
        prefs.edit().putInt(KEY_COOLDOWN_MS, clamp(v, 0, 1500)).apply();
    }

    public boolean isUseMediaProjection() {
        return prefs.getBoolean(KEY_USE_MEDIA_PROJECTION, false);
    }

    public void setUseMediaProjection(boolean v) {
        prefs.edit().putBoolean(KEY_USE_MEDIA_PROJECTION, v).apply();
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
