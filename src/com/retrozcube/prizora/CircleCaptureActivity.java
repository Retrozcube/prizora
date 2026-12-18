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
        if (request == REQUEST && result == RESULT_OK && data != null) {
            Intent service = new Intent(this, CircleCaptureService.class);
            service.putExtra("result", result);
            service.putExtra("data", data);
            try {
                if (Build.VERSION.SDK_INT >= 26) {
                    startForegroundService(service);
                } else {
                    startService(service);
                }
            } catch (Exception ignored) { }
        } else {
            ScreenCapture.wantCircle = false;
            // Refused (0.10.2): bring the pill back rather than
            // leaving the user with nothing.
            PrizoraAssistantSession s = ScreenCapture.session == null
                    ? null : ScreenCapture.session.get();
            if (s != null) {
                s.captureReady();
            }
        }
        finish();
    }
}
