package com.retrozcube.prizora;

import android.app.Activity;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;

/**
 * The system's own screen-capture consent, and nothing else
 * (0.10.1). When a phone will not hand its assistant a screenshot,
 * Circle to Ask asks Android the standard way: this transparent
 * activity shows the system dialog, hands an approval to the
 * capture service, and goes away before the picture is taken. A
 * refusal simply returns to the app underneath.
 */
public class CircleCaptureActivity extends Activity {

    private static final int REQUEST = 4101;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved != null) {
            /* Recreated while Android's dialog was up (audit
               0.99.13): the result still arrives here, so launching
               a second consent dialog would stack one ask on
               another. Wait for the answer already asked for. */
            return;
        }
        if (!ScreenConsent.circleToAsk(this)) {
            finish();
            return;
        }
        MediaProjectionManager manager = (MediaProjectionManager)
                getSystemService(MEDIA_PROJECTION_SERVICE);
        if (manager == null) {
            finish();
            return;
        }
        try {
            startActivityForResult(manager.createScreenCaptureIntent(), REQUEST);
        } catch (Exception e) {
            finish();
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == REQUEST && result == RESULT_OK && data != null
                && ScreenConsent.circleToAsk(this)
                && ScreenCapture.wantCircle) {
            Intent service = new Intent(this, CircleCaptureService.class);
            service.putExtra("result", result);
            service.putExtra("data", data);
            try {
                if (Build.VERSION.SDK_INT >= 26) {
                    startForegroundService(service);
                } else {
                    startService(service);
                }
            } catch (Exception e) {
                /* The service never started: say so through the same
                   path a refusal takes, instead of leaving
                   wantCircle set for a later invocation to trip on. */
                ScreenCapture.wantCircle = false;
                PrizoraAssistantSession s = ScreenCapture.session == null
                        ? null : ScreenCapture.session.get();
                if (s != null) {
                    s.captureReady();
                }
            }
        } else {
            boolean wanted = ScreenCapture.wantCircle;
            ScreenCapture.wantCircle = false;
            // Refused (0.10.2): bring the pill back rather than
            // leaving the user with nothing -- unless nobody is
            // waiting any more (screen off meanwhile).
            PrizoraAssistantSession s = ScreenCapture.session == null
                    ? null : ScreenCapture.session.get();
            if (wanted && s != null) {
                s.captureReady();
            }
        }
        finish();
    }
}
