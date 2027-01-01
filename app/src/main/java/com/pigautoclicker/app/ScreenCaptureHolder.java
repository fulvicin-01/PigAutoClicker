package com.pigautoclicker.app;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.DisplayMetrics;
import android.view.WindowManager;

import java.nio.ByteBuffer;

/**
 * Optional high-speed screen capture backend using MediaProjection.
 * Used on Android 7-10 (where AccessibilityService.takeScreenshot is unavailable)
 * or when the user explicitly toggles on "高速投屏截图模式".
 */
public final class ScreenCaptureHolder {

    private static MediaProjection mediaProjection;
    private static VirtualDisplay virtualDisplay;
    private static ImageReader imageReader;
    private static HandlerThread captureThread;
    private static int screenWidth;
    private static int screenHeight;

    private ScreenCaptureHolder() {}

    public static synchronized boolean isReady() {
        return mediaProjection != null && imageReader != null;
    }

    public static synchronized boolean start(Context context, int resultCode, Intent data) {
        stop();
        try {
            MediaProjectionManager mpm = (MediaProjectionManager)
                    context.getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            if (mpm == null) return false;

            mediaProjection = mpm.getMediaProjection(resultCode, data);
            if (mediaProjection == null) return false;

            WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
            DisplayMetrics dm = new DisplayMetrics();
            if (wm != null) {
                wm.getDefaultDisplay().getRealMetrics(dm);
            }
            screenWidth = dm.widthPixels > 0 ? dm.widthPixels : 1080;
            screenHeight = dm.heightPixels > 0 ? dm.heightPixels : 2400;
            int density = dm.densityDpi > 0 ? dm.densityDpi : 420;

            captureThread = new HandlerThread("PigMediaProj");
            captureThread.start();
            Handler handler = new Handler(captureThread.getLooper());

            mediaProjection.registerCallback(new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    stop();
                }
            }, handler);

            imageReader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2);
            virtualDisplay = mediaProjection.createVirtualDisplay(
                    "PigDetectorCapture",
                    screenWidth,
                    screenHeight,
                    density,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    imageReader.getSurface(),
                    null,
                    handler
            );
            return true;
        } catch (Throwable t) {
            stop();
            return false;
        }
    }

    public static synchronized Bitmap grabLatestBitmap() {
        if (imageReader == null) return null;
        Image image = null;
        try {
            image = imageReader.acquireLatestImage();
            if (image == null) return null;

            Image.Plane[] planes = image.getPlanes();
            if (planes == null || planes.length == 0) return null;
            ByteBuffer buffer = planes[0].getBuffer();
            int pixelStride = planes[0].getPixelStride();
            int rowStride = planes[0].getRowStride();
            int width = image.getWidth();
            int height = image.getHeight();
            int rowPadding = rowStride - pixelStride * width;

            Bitmap raw = Bitmap.createBitmap(width + rowPadding / pixelStride, height, Bitmap.Config.ARGB_8888);
            raw.copyPixelsFromBuffer(buffer);
            if (rowPadding == 0) {
                return raw;
            }
            Bitmap cropped = Bitmap.createBitmap(raw, 0, 0, width, height);
            raw.recycle();
            return cropped;
        } catch (Throwable t) {
            return null;
        } finally {
            if (image != null) {
                try {
                    image.close();
                } catch (Throwable ignored) {}
            }
        }
    }

    public static synchronized void stop() {
        if (virtualDisplay != null) {
            try { virtualDisplay.release(); } catch (Throwable ignored) {}
            virtualDisplay = null;
        }
        if (imageReader != null) {
            try { imageReader.close(); } catch (Throwable ignored) {}
            imageReader = null;
        }
        if (mediaProjection != null) {
            try { mediaProjection.stop(); } catch (Throwable ignored) {}
            mediaProjection = null;
        }
        if (captureThread != null) {
            try { captureThread.quitSafely(); } catch (Throwable ignored) {}
            captureThread = null;
        }
    }
}
