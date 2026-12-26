package com.retrozcube.prizora;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.Charset;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * A voice server the user brings (0.11.1) -- Kokoro on their own
 * computer, or anything else that answers the OpenAI speech address,
 * POST /v1/audio/speech. Prizora has no voice server and the address
 * starts blank, exactly like a model connection: the phone's own
 * voice is the default, and this only ever runs because someone typed
 * an address and chose it.
 *
 * This half is plain Java on purpose: address shaping, the request,
 * plain errors, the fetch (redirects under HttpRedirects' policy, so
 * a key or a reply is never carried to a different server), and the
 * clause queue. Clauses fetch one at a time, in order, starting the
 * moment the model streams them; while one plays the next is already
 * being made, so the gap between sentences is the server's speed, not
 * a round trip taken after silence. Playback is strictly in order.
 *
 * The first failure halts the queue and says so once. It never skips a
 * sentence and carries on in a different voice mid-thought: the
 * caller knows every clause still waiting and hands them all, in
 * order, to the phone's voice. Audio lives in memory only -- nothing
 * spoken is ever written to disk.
 */
final class VoiceServerCore {

    private static final Charset UTF8 = Charset.forName("UTF-8");
    static final int CONNECT_MS = 6000;
    /** Generous: a cold Kokoro on a CPU loading its model is slow once. */
    static final int READ_MS = 30000;
    static final int MAX_AUDIO_BYTES = 16 * 1024 * 1024;
    static final int MAX_CLAUSES = 100;
    /** One clause, bounded: speech clauses are capped far below
     *  this upstream; anything bigger is a bug, not a sentence to
     *  post to someone's server. */
    static final int MAX_CLAUSE_CHARS = 2000;
    /** Fetch-ahead bounds: a hostile/broken server answering every
     *  clause at the 16MB cap must not fill memory while clause one
     *  plays. Three clauses (playing + two ready) and 24MB held is
     *  plenty of head start; fetching resumes as clauses finish. */
    static final int MAX_FETCHED_AHEAD = 3;
    static final int MAX_FETCHED_BYTES = 24 * 1024 * 1024;

    private VoiceServerCore() { }

    static final class Config {
        String baseUrl = "";
        String apiKey = "";
        String model = "kokoro";
        String voice = "af_heart";
        double speed = 1.0;

        boolean usable() {
            return baseUrl != null && baseUrl.trim().length() > 0;
        }

        /** Plain http to a public host (audit 0.99.16): the key
         *  must not travel unencrypted across the internet. A
         *  private/LAN/Tailscale address is the user's own network
         *  and is exactly where Kokoro lives. */
        boolean cleartextPublic() {
            if (baseUrl == null
                    || !baseUrl.toLowerCase(Locale.US).startsWith("http://")) {
                return false;
            }
            String authority = baseUrl.substring(7).split("/")[0];
            int at = authority.lastIndexOf('@');
            if (at >= 0) authority = authority.substring(at + 1);
            String host = authority;
            if (authority.startsWith("[")) {
                int end = authority.indexOf(']');
                host = end >= 0 ? authority.substring(1, end) : authority;
            } else if (authority.contains(":")) {
                host = authority.substring(0, authority.lastIndexOf(':'));
            }
            return !HostGuard.isPrivateHost(host);
        }

        boolean keyBlocked() {
            return cleartextPublic() && apiKey != null
                    && apiKey.trim().length() > 0;
        }
    }

    static Config config(String url, String apiKey, String model,
                         String voice, double speed) {
        Config c = new Config();
        c.baseUrl = normalizeBaseUrl(url);
        c.apiKey = AssistantCore.cleanHeaderValue(apiKey);
        c.model = model == null || model.trim().length() == 0
                ? "kokoro" : model.trim();
        c.voice = voice == null || voice.trim().length() == 0
                ? "af_heart" : voice.trim();
        c.speed = (Double.isNaN(speed) || Double.isInfinite(speed)
                || speed <= 0) ? 1.0 : Math.max(0.5, Math.min(2.0, speed));
        return c;
    }

    /**
     * What someone actually types, into one base address. Bare
     * host:8880, with or without http, with or without /v1, or the
     * whole speech address pasted from a guide -- all land on the
     * same place. Mirrors normalizeVoiceServerUrl in the app; the
     * assistant reads the stored address, so it must judge it the
     * same way. A path that is neither empty nor /v1 is kept: someone
     * behind their own reverse proxy knows their prefix better.
     */
    static String normalizeBaseUrl(String raw) {
        String u = raw == null ? "" : raw.trim().replaceAll("\\s+", "");
        int cut = u.length();
        for (char ch : new char[] {'?', '#'}) {
            int at = u.indexOf(ch);
            if (at >= 0) {
                cut = Math.min(cut, at);
            }
        }
        u = u.substring(0, cut);
        // Embedded credentials are secrets, not part of the
        // address (batch 12, mirroring the app): userinfo must
        // not ride to the server or into a stored copy.
        u = u.replaceFirst("(?i)^(https?://)[^/@]+@", "$1");
        if (u.length() == 0) {
            return "";
        }
        if (!u.matches("(?i)^https?://.*")) {
            if (u.matches("(?i)^[a-z][a-z0-9+.-]*://.*")) {
                return ""; // ftp:// and friends are not a voice server
            }
            u = (looksLocal(u) ? "http://" : "https://") + u;
        }
        u = u.replaceAll("/+$", "");
        u = u.replaceAll("(?i)/(v1/)?audio/(speech|voices)$", "");
        u = u.replaceAll("(?i)/(docs|web)$", "").replaceAll("/+$", "");
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?i)^(https?://[^/]+)(/.*)?$").matcher(u);
        if (!m.matches() || m.group(1).replaceAll("(?i)^https?://", "")
                .length() == 0) {
            return "";
        }
        if (m.group(2) == null) {
            u = m.group(1) + "/v1";
        }
        return u;
    }

    /** A private, LAN or Tailscale address is plain http at home. */
    private static boolean looksLocal(String u) {
        String authority = u.split("/")[0];
        String host = authority;
        String port = null;
        if (authority.startsWith("[")) {
            int end = authority.indexOf(']');
            host = end >= 0 ? authority.substring(0, end + 1) : authority;
            if (end >= 0 && authority.length() > end + 2) {
                port = authority.substring(end + 2);
            }
        } else if (authority.contains(":")) {
            host = authority.substring(0, authority.lastIndexOf(':'));
            port = authority.substring(authority.lastIndexOf(':') + 1);
        }
        host = host.toLowerCase(Locale.US);
        return host.equals("localhost") || host.equals("[::1]")
                || host.equals("0.0.0.0") || host.startsWith("127.")
                || host.startsWith("192.168.") || host.startsWith("10.")
                || host.matches("172\\.(1[6-9]|2\\d|3[01])\\..*")
                || host.matches("100\\.(6[4-9]|[7-9]\\d|1[01]\\d|12[0-7])\\..*")
                || host.endsWith(".local") || !host.contains(".")
                || (host.endsWith(".ts.net") && port != null
                    && !port.equals("443"));
    }

    static String speechUrl(Config c) {
        return c.baseUrl + "/audio/speech";
    }

    static String voicesUrl(Config c) {
        return c.baseUrl + "/audio/voices";
    }

    static String requestJson(Config c, String text) {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("model", c.model);
        body.put("input", text == null ? "" : text);
        body.put("voice", c.voice);
        body.put("response_format", "mp3");
        body.put("speed", Double.valueOf(c.speed));
        return AssistantJson.write(body);
    }

    static Map<String, String> headers(Config c) {
        Map<String, String> h = new LinkedHashMap<String, String>();
        h.put("Content-Type", "application/json");
        h.put("Accept", "audio/mpeg, audio/*, application/json");
        if (c.apiKey != null && c.apiKey.length() > 0
                && !c.cleartextPublic()) {
            h.put("Authorization", "Bearer " + c.apiKey);
        }
        return h;
    }

    /** One plain sentence, never a status code wearing a trench coat. */
    static String plainHttpError(int status, String body) {
        String detail = "";
        try {
            Map<String, Object> j = AssistantJson.object(
                    AssistantJson.parse(body == null ? "" : body));
            if (j != null) {
                Map<String, Object> err = AssistantJson.object(j.get("error"));
                detail = err != null
                        ? AssistantJson.stringOr(err, "message", "")
                        : AssistantJson.stringOr(j, "detail",
                                AssistantJson.stringOr(j, "message", ""));
            }
        } catch (Exception ignored) { }
        if (detail.length() > 180) {
            detail = detail.substring(0, 180);
        }
        detail = AssistantCore.redactSecrets(detail, 180);
        String said = detail.length() > 0 ? " It said: " + detail : "";
        if (status == 401 || status == 403) {
            return "Your voice server refused the key (or wants one). "
                    + "Check the API key in Settings \u2192 AI voice." + said;
        }
        if (status == 404) {
            return "That address answered, but there is no voice service "
                    + "there. Kokoro is usually port 8880, like "
                    + "http://your-computer:8880." + said;
        }
        if (status == 400 || status == 422) {
            return "Your voice server would not say that \u2014 usually the "
                    + "voice or model name. Kokoro's model is kokoro and a "
                    + "voice like af_heart." + said;
        }
        if (status == 429) {
            return "Your voice server is busy or rate-limiting. "
                    + "Give it a moment." + said;
        }
        if (HttpRedirects.isRedirect(status)) {
            return "Your voice server tried to send Prizora to a different "
                    + "address, so nothing was sent there. Update the "
                    + "address in Settings if it really moved.";
        }
        if (status >= 500) {
            return "Your voice server hit an error of its own ("
                    + status + "). Its own log on that computer will say "
                    + "more." + said;
        }
        return "Your voice server answered " + status
                + " instead of speaking." + said;
    }

    static String plainNetworkError(Exception e) {
        if (e instanceof UnknownHostException) {
            return "Prizora could not find that computer. Check the "
                    + "address, and that Tailscale is on if it is a "
                    + "Tailscale name.";
        }
        if (e instanceof ConnectException) {
            return "Nothing answered at that address. Check the computer "
                    + "is on, Kokoro is running, and the port is 8880.";
        }
        if (e instanceof SocketTimeoutException) {
            return "Your voice server took too long. It may still be "
                    + "loading its model, or the computer is busy.";
        }
        String m = e == null ? "" : String.valueOf(e.getMessage());
        return "Prizora could not reach your voice server"
                + (m.length() > 0 && !"null".equals(m) ? " (" + m + ")" : "")
                + ". Check the computer is on and Kokoro is running.";
    }

    static final class VoiceException extends Exception {
        VoiceException(String message) {
            super(message);
        }
    }

    /** One clause in, its audio out. Bounded, timed, cancellable. */
    static byte[] fetchSpeech(Config c, String text,
                              HttpRedirects.Listener listener)
            throws VoiceException {
        return fetchSpeech(c, text, listener, null);
    }

    /** The opener is the tests' simulated server; null is the network. */
    static byte[] fetchSpeech(Config c, String text,
                              HttpRedirects.Listener listener,
                              HttpRedirects.Opener opener)
            throws VoiceException {
        HttpURLConnection conn = null;
        try {
            conn = opener == null
                    ? HttpRedirects.execute("POST", speechUrl(c), headers(c),
                            requestJson(c, text).getBytes(UTF8),
                            CONNECT_MS, READ_MS, listener)
                    : HttpRedirects.execute("POST", speechUrl(c), headers(c),
                            requestJson(c, text).getBytes(UTF8),
                            CONNECT_MS, READ_MS, listener, opener);
            int status = conn.getResponseCode();
            if (status < 200 || status >= 300) {
                throw new VoiceException(plainHttpError(status,
                        readText(conn.getErrorStream(), 4096)));
            }
            byte[] audio = readBytes(conn.getInputStream(),
                    MAX_AUDIO_BYTES);
            if (audio == null) {
                throw new VoiceException("Your voice server sent more "
                        + "audio than one sentence can be, so Prizora "
                        + "stopped reading it.");
            }
            if (audio.length == 0) {
                throw new VoiceException("Your voice server answered "
                        + "with silence \u2014 no audio at all.");
            }
            // A 200 carrying JSON is an error wearing a success code.
            int i = 0;
            while (i < audio.length && (audio[i] == ' ' || audio[i] == '\n'
                    || audio[i] == '\r' || audio[i] == '\t')) {
                i++;
            }
            if (i < audio.length && audio[i] == '{') {
                throw new VoiceException(plainHttpError(400,
                        new String(audio, UTF8)));
            }
            return audio;
        } catch (VoiceException e) {
            throw e;
        } catch (Exception e) {
            throw new VoiceException(plainNetworkError(e));
        } finally {
            if (conn != null) {
                try { conn.disconnect(); } catch (Exception ignored) { }
            }
        }
    }

    private static String readText(InputStream in, int max) {
        if (in == null) {
            return "";
        }
        try {
            byte[] b = readBytes(in, max);
            return b == null ? "" : new String(b, UTF8);
        } catch (Exception e) {
            return "";
        }
    }

    /** Null past the limit: a bounded answer stays bounded. */
    private static byte[] readBytes(InputStream in, int max)
            throws java.io.IOException {
        if (in == null) {
            return new byte[0];
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16384];
        int n;
        try {
            while ((n = in.read(buffer)) > 0) {
                if (out.size() + n > max) {
                    return null;
                }
                out.write(buffer, 0, n);
            }
        } finally {
            try { in.close(); } catch (Exception ignored) { }
        }
        return out.toByteArray();
    }

    // ------------------------------------------------------------------
    // The clause queue: fetch ahead, play in order, halt on failure

    interface Fetcher {
        byte[] fetch(Config config, String text,
                     HttpRedirects.Listener listener) throws Exception;
    }

    interface Player {
        void play(byte[] audio, Runnable done, ErrorHandler error);
        void stop();
    }

    interface ErrorHandler {
        void error(String message);
    }

    interface Events {
        void onStart(String id);
        void onDone(String id);
        /** Once, for the clause that failed; the queue has halted. */
        void onError(String id, String message);
    }

    static final class SpeechQueue {
        private static final class Item {
            final String id;
            final Config config;
            final String text;
            boolean fetching;
            boolean fetched;
            byte[] audio;
            String error;

            Item(String id, Config config, String text) {
                this.id = id;
                this.config = config;
                this.text = text;
            }
        }

        private final Fetcher fetcher;
        private final Player player;
        private final Events events;
        private final ArrayDeque<Item> items = new ArrayDeque<Item>();
        private Item playing;
        private int generation;
        private int fetchingGeneration = -1;
        private volatile HttpURLConnection live;

        SpeechQueue(Fetcher fetcher, Player player, Events events) {
            this.fetcher = fetcher;
            this.player = player;
            this.events = events;
        }

        synchronized boolean enqueue(String id, Config config, String text) {
            if (items.size() >= MAX_CLAUSES || text == null
                    || text.length() > MAX_CLAUSE_CHARS) {
                return false;
            }
            items.add(new Item(id, config, text));
            pumpFetch();
            return true;
        }

        synchronized int waiting() {
            return items.size();
        }

        /** Silent, like the phone voice's stop: no done, no error. */
        void stop() {
            HttpURLConnection conn;
            synchronized (this) {
                generation++;
                items.clear();
                playing = null;
                conn = live;
                live = null;
            }
            if (conn != null) {
                try { conn.disconnect(); } catch (Exception ignored) { }
            }
            player.stop();
        }

        private void pumpFetch() {
            if (fetchingGeneration == generation) {
                return;
            }
            final int gen = generation;
            fetchingGeneration = gen;
            Thread t = new Thread(new Runnable() {
                @Override public void run() {
                    fetchLoop(gen);
                }
            }, "prizora-voice-server");
            t.setDaemon(true);
            t.start();
        }

        private void fetchLoop(final int gen) {
            try {
                while (true) {
                    final Item item;
                    synchronized (this) {
                        if (gen != generation) {
                            return;
                        }
                        if (!fetchAheadRoom()) {
                            return; // resume when a clause finishes
                        }
                        Item next = null;
                        for (Item candidate : items) {
                            if (!candidate.fetched && !candidate.fetching) {
                                next = candidate;
                                break;
                            }
                        }
                        if (next == null) {
                            return;
                        }
                        next.fetching = true;
                        item = next;
                    }
                    byte[] audio = null;
                    String error = null;
                    try {
                        audio = fetcher.fetch(item.config, item.text,
                                new HttpRedirects.Listener() {
                                    @Override public boolean cancelled() {
                                        synchronized (SpeechQueue.this) {
                                            return gen != generation;
                                        }
                                    }
                                    @Override public void opened(
                                            HttpURLConnection c) {
                                        synchronized (SpeechQueue.this) {
                                            if (gen == generation) {
                                                live = c;
                                                return;
                                            }
                                        }
                                        /* A redirect hop from a stopped
                                           generation (audit 0.99.13):
                                           it must not replace the live
                                           connection stop() will hang
                                           up, and it is hung up itself
                                           instead of posting speech the
                                           user already stopped. */
                                        try { c.disconnect(); }
                                        catch (Exception ignored) { }
                                    }
                                });
                    } catch (Throwable e) {
                        /* Even an Error (OOM on a huge answer) must
                           settle the clause: a dead fetch thread left
                           the head item fetching for ever and live
                           talk hung on Speaking (audit 0.99.13). */
                        error = e instanceof Exception
                                && e.getMessage() != null
                                && e.getMessage().length() > 0
                                ? e.getMessage()
                                : "Your voice server could not be reached.";
                    }
                    synchronized (this) {
                        if (gen != generation) {
                            return; // stopped or halted meanwhile
                        }
                        item.fetching = false;
                        item.fetched = true;
                        item.audio = audio;
                        item.error = error;
                        pumpPlay();
                        if (gen != generation) {
                            return; // that failure halted the queue
                        }
                    }
                }
            } finally {
                synchronized (this) {
                    if (fetchingGeneration == gen) {
                        fetchingGeneration = -1;
                        // A clause may have landed while this thread
                        // was deciding to leave -- but only resume if
                        // fetch-ahead room exists, or this respawns
                        // forever against the cap.
                        if (fetchAheadRoom()) {
                            for (Item candidate : items) {
                                if (!candidate.fetched
                                        && !candidate.fetching) {
                                    pumpFetch();
                                    break;
                                }
                            }
                        }
                    }
                }
            }
        }

        /** Caller holds the lock. */
        private boolean fetchAheadRoom() {
            int fetchedCount = 0;
            long fetchedBytes = 0;
            for (Item candidate : items) {
                if (candidate.fetched && candidate.audio != null) {
                    fetchedCount++;
                    fetchedBytes += candidate.audio.length;
                }
            }
            return fetchedCount < MAX_FETCHED_AHEAD
                    && (fetchedCount == 0
                        || fetchedBytes < MAX_FETCHED_BYTES);
        }

        /** Caller holds the lock. */
        private void pumpPlay() {
            if (playing != null || items.isEmpty()) {
                return;
            }
            final Item head = items.peek();
            if (!head.fetched) {
                return;
            }
            if (head.error != null) {
                halt(head.id, head.error);
                return;
            }
            playing = head;
            final int gen = generation;
            try {
                events.onStart(head.id);
            } catch (Throwable ignored) { }
            try {
            player.play(head.audio, new Runnable() {
                @Override public void run() {
                    synchronized (SpeechQueue.this) {
                        if (gen != generation || playing != head) {
                            return;
                        }
                        items.remove(head);
                        playing = null;
                        try { events.onDone(head.id); }
                        catch (Throwable ignored) { }
                        pumpPlay();
                        pumpFetch(); // fetch-ahead room freed
                    }
                }
            }, new ErrorHandler() {
                @Override public void error(String message) {
                    synchronized (SpeechQueue.this) {
                        if (gen != generation || playing != head) {
                            return;
                        }
                        halt(head.id, message);
                    }
                }
            });
            } catch (Throwable e) {
                halt(head.id,
                        "Your voice server sent audio this phone could "
                                + "not play.");
            }
        }

        /**
         * Caller holds the lock. Everything waiting is dropped here
         * and reported once: the caller re-speaks it all, in order,
         * with the phone's voice, so no sentence is lost or skipped.
         */
        private void halt(String id, String message) {
            generation++;
            items.clear();
            playing = null;
            HttpURLConnection conn = live;
            live = null;
            if (conn != null) {
                try { conn.disconnect(); } catch (Exception ignored) { }
            }
            try { player.stop(); } catch (Throwable ignored) { }
            try { events.onError(id, message); }
            catch (Throwable ignored) { }
        }
    }
}
