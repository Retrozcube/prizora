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
 * consent to look at the screen, and Prizora does not: assist
 * structure and screenshot are disabled here, before any session
 * can be shown, so the system is told not to collect them at all.
 * There is no screen-context feature in this version, off by
 * default or otherwise.
 */
public class PrizoraAssistantService extends VoiceInteractionService {

    @Override
    public void onReady() {
        super.onReady();
        setDisabledShowContext(VoiceInteractionSession.SHOW_WITH_ASSIST
                | VoiceInteractionSession.SHOW_WITH_SCREENSHOT);
    }
}
