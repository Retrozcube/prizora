package com.retrozcube.prizora;

import android.graphics.Bitmap;

import java.lang.ref.WeakReference;

/**
 * One captured screen, in memory, between the capture service and
 * the assistant session that asked for it (0.10.1). Same process,
 * never written to disk, taken by the session on its next show or
 * discarded as stale.
 */
final class ScreenCapture {
    static Bitmap bitmap;
    static long at;
    static boolean wantCircle;
    static WeakReference<PrizoraAssistantSession> session;

    private ScreenCapture() { }

    static void deliver(Bitmap bmp) {
        bitmap = bmp;
        at = System.currentTimeMillis();
        PrizoraAssistantSession s = session == null ? null : session.get();
        if (s != null) {
            s.captureReady();
        }
    }

    static void discard() {
        if (bitmap != null) {
            bitmap.recycle();
            bitmap = null;
        }
        at = 0;
    }

    static Bitmap takeFresh() {
        Bitmap bmp = bitmap;
        bitmap = null;
        if (bmp == null || System.currentTimeMillis() - at > 60000) {
            if (bmp != null) {
                bmp.recycle();
            }
            return null;
        }
        return bmp;
    }
}
