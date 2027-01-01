package com.pigautoclicker.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/**
 * Android 14+ compliant foreground service used ONLY when the user opts into
 * high-speed MediaProjection capture mode (or runs on Android 7-10).
 * Default Android 11+ Accessibility takeScreenshot mode does not start this service.
 */
public final class CaptureForegroundService extends Service {

    public static final String ACTION_START = "com.pigautoclicker.app.action.START_MP";
    public static final String ACTION_STOP = "com.pigautoclicker.app.action.STOP_MP";
    public static final String EXTRA_RESULT_CODE = "result_code";
    public static final String EXTRA_DATA_INTENT = "data_intent";

    private static final String CHANNEL_ID = "pig_capture_channel";
    private static final int NOTIFICATION_ID = 1001;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        String action = intent.getAction();
        if (ACTION_STOP.equals(action)) {
            ScreenCaptureHolder.stop();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }

        if (ACTION_START.equals(action)) {
            createChannelIfNeeded();
            Notification notif = buildNotification();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            } else {
                startForeground(NOTIFICATION_ID, notif);
            }

            int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0);
            Intent data = intent.getParcelableExtra(EXTRA_DATA_INTENT);
            if (resultCode != 0 && data != null) {
                boolean ok = ScreenCaptureHolder.start(this, resultCode, data);
                if (!ok) {
                    stopForeground(true);
                    stopSelf();
                }
            } else {
                stopForeground(true);
                stopSelf();
            }
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        ScreenCaptureHolder.stop();
        super.onDestroy();
    }

    private void createChannelIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID,
                        "高速投屏识别服务",
                        NotificationManager.IMPORTANCE_LOW
                );
                ch.setDescription("仅在开启高速投屏截图模式时运行");
                nm.createNotificationChannel(ch);
            }
        }
    }

    private Notification buildNotification() {
        Intent openIntent = new Intent(this, MainActivity.class);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            piFlags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pi = PendingIntent.getActivity(this, 0, openIntent, piFlags);

        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder = new Notification.Builder(this, CHANNEL_ID);
        } else {
            builder = new Notification.Builder(this);
        }
        return builder
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("小猪自动点击 · 高速投屏模式")
                .setContentText("正在实时检测屏幕上的小猪")
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }
}
