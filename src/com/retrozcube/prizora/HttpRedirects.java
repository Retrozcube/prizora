package com.retrozcube.prizora;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Redirects for the native HTTP bridge, followed by hand (0.5.2).
 *
 * HttpURLConnection's own redirect following was the bug: it ran before
 * any Prizora code saw the redirect, it kept every custom header (the
 * Anthropic x-api-key, Brave's X-Subscription-Token, Serper's X-API-KEY,
 * a plugin's extra headers and MCP session id) on the way to whatever
 * host the first server named, and its POST behaviour was cryptic -- an
 * MCP server answering /mcp with a redirect to /mcp/ could fail for no
 * visible reason. The "a token is never carried to a different server"
 * promise in the JavaScript never got a chance to run.
 *
 * This class is the whole policy, and it is deliberately small:
 *
 *   - At most {@link #MAX_REDIRECTS} hops, http/https only, never to an
 *     address with embedded credentials.
 *   - Same origin (or an http-to-https upgrade of the same host):
 *     only 307/308 resend a body -- they are the statuses that mean
 *     "same request, new address" (an MCP /mcp to /mcp/ move). A
 *     301/302 answering a POST is NOT resent (batch 4): resending a
 *     non-idempotent tool call because a server said "moved" can run
 *     it twice, so the redirect response is returned and the caller
 *     says the address moved. 301/302/303 without a body become GET.
 *   - Anywhere else, a GET/HEAD may follow, but only with public
 *     headers: Accept, Accept-Encoding and User-Agent survive, and
 *     everything else -- Authorization, every custom auth header, the
 *     MCP session -- stays behind. A list of what to keep, not a list
 *     of known secrets, so a header nobody thought of cannot leak.
 *   - Anywhere else with a body: not followed at all. Stripping the key
 *     but sending the chat, the search query or the tool arguments to a
 *     different server would be no fix. The redirect response itself is
 *     returned, and the JavaScript says plainly that the address moved
 *     and the user should update it if the move is real.
 *
 * No Android imports, on purpose: tests/java drives this exact code
 * against simulated MCP and provider servers.
 *
 * Batch 22: a request with no User-Agent of its own gets the plain
 * "Prizora-Android" here, centrally. Left alone, Android's
 * HttpURLConnection identifies itself as Dalvik with the Android
 * version, the phone model and the build fingerprint -- device
 * detail no provider, search service or voice server needs, sent
 * on every model/search/voice request that did not set its own
 * (plugins and the update check already did). A caller's own
 * User-Agent is kept exactly as given.
 */
final class HttpRedirects {

    static final int MAX_REDIRECTS = 5;

    /** Lets the bridge track the live connection (for cancel) per hop. */
    interface Listener {
        boolean cancelled();
        void opened(HttpURLConnection connection);
    }

    /** How a connection is made; the test substitutes simulated servers. */
    interface Opener {
        HttpURLConnection open(URL url) throws IOException;
    }

    private HttpRedirects() { }

    /**
     * Send the request, following redirects under the policy above, and
     * return the final connection with its status already read. A refused
     * or exhausted redirect returns that redirect response itself.
     */
    static HttpURLConnection execute(String method, String url,
                                     Map<String, String> headers, byte[] body,
                                     int connectTimeoutMs, int readTimeoutMs,
                                     Listener listener) throws IOException {
        return execute(method, url, headers, body, connectTimeoutMs,
                readTimeoutMs, listener, new Opener() {
                    @Override public HttpURLConnection open(URL u) throws IOException {
                        return (HttpURLConnection) u.openConnection();
                    }
                });
    }

    static HttpURLConnection execute(String method, String url,
                                     Map<String, String> headers, byte[] body,
                                     int connectTimeoutMs, int readTimeoutMs,
                                     Listener listener, Opener opener)
            throws IOException {
        /* Header-drip watchdog (round 11): the read timeout is
           per socket read, so a server dripping one header byte
           just inside it held getResponseCode() -- and the whole
           turn -- for ever; every caller's total deadline was
           only checked after headers arrived. The header phase
           (connect, body write, status line, every redirect hop)
           now gets the read timeout as a TOTAL budget: a daemon
           disconnects the live connection when it runs out. The
           body phase after execute() returns is the caller's,
           with its own deadline checks. */
        final java.util.concurrent.atomic.AtomicReference<HttpURLConnection>
                live = new java.util.concurrent.atomic
                        .AtomicReference<HttpURLConnection>();
        final java.util.concurrent.atomic.AtomicBoolean done =
                new java.util.concurrent.atomic.AtomicBoolean();
        Thread watchdog = null;
        if (readTimeoutMs > 0) {
            watchdog = new Thread(new Runnable() {
                @Override public void run() {
                    try { Thread.sleep(readTimeoutMs); }
                    catch (InterruptedException e) { return; }
                    if (!done.get()) {
                        HttpURLConnection c = live.get();
                        if (c != null) {
                            try { c.disconnect(); }
                            catch (Exception ignored) { }
                        }
                    }
                }
            }, "prizora-header-watchdog");
            watchdog.setDaemon(true);
            watchdog.start();
        }
        try {
            return executeInner(method, url, headers, body,
                    connectTimeoutMs, readTimeoutMs, listener, opener,
                    live);
        } finally {
            done.set(true);
            if (watchdog != null) watchdog.interrupt();
        }
    }

    private static HttpURLConnection executeInner(
            String method, String url, Map<String, String> headers,
            byte[] body, int connectTimeoutMs, int readTimeoutMs,
            Listener listener, Opener opener,
            java.util.concurrent.atomic.AtomicReference<HttpURLConnection>
                    live) throws IOException {
        String verb = (method == null || method.length() == 0)
                ? "GET" : method.toUpperCase(Locale.US);
        URL current = new URL(url);
        Map<String, String> sent = new LinkedHashMap<String, String>();
        if (headers != null) {
            sent.putAll(headers);
        }
        boolean hasUserAgent = false;
        for (String name : sent.keySet()) {
            if (name != null && name.equalsIgnoreCase("User-Agent")) {
                hasUserAgent = true;
            }
        }
        if (!hasUserAgent) {
            sent.put("User-Agent", "Prizora-Android");
        }
        byte[] payload = body;

        for (int hop = 0; ; hop++) {
            HttpURLConnection conn = opener.open(current);
            live.set(conn);
            if (listener != null) {
                listener.opened(conn);
                if (listener.cancelled()) {
                    /* Never hand back an unconnected connection:
                       callers calling getResponseCode() on it would
                       transmit a bare headerless GET (round-2). */
                    try { conn.disconnect(); } catch (Exception ignored) { }
                    throw new java.io.InterruptedIOException("cancelled");
                }
            }
            conn.setRequestMethod(verb);
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(readTimeoutMs);
            // The point of this class: never the platform's own following.
            conn.setInstanceFollowRedirects(false);
            conn.setUseCaches(false);
            for (Map.Entry<String, String> header : sent.entrySet()) {
                conn.setRequestProperty(header.getKey(), header.getValue());
            }
            boolean hasBody = payload != null && payload.length > 0
                    && !verb.equals("GET") && !verb.equals("HEAD");
            if (hasBody) {
                conn.setDoOutput(true);
                conn.setFixedLengthStreamingMode(payload.length);
                OutputStream out = conn.getOutputStream();
                try {
                    out.write(payload);
                    out.flush();
                } finally {
                    out.close();
                }
            }

            int status = conn.getResponseCode();
            if (!isRedirect(status) || hop >= MAX_REDIRECTS
                    || (listener != null && listener.cancelled())) {
                return conn;
            }
            String location = conn.getHeaderField("Location");
            if (location == null || location.trim().length() == 0) {
                return conn;
            }
            URL next;
            try {
                next = new URL(current, location.trim());
            } catch (Exception e) {
                return conn;
            }
            String scheme = next.getProtocol().toLowerCase(Locale.US);
            if ((!scheme.equals("http") && !scheme.equals("https"))
                    || next.getUserInfo() != null || next.getHost().length() == 0) {
                return conn;
            }

            /* https -> http is never followed, even headerless:
               the reply would be trusted over plaintext. */
            if (current.getProtocol().equalsIgnoreCase("https")
                    && scheme.equals("http")) {
                return conn;
            }
            boolean hadBody = payload != null && payload.length > 0
                    && !verb.equals("GET") && !verb.equals("HEAD");
            if ((status == 301 || status == 302) && hadBody) {
                // Never resend a body on a plain "moved" (batch 4).
                return conn;
            }
            String nextVerb = methodAfter(status, verb);
            boolean trusted = trustedRedirect(current, next);
            if (!trusted) {
                // A token in the redirect address itself does not
                // travel to a different server either (batch 4).
                next = withoutSensitiveQuery(next);
            }
            if (!trusted && !nextVerb.equals("GET") && !nextVerb.equals("HEAD")) {
                // A body never crosses to a different server on the first
                // server's say-so. The caller reports the move plainly.
                return conn;
            }
            if (!trusted) {
                sent = publicHeaders(sent);
            }
            if (nextVerb.equals("GET") || nextVerb.equals("HEAD")) {
                payload = null;
                sent = withoutBodyHeaders(sent);
            }
            try { conn.disconnect(); } catch (Exception ignored) { }
            current = next;
            verb = nextVerb;
        }
    }

    static boolean isRedirect(int status) {
        return status == 301 || status == 302 || status == 303
                || status == 307 || status == 308;
    }

    /** 301/302/303 mean GET for a bodiless request (HEAD stays
     *  HEAD); 307/308 keep the method. A 301/302 WITH a body is
     *  refused in execute() before this is consulted. */
    static String methodAfter(int status, String method) {
        String verb = method.toUpperCase(Locale.US);
        if ((status == 301 || status == 302 || status == 303)
                && !verb.equals("HEAD")) {
            return "GET";
        }
        return verb;
    }

    /** A parameter name carrying a credential, however spelled
     *  (batch 12): client_secret, accessToken, sig, api%5fkey are
     *  credentials too. Decoded and squashed before judging;
     *  benign names like read_only survive. Mirrors
     *  sensitiveParamName in the app. */
    static boolean sensitiveParamName(String raw) {
        String name = raw == null ? "" : raw;
        try {
            name = java.net.URLDecoder.decode(name, "UTF-8");
        } catch (Exception ignored) { }
        name = name.toLowerCase(Locale.US).replaceAll("[^a-z0-9]", "");
        return name.contains("key") || name.contains("token")
                || name.contains("secret") || name.contains("pass")
                || name.contains("auth") || name.contains("credential")
                || name.contains("signature") || name.contains("session")
                || name.contains("cookie") || name.equals("sig")
                || name.equals("jwt");
    }

    /** Sensitive query values stripped, the rest kept: a redirect
     *  to another server must not carry api_key/token/etc. that the
     *  first server put in the address. Semicolons separate
     *  parameters for some servers, so they separate here too. */
    static URL withoutSensitiveQuery(URL url) {
        String q = url.getQuery();
        if (q == null || q.length() == 0) return url;
        StringBuilder kept = new StringBuilder();
        for (String part : q.split("[&;]")) {
            if (part.length() == 0) continue;
            String key = part.split("=", 2)[0];
            if (sensitiveParamName(key)) {
                continue;
            }
            if (kept.length() > 0) kept.append('&');
            kept.append(part);
        }
        try {
            return new URL(url.getProtocol(), url.getHost(), url.getPort(),
                    url.getPath() + (kept.length() > 0 ? "?" + kept : ""));
        } catch (Exception e) {
            return url;
        }
    }

    private static int effectivePort(URL url) {
        return url.getPort() >= 0 ? url.getPort() : url.getDefaultPort();
    }

    static boolean sameOrigin(URL a, URL b) {
        return a.getProtocol().equalsIgnoreCase(b.getProtocol())
                && a.getHost().equalsIgnoreCase(b.getHost())
                && effectivePort(a) == effectivePort(b);
    }

    /**
     * Where the whole request -- key, session, body -- may go: the same
     * origin, or the same host upgrading http to https (to the https
     * port, or keeping its own). An https-to-http downgrade is never
     * trusted, and a different port on the same host is a different
     * server, exactly as a browser would judge it.
     */
    static boolean trustedRedirect(URL from, URL to) {
        if (sameOrigin(from, to)) {
            return true;
        }
        return from.getProtocol().equalsIgnoreCase("http")
                && to.getProtocol().equalsIgnoreCase("https")
                && from.getHost().equalsIgnoreCase(to.getHost())
                && (to.getPort() < 0 || to.getPort() == 443
                    || to.getPort() == effectivePort(from));
    }

    /** What a different server may see. Everything else stays behind. */
    static Map<String, String> publicHeaders(Map<String, String> headers) {
        Map<String, String> out = new LinkedHashMap<String, String>();
        for (Map.Entry<String, String> header : headers.entrySet()) {
            String name = header.getKey().toLowerCase(Locale.US);
            if (name.equals("accept") || name.equals("accept-encoding")
                    || name.equals("user-agent")) {
                out.put(header.getKey(), header.getValue());
            }
        }
        return out;
    }

    private static Map<String, String> withoutBodyHeaders(Map<String, String> headers) {
        Map<String, String> out = new LinkedHashMap<String, String>();
        for (Map.Entry<String, String> header : headers.entrySet()) {
            String name = header.getKey().toLowerCase(Locale.US);
            if (!name.equals("content-type") && !name.equals("content-length")) {
                out.put(header.getKey(), header.getValue());
            }
        }
        return out;
    }
}
