package com.retrozcube.prizora;

import android.content.Intent;
import android.os.RemoteException;
import android.speech.RecognitionService;
import android.speech.SpeechRecognizer;

/**
 * Android will not list a voice interaction service at all unless
 * its config names a recognition service, so this exists -- and
 * says so honestly rather than pretending.
 *
 * Prizora does not recognise speech itself and never will in this
 * shape: dictation and live talk use the phone's own recognizer,
 * whichever the user picked in Android's voice input settings, and
 * no audio is recorded or kept by Prizora. If some other app asks
 * this service to listen, it is refused at once with a client
 * error, so nothing hangs waiting for words that are not coming.
 * It is not advertised as a voice-input choice worth picking; the
 * label says what it is for.
 */
public class PrizoraRecognitionService extends RecognitionService {

    @Override
    protected void onStartListening(Intent recognizerIntent, Callback listener) {
        try {
            listener.error(SpeechRecognizer.ERROR_CLIENT);
        } catch (RemoteException ignored) {
            // The caller went away; there is nothing to refuse to.
        }
    }

    @Override
    protected void onCancel(Callback listener) {
        // Nothing was ever listening.
    }

    @Override
    protected void onStopListening(Callback listener) {
        // Nothing was ever listening.
    }
}
