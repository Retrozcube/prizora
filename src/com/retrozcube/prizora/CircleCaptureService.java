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
    private int generation;
    private int captureGeneration = -1;
    private final Handler handler = new Handler(Looper.getMainLooper());

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        /* A second start replaces the first cleanly instead of
           wedging on stale done/projection state. */
        generation++;
        done = false;
        /* This request's generation before anything can fail
           (batch 21): the foreground/consent/lock failures
           below report through notifyFailure(), which judged
           the PREVIOUS request's generation still sitting in
           the field -- so a failed second capture cancelled
           nothing, left wantCircle set, and the hidden pill
           waited for a frame that was never coming. */
        captureGeneration = intent == null ? -1
                : intent.getIntExtra("captureGeneration", -1);
        handler.removeCallbacksAndMessages(null);
        releaseCapture();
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
            notifyFailure();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent == null || !ScreenConsent.circleToAsk(this)
                || keyguardLocked()) {
            notifyFailure();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!ScreenCapture.isCurrent(captureGeneration)) {
            notifyFailure();
            stopSelf();
            return START_NOT_STICKY;
        }
        final int result = intent.getIntExtra("result", 0);
        final Intent data = intent.getParcelableExtra("data");
        final int mine = generation;
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                if (mine == generation) capture(result, data, mine);
            }
        }, 700);
        return START_NOT_STICKY;
    }

    private boolean keyguardLocked() {
        android.app.KeyguardManager kg = (android.app.KeyguardManager)
                getSystemService(Context.KEYGUARD_SERVICE);
        return kg == null || kg.isKeyguardLocked();
    }

    private void notifyFailure() {
        /* Only the current request may cancel itself: a stale
           service must not kill a newer request (0.99.16). */
        boolean wanted = ScreenCapture.isCurrent(captureGeneration);
        if (wanted) {
            ScreenCapture.cancelRequest();
        }
        if (!wanted) {
            return;   // screen off / dismissed: do not raise the pill
        }
        PrizoraAssistantSession s = ScreenCapture.session == null
                ? null : ScreenCapture.session.get();
        if (s != null) s.captureReady();
    }

    private void releaseCapture() {
        try { if (display != null) display.release(); } catch (Exception ignored) { }
        display = null;
        try { if (reader != null) reader.close(); } catch (Exception ignored) { }
        reader = null;
        try { if (projection != null) projection.stop(); } catch (Exception ignored) { }
        projection = null;
    }

    private void capture(int result, Intent data, final int mine) {
        if (!ScreenConsent.circleToAsk(this) || keyguardLocked()) {
            finish(null);
            return;
        }
        try {
            MediaProjectionManager manager = (MediaProjectionManager)
                    getSystemService(MEDIA_PROJECTION_SERVICE);
            projection = manager.getMediaProjection(result, data);
            if (projection == null) {
                finish(null);   // settles done + failure, not an orphan
                return;
            }
            projection.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() { }
            }, new Handler(Looper.getMainLooper()));
            DisplayMetrics metrics = new DisplayMetrics();
            WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
            wm.getDefaultDisplay().getRealMetrics(metrics);
            int[] size = CircleCore.captureSize(metrics.widthPixels,
                    metrics.heightPixels, 1600);
            final int w = size[0], h = size[1];
            if (w <= 0 || h <= 0) {
                finish(null);
                return;
            }
            reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2);
            display = projection.createVirtualDisplay("prizora-circle",
                    w, h, metrics.densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    reader.getSurface(), null, null);
            handler.postDelayed(new Runnable() {
                @Override public void run() {
                    if (mine == generation) grab(w, h, 0, mine);
                }
            }, 450);
        } catch (Exception e) {
            finish(null);
        }
    }

    private void grab(final int w, final int h, final int tries,
                      final int mine) {
        if (done || mine != generation) {
            return;
        }
        if (!ScreenConsent.circleToAsk(this) || keyguardLocked()) {
            finish(null);
            return;
        }
        Image image = null;
        try {
            image = reader == null ? null : reader.acquireLatestImage();
        } catch (Exception ignored) { }
        if (image == null) {
            if (tries < 12) {
                handler.postDelayed(new Runnable() {
                    @Override public void run() {
                        if (mine == generation) grab(w, h, tries + 1, mine);
                    }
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
        finish(bmp, mine);
    }

    private void finish(Bitmap bmp) {
        finish(bmp, generation);
    }

    private void finish(Bitmap bmp, int mine) {
        if (done || mine != generation) {
            if (bmp != null) {
                bmp.recycle();
            }
            return;
        }
        done = true;
        handler.removeCallbacksAndMessages(null);
        releaseCapture();
        if (bmp != null) {
            ScreenCapture.deliver(bmp, captureGeneration);
        } else {
            notifyFailure();
        }
        stopForeground(true);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        generation++;
        handler.removeCallbacksAndMessages(null);
        releaseCapture();
        if (!done) notifyFailure();
        super.onDestroy();
    }
}
