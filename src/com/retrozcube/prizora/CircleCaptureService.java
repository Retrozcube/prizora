package com.retrozcube.prizora;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.WindowManager;

import java.nio.ByteBuffer;

/**
 * One frame, then gone (0.10.1). Android requires a foreground
 * service of the media-projection type to capture at all, so this
 * is that service for about a second: wait for the consent dialog
 * and the pill to be out of the picture, take the latest frame,
 * hand it to the assistant session in memory, stop everything.
 * Nothing is recorded, nothing is written to disk.
 */
public class CircleCaptureService extends Service {

    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;
    private boolean done;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        NotificationManager nm = (NotificationManager)
                getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null) {
            nm.createNotificationChannel(new NotificationChannel(
                    "prizora_circle", "Circle to Ask",
                    NotificationManager.IMPORTANCE_LOW));
        }
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, "prizora_circle")
                : new Notification.Builder(this);
        Notification note = b.setContentTitle("Circle to Ask")
                .setContentText("Capturing the screen you approved")
                .setSmallIcon(R.drawable.ic_stat_prizora)
                .build();
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(4102, note,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            } else {
                startForeground(4102, note);
            }
        } catch (Exception e) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent == null || !ScreenConsent.circleToAsk(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        final int result = intent.getIntExtra("result", 0);
        final Intent data = intent.getParcelableExtra("data");
        // Let the dialog and the transparent activity leave first.
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override public void run() { capture(result, data); }
        }, 700);
        return START_NOT_STICKY;
    }

    private void capture(int result, Intent data) {
        try {
            MediaProjectionManager manager = (MediaProjectionManager)
                    getSystemService(MEDIA_PROJECTION_SERVICE);
            projection = manager.getMediaProjection(result, data);
            if (projection == null) {
                stopSelf();
                return;
            }
            projection.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() { }
            }, new Handler(Looper.getMainLooper()));
            DisplayMetrics metrics = new DisplayMetrics();
            WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
            wm.getDefaultDisplay().getRealMetrics(metrics);
            final int w = metrics.widthPixels, h = metrics.heightPixels;
            reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2);
            display = projection.createVirtualDisplay("prizora-circle",
                    w, h, metrics.densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    reader.getSurface(), null, null);
            final Handler handler = new Handler(Looper.getMainLooper());
            // A few frames in, the latest is the app underneath, clean.
            handler.postDelayed(new Runnable() {
                @Override public void run() { grab(w, h, 0); }
            }, 450);
        } catch (Exception e) {
            finish(null);
        }
    }

    private void grab(final int w, final int h, final int tries) {
        if (done) {
            return;
        }
        Image image = null;
        try {
            image = reader == null ? null : reader.acquireLatestImage();
        } catch (Exception ignored) { }
        if (image == null) {
            if (tries < 12) {
                new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                    @Override public void run() { grab(w, h, tries + 1); }
                }, 180);
            } else {
                finish(null);
            }
            return;
        }
        Bitmap bmp = null;
        try {
            Image.Plane plane = image.getPlanes()[0];
            ByteBuffer buffer = plane.getBuffer();
            int pixelStride = plane.getPixelStride();
            int rowStride = plane.getRowStride();
            int rowPadding = rowStride - pixelStride * w;
            Bitmap padded = Bitmap.createBitmap(
                    w + rowPadding / pixelStride, h, Bitmap.Config.ARGB_8888);
            padded.copyPixelsFromBuffer(buffer);
            bmp = Bitmap.createBitmap(padded, 0, 0, w, h);
            if (bmp != padded) {
                padded.recycle();
            }
        } catch (Exception ignored) {
        } catch (OutOfMemoryError ignored) {
        } finally {
            image.close();
        }
        finish(bmp);
    }

    private void finish(Bitmap bmp) {
        if (done) {
            return;
        }
        done = true;
        try { if (display != null) display.release(); } catch (Exception ignored) { }
        try { if (reader != null) reader.close(); } catch (Exception ignored) { }
        try { if (projection != null) projection.stop(); } catch (Exception ignored) { }
        if (bmp != null) {
            ScreenCapture.deliver(bmp);
        } else {
            ScreenCapture.wantCircle = false;
        }
        stopForeground(true);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        try { if (display != null) display.release(); } catch (Exception ignored) { }
        try { if (projection != null) projection.stop(); } catch (Exception ignored) { }
        super.onDestroy();
    }
}
