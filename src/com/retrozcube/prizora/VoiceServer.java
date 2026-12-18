package com.retrozcube.prizora;

import android.media.AudioAttributes;
import android.media.MediaDataSource;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;

import java.io.IOException;

/**
 * Playing a voice server's sentences (0.11.1): the Android half of
 * VoiceServerCore. One MediaPlayer per clause, fed the audio bytes
 * straight from memory through a MediaDataSource -- no temporary
 * file, so nothing a model said is ever left on disk to be found
 * later. The app and the assistant dialog share this, each with the
 * audio usage that fits where it is speaking from.
 */
final class VoiceServer {

    private final VoiceServerCore.SpeechQueue queue;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final int usage;
    private MediaPlayer current;
    private int playSeq;

    VoiceServer(int usage, VoiceServerCore.Events events) {
        this.usage = usage;
        this.queue = new VoiceServerCore.SpeechQueue(
                new VoiceServerCore.Fetcher() {
                    @Override public byte[] fetch(
                            VoiceServerCore.Config config, String text,
                            HttpRedirects.Listener listener)
                            throws Exception {
                        return VoiceServerCore.fetchSpeech(
                                config, text, listener);
                    }
                },
                new VoiceServerCore.Player() {
                    @Override public void play(final byte[] audio,
                                               final Runnable done,
                                               final VoiceServerCore
                                                       .ErrorHandler error) {
                        // MediaPlayer wants a looper for its callbacks;
                        // the fetch thread has none, the main one does.
                        ui.post(new Runnable() {
                            @Override public void run() {
                                playNow(audio, done, error);
                            }
                        });
                    }

                    @Override public void stop() {
                        ui.post(new Runnable() {
                            @Override public void run() {
                                playSeq++;
                                releaseCurrent();
                            }
                        });
                    }
                },
                events);
    }

    /** False only when a hundred clauses are already waiting. */
    boolean speak(String id, VoiceServerCore.Config config, String text) {
        return queue.enqueue(id, config, text);
    }

    /** Stops playback and hangs up on anything still being made. */
    void stop() {
        queue.stop();
    }

    private void releaseCurrent() {
        if (current != null) {
            try { current.stop(); } catch (Exception ignored) { }
            try { current.release(); } catch (Exception ignored) { }
            current = null;
        }
    }

    private void playNow(final byte[] audio, final Runnable done,
                         final VoiceServerCore.ErrorHandler error) {
        releaseCurrent();
        final int seq = ++playSeq;
        final MediaPlayer player = new MediaPlayer();
        current = player;
        try {
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(usage)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            player.setDataSource(new BytesSource(audio));
            player.setOnPreparedListener(
                    new MediaPlayer.OnPreparedListener() {
                        @Override public void onPrepared(MediaPlayer p) {
                            if (seq != playSeq) {
                                return;
                            }
                            try {
                                p.start();
                            } catch (Exception e) {
                                failed(seq, error);
                            }
                        }
                    });
            player.setOnCompletionListener(
                    new MediaPlayer.OnCompletionListener() {
                        @Override public void onCompletion(MediaPlayer p) {
                            if (seq != playSeq) {
                                return;
                            }
                            playSeq++;
                            releaseCurrent();
                            done.run();
                        }
                    });
            player.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override public boolean onError(MediaPlayer p, int what,
                                                 int extra) {
                    if (seq == playSeq) {
                        failed(seq, error);
                    }
                    return true; // never also a completion
                }
            });
            player.prepareAsync();
        } catch (Exception e) {
            failed(seq, error);
        }
    }

    private void failed(int seq, VoiceServerCore.ErrorHandler error) {
        if (seq != playSeq) {
            return;
        }
        playSeq++;
        releaseCurrent();
        error.error("Your voice server sent audio this phone could not "
                + "play. Kokoro and OpenAI-style servers send mp3, "
                + "which it can.");
    }

    /** The clause, in memory and nowhere else. */
    private static final class BytesSource extends MediaDataSource {
        private final byte[] bytes;

        BytesSource(byte[] bytes) {
            this.bytes = bytes;
        }

        @Override public int readAt(long position, byte[] buffer,
                                    int offset, int size)
                throws IOException {
            if (position >= bytes.length) {
                return -1;
            }
            int n = (int) Math.min(size, bytes.length - position);
            System.arraycopy(bytes, (int) position, buffer, offset, n);
            return n;
        }

        @Override public long getSize() {
            return bytes.length;
        }

        @Override public void close() { }
    }

}
