package com.retrozcube.prizora;

import android.os.Bundle;
import android.service.voice.VoiceInteractionSession;
import android.service.voice.VoiceInteractionSessionService;

/** One pill per assist gesture. Named by res/xml/voice_interaction.xml. */
public class PrizoraAssistantSessionService extends VoiceInteractionSessionService {

    @Override
    public VoiceInteractionSession onNewSession(Bundle args) {
        return new PrizoraAssistantSession(this);
    }
}
