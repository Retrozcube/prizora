package com.retrozcube.prizora;

import android.graphics.Bitmap;

import java.lang.ref.WeakReference;

/**
 * One captured screen, in memory, between the capture service and
 * the assistant session that asked for it (0.10.1). Same process,
 * never written to disk, taken by the session on its next show or
 * discarded as stale.
 *
 * UI-thread confined, deliberately unsynchronized (batch 21
 * verified every caller): the session, the consent activity, the
 * capture service's main-looper handler and the screen-off
 * receiver all run there. A future caller on any other thread
 * must post here first, not add a lock around half of it.
 */
final class ScreenCapture {
    static Bitmap bitmap;
    static long at;
    static boolean wantCircle;
    /* Request generation (audit 0.99.16): a frame from an
       earlier, abandoned request must never satisfy a newer
       one. Every begin/cancel bumps it; delivery must match. */
    static int generation;
    static WeakReference<PrizoraAssistantSession> session;

    private ScreenCapture() { }

    static int beginRequest() {
        generation++;
        wantCircle = true;
        return generation;
    }

    static void cancelRequest() {
        generation++;
        wantCircle = false;
    }

    static boolean isCurrent(int requestGeneration) {
        return wantCircle && requestGeneration == generation;
    }

    static void deliver(Bitmap bmp, int requestGeneration) {
        if (!isCurrent(requestGeneration)) {
            /* Nobody is waiting for this any more -- the screen went
               off, the pill was dismissed, consent went away while
               capture ran (audit 0.99.13). A frame nobody asked for
               is discarded, never stored for the next invocation
               and never raises the pill by itself. */
            if (bmp != null) {
                bmp.recycle();
            }
            return;
        }
        if (bitmap != null && bitmap != bmp) {
            bitmap.recycle();   // a replaced frame is not leaked
        }
        bitmap = bmp;
        at = android.os.SystemClock.elapsedRealtime();
        PrizoraAssistantSession s = session == null ? null : session.get();
        if (s != null) {
            s.captureReady();
        }
    }

    static void discard() {
        generation++;
        if (bitmap != null) {
            bitmap.recycle();
            bitmap = null;
        }
        at = 0;
    }

    static Bitmap takeFresh() {
        Bitmap bmp = bitmap;
        bitmap = null;
        long deliveredAt = at;
        at = 0;
        if (bmp == null || deliveredAt <= 0
                || android.os.SystemClock.elapsedRealtime() - deliveredAt > 60000) {
            if (bmp != null) {
                bmp.recycle();
            }
            return null;
        }
        return bmp;
    }
}
