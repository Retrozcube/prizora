package com.retrozcube.prizora;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The redirect policy against simulated servers: one MCP/provider
 * server, one "different server" on another port, and a record of
 * exactly what each of them was sent. No sockets, so it runs anywhere
 * a JDK does. Run by tests/prizora.test.js when a JDK is around;
 * prints one "ok -" line per check and exits non-zero on failure.
 */
public class HttpRedirectsTest {

    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final String BASE_A = "http://127.0.0.1:8080";
    private static final String BASE_B = "http://127.0.0.1:9999";
    private static int checks = 0;

    private static void ok(boolean condition, String name) {
        if (!condition) {
            System.out.println("FAILED - " + name);
            System.exit(1);
        }
        checks++;
        System.out.println("  ok - " + name);
    }

    /** What one simulated server saw, per request. */
    private static class Seen {
        String method, path, body;
        Map<String, String> headers = new LinkedHashMap<String, String>();
    }

    private static final List<Seen> first = new ArrayList<Seen>();
    private static final List<Seen> other = new ArrayList<Seen>();

    /** One simulated answer: status, optional Location, body. */
    private static class Answer {
        final int status;
        final String location, body;
        Answer(int status, String location, String body) {
            this.status = status; this.location = location; this.body = body;
        }
    }

    private static Answer route(URL url) {
        if (url.getPort() == 9999) {
            return new Answer(200, null, "{\"from\":\"other\"}");
        }
        String path = url.getPath();
        if (path.equals("/mcp")) return new Answer(307, "/mcp/", null);
        if (path.equals("/mcp/")) {
            return new Answer(200, null, "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}");
        }
        if (path.equals("/moved302")) return new Answer(302, "/mcp/", null);
        if (path.equals("/see-other")) return new Answer(303, "/plain", null);
        if (path.equals("/plain")) return new Answer(200, null, "plain");
        if (path.equals("/away-get")) return new Answer(302, BASE_B + "/landed", null);
        if (path.equals("/away-token")) {
            return new Answer(302, BASE_B + "/landed?api_key=fakevalue123&read_only=true", null);
        }
        if (path.equals("/away-post")) return new Answer(307, BASE_B + "/landed", null);
        if (path.equals("/away-303")) return new Answer(303, BASE_B + "/landed", null);
        if (path.equals("/loop")) return new Answer(307, "/loop", null);
        if (path.equals("/downgrade")) {
            return new Answer(302, BASE_B + "/landed", null);
        }
        if (path.equals("/creds")) {
            return new Answer(302, "http://user:pass@127.0.0.1:9999/landed", null);
        }
        return new Answer(404, null, "nope");
    }

    /**
     * A connection to a simulated server. The request is recorded when
     * the status is read, which is when a real server would have seen
     * the method, headers and body.
     */
    private static class Fake extends HttpURLConnection {
        private final ByteArrayOutputStream sent = new ByteArrayOutputStream();
        private Answer answer;

        Fake(URL url) { super(url); }

        @Override public void connect() { }
        @Override public void disconnect() { }
        @Override public boolean usingProxy() { return false; }
        @Override public OutputStream getOutputStream() { return sent; }

        @Override public int getResponseCode() {
            if (answer == null) {
                Seen s = new Seen();
                s.method = getRequestMethod();
                s.path = url.getPath() + (url.getQuery() == null
                        ? "" : "?" + url.getQuery());
                s.body = new String(sent.toByteArray(), UTF8);
                for (Map.Entry<String, List<String>> h
                        : getRequestProperties().entrySet()) {
                    if (!h.getValue().isEmpty()) {
                        s.headers.put(h.getKey().toLowerCase(), h.getValue().get(0));
                    }
                }
                (url.getPort() == 9999 ? other : first).add(s);
                answer = route(url);
            }
            return answer.status;
        }

        @Override public String getHeaderField(String name) {
            getResponseCode();
            return "Location".equalsIgnoreCase(name) ? answer.location : null;
        }

        @Override public InputStream getInputStream() {
            getResponseCode();
            return new ByteArrayInputStream(
                    (answer.body == null ? "" : answer.body).getBytes(UTF8));
        }
    }

    private static final HttpRedirects.Opener SIMULATED = new HttpRedirects.Opener() {
        @Override public HttpURLConnection open(URL url) throws IOException {
            return new Fake(url);
        }
    };

    private static HttpURLConnection send(String method, String url, String body)
            throws IOException {
        return HttpRedirects.execute(method, url, secretHeaders(),
                body == null ? null : body.getBytes(UTF8),
                5000, 5000, null, SIMULATED);
    }

    private static Map<String, String> secretHeaders() {
        Map<String, String> h = new LinkedHashMap<String, String>();
        h.put("Authorization", "Bearer plugin-token");
        h.put("x-api-key", "anthropic-or-serper-key");
        h.put("X-Subscription-Token", "brave-key");
        h.put("X-Custom-Whatever", "extra-header-secret");
        h.put("Mcp-Session-Id", "sess-123");
        h.put("Content-Type", "application/json");
        h.put("Accept", "application/json, text/event-stream");
        h.put("User-Agent", "Prizora (Android; MCP client)");
        return h;
    }

    public static void main(String[] args) throws Exception {
        String rpc = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"write_file\",\"arguments\":{\"path\":\"x\"}}}";

        /* /mcp -> /mcp/ on the same server: the whole request resent */
        HttpURLConnection c = send("POST", BASE_A + "/mcp", rpc);
        ok(c.getResponseCode() == 200, "MCP /mcp 307 to /mcp/ lands, not a cryptic failure");
        Seen landed = first.get(first.size() - 1);
        ok(landed.path.equals("/mcp/") && landed.method.equals("POST")
                && landed.body.equals(rpc),
                "307 kept the method and the JSON-RPC body exactly");
        ok("Bearer plugin-token".equals(landed.headers.get("authorization"))
                && "sess-123".equals(landed.headers.get("mcp-session-id"))
                && "extra-header-secret".equals(landed.headers.get("x-custom-whatever")),
                "same origin keeps the token, session and extra headers");

        /* 301/302 with a body is never resent (batch 4): a plain
           "moved" must not run a non-idempotent call twice. */
        int firstBefore302 = first.size();
        c = send("POST", BASE_A + "/moved302", rpc);
        ok(c.getResponseCode() == 302
                && first.size() == firstBefore302 + 1,
                "302 POST is returned, not resent to the new address");

        /* 303 is the one that means GET */
        c = send("POST", BASE_A + "/see-other", rpc);
        landed = first.get(first.size() - 1);
        ok(landed.method.equals("GET") && landed.body.length() == 0
                && landed.headers.get("content-type") == null,
                "303 becomes a GET with no body and no content type");

        /* Cross-server GET: public headers only, by keep-list */
        int otherBefore = other.size();
        c = send("GET", BASE_A + "/away-get", null);
        ok(c.getResponseCode() == 200 && other.size() == otherBefore + 1,
                "a cross-server GET still follows");
        Seen away = other.get(other.size() - 1);
        ok(away.headers.get("authorization") == null
                && away.headers.get("x-api-key") == null
                && away.headers.get("x-subscription-token") == null
                && away.headers.get("x-custom-whatever") == null
                && away.headers.get("mcp-session-id") == null,
                "Authorization, Anthropic/Brave/Serper keys, custom headers and the MCP session all stayed behind");
        ok(away.headers.get("accept") != null
                && away.headers.get("user-agent") != null,
                "public headers still travel");

        /* Cross-server redirect address token stripped (batch 4) */
        otherBefore = other.size();
        c = send("GET", BASE_A + "/away-token", null);
        away = other.get(other.size() - 1);
        ok(c.getResponseCode() == 200 && other.size() == otherBefore + 1
                && !away.path.contains("fakevalue123")
                && away.path.contains("read_only=true"),
                "sensitive query token stripped cross-server, plain params kept");
        // Batch 12: credential spellings and semicolon separators.
        ok(HttpRedirects.sensitiveParamName("client_secret")
                && HttpRedirects.sensitiveParamName("accessToken")
                && HttpRedirects.sensitiveParamName("api%5fkey")
                && HttpRedirects.sensitiveParamName("sig")
                && !HttpRedirects.sensitiveParamName("read_only"),
                "batch12: sensitive names however spelled");
        String cleaned = HttpRedirects.withoutSensitiveQuery(new java.net.URL(
                "https://other.example/landed?read_only=true"
                + ";client_secret=abc&accessToken=def&x=1")).toString();
        ok(cleaned.contains("read_only=true") && cleaned.contains("x=1")
                && !cleaned.contains("abc") && !cleaned.contains("def"),
                "batch12: semicolon/variant secrets stripped cross-server");

        /* Cross-server POST: refused whole, body included */
        otherBefore = other.size();
        c = send("POST", BASE_A + "/away-post", rpc);
        ok(c.getResponseCode() == 307 && other.size() == otherBefore,
                "a cross-server POST redirect is not followed at all: no key, no tool arguments");
        ok((BASE_B + "/landed").equals(c.getHeaderField("Location")),
                "and the caller can say plainly where it wanted to go");

        /* 303 across: the body is dropped first, so a bare GET may go */
        c = send("POST", BASE_A + "/away-303", rpc);
        away = other.get(other.size() - 1);
        ok(c.getResponseCode() == 200 && away.method.equals("GET")
                && away.body.length() == 0 && away.headers.get("authorization") == null,
                "303 across servers sends a bodiless, keyless GET");

        /* Loops and embedded credentials end plainly */
        int firstBefore = first.size();
        c = send("POST", BASE_A + "/loop", rpc);
        ok(c.getResponseCode() == 307
                && first.size() - firstBefore == HttpRedirects.MAX_REDIRECTS + 1,
                "a redirect loop stops after " + HttpRedirects.MAX_REDIRECTS + " hops");
        otherBefore = other.size();
        c = send("GET", BASE_A + "/creds", null);
        ok(c.getResponseCode() == 302 && other.size() == otherBefore,
                "a redirect with embedded credentials is never followed");

        /* The trust line itself */
        ok(HttpRedirects.trustedRedirect(new URL("http://host.example/mcp"),
                new URL("https://host.example/mcp")),
                "an http-to-https upgrade of the same host is trusted");
        ok(!HttpRedirects.trustedRedirect(new URL("https://host.example/mcp"),
                new URL("http://host.example/mcp")),
                "an https-to-http downgrade never is");
        ok(!HttpRedirects.trustedRedirect(new URL("https://host.example:8443/mcp"),
                new URL("https://host.example:9443/mcp")),
                "a different port is a different server");
        ok(HttpRedirects.sameOrigin(new URL("https://HOST.example/mcp"),
                new URL("https://host.example:443/other")),
                "origin ignores host case and the default port");

        /* https -> http never followed, even headerless. */
        otherBefore = other.size();
        c = send("GET", "https://127.0.0.1:8080/downgrade", null);
        ok(c.getResponseCode() == 302 && other.size() == otherBefore,
                "an https-to-http downgrade redirect is not followed");
        /* Cancelled before send: throws, transmits nothing. */
        int seenBefore = first.size() + other.size();
        boolean threw = false;
        try {
            HttpRedirects.execute("POST", BASE_A + "/mcp",
                    secretHeaders(), rpc.getBytes(UTF8), 5000, 5000,
                    new HttpRedirects.Listener() {
                        @Override public boolean cancelled() { return true; }
                        @Override public void opened(
                                HttpURLConnection conn) { }
                    }, SIMULATED);
        } catch (java.io.InterruptedIOException e) {
            threw = true;
        }
        ok(threw && first.size() + other.size() == seenBefore,
                "a cancelled request throws and sends nothing");

        /* Batch 22: no caller User-Agent means the plain app name,
           never Android's Dalvik default with model and build; a
           caller's own is kept (secretHeaders carries the MCP one,
           already seen above). */
        Map<String, String> bare = new LinkedHashMap<String, String>();
        bare.put("Accept", "application/json");
        c = HttpRedirects.execute("GET", BASE_A + "/plain", bare,
                null, 5000, 5000, null, SIMULATED);
        landed = first.get(first.size() - 1);
        ok("Prizora-Android".equals(landed.headers.get("user-agent")),
                "batch22: default User-Agent is the plain app name, no device detail");
        Map<String, String> lower = new LinkedHashMap<String, String>();
        lower.put("user-agent", "Custom/1.0");
        c = HttpRedirects.execute("GET", BASE_A + "/plain", lower,
                null, 5000, 5000, null, SIMULATED);
        landed = first.get(first.size() - 1);
        ok("Custom/1.0".equals(landed.headers.get("user-agent")),
                "batch22: a caller's own User-Agent is kept, any spelling");

        /* Round 11: a server dripping headers for ever is cut
           off by the watchdog at the read-timeout budget, not
           held by per-read resets. The fake blocks in
           getResponseCode until disconnect() lands. */
        final boolean[] dripCut = { false };
        HttpRedirects.Opener drip = new HttpRedirects.Opener() {
            @Override public HttpURLConnection open(URL url) {
                return new HttpURLConnection(url) {
                    @Override public void connect() { }
                    @Override public void disconnect() {
                        synchronized (dripCut) {
                            dripCut[0] = true;
                            dripCut.notifyAll();
                        }
                    }
                    @Override public boolean usingProxy() {
                        return false;
                    }
                    @Override public int getResponseCode()
                            throws IOException {
                        synchronized (dripCut) {
                            long end = System.currentTimeMillis()
                                    + 10000;
                            while (!dripCut[0]
                                    && System.currentTimeMillis()
                                            < end) {
                                try { dripCut.wait(100); }
                                catch (InterruptedException e) { }
                            }
                        }
                        throw new IOException("cut off");
                    }
                };
            }
        };
        long dripStart = System.currentTimeMillis();
        boolean dripThrew = false;
        try {
            HttpRedirects.execute("GET", BASE_A + "/plain",
                    new LinkedHashMap<String, String>(), null,
                    5000, 300, null, drip);
        } catch (IOException e) {
            dripThrew = true;
        }
        ok(dripThrew && dripCut[0]
                && System.currentTimeMillis() - dripStart < 5000,
                "round11: header drip cut off by watchdog");

        System.out.println("HttpRedirects: " + checks + " checks");
    }
}
