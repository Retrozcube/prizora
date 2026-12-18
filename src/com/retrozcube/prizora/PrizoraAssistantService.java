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
        // Assist structure never. The screenshot is NOT disabled
        // here (0.10.1): this runs once, at bind, so disabling it
        // while Circle to Ask was still off meant turning the switch
        // on later changed nothing until Android happened to rebind
        // -- exactly the bug a real phone reported. The session
        // decides before every invocation, from the switch as it is
        // then, and keeps nothing without consent either way.
        // 0.10.2: Android ties the screenshot to assist data
        // (allowFetchScreenshot &= fetchData in AOSP), so disabling
        // SHOW_WITH_ASSIST silently killed the screenshot too --
        // flags 263 on a real S26, callback called with nothing.
        // With Circle to Ask on, nothing is disabled here and the
        // session discards the words/layout unread; with it off,
        // both are disabled.
        setDisabledShowContext(ScreenConsent.circleToAsk(this) ? 0
                : VoiceInteractionSession.SHOW_WITH_ASSIST
                        | VoiceInteractionSession.SHOW_WITH_SCREENSHOT);
    }
}
