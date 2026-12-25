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
 *   - Same origin (or an http-to-https upgrade of the same host): the
 *     request is resent as it was. 301/302/307/308 keep the method and
 *     the body -- this bridge talks to APIs, not web forms, so the
 *     browser habit of turning a 301/302 POST into a GET would only
 *     lose the JSON-RPC request an MCP server just moved. RFC 9110
 *     allows keeping it; 307/308 require it. 303 is the one status that
 *     means "ask again with GET", and it drops the body.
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
        String verb = (method == null || method.length() == 0)
                ? "GET" : method.toUpperCase(Locale.US);
        URL current = new URL(url);
        Map<String, String> sent = new LinkedHashMap<String, String>();
        if (headers != null) {
            sent.putAll(headers);
        }
        byte[] payload = body;

        for (int hop = 0; ; hop++) {
            HttpURLConnection conn = opener.open(current);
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
            String nextVerb = methodAfter(status, verb);
            boolean trusted = trustedRedirect(current, next);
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

    /** 303 means GET (HEAD stays HEAD); everything else keeps its method. */
    static String methodAfter(int status, String method) {
        String verb = method.toUpperCase(Locale.US);
        if (status == 303 && !verb.equals("HEAD")) {
            return "GET";
        }
        return verb;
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
