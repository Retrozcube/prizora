package com.retrozcube.prizora;

import android.service.voice.VoiceInteractionService;
import android.service.voice.VoiceInteractionSession;

/**
 * What makes Prizora a real choice under "Default digital assistant
 * app". Android binds this while Prizora holds that job; the pill
 * itself lives in PrizoraAssistantSession.
 *
 * The config XML has to say supportsAssist, because Android's
 * assistant-role check refuses a voice interaction service without
 * it and the app simply never appears in the list. That flag is
 * about being able to answer the assist gesture -- it is not
 * consent to look at the screen. Assist structure is disabled
 * always. A screenshot is collected only while the user has
 * Circle to Ask on in Settings (0.10.0), kept in memory for one
 * invocation, and only a crop they previewed may be sent.
 */
public class PrizoraAssistantService extends VoiceInteractionService {

    @Override
    public void onReady() {
        super.onReady();
        // Assist structure never; the screenshot only while Circle
        // to Ask is on in Settings (0.10.0). The session re-checks
        // the switch before every invocation, so turning it off
        // takes effect without waiting for a rebind.
        setDisabledShowContext(VoiceInteractionSession.SHOW_WITH_ASSIST
                | (ScreenConsent.circleToAsk(this)
                        ? 0 : VoiceInteractionSession.SHOW_WITH_SCREENSHOT));
    }
}
