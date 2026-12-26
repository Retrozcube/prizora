package com.retrozcube.prizora;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

/**
 * A voice server the user brings (0.11.1), without one: a simulated
 * speech server proves the real request, and mocked
 * fetching and playback prove the queue -- fetch ahead, play in
 * order, halt once on failure, stop silently. No Kokoro ran here;
 * that needs the user's own computer, and the changelog says so.
 */
public class VoiceServerTest {

    private static int checks = 0;
    private static final Charset UTF8 = Charset.forName("UTF-8");

    private static void ok(boolean condition, String name) {
        if (!condition) {
            throw new AssertionError(name);
        }
        checks++;
        System.out.println("  ok - " + name);
    }

    private static void waitFor(String what, Check check) throws Exception {
        for (int i = 0; i < 400; i++) {
            if (check.done()) {
                return;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("timed out waiting for " + what);
    }

    private interface Check {
        boolean done();
    }

    private static final class Events implements VoiceServerCore.Events {
        final List<String> log = Collections.synchronizedList(
                new ArrayList<String>());

        @Override public void onStart(String id) { log.add("start:" + id); }
        @Override public void onDone(String id) { log.add("done:" + id); }
        @Override public void onError(String id, String message) {
            log.add("error:" + id + ":" + message);
        }
    }

    private static final class ManualPlayer implements VoiceServerCore.Player {
        final List<String> played = Collections.synchronizedList(
                new ArrayList<String>());
        volatile Runnable done;
        volatile int stops;

        @Override public void play(byte[] audio, Runnable done,
                                   VoiceServerCore.ErrorHandler error) {
            played.add(new String(audio, UTF8));
            this.done = done;
        }

        @Override public void stop() { stops++; }

        void finish() {
            Runnable d = done;
            done = null;
            d.run();
        }
    }

    public static void main(String[] args) throws Exception {
        // Addresses, judged the way the app judges them
        ok("http://my-pc:8880/v1".equals(
                VoiceServerCore.normalizeBaseUrl("my-pc:8880")),
                "bare host and port");
        ok("http://my-pc:8880/v1".equals(VoiceServerCore.normalizeBaseUrl(
                "http://my-pc:8880/v1/audio/speech")),
                "whole speech address pasted");
        ok("http://my-pc.tail1234.ts.net:8880/v1".equals(
                VoiceServerCore.normalizeBaseUrl(
                        "my-pc.tail1234.ts.net:8880")),
                "Tailscale name with port is http");
        ok("https://api.openai.com/v1".equals(
                VoiceServerCore.normalizeBaseUrl("https://api.openai.com/v1")),
                "cloud shape kept");
        ok("".equals(VoiceServerCore.normalizeBaseUrl("ftp://my-pc:8880")),
                "not a voice server");
        // Batch 12: embedded credentials stripped, key single-line.
        ok("https://voice.example/v1".equals(
                VoiceServerCore.normalizeBaseUrl(
                        "https://user:pass@voice.example")),
                "batch12: voice userinfo stripped");
        VoiceServerCore.Config dirty = VoiceServerCore.config(
                "https://voice.example", "vk\r\nX-Evil: 1", "", "", 1.0);
        ok(!VoiceServerCore.headers(dirty).get("Authorization")
                        .contains("\n"),
                "batch12: voice key cannot smuggle a header");
        VoiceServerCore.Config c = VoiceServerCore.config(
                "my-pc:8880", "", "", "", 9.0);
        ok("kokoro".equals(c.model) && "af_heart".equals(c.voice)
                && c.speed == 2.0 && !VoiceServerCore.headers(c).containsKey("Authorization"),
                "Kokoro defaults, speed bounded, no invented key");
        ok(VoiceServerCore.plainHttpError(404, "").contains("8880"),
                "404 says where Kokoro lives");
        ok(VoiceServerCore.plainHttpError(422,
                "{\"detail\":\"unknown voice\"}").contains("unknown voice"),
                "the server's own words, plainly");

        mockServer();
        queueOrderAndPrefetch();
        queueHaltsOnce();
        queueStopIsSilent();
        queueFetchAheadBounded();
        queueBoundsAndStaleConnection();
        assistantReadsIt();

        System.out.println("VoiceServer: " + checks + " checks");
    }

    /** The real fetch against a simulated Kokoro. No sockets. */
    private static void mockServer() throws Exception {
        final List<String> seen = Collections.synchronizedList(
                new ArrayList<String>());
        HttpRedirects.Opener simulated = new HttpRedirects.Opener() {
            @Override public HttpURLConnection open(final URL url) {
                return new HttpURLConnection(url) {
                    private final ByteArrayOutputStream sent =
                            new ByteArrayOutputStream();
                    private int status = -1;
                    private byte[] reply = new byte[0];

                    @Override public void connect() { }
                    @Override public void disconnect() { }
                    @Override public boolean usingProxy() { return false; }
                    @Override public OutputStream getOutputStream() {
                        return sent;
                    }

                    @Override public int getResponseCode() {
                        if (status < 0) {
                            String body = new String(
                                    sent.toByteArray(), UTF8);
                            seen.add(getRequestMethod() + " " + url + " "
                                    + getRequestProperty("Authorization")
                                    + " " + body);
                            if (body.contains("json-error")) {
                                status = 200;
                                reply = "{\"detail\":\"no such voice\"}"
                                        .getBytes(UTF8);
                            } else if (body.contains("gone")) {
                                status = 404;
                                reply = "{}".getBytes(UTF8);
                            } else {
                                status = 200;
                                reply = new byte[] {'I', 'D', '3', 1, 2, 3};
                            }
                        }
                        return status;
                    }

                    @Override public InputStream getInputStream() {
                        getResponseCode();
                        return new ByteArrayInputStream(reply);
                    }

                    @Override public InputStream getErrorStream() {
                        getResponseCode();
                        return new ByteArrayInputStream(reply);
                    }
                };
            }
        };
        VoiceServerCore.Config cfg = VoiceServerCore.config(
                "my-pc:8880", "k1", "kokoro", "am_michael", 1.25);
        byte[] audio = VoiceServerCore.fetchSpeech(
                cfg, "Hello there.", null, simulated);
        ok(audio.length == 6 && audio[0] == 'I', "audio comes back");
        String req = seen.get(0);
        ok(req.startsWith("POST http://my-pc:8880/v1/audio/speech Bearer k1 ")
                && req.contains("\"model\":\"kokoro\"")
                && req.contains("\"input\":\"Hello there.\"")
                && req.contains("\"voice\":\"am_michael\"")
                && req.contains("\"response_format\":\"mp3\"")
                && req.contains("\"speed\":1.25"),
                "the OpenAI speech request, exactly: " + req);
        try {
            VoiceServerCore.fetchSpeech(cfg, "json-error", null, simulated);
            ok(false, "a 200 carrying JSON must not be played");
        } catch (VoiceServerCore.VoiceException e) {
            ok(e.getMessage().contains("no such voice"),
                    "a 200 carrying JSON is an error, said plainly");
        }
        try {
            VoiceServerCore.fetchSpeech(cfg, "gone", null, simulated);
            ok(false, "404 must fail");
        } catch (VoiceServerCore.VoiceException e) {
            ok(e.getMessage().contains("8880"), "404 in plain words");
        }
    }

    private static void queueOrderAndPrefetch() throws Exception {
        final List<String> fetched = Collections.synchronizedList(
                new ArrayList<String>());
        Events events = new Events();
        final ManualPlayer player = new ManualPlayer();
        VoiceServerCore.SpeechQueue q = new VoiceServerCore.SpeechQueue(
                new VoiceServerCore.Fetcher() {
                    @Override public byte[] fetch(VoiceServerCore.Config c,
                            String text, HttpRedirects.Listener l) {
                        fetched.add(text);
                        return ("audio:" + text).getBytes(UTF8);
                    }
                }, player, events);
        VoiceServerCore.Config cfg =
                VoiceServerCore.config("my-pc:8880", "", "", "", 1);
        q.enqueue("a", cfg, "first");
        q.enqueue("b", cfg, "second");
        q.enqueue("c", cfg, "third");
        waitFor("prefetch", new Check() {
            @Override public boolean done() {
                return fetched.size() == 3 && player.played.size() == 1;
            }
        });
        ok(true, "later clauses are made while the first still plays");
        ok("audio:first".equals(player.played.get(0)), "first plays first");
        player.finish();
        ok(player.played.size() == 2
                && "audio:second".equals(player.played.get(1)),
                "second follows with no round trip after silence");
        player.finish();
        player.finish();
        ok(events.log.toString().equals("[start:a, done:a, start:b, "
                + "done:b, start:c, done:c]"),
                "strictly in order, one event each: " + events.log);
    }

    private static void queueHaltsOnce() throws Exception {
        Events events = new Events();
        final ManualPlayer player = new ManualPlayer();
        VoiceServerCore.SpeechQueue q = new VoiceServerCore.SpeechQueue(
                new VoiceServerCore.Fetcher() {
                    @Override public byte[] fetch(VoiceServerCore.Config c,
                            String text, HttpRedirects.Listener l)
                            throws Exception {
                        if ("second".equals(text)) {
                            throw new VoiceServerCore.VoiceException(
                                    "Nothing answered at that address.");
                        }
                        return ("audio:" + text).getBytes(UTF8);
                    }
                }, player, events);
        VoiceServerCore.Config cfg =
                VoiceServerCore.config("my-pc:8880", "", "", "", 1);
        q.enqueue("a", cfg, "first");
        q.enqueue("b", cfg, "second");
        q.enqueue("c", cfg, "third");
        waitFor("first playing", new Check() {
            @Override public boolean done() {
                return player.played.size() == 1;
            }
        });
        Thread.sleep(80); // the failure is already known, behind clause one
        player.finish();
        ok(events.log.size() == 3
                && events.log.get(2).startsWith("error:b:Nothing answered"),
                "one failure, reported once, at its place: " + events.log);
        ok(player.played.size() == 1 && q.waiting() == 0,
                "nothing skipped, nothing played past it -- the caller "
                        + "re-speaks the rest by phone");
    }

    private static void queueStopIsSilent() throws Exception {
        final CountDownLatch release = new CountDownLatch(1);
        final Events events = new Events();
        final ManualPlayer player = new ManualPlayer();
        VoiceServerCore.SpeechQueue q = new VoiceServerCore.SpeechQueue(
                new VoiceServerCore.Fetcher() {
                    @Override public byte[] fetch(VoiceServerCore.Config c,
                            String text, HttpRedirects.Listener l)
                            throws Exception {
                        release.await(5, TimeUnit.SECONDS);
                        return "audio".getBytes(UTF8);
                    }
                }, player, events);
        q.enqueue("a", VoiceServerCore.config("my-pc:8880", "", "", "", 1),
                "first");
        Thread.sleep(60);
        q.stop(); // interrupt while the server is still thinking
        release.countDown();
        Thread.sleep(120);
        ok(events.log.isEmpty() && player.played.isEmpty()
                && player.stops >= 1,
                "interrupt is silent: no late start, done or error");
    }

    /** A server answering huge audio must not fill memory ahead. */
    private static void queueFetchAheadBounded() throws Exception {
        final List<String> fetched = Collections.synchronizedList(
                new ArrayList<String>());
        Events events = new Events();
        final ManualPlayer player = new ManualPlayer();
        VoiceServerCore.SpeechQueue q = new VoiceServerCore.SpeechQueue(
                new VoiceServerCore.Fetcher() {
                    @Override public byte[] fetch(VoiceServerCore.Config c,
                            String text, HttpRedirects.Listener l) {
                        fetched.add(text);
                        return new byte[1024];
                    }
                }, player, events);
        VoiceServerCore.Config cfg =
                VoiceServerCore.config("my-pc:8880", "", "", "", 1);
        for (int i = 0; i < 10; i++) {
            q.enqueue("c" + i, cfg, "clause" + i);
        }
        waitFor("fetch-ahead cap", new Check() {
            @Override public boolean done() {
                return fetched.size()
                        >= VoiceServerCore.MAX_FETCHED_AHEAD;
            }
        });
        Thread.sleep(150);
        ok(fetched.size() == VoiceServerCore.MAX_FETCHED_AHEAD,
                "fetch-ahead stops at the cap while clause one plays: "
                        + fetched.size());
        player.finish(); // frees one slot
        waitFor("fetch resumes", new Check() {
            @Override public boolean done() {
                return fetched.size()
                        == VoiceServerCore.MAX_FETCHED_AHEAD + 1;
            }
        });
        ok(true, "fetching resumes as clauses finish");
        q.stop();
    }

    private static final class MockConn extends HttpURLConnection {
        volatile boolean disconnected;
        MockConn() throws Exception {
            super(new URL("http://example.invalid/"));
        }
        @Override public void disconnect() { disconnected = true; }
        @Override public boolean usingProxy() { return false; }
        @Override public void connect() { }
    }

    /** Audit 0.99.13: oversized clauses refused; a stopped
     *  generation's late connection cannot replace the live one. */
    private static void queueBoundsAndStaleConnection()
            throws Exception {
        final CountDownLatch release = new CountDownLatch(1);
        final MockConn stale = new MockConn();
        final MockConn live = new MockConn();
        Events events = new Events();
        final ManualPlayer player = new ManualPlayer();
        VoiceServerCore.SpeechQueue q = new VoiceServerCore.SpeechQueue(
                new VoiceServerCore.Fetcher() {
                    @Override public byte[] fetch(VoiceServerCore.Config c,
                            String text, HttpRedirects.Listener l)
                            throws Exception {
                        if ("first".equals(text)) {
                            release.await(5, TimeUnit.SECONDS);
                            l.opened(stale);   // a late redirect hop
                            return "audio:first".getBytes(UTF8);
                        }
                        l.opened(live);
                        return ("audio:" + text).getBytes(UTF8);
                    }
                }, player, events);
        VoiceServerCore.Config cfg =
                VoiceServerCore.config("my-pc:8880", "", "", "", 1);
        StringBuilder huge = new StringBuilder();
        for (int i = 0; i < VoiceServerCore.MAX_CLAUSE_CHARS + 1; i++) {
            huge.append('x');
        }
        ok(!q.enqueue("huge", cfg, huge.toString()),
                "an oversized clause is refused, not posted");
        q.enqueue("a", cfg, "first");
        Thread.sleep(60);
        q.stop();
        q.enqueue("b", cfg, "second");
        waitFor("second playing", new Check() {
            @Override public boolean done() {
                return player.played.size() == 1;
            }
        });
        release.countDown();
        Thread.sleep(150);
        ok(stale.disconnected && !live.disconnected,
                "the stopped generation's connection is hung up, "
                        + "the live one untouched");
        q.stop();
        ok(live.disconnected,
                "stop still hangs up the live connection");
    }

    /** The dialog reads the same settings, key decrypted, locked never sent. */
    private static void assistantReadsIt() throws Exception {
        KeyGenerator g = KeyGenerator.getInstance("AES");
        g.init(256);
        final SecretKey key = g.generateKey();
        String enc = SecretBox.encrypt(key, "voice-secret-1");
        String core = "{\"settings\":{\"voice\":{\"source\":\"server\","
                + "\"serverUrl\":\"my-pc:8880\",\"serverKey\":\"" + enc + "\","
                + "\"serverModel\":\"kokoro\",\"serverVoice\":\"bf_emma\","
                + "\"rate\":1.1}}}";
        Map<String, Object> map =
                AssistantJson.object(AssistantJson.parse(core));
        AssistantCore.Config cfg = AssistantCore.configFrom(map, null,
                new SecretBox.Opener() {
                    @Override public String decrypt(String stored) {
                        return SecretBox.decrypt(key, stored);
                    }
                });
        ok(cfg.voiceServer != null
                && "http://my-pc:8880/v1".equals(cfg.voiceServer.baseUrl)
                && "bf_emma".equals(cfg.voiceServer.voice)
                && "voice-secret-1".equals(cfg.voiceServer.apiKey),
                "the assistant gets the server, key opened by the keystore");
        AssistantCore.Config locked = AssistantCore.configFrom(map, null, null);
        ok(locked.voiceServer == null && locked.voiceServerKeyLocked,
                "a locked key refuses the server, never keyless");
        // Audit 0.99.16: cleartext public host blocks the key;
        // the user's own network does not.
        VoiceServerCore.Config pub = VoiceServerCore.config(
                "http://voice.example.com:8880", "secret-key",
                "kokoro", "af_heart", 1.0);
        ok(pub.cleartextPublic() && pub.keyBlocked()
                && !VoiceServerCore.headers(pub)
                        .containsKey("Authorization"),
                "key never travels plain http to a public host");
        VoiceServerCore.Config lan = VoiceServerCore.config(
                "http://192.168.1.20:8880", "secret-key",
                "kokoro", "af_heart", 1.0);
        ok(!lan.cleartextPublic()
                && VoiceServerCore.headers(lan)
                        .containsKey("Authorization"),
                "LAN voice server keeps its key");
        VoiceServerCore.Config tail = VoiceServerCore.config(
                "http://my-pc.tail1234.ts.net:8880", "secret-key",
                "kokoro", "af_heart", 1.0);
        ok(!tail.cleartextPublic(), "Tailscale voice server is private");
        AssistantCore.Config phone = AssistantCore.configFrom(
                AssistantJson.object(AssistantJson.parse(
                        "{\"settings\":{\"voice\":{\"source\":\"phone\","
                        + "\"serverUrl\":\"my-pc:8880\"}}}")), null, null);
        ok(phone.voiceServer == null, "phone chosen means phone, in the dialog too");
    }
}
