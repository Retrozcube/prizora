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
    private boolean resultHandled;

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
        if (!ScreenConsent.circleToAsk(this) || keyguardLocked()
                || !ScreenCapture.isCurrent(
                        getIntent().getIntExtra("captureGeneration", -1))) {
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

    private boolean keyguardLocked() {
        android.app.KeyguardManager kg = (android.app.KeyguardManager)
                getSystemService(KEYGUARD_SERVICE);
        return kg == null || kg.isKeyguardLocked();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        resultHandled = true;
        int captureGeneration = getIntent()
                .getIntExtra("captureGeneration", -1);
        if (request == REQUEST && result == RESULT_OK && data != null
                && ScreenConsent.circleToAsk(this) && !keyguardLocked()
                && ScreenCapture.isCurrent(captureGeneration)) {
            Intent service = new Intent(this, CircleCaptureService.class);
            service.putExtra("result", result);
            service.putExtra("data", data);
            service.putExtra("captureGeneration", captureGeneration);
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
                ScreenCapture.cancelRequest();
                PrizoraAssistantSession s = ScreenCapture.session == null
                        ? null : ScreenCapture.session.get();
                if (s != null) {
                    s.captureReady();
                }
            }
        } else {
            boolean wanted = ScreenCapture.isCurrent(captureGeneration);
            if (wanted) {
                ScreenCapture.cancelRequest();
            }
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

    @Override
    protected void onDestroy() {
        /* Gone without an answer (batch 21) -- task swiped
           away, system reclaim -- the request must not dangle:
           wantCircle left set hid the pill's next invocation
           behind a capture nobody was running. A configuration
           change is not this: the recreated instance still
           waits for the same dialog's answer, and a handled
           result already started (or refused) the capture. */
        if (!resultHandled && !isChangingConfigurations()) {
            int captureGeneration = getIntent()
                    .getIntExtra("captureGeneration", -1);
            if (ScreenCapture.isCurrent(captureGeneration)) {
                ScreenCapture.cancelRequest();
                PrizoraAssistantSession s = ScreenCapture.session == null
                        ? null : ScreenCapture.session.get();
                if (s != null) {
                    s.captureReady();
                }
            }
        }
        super.onDestroy();
    }
}
