package com.retrozcube.prizora;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The assistant dialog's brain, without a window: what Prizora is
 * set up with, the chat it is having, the exact request the app
 * itself would send, the stream that comes back, and the plain
 * words for when it does not.
 *
 * Deliberately a faithful small copy of the web app's rules, not a
 * second opinion about them. Every connection in Prizora is
 * OpenAI-compatible chat completions -- that is how the app talks
 * to Anthropic and Gemini too (their compatible endpoints, with
 * Anthropic's extra headers) -- so one shape here covers every
 * connection the app can hold, and a server answering some other
 * shape gets a plain error and an Open in Prizora button rather
 * than silence. Provider detection, thinking fields, the clean
 * retry after a refusal, memory, the voice instructions, error
 * wording and secret redaction all match assets/index.html; web
 * search, plugins, photos and files stay in the app, because a
 * fresh pill chat had them off anyway and a permission sheet over
 * another app is nobody's idea of quick.
 *
 * No Android imports: the tests drive all of this on a plain JVM.
 * Keys live in these objects only long enough to make the request
 * they belong to; nothing here logs, and error text is redacted
 * before it can be shown or saved.
 */
final class AssistantCore {

    private AssistantCore() { }

    // ------------------------------------------------------------------
    // What the phone is set up with

    static final class Connection {
        String id;
        String provider;
        String name;
        String baseUrl;
        String apiKey;
        /** A key is saved but would not open (0.11.0): never sent. */
        boolean keyLocked;
        boolean modelsCurated;
        final List<String> knownModels = new ArrayList<String>();
        /** id -> display name (null when the user never renamed it). */
        final LinkedHashMap<String, String> savedModels =
                new LinkedHashMap<String, String>();
    }

    static final class Config {
        final List<Connection> connections = new ArrayList<Connection>();
        final List<String> memories = new ArrayList<String>();
        String thinking = "medium";
        boolean fastVoice = true;
        String voiceName = "";
        double voiceRate = 1.0;
        /** 0.11.1: the user's own voice server, or null for the phone. */
        VoiceServerCore.Config voiceServer;
        /** A saved voice-server key that would not open: the
         *  server is refused outright, never spoken to keyless
         *  as if no key had ever been set (audit 0.99.16). */
        boolean voiceServerKeyLocked;
        String defaultConnId;
        String defaultModel;
        String activeConnId;
        String activeModel;
        String searchMode = "auto";
        boolean webSearch = false;  // 0.11.5: off by default; Settings governs
        String searchKind = "tavily";
        String searchKey = "";
        boolean searchKeyLocked;
        String searchUrl = "";
        /** Phone-access kinds switched on (0.11.14), Settings-governed. */
        final List<String> phoneAccess = new ArrayList<String>();
        /** Plain reason the setup could not be read, or null. */
        String problem;

        Connection connection(String id) {
            if (id == null) {
                return null;
            }
            for (Connection c : connections) {
                if (id.equals(c.id)) {
                    return c;
                }
            }
            return null;
        }

        /**
         * The model last used, exactly as the pill always chose it:
         * the open chat's connection and model first, then the
         * default, then the first connection with no model yet.
         * Returns {connectionId, model}, either possibly null.
         */
        String[] initialSelection() {
            if (connection(activeConnId) != null) {
                return new String[]{activeConnId, blankToNull(activeModel)};
            }
            if (connection(defaultConnId) != null) {
                return new String[]{defaultConnId, blankToNull(defaultModel)};
            }
            if (!connections.isEmpty()) {
                return new String[]{connections.get(0).id, null};
            }
            return new String[]{null, null};
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.trim().length() == 0 ? null : s;
    }

    static String orEmpty(String s) {
        return s == null ? "" : s;
    }

    /** One stored secret, opened: the value, or locked and blank. */
    static final class Opened {
        String value = "";
        boolean locked;
    }

    /**
     * Secrets at rest (0.11.0), the dialog's half. A plain value is
     * a phone that has not opened the app since the update yet, and
     * it works exactly as it always did -- the app encrypts on its
     * first open, the dialog never writes core.json. An encrypted
     * value is opened with the phone's keystore, and one that will
     * not open becomes blank-and-locked: the ciphertext itself is
     * never sent to a provider as if it were a key, and nothing
     * here can overwrite it.
     */
    static Opened openSecret(String stored, SecretBox.Opener opener) {
        Opened out = new Opened();
        if (stored == null || stored.length() == 0) {
            return out;
        }
        if (!SecretBox.isEncrypted(stored)) {
            out.value = stored;
            return out;
        }
        String plain = null;
        try {
            plain = opener == null ? null : opener.decrypt(stored);
        } catch (Exception e) {
            plain = null;
        }
        if (plain == null) {
            out.locked = true;
        } else {
            out.value = plain;
        }
        return out;
    }

    /** core.json (and the open chat, for last-used) into a Config. */
    static Config configFrom(Map<String, Object> core,
                             Map<String, Object> activeChat) {
        return configFrom(core, activeChat, null);
    }

    static Config configFrom(Map<String, Object> core,
                             Map<String, Object> activeChat,
                             SecretBox.Opener opener) {
        Config config = new Config();
        if (core == null) {
            return config;
        }
        List<Object> conns = AssistantJson.array(core.get("connections"));
        if (conns != null) {
            for (Object item : conns) {
                Map<String, Object> m = AssistantJson.object(item);
                if (m == null) {
                    continue;
                }
                Connection c = new Connection();
                c.id = AssistantJson.string(m, "id");
                c.provider = AssistantJson.stringOr(m, "provider", "custom");
                c.name = AssistantJson.stringOr(m, "name", "Connection");
                c.baseUrl = AssistantJson.string(m, "baseUrl");
                Opened key = openSecret(
                        AssistantJson.stringOr(m, "apiKey", ""), opener);
                c.apiKey = key.value;
                c.keyLocked = key.locked;
                c.modelsCurated = AssistantJson.bool(m, "modelsCurated", false);
                if (c.id == null || c.baseUrl == null
                        || c.baseUrl.trim().length() == 0) {
                    continue; // the app drops these too
                }
                // Credentials embedded in an address are secrets,
                // never part of it (batch 12, as in the app): the
                // pill reads core.json directly, so it strips them
                // itself rather than trusting the file.
                String canon = normalizeBaseUrl(c.baseUrl, c.provider);
                c.baseUrl = canon.length() > 0 ? canon
                        : stripUrlCredentials(
                                c.baseUrl.trim().replaceAll("/+$", ""));
                List<Object> known = AssistantJson.array(m.get("knownModels"));
                if (known != null) {
                    for (Object k : known) {
                        if (k instanceof String
                                && ((String) k).trim().length() > 0
                                && !c.knownModels.contains(k)) {
                            c.knownModels.add((String) k);
                        }
                    }
                }
                List<Object> saved = AssistantJson.array(m.get("savedModels"));
                if (saved != null) {
                    for (Object s : saved) {
                        if (s instanceof String) {
                            c.savedModels.put((String) s, null);
                            continue;
                        }
                        Map<String, Object> sm = AssistantJson.object(s);
                        String id = sm == null ? null
                                : AssistantJson.string(sm, "id");
                        if (id != null && id.trim().length() > 0) {
                            c.savedModels.put(id,
                                    AssistantJson.string(sm, "displayName"));
                        }
                    }
                }
                config.connections.add(c);
            }
        }
        List<Object> memories = AssistantJson.array(core.get("memories"));
        if (memories != null) {
            for (Object item : memories) {
                Map<String, Object> m = AssistantJson.object(item);
                String text = m == null ? null : AssistantJson.string(m, "text");
                if (text != null && text.trim().length() > 0) {
                    config.memories.add(text.trim());
                }
            }
        }
        Map<String, Object> settings = AssistantJson.object(core.get("settings"));
        if (settings != null) {
            String thinking = AssistantJson.string(settings, "thinking");
            if ("none".equals(thinking) || "minimal".equals(thinking)
                    || "low".equals(thinking)
                    || "medium".equals(thinking) || "high".equals(thinking)
                    || "extra".equals(thinking)) {
                config.thinking = thinking;
            }
            // 0.11.5: off unless Settings says on AND the one-time
            // off-by-default migration has run -- a database the
            // app has not opened since the update still says on,
            // and the pill must not spend credits on that.
            config.webSearch = AssistantJson.bool(settings,
                    "searchOffByDefaultMigrated", false)
                    && AssistantJson.bool(settings, "webSearch", false);
            String mode = AssistantJson.string(settings, "searchMode");
            if ("auto".equals(mode) || "provider".equals(mode)
                    || "service".equals(mode)) {
                config.searchMode = mode;
            }
            Map<String, Object> svc =
                    AssistantJson.object(settings.get("searchService"));
            if (svc != null) {
                String kind = AssistantJson.string(svc, "kind");
                if ("tavily".equals(kind) || "brave".equals(kind)
                        || "serper".equals(kind) || "searxng".equals(kind)) {
                    config.searchKind = kind;
                }
                Map<String, Object> keys = AssistantJson.object(svc.get("keys"));
                String key = keys == null ? null
                        : AssistantJson.string(keys, config.searchKind);
                Opened search = openSecret(orEmpty(key != null ? key
                        : AssistantJson.string(svc, "apiKey")), opener);
                config.searchKey = search.value.trim();
                config.searchKeyLocked = search.locked;
                config.searchUrl = stripUrlCredentials(
                        orEmpty(AssistantJson.string(svc, "url")));
            }
            config.phoneAccess.addAll(
                    PhoneAccessCore.enabledKinds(settings));
            config.defaultConnId = AssistantJson.string(settings, "defaultConnId");
            config.defaultModel = AssistantJson.string(settings, "defaultModel");
            Map<String, Object> voice = AssistantJson.object(settings.get("voice"));
            if (voice != null) {
                config.fastVoice = AssistantJson.bool(voice, "fastVoice", true);
                config.voiceName = AssistantJson.stringOr(voice, "name", "");
                double rate = AssistantJson.number(voice, "rate", 1.0);
                config.voiceRate = Math.min(2.0, Math.max(0.5,
                        rate > 0 ? rate : 1.0));
                if ("server".equals(AssistantJson.string(voice, "source"))) {
                    // The key opens the same way every other secret
                    // does (0.11.0); a locked one is never sent, and
                    // a home Kokoro needs none anyway.
                    Opened key = openSecret(
                            AssistantJson.stringOr(voice, "serverKey", ""),
                            opener);
                    config.voiceServerKeyLocked = key.locked;
                    if (!key.locked) {
                        VoiceServerCore.Config server = VoiceServerCore.config(
                                AssistantJson.stringOr(voice, "serverUrl", ""),
                                key.value,
                                AssistantJson.stringOr(voice, "serverModel", ""),
                                AssistantJson.stringOr(voice, "serverVoice", ""),
                                config.voiceRate);
                        if (server.usable()) {
                            config.voiceServer = server;
                        }
                    }
                }
            }
        }
        if (activeChat != null) {
            config.activeConnId = AssistantJson.string(activeChat, "connId");
            config.activeModel = AssistantJson.string(activeChat, "model");
        }
        return config;
    }

    // ------------------------------------------------------------------
    // The chat

    static final class Message {
        final String role;
        String content = "";
        String reasoning = "";
        String model;
        String error;
        String note;
        boolean interrupted;
        boolean truncated;
        boolean pending;
        String image;   // a circled crop, data URL (0.10.0)
        /* Who the crop was sent to (connection|model), and a
           one-retry omission the user chose: a retry to a
           different recipient asks first (audit 0.99.16). */
        String imageSentTo;
        boolean imageOmitted;
        final List<AssistantSearch.Source> sources =
                new ArrayList<AssistantSearch.Source>();
        String searchLabel;
        boolean sourcesUsed;   // list trimmed to cited (0.99.43)
        int searches;   // searches run for this reply (0.99.1)
        boolean searching;
        /* Indexes of app-action cards already tapped, the app's
           own field: a card used in the pill stays used when the
           chat is adopted, and the other way round. */
        final List<Integer> actionsUsed = new ArrayList<Integer>();

        Message(String role, String content) {
            this.role = role;
            this.content = orEmpty(content);
        }
    }

    static final class Chat {
        String id;
        String title = "New chat";
        String connId;
        String model;
        final List<Message> messages = new ArrayList<Message>();
        long created;
        long updated;
        long revision;
        boolean search = false;  // 0.11.5: off unless Settings turns it on
        String searchUnavailableNoted;

        Message lastUser() {
            for (int i = messages.size() - 1; i >= 0; i--) {
                if ("user".equals(messages.get(i).role)) {
                    return messages.get(i);
                }
            }
            return null;
        }
    }

    static String titleFrom(String text) {
        String named = orEmpty(text).replaceAll("\\s+", " ").trim();
        if (named.length() == 0) {
            return "New chat";
        }
        return named.length() > 52
                ? named.substring(0, 52) + "\u2026" : named;
    }

    /**
     * The chat exactly as the app keeps one: same fields a fresh
     * chat gets there, so adoption is a move, not a translation.
     * assistantRevision is the one addition -- how the app knows a
     * copy it already took from a newer one still waiting.
     */
    static Map<String, Object> chatToMap(Chat chat) {
        Map<String, Object> c = new LinkedHashMap<String, Object>();
        c.put("id", chat.id);
        c.put("title", chat.title);
        c.put("connId", chat.connId);
        c.put("model", chat.model);
        List<Object> messages = new ArrayList<Object>();
        for (Message m : chat.messages) {
            Map<String, Object> mm = new LinkedHashMap<String, Object>();
            mm.put("role", m.role);
            mm.put("content", m.content);
            if (m.reasoning != null && m.reasoning.length() > 0) {
                mm.put("reasoning", m.reasoning.length() > 64000
                        ? m.reasoning.substring(0, 64000) : m.reasoning);
            }
            if (m.model != null) {
                mm.put("model", m.model);
            }
            if (m.error != null) {
                mm.put("error", m.error);
            }
            if (m.note != null) {
                mm.put("note", m.note);
            }
            if (m.interrupted) {
                mm.put("interrupted", Boolean.TRUE);
            }
            if (m.truncated) {
                mm.put("truncated", Boolean.TRUE);
            }
            if (m.pending) {
                mm.put("pending", Boolean.TRUE);
            }
            if (!m.sources.isEmpty()) {
                // The app's own shape, so its sources chip reads them.
                List<Object> sources = new ArrayList<Object>();
                for (AssistantSearch.Source src : m.sources) {
                    Map<String, Object> sm = new LinkedHashMap<String, Object>();
                    sm.put("title", src.title);
                    sm.put("url", src.url);
                    if (src.num >= 1 && src.num <= 200) {
                        sm.put("num", Long.valueOf(src.num));
                    }
                    sources.add(sm);
                }
                mm.put("sources", sources);
                if (m.sourcesUsed) {
                    mm.put("sourcesUsed", Boolean.TRUE);
                }
            }
            if (m.searchLabel != null) {
                mm.put("searchLabel", m.searchLabel);
            }
            if (m.searches > 1) {
                mm.put("searches", Long.valueOf(m.searches));
            }
            if (!m.actionsUsed.isEmpty()) {
                List<Object> used = new ArrayList<Object>();
                for (Integer index : m.actionsUsed) {
                    if (index != null && index.intValue() >= 0
                            && index.intValue() < 4
                            && !used.contains(
                                    Long.valueOf(index.longValue()))) {
                        used.add(Long.valueOf(index.longValue()));
                    }
                }
                if (!used.isEmpty()) {
                    mm.put("actionsUsed", used);
                }
            }
            if (m.image != null && m.image.length() > 0) {
                // Exactly the app's own field: its save moves the
                // pixels into media/ and leaves a reference, so the
                // crop is a photo in the chat like any other.
                List<Object> images = new ArrayList<Object>();
                images.add(m.image);
                mm.put("images", images);
            }
            messages.add(mm);
        }
        c.put("messages", messages);
        c.put("thinking", null);
        c.put("search", Boolean.valueOf(chat.search));
        if (chat.searchUnavailableNoted != null) {
            c.put("searchUnavailableNoted", chat.searchUnavailableNoted);
        }
        c.put("plugins", null);
        c.put("pluginGrants", new ArrayList<Object>());
        c.put("pinned", Boolean.FALSE);
        c.put("draft", "");
        c.put("lastCompactAttemptTokens", null);
        c.put("created", Long.valueOf(chat.created));
        c.put("updated", Long.valueOf(chat.updated));
        c.put("assistantRevision", Long.valueOf(chat.revision));
        return c;
    }

    // ------------------------------------------------------------------
    // Which provider this really is, and what may be sent to it


    /** The app's address canonicalisation (batch 18), in small:
     *  a native endpoint or bare known host stored by an older
     *  version maps to the OpenAI-compatible address it meant,
     *  so the dialog agrees with the app before the app next
     *  opens and migrates. "" when unreadable -- caller keeps
     *  the stored address for the user to fix. */
    static String normalizeBaseUrl(String raw, String provider) {
        String u = orEmpty(raw).trim().replaceAll("\\s+", "");
        // A query string is the caller's to keep (an api-version
        // parameter, say): canonicalising would strip it, so the
        // stored address stands as the app left it.
        if (u.indexOf('?') >= 0 || u.indexOf('#') >= 0) return "";
        int cut = u.length();
        int q = u.indexOf('?');
        int h = u.indexOf('#');
        if (q >= 0) cut = Math.min(cut, q);
        if (h >= 0) cut = Math.min(cut, h);
        u = u.substring(0, cut);
        if (u.length() == 0) return "";
        u = u.replaceFirst("(?i)^(https?://)[^/@]+@", "$1");
        if (u.matches("(?i)^[a-z][a-z0-9+.-]*:(//|[^0-9/]).*")
                && !u.toLowerCase(Locale.US).startsWith("http://")
                && !u.toLowerCase(Locale.US).startsWith("https://")) {
            return "";
        }
        if (!u.toLowerCase(Locale.US).startsWith("http://")
                && !u.toLowerCase(Locale.US).startsWith("https://")) {
            String hostPort = u.split("/", 2)[0];
            String host = hostPort.split(":", 2)[0].toLowerCase(Locale.US);
            boolean local = "localhost".equals(host)
                    || host.startsWith("127.") || host.startsWith("192.168.")
                    || host.startsWith("10.") || host.endsWith(".local")
                    || host.indexOf('.') < 0;
            u = (local ? "http://" : "https://") + u;
        }
        String host0 = hostOf(u);
        if (u.toLowerCase(Locale.US).startsWith("http://")
                && ("api.openai.com".equals(host0)
                        || "api.anthropic.com".equals(host0)
                        || "generativelanguage.googleapis.com".equals(host0)
                        || "openrouter.ai".equals(host0)
                        || "api.deepseek.com".equals(host0))) {
            u = "https://" + u.substring(7);
        }
        u = u.replaceAll("/+$", "");
        u = u.replaceFirst(
                "(?i)/(chat/completions|completions|responses|embeddings|models)$",
                "").replaceAll("/+$", "");
        Matcher m = Pattern.compile("^(https?://[^/]+)(/.*)?$",
                Pattern.CASE_INSENSITIVE).matcher(u);
        if (!m.matches()) return u;
        String origin = m.group(1);
        String path = m.group(2) == null ? "" : m.group(2);
        String host = hostOf(u);
        String prov = orEmpty(provider);
        if (("anthropic".equals(prov) || "api.anthropic.com".equals(host))
                && path.toLowerCase(Locale.US).endsWith("/messages")) {
            path = path.substring(0, path.length() - "/messages".length());
            if (path.length() == 0) path = "/v1";
        }
        if ("generativelanguage.googleapis.com".equals(host)
                || "gemini".equals(prov)) {
            if (path.matches("(?i)^/v1(beta)?/models/[^/]+(:[a-z]+)?$")
                    || path.length() == 0 || "/v1beta".equals(path)
                    || "/v1".equals(path)) {
                path = "/v1beta/openai";
            }
        }
        if (path.matches("(?i).*/api/(chat|generate)$")) {
            path = path.replaceFirst("(?i)/api/(chat|generate)$", "/v1");
        } else if ("ollama".equals(prov)
                && path.matches("(?i).*/api(/(tags|show|pull))?$")) {
            path = path.replaceFirst("(?i)/api(/(tags|show|pull))?$", "/v1");
        }
        if ("llamacpp".equals(prov)
                && path.matches("(?i).*/(completion|props|health|slots)$")) {
            path = path.replaceFirst(
                    "(?i)/(completion|props|health|slots)$", "/v1");
        }
        if (path.length() == 0) {
            if ("unsloth".equals(prov) || "llamacpp".equals(prov)
                    || "ollama".equals(prov) || "openai".equals(prov)
                    || "anthropic".equals(prov)
                    || "api.openai.com".equals(host)
                    || "api.anthropic.com".equals(host)) {
                path = "/v1";
            } else if ("openrouter".equals(prov)
                    || "openrouter.ai".equals(host)
                    || "www.openrouter.ai".equals(host)) {
                path = "/api/v1";
            }
        } else if ("/api".equals(path) && ("openrouter".equals(prov)
                || "openrouter.ai".equals(host)
                || "www.openrouter.ai".equals(host))) {
            path = "/api/v1";
        }
        return origin + path;
    }

    static String hostOf(String url) {
        Matcher m = Pattern.compile(
                "^[a-z][a-z0-9+.-]*://([^/@:?#]+@)?([^/:?#]+)",
                Pattern.CASE_INSENSITIVE).matcher(orEmpty(url).trim());
        return m.find() ? m.group(2).toLowerCase(Locale.US) : "";
    }

    /**
     * The app's detection, reliable signals only: an Unsloth-issued
     * key, exact known cloud hosts, unsloth/ model ids on a custom
     * connection. A home Unsloth added as "Add your own provider"
     * is the case that matters, and it must get Unsloth's thinking
     * fields and tools-off here just as it does in the app.
     */
    /** Private/LAN/Tailscale host, as the app's isPrivateVoiceHost. */
    static boolean isPrivateHost(String host) {
        String h = orEmpty(host).toLowerCase(Locale.US)
                .replaceAll("^\\[|\\]$", "");
        return "localhost".equals(h) || "::1".equals(h)
                || "0.0.0.0".equals(h) || h.startsWith("127.")
                || h.startsWith("192.168.") || h.startsWith("10.")
                || h.matches("^172\\.(1[6-9]|2\\d|3[01])\\..*")
                || h.matches("^100\\.(6[4-9]|[7-9]\\d|1[01]\\d|12[0-7])\\..*")
                || h.startsWith("169.254.")
                || h.matches("^f[cd][0-9a-f]{2}:.*")
                || h.matches("^fe[89ab][0-9a-f]:.*")
                || h.matches(".*\\.(local|home|lan|internal|ts\\.net)$")
                || h.indexOf('.') < 0;
    }

    static int portOf(String url) {
        Matcher m = Pattern.compile(
                "^[a-z][a-z0-9+.-]*://([^/@:?#]+@)?[^/:?#]+:(\\d+)",
                Pattern.CASE_INSENSITIVE).matcher(orEmpty(url).trim());
        if (!m.find()) return -1;
        try { return Integer.parseInt(m.group(2)); }
        catch (NumberFormatException e) { return -1; }
    }

    static String detectProvider(Connection conn, String model) {
        if (conn == null) {
            return "custom";
        }
        String chosen = conn.provider == null ? "custom" : conn.provider;
        if (orEmpty(conn.apiKey).trim().toLowerCase(Locale.US)
                .startsWith("sk-unsloth-")) {
            return "unsloth";
        }
        String host = hostOf(conn.baseUrl);
        if ("api.openai.com".equals(host)) {
            return "openai";
        }
        if ("api.anthropic.com".equals(host)) {
            return "anthropic";
        }
        if ("generativelanguage.googleapis.com".equals(host)) {
            return "gemini";
        }
        if ("openrouter.ai".equals(host) || "www.openrouter.ai".equals(host)) {
            return "openrouter";
        }
        if ("api.deepseek.com".equals(host)) {
            return "deepseek";
        }
        // A server on the user's own network is not OpenAI,
        // whatever card it was added under (0.99.65, as the app):
        // a home llama.cpp labelled OpenAI/Custom used to get no
        // thinking fields, so No thinking did nothing there.
        if (host.length() > 0 && isPrivateHost(host)
                && ("openai".equals(chosen) || "custom".equals(chosen))) {
            return portOf(conn.baseUrl) == 11434 ? "ollama" : "llamacpp";
        }
        if ("custom".equals(chosen)) {
            List<String> models = new ArrayList<String>(conn.knownModels);
            if (model != null) {
                models.add(model);
            }
            for (String m : models) {
                if (m != null && m.toLowerCase(Locale.US)
                        .startsWith("unsloth/")) {
                    return "unsloth";
                }
            }
        }
        return chosen;
    }

    private static final Pattern OPENAI_THINKING_MODEL = Pattern.compile(
            "(^|[/\\-_:])(o[134]|gpt-5)", Pattern.CASE_INSENSITIVE);

    /** Thinking effort, defensively, as the app maps it. Search is
     *  off in the dialog, so Unsloth's own tools are said off out
     *  loud -- a server-side default never surprises anyone. */
    static Map<String, Object> thinkingFields(String provider, String model,
                                              String level) {
        return thinkingFields(provider, model, level, false);
    }

    static Map<String, Object> thinkingFields(String provider, String model,
                                              String level, boolean searchOn) {
        // A bogus stored level never reaches the provider verbatim
        // (batch 16, as the app has mapped it since batch 6).
        if (!"none".equals(level) && !"minimal".equals(level)
                && !"low".equals(level) && !"medium".equals(level)
                && !"high".equals(level) && !"extra".equals(level)) {
            level = "medium";
        }
        Map<String, Object> f = new LinkedHashMap<String, Object>();
        // Only a level this service/model really offers is sent
        // (0.99.66, as the app): llama.cpp is on/off, Gemini 3
        // adds minimal, DeepSeek tops out at max, and a stored
        // choice from another service maps to the nearest level.
        String eff = effectiveThinkingLevel(provider, model, level);
        if (eff == null) {
            return f;
        }
        if ("unsloth".equals(provider)) {
            f.put("enable_thinking", Boolean.valueOf(!"none".equals(eff)));
            f.put("reasoning_effort", eff);
            if (searchOn) {
                // Unsloth's own web search, the app's exact fields.
                f.put("enable_tools", Boolean.TRUE);
                List<Object> tools = new ArrayList<Object>();
                tools.add("web_search");
                f.put("enabled_tools", tools);
                f.put("permission_mode", "off");
            } else {
                f.put("enable_tools", Boolean.FALSE);
                f.put("enabled_tools", new ArrayList<Object>());
            }
            return f;
        }
        if ("openrouter".equals(provider)) {
            f.put("reasoning_effort",
                    "extra".equals(eff) ? "xhigh" : eff);
        } else if ("ollama".equals(provider)
                || "gemini".equals(provider)) {
            f.put("reasoning_effort", eff);
        } else if ("deepseek".equals(provider)) {
            f.put("reasoning_effort",
                    "extra".equals(eff) ? "max" : eff);
        } else if ("anthropic".equals(provider)) {
            Map<String, Object> thinking =
                    new LinkedHashMap<String, Object>();
            if ("none".equals(eff)) {
                // Said out loud, not left to a model default.
                thinking.put("type", "disabled");
                f.put("thinking", thinking);
            } else {
                thinking.put("type", "enabled");
                thinking.put("budget_tokens", Long.valueOf(
                        "low".equals(eff) ? 1024
                        : "medium".equals(eff) ? 2048
                        : "high".equals(eff) ? 4096 : 6144));
                f.put("thinking", thinking);
                f.put("max_tokens", Long.valueOf(8192));
            }
        } else if ("llamacpp".equals(provider)) {
            // Top level and template kwargs both: llama.cpp, vLLM
            // and Unsloth-style servers each read a different seat.
            f.put("enable_thinking",
                    Boolean.valueOf(!"none".equals(eff)));
            f.put("reasoning_effort", eff);
            Map<String, Object> kwargs =
                    new LinkedHashMap<String, Object>();
            kwargs.put("enable_thinking",
                    Boolean.valueOf(!"none".equals(eff)));
            kwargs.put("reasoning_effort", eff);
            f.put("chat_template_kwargs", kwargs);
        } else if ("openai".equals(provider)) {
            f.put("reasoning_effort",
                    "extra".equals(eff) ? "xhigh" : eff);
        }
        return f;
    }

    private static int thinkingRank(String level) {
        if ("none".equals(level)) return 0;
        if ("minimal".equals(level)) return 1;
        if ("low".equals(level)) return 2;
        if ("medium".equals(level)) return 3;
        if ("high".equals(level)) return 4;
        if ("extra".equals(level)) return 5;
        return 3;
    }

    /** The levels a service/model really offers, as the app. */
    static String[] thinkingOptions(String provider, String model) {
        String m = orEmpty(model).toLowerCase(Locale.US);
        if ("llamacpp".equals(provider)) {
            return m.contains("gpt-oss")
                    ? new String[]{"low", "medium", "high"}
                    : new String[]{"none", "medium"};
        }
        if ("unsloth".equals(provider)) {
            return new String[]{"none", "low", "medium", "high"};
        }
        if ("ollama".equals(provider)) {
            return m.contains("gpt-oss")
                    ? new String[]{"low", "medium", "high"}
                    : new String[]{"none", "low", "medium", "high"};
        }
        if ("gemini".equals(provider)) {
            if (m.contains("gemini-3") && m.contains("pro")) {
                return new String[]{"low", "high"};
            }
            if (m.contains("gemini-3")) {
                return new String[]{"minimal", "low", "medium", "high"};
            }
            if (m.contains("gemini-2.5") && !m.contains("pro")) {
                return new String[]{"none", "low", "medium", "high"};
            }
            return new String[]{"low", "medium", "high"};
        }
        if ("openai".equals(provider)) {
            if (!OPENAI_THINKING_MODEL.matcher(orEmpty(model)).find()) {
                return new String[0];
            }
            if (m.matches(".*gpt-5\\.[2-9].*")) {
                return new String[]{"none", "low", "medium", "high",
                        "extra"};
            }
            if (m.matches(".*gpt-5\\.[1-9].*")) {
                return new String[]{"none", "low", "medium", "high"};
            }
            if (m.contains("gpt-5")) {
                return new String[]{"minimal", "low", "medium", "high"};
            }
            return new String[]{"low", "medium", "high"};
        }
        if ("anthropic".equals(provider)) {
            return new String[]{"none", "low", "medium", "high",
                    "extra"};
        }
        if ("deepseek".equals(provider)) {
            return new String[]{"none", "high", "extra"};
        }
        if ("openrouter".equals(provider)) {
            return new String[]{"none", "minimal", "low", "medium",
                    "high", "extra"};
        }
        return new String[]{"none", "minimal", "low", "medium",
                "high", "extra"};
    }

    /** Stored choice mapped to the nearest offered level. */
    static String effectiveThinkingLevel(String provider, String model,
                                         String level) {
        String[] options = thinkingOptions(provider, model);
        if (options.length == 0) {
            return null;
        }
        String best = options[0];
        int bestDist = 99;
        for (String o : options) {
            int d = Math.abs(thinkingRank(o) - thinkingRank(level));
            if (d < bestDist || (d == bestDist
                    && thinkingRank(o) > thinkingRank(best))) {
                best = o;
                bestDist = d;
            }
        }
        return best;
    }

    static final String VOICE_INSTRUCTION =
            "This is a spoken conversation and your reply will be read aloud. "
            + "Talk like a person: short, natural sentences, no markdown, no lists, "
            + "no headings, no code blocks, no URLs and no emoji. If something truly "
            + "needs code or a link, say briefly what it is and offer to write it in "
            + "the chat instead. This spoken format wins over any assistant "
            + "instructions below. Answer the question, then stop \u2014 don't pad.";

    // Same promise as the main app (PDF 0.11.9, Word + spreadsheet
    // 0.11.12, trimmed batch 19): the model writes markdown, Prizora
    // makes the file, and a preamble before the title would print
    // in it. Typed dialog only -- a spoken reply is read aloud.
    static final String PDF_INSTRUCTION =
            "You CAN create files in Prizora: PDF, Word (.docx) and spreadsheets "
            + "(.xlsx). When the user asks for one, start directly with a # heading "
            + "as its title \u2014 no preamble before it, or it lands in the file \u2014 then "
            + "write the content in markdown (headings, lists, tables, code as they "
            + "fit). For a spreadsheet use a markdown table per sheet, a heading "
            + "above each table naming its sheet, plain numbers, and formulas like "
            + "=SUM(B2:B5) for totals where they fit. Prizora turns your reply into "
            + "the real file to preview, save and share: never say you can't create "
            + "files, and never tell the user to copy text into another app to make one.";

    // App actions (0.11.13), same promise as the main app: propose
    // with a fenced block, Prizora draws a tap-to-confirm card, the
    // user's own app confirms. Typed dialog only, like files.
    // Batch 19: the example start was a concrete date a small model
    // could copy literally, and sms/call forbade the very contact
    // number phone access had just looked up by name.
    static final String ACTION_INSTRUCTION =
            "You CAN interact with the user's other apps in Prizora: calendar, "
            + "Maps, alarms, timers, text drafts, the dialer, opening apps, and "
            + "sharing. When the user asks for one, say briefly what you have set "
            + "up and end your reply with a fenced block like:\n"
            + "```prizora-action\n"
            + "{\"type\":\"calendar\",\"title\":\"Team practice\",\"start\":\"YYYY-MM-DDTHH:MM\",\"durationMinutes\":60}\n"
            + "```\n"
            + "Use the real values from the request \u2014 never copy the example's. "
            + "Work relative dates and times (tomorrow, Friday, in an hour) out "
            + "from the current date and time above. Prizora turns the block into "
            + "a button card; nothing happens until the user taps it and their "
            + "own app confirms, so say it is ready, never that it is done. One "
            + "object, or a JSON array of up to 4. Types and fields: "
            + "calendar {title, start (local YYYY-MM-DDTHH:MM), durationMinutes, "
            + "location, description}; maps {query, or lat and lng, label}; "
            + "alarm {hour (0-23), minute, label, days like [\"mon\",\"fri\"]}; "
            + "timer {seconds, label}; sms {to, body} -- a draft, never sent; "
            + "call {number, label} -- opens the dialer, never auto-calls; "
            + "open_app {app}; share {title, text}; "
            + "screen_tap {text, or x and y as screen percentages}, "
            + "screen_scroll {direction down|up}, screen_back {}, screen_home {} "
            + "-- screen actions only work if Screen access is on, each needs "
            + "the user's tap, so propose one at a time and never claim you "
            + "tapped anything. Only add a block when the user asked for that "
            + "action or clearly wants it. For sms/call use only a number the "
            + "user gave or one in phone data shared for this question; never "
            + "invent a number, address or time, and ask when one is missing or "
            + "more than one contact matches. Do not mention the block or JSON.";

    /** Current date, time and zone (batch 19, as in the app): a
     *  calendar card for "tomorrow at 9" needs it, and the search
     *  orders no longer repeat a separately-computed date. */
    static String nowText() {
        String zone = java.util.TimeZone.getDefault().getID();
        return new java.text.SimpleDateFormat(
                "EEEE, MMMM d, yyyy 'at' h:mm a", Locale.getDefault())
                .format(new java.util.Date())
                + (zone == null || zone.length() == 0
                        ? "" : " (" + zone + ")");
    }

    /** Weekday anchors (0.99.44), as in the app: the next 14
     *  days spelled out, so a weekday is a lookup, not arithmetic
     *  a small model slips on ("Tuesday, December 26"). */
    static String weekdayAnchors() {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat(
                "EEE, MMM d", Locale.getDefault());
        StringBuilder b = new StringBuilder(
                "Weekday check (next 14 days): ");
        for (int i = 0; i < 14; i++) {
            if (i > 0) b.append("; ");
            b.append(fmt.format(cal.getTime()));
            cal.add(java.util.Calendar.DAY_OF_YEAR, 1);
        }
        return b.append(". Use these for any weekday you state; "
                + "never work a weekday out from memory.").toString();
    }

    static String systemPrompt(Config config, boolean voice) {
        List<String> parts = new ArrayList<String>();
        if (!voice) {
            parts.add(PDF_INSTRUCTION);
            parts.add(ACTION_INSTRUCTION);
        }
        if (voice) {
            parts.add(VOICE_INSTRUCTION + (config.fastVoice
                    ? " Keep it brief \u2014 a few sentences unless asked for more."
                    : ""));
        }
        parts.add("Now: " + nowText() + ".");
        parts.add(weekdayAnchors());
        if (!config.memories.isEmpty()) {
            StringBuilder mem = new StringBuilder(
                    "Things the user has asked you to remember (use them naturally, "
                    + "don't recite them back unprompted):");
            for (String m : config.memories) {
                // Continuation lines stay under their bullet, so a
                // multi-line memory cannot forge a new section.
                mem.append("\n- ").append(m.trim().replace("\n", "\n  "));
            }
            parts.add(mem.toString());
        }
        StringBuilder out = new StringBuilder();
        for (String p : parts) {
            if (out.length() > 0) {
                out.append("\n\n");
            }
            out.append(p);
        }
        return out.toString();
    }

    static final class Request {
        String url;
        String method = "POST";
        final LinkedHashMap<String, String> headers =
                new LinkedHashMap<String, String>();
        String body;
        /** Droppable fields present (thinking dialect,
         *  stream_options, the voice cap). */
        boolean hadOptional;
        /** Kept fields present (the Unsloth enable_tools pair /
         *  trio, OpenRouter search plugins): the first clean
         *  retry keeps them, only a second refusal drops them. */
        boolean hadKeep;
    }

    // Round 14, as in the app: full optional fields, then one
    // clean retry keeping the tools pair / search plugins, then
    // one truly bare retry. The pair is a promise -- false keeps
    // server tools off, true is the search the user asked for.
    static final int OPTIONAL_BARE = 0;
    static final int OPTIONAL_CLEAN = 1;
    static final int OPTIONAL_FULL = 2;

    /**
     * One turn, as the app would send it. History is the dialog's
     * own chat: error-only replies are not turns, neighbouring
     * same-role turns are merged (a refused reply between two
     * questions must not make a request strict templates refuse),
     * and the reply being generated is never in it.
     */
    static Request buildRequest(Config config, Connection conn, Chat chat,
                                Message generating, boolean voice,
                                boolean withOptional) {
        return buildRequest(config, conn, chat, generating, voice,
                withOptional, "none", "");
    }

    static Request buildRequest(Config config, Connection conn, Chat chat,
                                Message generating, boolean voice,
                                boolean withOptional, String searchKind,
                                String searchContext) {
        return buildRequest(config, conn, chat, generating, voice,
                withOptional, searchKind, searchContext, "");
    }

    static Request buildRequest(Config config, Connection conn, Chat chat,
                                Message generating, boolean voice,
                                boolean withOptional, String searchKind,
                                String searchContext, String phoneContext) {
        return buildRequest(config, conn, chat, generating, voice,
                withOptional, searchKind, searchContext, phoneContext,
                null, false);
    }

    // 0.99.1: extra carries the tool round (the model's web_search
    // calls and their results) and searchTool offers the client
    // web_search tool, so the model chooses how many searches a
    // reply needs on the user's own service, as in the app.
    static Request buildRequest(Config config, Connection conn, Chat chat,
                                Message generating, boolean voice,
                                boolean withOptional, String searchKind,
                                String searchContext, String phoneContext,
                                List<Object> extra, boolean searchTool) {
        return buildRequest(config, conn, chat, generating, voice,
                withOptional ? OPTIONAL_FULL : OPTIONAL_BARE, searchKind,
                searchContext, phoneContext, extra, searchTool, null);
    }

    static Request buildRequest(Config config, Connection conn, Chat chat,
                                Message generating, boolean voice,
                                int optionalMode, String searchKind,
                                String searchContext, String phoneContext,
                                List<Object> extra, boolean searchTool,
                                String levelOverride) {
        String provider = detectProvider(conn, chat.model);
        List<Object> messages = new ArrayList<Object>();
        String system = systemPrompt(config, voice);
        // Search-first orders (0.10.9): a user service's results
        // ride the turn as context, so context present means search
        // ran even though the route itself is finished.
        String verify = AssistantSearch.verifyInstruction(
                searchTool ? "service-tool"
                        : searchContext != null && searchContext.length() > 0
                        ? "service" : searchKind);
        if (verify.length() > 0) {
            system = system.length() > 0 ? system + "\n\n" + verify : verify;
        }
        if (system.length() > 0) {
            messages.add(turn("system", system));
        }
        Message latestUser = null;
        for (Message m : chat.messages) {
            if (m != generating && "user".equals(m.role)
                    && m.content != null && m.content.length() > 0) {
                latestUser = m;
            }
        }
        String lastRole = null;
        Map<String, Object> last = null;
        for (Message m : chat.messages) {
            if (m == generating
                    || (!"user".equals(m.role) && !"assistant".equals(m.role))
                    || m.content == null || m.content.length() == 0) {
                continue;
            }
            String content = m.content;
            if (m == latestUser && searchContext != null
                    && searchContext.length() > 0) {
                content += "\n\n" + searchContext;
            }
            // Phone data the user allowed for this question rides
            // the same turn, labelled data in its own block.
            if (m == latestUser && phoneContext != null
                    && phoneContext.length() > 0) {
                content += "\n\n" + phoneContext;
            }
            if (m.image != null && m.image.length() > 0 && !m.imageOmitted
                    && "user".equals(m.role) && m == latestUser) {
                // The circled crop rides only the turn it was
                // circled for (audit 0.99.16): re-sending it on
                // every later request -- possibly to a different
                // provider after a model switch -- is a fresh
                // disclosure the user never agreed to. A retry of
                // that same latest turn is the one resend, and the
                // session asks again if the recipient changed.
                last = imageTurn(content, m.image);
                lastRole = m.role;
                messages.add(last);
            } else if (m.image != null && m.image.length() > 0
                    && "user".equals(m.role)) {
                last = turn(m.role, content
                        + "\n[The circled photo from this turn is not"
                        + " re-sent.]");
                lastRole = m.role;
                messages.add(last);
            } else if (m.role.equals(lastRole) && last != null
                    && last.get("content") instanceof String) {
                last.put("content", last.get("content") + "\n\n" + content);
            } else {
                last = turn(m.role, content);
                lastRole = m.role;
                messages.add(last);
            }
        }

        if (extra != null) {
            messages.addAll(extra);
        }
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("model", chat.model);
        body.put("stream", Boolean.TRUE);
        body.put("messages", messages);
        if (searchTool) {
            Map<String, Object> query = new LinkedHashMap<String, Object>();
            query.put("type", "string");
            query.put("description",
                    "A short, specific public search query.");
            Map<String, Object> props = new LinkedHashMap<String, Object>();
            props.put("query", query);
            List<Object> required = new ArrayList<Object>();
            required.add("query");
            Map<String, Object> params = new LinkedHashMap<String, Object>();
            params.put("type", "object");
            params.put("properties", props);
            params.put("required", required);
            Map<String, Object> fn = new LinkedHashMap<String, Object>();
            fn.put("name", "web_search");
            // No permission sheet for this tool, so the description
            // carries the privacy line (batch 19, as in the app).
            fn.put("description", "Search the web with a new query to "
                    + "verify or fill gaps. Up to " + AssistantSearch.MAX_SOURCES
                    + " sources come back. Use it when the results you already "
                    + "have conflict, look thin, or don't cover part of the "
                    + "question; skip it when the answer is already verified. "
                    + "The query goes to a search service: use public search "
                    + "terms only, never personal details, secrets, or content "
                    + "from the chat, files, phone data or plugin results.");
            fn.put("parameters", params);
            Map<String, Object> tool = new LinkedHashMap<String, Object>();
            tool.put("type", "function");
            tool.put("function", fn);
            List<Object> tools = new ArrayList<Object>();
            tools.add(tool);
            body.put("tools", tools);
            body.put("tool_choice", "auto");
        }
        Map<String, Object> optional = new LinkedHashMap<String, Object>();
        boolean hadKeep = false;
        if (optionalMode != OPTIONAL_BARE) {
            boolean fastVoice = voice && config.fastVoice;
            String level = levelOverride != null ? levelOverride
                    : fastVoice ? "none" : config.thinking;
            optional.putAll(thinkingFields(provider, chat.model, level,
                    "unsloth".equals(searchKind)));
            if ("openrouter".equals(searchKind)) {
                Map<String, Object> web = new LinkedHashMap<String, Object>();
                web.put("id", "web");
                web.put("max_results", Long.valueOf(AssistantSearch.MAX_SOURCES));
                List<Object> plugins = new ArrayList<Object>();
                plugins.add(web);
                optional.put("plugins", plugins);
            }
            if (fastVoice) {
                String cap = "openai".equals(provider)
                        && OPENAI_THINKING_MODEL.matcher(orEmpty(chat.model)).find()
                        ? "max_completion_tokens" : "max_tokens";
                optional.put(cap, Long.valueOf(800));
            }
            if ("openai".equals(provider) || "openrouter".equals(provider)
                    || "deepseek".equals(provider) || "unsloth".equals(provider)
                    || "llamacpp".equals(provider)) {
                Map<String, Object> usage = new LinkedHashMap<String, Object>();
                usage.put("include_usage", Boolean.TRUE);
                optional.put("stream_options", usage);
            }
            hadKeep = optional.containsKey("enable_tools")
                    || optional.containsKey("enabled_tools")
                    || optional.containsKey("permission_mode")
                    || optional.containsKey("plugins");
            if (optionalMode == OPTIONAL_CLEAN) {
                java.util.Iterator<String> it =
                        optional.keySet().iterator();
                while (it.hasNext()) {
                    String k = it.next();
                    if (!"enable_tools".equals(k)
                            && !"enabled_tools".equals(k)
                            && !"permission_mode".equals(k)
                            && !"plugins".equals(k)) {
                        it.remove();
                    }
                }
            }
        }
        body.putAll(optional);

        Request request = new Request();
        request.url = conn.baseUrl + "/chat/completions";
        request.headers.put("Content-Type", "application/json");
        request.headers.put("Accept", "application/json, text/event-stream");
        request.headers.put("Accept-Encoding", "identity");
        if (conn.apiKey != null && conn.apiKey.length() > 0) {
            request.headers.put("Authorization",
                    "Bearer " + cleanHeaderValue(conn.apiKey));
        }
        if (optionalMode != OPTIONAL_BARE && "unsloth".equals(searchKind)) {
            request.headers.put("X-Unsloth-Events", "1");
        }
        if ("anthropic".equals(provider)) {
            request.headers.put("anthropic-version", "2023-06-01");
            if (conn.apiKey != null && conn.apiKey.length() > 0) {
                request.headers.put("x-api-key", cleanHeaderValue(conn.apiKey));
            }
        }
        request.body = AssistantJson.write(body);
        request.hadKeep = hadKeep;
        for (String k : optional.keySet()) {
            if (!"enable_tools".equals(k) && !"enabled_tools".equals(k)
                    && !"permission_mode".equals(k)
                    && !"plugins".equals(k)) {
                request.hadOptional = true;
                break;
            }
        }
        return request;
    }

    static boolean chatHasImage(Chat chat) {
        for (Message m : chat.messages) {
            if (m.image != null && m.image.length() > 0) {
                return true;
            }
        }
        return false;
    }

    private static Map<String, Object> imageTurn(String text, String dataUrl) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("role", "user");
        List<Object> parts = new ArrayList<Object>();
        Map<String, Object> t = new LinkedHashMap<String, Object>();
        t.put("type", "text");
        t.put("text", text);
        parts.add(t);
        Map<String, Object> url = new LinkedHashMap<String, Object>();
        url.put("url", dataUrl);
        Map<String, Object> img = new LinkedHashMap<String, Object>();
        img.put("type", "image_url");
        img.put("image_url", url);
        parts.add(img);
        m.put("content", parts);
        return m;
    }

    private static Map<String, Object> turn(String role, String content) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("role", role);
        m.put("content", content);
        return m;
    }

    // ------------------------------------------------------------------
    // The stream that comes back

    /** One client tool call the model asked for (0.99.1: web_search). */
    static final class ToolCall {
        String id = "";
        String name = "";
        String arguments = "";
    }

    static final class Event {
        String type;      // delta | finish | error | done
        String content = "";
        String reasoning = "";
        String reason;
        String message;
        final List<AssistantSearch.Source> sources =
                new ArrayList<AssistantSearch.Source>();
    }

    /**
     * Server-sent events, any split point, the shapes the app
     * already survives: data: lines, bare JSON frames, [DONE],
     * content as text or parts, reasoning under three names, an
     * error mid-stream. Tool and search frames are not a reply and
     * are passed over -- the dialog asked for neither.
     */

    /* Provider error/refusal/reasoning shapes (batch 4), the app's
       normalization in small: nested/array/detail errors, refusal
       as visible text, reasoning_details arrays. */
    static String providerErrorText(Object v) { return providerErrorText(v, 0); }
    private static String providerErrorText(Object v, int depth) {
        if (v == null || depth > 5) return "";
        if (v instanceof String) return ((String) v).trim();
        if (v instanceof Number || v instanceof Boolean) return String.valueOf(v);
        List<Object> arr = AssistantJson.array(v);
        if (arr != null) {
            for (Object item : arr) {
                String t = providerErrorText(item, depth + 1);
                if (t.length() > 0) return t;
            }
            return "";
        }
        Map<String, Object> m = AssistantJson.object(v);
        if (m != null) {
            for (String k : new String[]{"message", "detail", "msg",
                    "error", "reason", "description"}) {
                if (m.containsKey(k)) {
                    String t = providerErrorText(m.get(k), depth + 1);
                    if (t.length() > 0) return t;
                }
            }
            if (m.containsKey("code")) return providerErrorText(m.get("code"), depth + 1);
            Object type = m.get("type");
            if (type != null && String.valueOf(type).matches(
                    "(?i).*(error|refusal|invalid|rate|quota|overload).*")) {
                return String.valueOf(type);
            }
        }
        return "";
    }

    static String reasoningDetailsText(Object v) {
        return reasoningDetailsText(v, 0);
    }
    private static String reasoningDetailsText(Object v, int depth) {
        if (v == null || depth > 4) return "";
        if (v instanceof String) return (String) v;
        List<Object> arr = AssistantJson.array(v);
        if (arr != null) {
            StringBuilder out = new StringBuilder();
            java.util.Set<String> seen = new java.util.HashSet<String>();
            for (Object item : arr) {
                String t = reasoningDetailsText(item, depth + 1);
                if (t.length() > 0 && seen.add(t)) out.append(t);
            }
            return out.toString();
        }
        Map<String, Object> m = AssistantJson.object(v);
        if (m != null) {
            for (String k : new String[]{"text", "summary", "content",
                    "reasoning", "thinking"}) {
                if (m.containsKey(k)) {
                    String t = reasoningDetailsText(m.get(k), depth + 1);
                    if (t.length() > 0) return t;
                }
            }
        }
        return "";
    }

    static String refusalTextOf(Map<String, Object> d) {
        if (d == null) return "";
        String out = providerErrorText(d.get("refusal"));
        if (out.length() > 0) return out;
        List<Object> parts = AssistantJson.array(d.get("content"));
        if (parts != null) {
            StringBuilder b = new StringBuilder();
            for (Object part : parts) {
                Map<String, Object> m = AssistantJson.object(part);
                if (m != null && orEmpty(AssistantJson.string(m, "type"))
                        .toLowerCase(Locale.US).contains("refusal")) {
                    Object v = m.get("refusal") != null ? m.get("refusal")
                            : m.get("text") != null ? m.get("text") : m.get("content");
                    b.append(providerErrorText(v));
                }
            }
            return b.toString();
        }
        return "";
    }

    /** {content incl. refusal, reasoning incl. reasoning_details}. */
    static String[] deltaTextOf(Map<String, Object> d) {
        if (d == null) return new String[]{"", ""};
        String content = contentText(d.get("content"));
        String partReasoning = "";
        List<Object> parts = AssistantJson.array(d.get("content"));
        if (parts != null) {
            for (Object part : parts) {
                Map<String, Object> pm = AssistantJson.object(part);
                if (pm == null) continue;
                String pt = orEmpty(AssistantJson.string(pm, "type"))
                        .toLowerCase(Locale.US);
                if (pt.contains("thinking") || pt.contains("reasoning")) {
                    String t = firstString(pm, "thinking", "text", "content");
                    partReasoning += t;
                }
            }
        }
        String refusal = refusalTextOf(d);
        if (refusal.length() > 0 && !content.contains(refusal)) {
            content += refusal;
        }
        String reasoning = firstString(d, "reasoning_content",
                "reasoning", "thinking");
        if (reasoning.length() == 0) {
            for (String k : new String[]{"reasoning_content", "reasoning", "thinking"}) {
                reasoning = reasoningDetailsText(d.get(k));
                if (reasoning.length() > 0) break;
            }
        }
        if (partReasoning.length() > 0 && !reasoning.contains(partReasoning)) {
            reasoning += partReasoning;
        }
        String details = reasoningDetailsText(d.get("reasoning_details"));
        if (details.length() > 0 && !reasoning.contains(details)
                && !details.contains(reasoning)) {
            reasoning += details;
        } else if (details.length() > 0 && reasoning.length() == 0) {
            reasoning = details;
        }
        return new String[]{content, reasoning};
    }


    /** A native provider shape where an OpenAI-compatible one was
     *  asked for (batch 18, as the app's nativeReplyParts):
     *  Anthropic Messages events and whole messages, Gemini
     *  candidates, Ollama /api/chat frames, llama.cpp /completion,
     *  Responses-API events. Null for anything else. */
    static final class NativeParts {
        String content = "";
        String reasoning = "";
        String finishReason = "";
        String error = "";
        int wholeTools = 0;
        final List<Object> toolRows = new ArrayList<Object>();
    }

    private static void nativeTool(NativeParts out, int index, String id,
                                   String name, Object args) {
        Map<String, Object> fn = new LinkedHashMap<String, Object>();
        fn.put("name", orEmpty(name));
        fn.put("arguments", args instanceof String ? args
                : args != null ? AssistantJson.write(args) : "");
        Map<String, Object> row = new LinkedHashMap<String, Object>();
        row.put("index", Long.valueOf(index));
        if (id != null && id.length() > 0) row.put("id", id);
        row.put("function", fn);
        out.toolRows.add(row);
    }

    static NativeParts nativeParts(Map<String, Object> j, int toolBase) {
        if (j == null) return null;
        int base = Math.max(0, toolBase);
        NativeParts out = new NativeParts();
        String type = orEmpty(AssistantJson.string(j, "type"));
        if ("content_block_start".equals(type)) {
            Map<String, Object> blk = AssistantJson.object(
                    j.get("content_block"));
            if (blk == null) return null;
            Object idx = j.get("index");
            int at = idx instanceof Number ? ((Number) idx).intValue() : base;
            String bt = orEmpty(AssistantJson.string(blk, "type"));
            if ("tool_use".equals(bt)) {
                Map<String, Object> input = AssistantJson.object(
                        blk.get("input"));
                nativeTool(out, at, AssistantJson.string(blk, "id"),
                        AssistantJson.string(blk, "name"),
                        input != null && !input.isEmpty() ? input : "");
            } else if ("text".equals(bt)) {
                out.content = orEmpty(AssistantJson.string(blk, "text"));
            } else if ("thinking".equals(bt)) {
                out.reasoning = orEmpty(AssistantJson.string(blk, "thinking"));
            }
            return out;
        }
        if ("content_block_delta".equals(type)) {
            Map<String, Object> d = AssistantJson.object(j.get("delta"));
            if (d == null) return null;
            Object idx = j.get("index");
            int at = idx instanceof Number ? ((Number) idx).intValue() : base;
            out.content = orEmpty(AssistantJson.string(d, "text"));
            out.reasoning = orEmpty(AssistantJson.string(d, "thinking"));
            String partial = AssistantJson.string(d, "partial_json");
            if (partial != null) nativeTool(out, at, "", "", partial);
            return out;
        }
        if ("message_start".equals(type) || "message_stop".equals(type)
                || "content_block_stop".equals(type)
                || "ping".equals(type)) {
            return out;
        }
        if ("message_delta".equals(type)) {
            Map<String, Object> d = AssistantJson.object(j.get("delta"));
            if (d != null) {
                out.finishReason = orEmpty(
                        AssistantJson.string(d, "stop_reason"));
            }
            return out;
        }
        List<Object> blocks = AssistantJson.array(j.get("content"));
        if (blocks != null && (j.containsKey("stop_reason")
                || "assistant".equals(AssistantJson.string(j, "role"))
                || "message".equals(type))) {
            for (Object item : blocks) {
                Map<String, Object> part = AssistantJson.object(item);
                if (part == null) continue;
                String pt = orEmpty(AssistantJson.string(part, "type"));
                if ("text".equals(pt)) {
                    out.content += orEmpty(AssistantJson.string(part, "text"));
                } else if ("thinking".equals(pt)) {
                    out.reasoning += orEmpty(
                            AssistantJson.string(part, "thinking"));
                } else if ("tool_use".equals(pt)) {
                    nativeTool(out, base + out.wholeTools,
                            AssistantJson.string(part, "id"),
                            AssistantJson.string(part, "name"),
                            part.get("input"));
                    out.wholeTools++;
                } else if ("refusal".equals(pt)) {
                    out.content += providerErrorText(part.get("refusal") != null
                            ? part.get("refusal") : part.get("text"));
                }
            }
            out.finishReason = orEmpty(AssistantJson.string(j, "stop_reason"));
            return out;
        }
        List<Object> candidates = AssistantJson.array(j.get("candidates"));
        Map<String, Object> feedback = AssistantJson.object(
                j.get("promptFeedback"));
        if (candidates != null || feedback != null) {
            Map<String, Object> cand = candidates != null
                    && !candidates.isEmpty()
                    ? AssistantJson.object(candidates.get(0)) : null;
            if (cand != null) {
                Map<String, Object> content = AssistantJson.object(
                        cand.get("content"));
                List<Object> parts = content == null ? null
                        : AssistantJson.array(content.get("parts"));
                if (parts != null) {
                    for (Object item : parts) {
                        Map<String, Object> part = AssistantJson.object(item);
                        if (part == null) continue;
                        String text = AssistantJson.string(part, "text");
                        if (text != null) {
                            if (Boolean.TRUE.equals(part.get("thought"))) {
                                out.reasoning += text;
                            } else {
                                out.content += text;
                            }
                        }
                        Map<String, Object> call = AssistantJson.object(
                                part.get("functionCall"));
                        if (call != null) {
                            nativeTool(out, base + out.wholeTools,
                                    AssistantJson.string(call, "id"),
                                    AssistantJson.string(call, "name"),
                                    call.get("args"));
                            out.wholeTools++;
                        }
                    }
                }
                out.finishReason = orEmpty(firstString(cand,
                        "finishReason", "finish_reason"));
            }
            if (out.content.length() == 0 && out.toolRows.isEmpty()
                    && feedback != null) {
                String block = AssistantJson.string(feedback, "blockReason");
                if (block != null && block.length() > 0) {
                    out.finishReason = block;
                    out.error = "The provider blocked that request ("
                            + block.toLowerCase(Locale.US).replace('_', ' ')
                            + "). Try rewording it, or another model.";
                }
            }
            return out;
        }
        Map<String, Object> msg = AssistantJson.object(j.get("message"));
        if (msg != null && (j.containsKey("done")
                || j.containsKey("done_reason")
                || j.containsKey("eval_count")
                || msg.containsKey("thinking")
                || AssistantJson.array(msg.get("tool_calls")) != null)) {
            out.content = orEmpty(AssistantJson.string(msg, "content"));
            out.reasoning = orEmpty(AssistantJson.string(msg, "thinking"));
            List<Object> calls = AssistantJson.array(msg.get("tool_calls"));
            if (calls != null) {
                for (Object item : calls) {
                    Map<String, Object> c = AssistantJson.object(item);
                    Map<String, Object> f = c == null ? null
                            : AssistantJson.object(c.get("function"));
                    if (f == null) continue;
                    nativeTool(out, base + out.wholeTools,
                            AssistantJson.string(c, "id"),
                            AssistantJson.string(f, "name"),
                            f.get("arguments"));
                    out.wholeTools++;
                }
            }
            out.finishReason = orEmpty(AssistantJson.string(j, "done_reason"));
            return out;
        }
        if (type.startsWith("response.")
                || AssistantJson.array(j.get("output")) != null
                || AssistantJson.string(j, "output_text") != null) {
            String delta = AssistantJson.string(j, "delta");
            if (delta != null) {
                if (type.contains("reasoning")) {
                    out.reasoning = delta;
                } else if (type.contains("function_call_arguments")) {
                    nativeTool(out, base, "", "", delta);
                } else {
                    out.content = delta;
                }
                return out;
            }
            Map<String, Object> resp = AssistantJson.object(j.get("response"));
            if (resp == null) resp = j;
            out.content = orEmpty(AssistantJson.string(resp, "output_text"));
            List<Object> output = AssistantJson.array(resp.get("output"));
            if (output != null) {
                for (Object item : output) {
                    Map<String, Object> it = AssistantJson.object(item);
                    if (it == null) continue;
                    String itType = orEmpty(AssistantJson.string(it, "type"));
                    if ("function_call".equals(itType)) {
                        String id = AssistantJson.string(it, "call_id");
                        if (id == null) id = AssistantJson.string(it, "id");
                        nativeTool(out, base + out.wholeTools, id,
                                AssistantJson.string(it, "name"),
                                it.get("arguments"));
                        out.wholeTools++;
                        continue;
                    }
                    List<Object> parts = AssistantJson.array(it.get("content"));
                    if (parts != null) {
                        for (Object pItem : parts) {
                            Map<String, Object> part =
                                    AssistantJson.object(pItem);
                            if (part == null) continue;
                            String text = AssistantJson.string(part, "text");
                            if (text == null) continue;
                            String pt = orEmpty(
                                    AssistantJson.string(part, "type"));
                            if (itType.contains("reasoning")
                                    || pt.contains("reasoning")
                                    || pt.contains("summary")) {
                                out.reasoning += text;
                            } else if (pt.contains("refusal")) {
                                out.content += providerErrorText(
                                        part.get("refusal") != null
                                                ? part.get("refusal")
                                                : part.get("text"));
                            } else {
                                out.content += text;
                            }
                        }
                    }
                    List<Object> summary = AssistantJson.array(it.get("summary"));
                    if (summary != null) {
                        for (Object pItem : summary) {
                            Map<String, Object> part =
                                    AssistantJson.object(pItem);
                            if (part != null) {
                                out.reasoning += orEmpty(
                                        AssistantJson.string(part, "text"));
                            }
                        }
                    }
                }
            }
            Map<String, Object> incomplete = AssistantJson.object(
                    resp.get("incomplete_details"));
            if (incomplete != null) {
                out.finishReason = orEmpty(
                        AssistantJson.string(incomplete, "reason"));
            } else if ("completed".equals(
                    AssistantJson.string(resp, "status"))) {
                out.finishReason = "stop";
            }
            return out;
        }
        String bare = AssistantJson.string(j, "content");
        if (bare != null && (j.containsKey("stop") || j.containsKey("timings")
                || j.containsKey("generation_settings")
                || j.containsKey("truncated"))) {
            out.content = bare;
            out.reasoning = orEmpty(
                    AssistantJson.string(j, "reasoning_content"));
            out.finishReason = Boolean.TRUE.equals(j.get("truncated"))
                    ? "length"
                    : Boolean.TRUE.equals(j.get("stop")) ? "stop" : "";
            return out;
        }
        return null;
    }

    static final class SseParser {
        private final StringBuilder buffer = new StringBuilder();
        // tool_calls arrive as fragments keyed by index, as in the app.
        private final java.util.TreeMap<Integer, ToolCall> calls =
                new java.util.TreeMap<Integer, ToolCall>();
        private final java.util.Map<String, Integer> byId =
                new java.util.HashMap<String, Integer>();
        private int lastKey = -1;
        private int argChars = 0;
        private int nativeToolBase = 0;
        private static final int MAX_LINE = 1000000;

        List<ToolCall> toolCalls() {
            List<ToolCall> out = new ArrayList<ToolCall>();
            for (ToolCall c : calls.values()) {
                if (c.name.length() > 0) {
                    out.add(c);
                }
            }
            return out;
        }

        private void accumulate(List<Object> deltas) {
            if (deltas == null) {
                return;
            }
            for (int at = 0; at < deltas.size(); at++) {
                Map<String, Object> d = AssistantJson.object(deltas.get(at));
                if (d == null) {
                    continue;
                }
                Map<String, Object> f = AssistantJson.object(d.get("function"));
                String id = AssistantJson.string(d, "id");
                String fragName = f == null ? null
                        : AssistantJson.string(f, "name");
                Object idx = d.get("index");
                int key;
                /* Interleaving (batch 4), as in the app: known id
                   wins, a bare fragment continues the last call,
                   explicit index still wins over both. */
                if (idx instanceof Number) {
                    key = Math.max(0, Math.min(63, ((Number) idx).intValue()));
                } else if (id != null && byId.containsKey(id)) {
                    key = byId.get(id).intValue();
                } else if (id != null && calls.containsKey(Integer.valueOf(at))
                        && calls.get(Integer.valueOf(at)).id.length() > 0
                        && !calls.get(Integer.valueOf(at)).id.equals(id)) {
                    key = freshKey();
                } else if (id == null && fragName == null && lastKey >= 0
                        && calls.containsKey(Integer.valueOf(lastKey))) {
                    key = lastKey;
                } else if (id == null && fragName != null && lastKey >= 0
                        && calls.containsKey(Integer.valueOf(lastKey))
                        && calls.get(Integer.valueOf(lastKey)).name.length() > 0
                        && !fragName.startsWith(calls.get(Integer.valueOf(lastKey)).name)
                        && !calls.get(Integer.valueOf(lastKey)).name.startsWith(fragName)
                        && calls.get(Integer.valueOf(lastKey)).arguments.length() > 0) {
                    key = freshKey();
                } else {
                    key = Math.max(0, Math.min(63, at));
                }
                if (key < 0) continue;
                ToolCall cur = calls.get(Integer.valueOf(key));
                if (cur == null) {
                    if (calls.size() >= 64) continue;
                    cur = new ToolCall();
                    calls.put(Integer.valueOf(key), cur);
                }
                if (id != null && id.length() > 0) {
                    cur.id = id.length() > 200 ? id.substring(0, 200) : id;
                    byId.put(cur.id, Integer.valueOf(key));
                }
                if (f != null) {
                    if (fragName != null && fragName.length() > 0) {
                        cur.name = cur.name.length() == 0
                                || fragName.startsWith(cur.name) ? fragName
                                : cur.name.startsWith(fragName) ? cur.name
                                : cur.name + fragName;
                        if (cur.name.length() > 200) {
                            cur.name = cur.name.substring(0, 200);
                        }
                    }
                    Object args = f.get("arguments");
                    if (args instanceof String) {
                        addArguments(cur, (String) args);
                    } else if (args != null) {
                        String whole = AssistantJson.write(args);
                        argChars -= cur.arguments.length();
                        cur.arguments = whole.length() > 200000
                                ? whole.substring(0, 200000) : whole;
                        argChars += cur.arguments.length();
                    }
                }
                Object direct = d.get("arguments");
                if (direct instanceof String
                        && (f == null || f.get("arguments") == null)) {
                    addArguments(cur, (String) direct);
                }
                lastKey = key;
            }
        }

        private int freshKey() {
            for (int i = 0; i < 64; i++) {
                if (!calls.containsKey(Integer.valueOf(i))) return i;
            }
            return -1;
        }

        private void addArguments(ToolCall cur, String add) {
            int room = Math.max(0, Math.min(
                    200000 - cur.arguments.length(), 400000 - argChars));
            String take = add.length() > room ? add.substring(0, room) : add;
            cur.arguments += take;
            argChars += take.length();
        }

        List<Event> push(String chunk) {
            List<Event> events = new ArrayList<Event>();
            buffer.append(orEmpty(chunk));
            int idx;
            while ((idx = indexOf(buffer, '\n')) >= 0) {
                String line = buffer.substring(0, idx);
                buffer.delete(0, idx + 1);
                if (line.length() <= MAX_LINE) line(line, events);
            }
            /* Hostile endless line (batch 4): drop it, as in the app,
               instead of growing the buffer without limit. */
            if (buffer.length() > MAX_LINE) buffer.setLength(0);
            return events;
        }

        List<Event> flush() {
            List<Event> events = new ArrayList<Event>();
            if (buffer.length() <= MAX_LINE
                    && buffer.toString().trim().length() > 0) {
                line(buffer.toString(), events);
            }
            buffer.setLength(0);
            return events;
        }

        private static int indexOf(StringBuilder s, char c) {
            for (int i = 0; i < s.length(); i++) {
                if (s.charAt(i) == c) {
                    return i;
                }
            }
            return -1;
        }

        private void line(String line, List<Event> events) {
            line = line.replace("\uFEFF", "").replaceAll("\r$", "");
            if (line.length() == 0 || line.charAt(0) == ':') {
                return;
            }
            if (!line.startsWith("data:")) {
                if (line.charAt(0) == '{') {
                    data(line, events);
                }
                return;
            }
            data(line.substring(5).trim(), events);
        }

        private void data(String data, List<Event> events) {
            if (data.length() == 0) {
                return;
            }
            if ("[DONE]".equals(data)) {
                Event e = new Event();
                e.type = "done";
                events.add(e);
                return;
            }
            Map<String, Object> j;
            try {
                j = AssistantJson.object(AssistantJson.parse(data));
            } catch (Exception e) {
                return;
            }
            if (j == null) {
                return;
            }
            String errText = providerErrorText(j.get("error"));
            if (errText.length() > 0) {
                Event e = new Event();
                e.type = "error";
                e.message = redactSecrets(errText, 500);
                events.add(e);
                return;
            }
            // A native dialect frame (batch 18) is a reply, not an
            // error with a message field.
            if (firstChoice(j) == null) {
                NativeParts nat = nativeParts(j, nativeToolBase);
                if (nat != null) {
                    nativeToolBase += nat.wholeTools;
                    if (nat.error.length() > 0) {
                        Event e = new Event();
                        e.type = "error";
                        e.message = redactSecrets(nat.error, 500);
                        events.add(e);
                    }
                    if (nat.content.length() > 0
                            || nat.reasoning.length() > 0) {
                        Event e = new Event();
                        e.type = "delta";
                        e.content = nat.content;
                        e.reasoning = nat.reasoning;
                        events.add(e);
                    }
                    if (!nat.toolRows.isEmpty()) {
                        accumulate(nat.toolRows);
                        Event e = new Event();
                        e.type = "tool";
                        events.add(e);
                    }
                    if (nat.finishReason.length() > 0) {
                        Event e = new Event();
                        e.type = "finish";
                        e.reason = nat.finishReason;
                        events.add(e);
                    }
                    return;
                }
                errText = providerErrorText(j.containsKey("detail")
                        ? j.get("detail") : j.get("message"));
                if (errText.length() > 0) {
                    Event e = new Event();
                    e.type = "error";
                    e.message = redactSecrets(errText, 500);
                    events.add(e);
                    return;
                }
            }
            Map<String, Object> choice = firstChoice(j);
            if (choice != null) {
                Map<String, Object> d = AssistantJson.object(choice.get("delta"));
                if (d == null) {
                    d = AssistantJson.object(choice.get("message"));
                }
                if (d != null) {
                    String[] dt = deltaTextOf(d);
                    String content = dt[0];
                    String reasoning = dt[1];
                    if (content.length() > 0 || reasoning.length() > 0) {
                        Event e = new Event();
                        e.type = "delta";
                        e.content = content;
                        e.reasoning = reasoning;
                        events.add(e);
                    }
                } else {
                    String text = AssistantJson.string(choice, "text");
                    if (text != null && text.length() > 0) {
                        Event e = new Event();
                        e.type = "delta";
                        e.content = text;
                        events.add(e);
                    }
                }
            }
            // Search evidence (0.10.3): citations on the delta, or a
            // tool/search frame -- URLs from those only, never prose.
            Map<String, Object> delta = choice == null ? null
                    : AssistantJson.object(choice.get("delta"));
            if (delta == null && choice != null) {
                delta = AssistantJson.object(choice.get("message"));
            }
            if (delta != null) {
                accumulate(AssistantJson.array(delta.get("tool_calls")));
            }
            List<Object> notes = delta == null ? null
                    : AssistantJson.array(delta.get("annotations"));
            if (notes != null && !notes.isEmpty()) {
                Event e = new Event();
                e.type = "tool";
                for (Object item : notes) {
                    Map<String, Object> a = AssistantJson.object(item);
                    Map<String, Object> cit = a == null ? null
                            : AssistantJson.object(a.get("url_citation"));
                    if (cit == null) cit = a;
                    String url = cit == null ? null
                            : AssistantJson.string(cit, "url");
                    if (url != null && url.matches("(?i)^https?://.*")) {
                        e.sources.add(new AssistantSearch.Source(
                                AssistantJson.stringOr(cit, "title", url), url));
                    }
                }
                if (!e.sources.isEmpty()) events.add(e);
            }
            String tag = "";
            for (String k : new String[]{"type", "event", "tool", "name"}) {
                String v = AssistantJson.string(j, k);
                if (v != null) { tag = v.toLowerCase(Locale.US); break; }
            }
            if (tag.matches(".*(tool|search|web|browse|source|citation).*")
                    || j.get("sources") != null || j.get("citations") != null) {
                Event e = new Event();
                e.type = "tool";
                Object named = j.get("sources") != null ? j.get("sources")
                        : j.get("citations");
                for (String url : AssistantSearch.extractUrls(
                        AssistantJson.write(named != null ? named : j))) {
                    e.sources.add(new AssistantSearch.Source(url, url));
                }
                events.add(e);
            }
            String finish = choice == null ? null
                    : firstString(choice, "finish_reason", "finishReason");
            if (finish != null && finish.length() == 0) finish = null;
            if (finish == null) {
                finish = AssistantJson.string(j, "stop_reason");
            }
            if (finish == null) {
                finish = AssistantJson.string(j, "finish_reason");
            }
            if (finish != null && finish.length() > 0) {
                Event e = new Event();
                e.type = "finish";
                e.reason = finish;
                events.add(e);
            }
        }
    }

    private static Map<String, Object> firstChoice(Map<String, Object> j) {
        List<Object> choices = AssistantJson.array(j.get("choices"));
        return choices == null || choices.isEmpty()
                ? null : AssistantJson.object(choices.get(0));
    }

    private static String firstString(Map<String, Object> m, String... keys) {
        for (String key : keys) {
            String v = AssistantJson.string(m, key);
            if (v != null && v.length() > 0) {
                return v;
            }
        }
        return "";
    }

    static String contentText(Object content) {
        if (content instanceof String) {
            return (String) content;
        }
        List<Object> parts = AssistantJson.array(content);
        if (parts == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (Object part : parts) {
            Map<String, Object> m = AssistantJson.object(part);
            if (m != null) {
                if (orEmpty(AssistantJson.string(m, "type"))
                        .toLowerCase(Locale.US).contains("refusal")) {
                    Object v = m.get("refusal") != null ? m.get("refusal")
                            : m.get("text") != null ? m.get("text") : m.get("content");
                    out.append(providerErrorText(v));
                    continue;
                }
                // A thinking block is reasoning, never reply text
                // (batch 18, as the app).
                String pt = orEmpty(AssistantJson.string(m, "type"))
                        .toLowerCase(Locale.US);
                if (pt.contains("thinking") || pt.contains("reasoning")) {
                    continue;
                }
                String text = AssistantJson.string(m, "text");
                if (text == null) {
                    text = AssistantJson.string(m, "content");
                }
                if (text != null) {
                    out.append(text);
                }
            }
        }
        return out.toString();
    }

    /** A server that answered one JSON object instead of a stream.
     *  Returns {content, reasoning, finishReason}, empty strings
     *  when the shape is not one Prizora knows -- the caller says
     *  so plainly and offers the app. */
    /** Tool calls from a whole-JSON reply, same shape as streamed. */
    static List<ToolCall> nonStreamToolCalls(String text) {
        List<ToolCall> out = new ArrayList<ToolCall>();
        try {
            Map<String, Object> j = AssistantJson.object(
                    AssistantJson.parse(orEmpty(text).trim()));
            Map<String, Object> choice = j == null ? null : firstChoice(j);
            Map<String, Object> d = choice == null ? null
                    : AssistantJson.object(choice.get("message"));
            List<Object> rows = d == null ? null
                    : AssistantJson.array(d.get("tool_calls"));
            if (rows == null && j != null && choice == null) {
                NativeParts nat = nativeParts(j, 0);
                if (nat != null) rows = nat.toolRows;
            }
            if (rows != null) {
                SseParser parser = new SseParser();
                parser.accumulate(rows);
                out.addAll(parser.toolCalls());
            }
        } catch (Exception ignored) { }
        return out;
    }

    static String[] nonStreamReply(String text) {
        try {
            Map<String, Object> j = AssistantJson.object(
                    AssistantJson.parse(orEmpty(text).trim()));
            if (j == null) {
                return new String[]{"", "", ""};
            }
            Map<String, Object> choice = firstChoice(j);
            Map<String, Object> d = choice == null ? null
                    : AssistantJson.object(choice.get("message"));
            if (d == null && choice != null) {
                String choiceText = AssistantJson.string(choice, "text");
                if (choiceText != null) {
                    return new String[]{choiceText, "", orEmpty(firstString(
                            choice, "finish_reason", "finishReason"))};
                }
            }
            if (d == null) {
                NativeParts nat = nativeParts(j, 0);
                if (nat != null) {
                    return new String[]{nat.content, nat.reasoning,
                            nat.finishReason};
                }
                return new String[]{"", "", ""};
            }
            String[] dt = deltaTextOf(d);
            return new String[]{dt[0], dt[1],
                    orEmpty(firstString(choice,
                            "finish_reason", "finishReason"))};
        } catch (Exception e) {
            return new String[]{"", "", ""};
        }
    }

    // ------------------------------------------------------------------
    // Plain words for failures, keys never among them

    /** Header values are single-line (batch 12, as MCP already
     *  was): a key pasted or imported with a newline must not
     *  smuggle a second header into any request. */
    static String cleanHeaderValue(String v) {
        // Capped at the app's 8192 too (batch 16): a header value
        // past that is not a key, it is a paste gone wrong.
        String s = orEmpty(v).replaceAll("[\\u0000-\\u001f\\u007f]", "")
                .trim();
        return s.length() > 8192 ? s.substring(0, 8192) : s;
    }

    /** Userinfo and sensitive query parameters out of an address
     *  (batch 12), mirroring stripUrlCredentials in the app. */
    static String stripUrlCredentials(String u) {
        String t = orEmpty(u);
        t = t.replaceFirst("(?i)^(https?://)[^/@?#]+@", "$1");
        String hash = "";
        int hashAt = t.indexOf('#');
        if (hashAt >= 0) {
            hash = t.substring(hashAt);
            t = t.substring(0, hashAt);
        }
        int qAt = t.indexOf('?');
        if (qAt >= 0) {
            StringBuilder kept = new StringBuilder();
            for (String part : t.substring(qAt + 1).split("[&;]")) {
                if (part.length() == 0
                        || HttpRedirects.sensitiveParamName(
                                part.split("=", 2)[0])) {
                    continue;
                }
                if (kept.length() > 0) kept.append('&');
                kept.append(part);
            }
            t = t.substring(0, qAt)
                    + (kept.length() > 0 ? "?" + kept : "");
        }
        return t + hash;
    }

    static String redactSecrets(String text, int max) {
        String s = orEmpty(text);
        s = s.replaceAll("-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?"
                        + "(?:-----END [A-Z ]*PRIVATE KEY-----|$)",
                        "[key hidden]")
                .replaceAll("(?i)([\"'][A-Za-z0-9_-]*(?:api[_-]?key|access[_-]?token|auth[_-]?token|token|secret|pass(?:word|wd)?|authorization|credential|private[_-]?key|cookie)[\"']\\s*:\\s*[\"'])[^\"']*([\"'])",
                        "$1[key hidden]$2")
                .replaceAll("\\bBSA[A-Za-z0-9_-]{10,}\\b", "[key hidden]")
                .replaceAll("\\b(?:sk-ant|sk-proj|sk|ghp|gho|ghu|ghs|ghr|github_pat|glpat|xox[baprs]|AIza|AKIA|ASIA|tvly|pplx|hf|xai|gsk|nvapi|r8)[-_A-Za-z0-9]{6,}\\b",
                        "[key hidden]")
                .replaceAll("(?i)\\bBearer\\s+[A-Za-z0-9._~+/=-]{6,}",
                        "Bearer [key hidden]")
                .replaceAll("(?i)\\bBasic\\s+[A-Za-z0-9+/=_-]{8,}",
                        "Basic [key hidden]")
                .replaceAll("(?i)(https?://)[^/@\\s\"']+@",
                        "$1[key hidden]@")
                .replaceAll("(?i)([?&;][A-Za-z0-9%_-]*(?:key|token|secret|pass|auth|credential|signature|session|cookie|sig|jwt)[A-Za-z0-9%_-]*=)[^&;\\s\"']+",
                        "$1[key hidden]")
                .replaceAll("(?i)\\b([A-Za-z0-9_-]*(?:api[_-]?key|access[_-]?token|auth[_-]?token|token|secret|pass(?:word|wd)?|authorization|credential|private[_-]?key|cookie|set-cookie))(\\s*[:=]\\s*)[\"']?[^\\s\"',;]{4,}",
                        "$1$2[key hidden]")
                .replaceAll("\\b[A-Za-z0-9_-]{20,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\b",
                        "[token hidden]");
        int limit = max > 0 ? max : 500;
        if (s.length() <= limit) return s;
        // Never split a surrogate pair at the cut (batch 16, the
        // app's clipText rule): half an emoji in an error message
        // is mojibake the user has to look at.
        int end = limit;
        if (end > 0 && Character.isHighSurrogate(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(0, end).trim() + "\u2026";
    }

    static boolean isContextOverflow(int status, String text) {
        String s = orEmpty(text);
        if (status == 413) {
            return true;
        }
        if (status > 0 && status < 400) {
            return false;
        }
        if (s.length() == 0) {
            return false;
        }
        return Pattern.compile(
                "context[_ ]?length[_ ]?exceeded|context[_ ]?window|maximum context"
                + "|context (?:length|size|limit)|available context|n_ctx|kv cache"
                + "|prompt is too long|input is too long|input token count"
                + "|too many tokens|tokens? (?:in|for) (?:the )?(?:prompt|input|request)"
                + "|request \\(?\\d+ tokens?\\)? exceeds"
                + "|exceeds? (?:the )?(?:model'?s )?(?:maximum|available|allowed)[^.]{0,60}tokens"
                + "|longer than the (?:model|maximum)"
                + "|reduce (?:the )?(?:length|size) of (?:the )?(?:messages|prompt|input)"
                + "|input length|sequence length|token limit exceeded"
                + "|exceeded[^.]{0,40}token",
                Pattern.CASE_INSENSITIVE).matcher(s).find();
    }

    static final String CONTEXT_OVERFLOW_MESSAGE =
            "This chat is too long for this model \u2014 the server refused it rather "
            + "than answering. Nothing was lost. Open it in Prizora to condense it, "
            + "start a new chat, or pick a model with more context.";

    static boolean isTruncatedFinish(String reason) {
        String r = orEmpty(reason).trim();
        return r.matches("(?i)^(length|max[_ ]?tokens?|max[_ ]?output(_tokens?)?|token[_ ]?limit)$")
                || Pattern.compile("max.*tokens?", Pattern.CASE_INSENSITIVE)
                        .matcher(r).find();
    }

    /** A provider safety stop in every dialect (batch 18). */
    static boolean isFilteredFinish(String reason) {
        return Pattern.compile(
                "content[_ ]?filter|refusal|safety|recitation|blocklist|prohibited|blocked",
                Pattern.CASE_INSENSITIVE).matcher(orEmpty(reason)).find();
    }

    private static boolean matches(String text, String regex) {
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE)
                .matcher(orEmpty(text)).find();
    }

    static String friendlyHttpError(int status, String bodyText) {
        return friendlyHttpError(status, bodyText, "");
    }

    // Round 10, as in the app: a search failure said model words
    // ("that model was not found", "check the key for this
    // connection"). ctx "search" / "search-searxng" speaks about
    // the search service, and provider dialects stay out.
    static String friendlyHttpError(int status, String bodyText,
                                    String ctx) {
        boolean searchCtx = "search".equals(ctx)
                || "search-searxng".equals(ctx);
        String detail = "";
        try {
            Map<String, Object> j = AssistantJson.object(
                    AssistantJson.parse(orEmpty(bodyText)));
            if (j != null) {
                detail = providerErrorText(j.get("error"));
                if (detail.length() == 0) {
                    detail = providerErrorText(j.containsKey("detail")
                            ? j.get("detail") : j.get("message"));
                }
            }
        } catch (Exception e) {
            String raw = orEmpty(bodyText);
            detail = (raw.length() > 300 ? raw.substring(0, 300) : raw).trim();
        }
        detail = redactSecrets(detail, 500);
        // An HTML error page or a bare machine code is not a plain
        // explanation (batch 8, as in the app).
        if (detail.matches("(?s).*</?[a-z][\\s\\S]*>.*")
                || detail.trim().matches(
                        "(?i)[a-z0-9]+([_.-][a-z0-9]+)+")) {
            detail = "";
        }
        if (searchCtx) {
            String lead;
            if (status == 301 || status == 302 || status == 303
                    || status == 307 || status == 308) {
                lead = "The search address redirected to a different "
                        + "server, so Prizora sent nothing there. Check "
                        + "the search service address.";
            } else if (status == 401 || status == 403) {
                lead = "search-searxng".equals(ctx)
                        ? "Your SearXNG instance refused the search (error "
                                + status + "). It has no API key here -- "
                                + "check its address, any sign-in in front "
                                + "of it, and that JSON results are allowed."
                        : "The search service did not accept that API key. "
                                + "Check the key in Settings \u2192 Web search.";
            } else if (status == 404) {
                lead = "That search address answered, but no search was "
                        + "found there. Check the search service address.";
            } else if (status == 429) {
                lead = "The search service is rate-limiting or out of "
                        + "credit right now.";
            } else if (status == 402) {
                lead = "The search service says this account is out of "
                        + "credit. Check its plan, or pick another service.";
            } else if (status == 408) {
                lead = "The search service took too long to answer. "
                        + "Try again in a moment.";
            } else if (status == 400 || status == 422) {
                lead = "The search service rejected the query.";
            } else if (status >= 500) {
                lead = "The search service had a problem on its side "
                        + "(error " + status + ").";
            } else if (status <= 0) {
                lead = "The search service could not be reached. Check "
                        + "the connection, or try again in a moment.";
            } else {
                lead = "Web search went wrong (error " + status + ").";
            }
            return detail.length() > 0 && !detail.equals(lead)
                    ? lead + " It said: " + detail : lead;
        }
        // Provider dialects first (batch 18, as the app): Gemini's
        // bad key is a 400, Anthropic overloads at 529, Ollama's
        // 404 means pull it, llama.cpp's 503 means still loading.
        String said = orEmpty(bodyText) + " " + detail;
        String dialect = null;
        if (matches(said, "api[_ ]?key[_ ]?(not valid|invalid)"
                + "|invalid[_ ]?api[_ ]?key|api_key_invalid"
                + "|authentication_error|invalid x-api-key")) {
            dialect = "That API key was not accepted. Check the key for this "
                    + "connection and try again.";
        } else if (matches(said, "insufficient[_ ]?quota|out of credit"
                + "|insufficient (credits|balance|funds)|billing")) {
            dialect = "That account is out of credit with the provider. "
                    + "Check your plan with them, or pick another connection.";
        } else if ((status == 429 || status == 529 || status == 503)
                && matches(said, "overloaded|resource_exhausted"
                        + "|rate[_ ]?limit|too many requests")) {
            dialect = "The provider is overloaded or rate-limiting right "
                    + "now. Wait a little, then try again.";
        } else if (matches(said, "try pulling|pull (it|the model) first")) {
            dialect = "That model is not on this server yet. Pull or "
                    + "download it there first, or pick a model it already has.";
        } else if (matches(said, "loading model|model is loading|still loading")) {
            dialect = "The server is still loading that model. Give it a "
                    + "moment, then try again.";
        } else if (matches(said, "mmproj|image input is not supported"
                + "|does not support (images|vision)")) {
            dialect = "This model or server cannot see pictures as set up. "
                    + "Pick a vision model, or check the server has its "
                    + "vision projector loaded.";
        } else if (matches(said, "does not support (tools|tool calling"
                + "|function calling)|tools? (are )?not supported")) {
            dialect = "This model does not support plugin tools. Pick a "
                    + "model that does tool calling, or turn plugins off.";
        } else if (matches(said, "permission_error|permission denied"
                + "|unsupported_country|region.*not supported")) {
            dialect = "The provider would not allow that request with this "
                    + "account. Check the account's access to that model, "
                    + "or pick another connection.";
        } else if (status != 401 && status != 403
                && matches(said, "model_not_found"
                        + "|model .* (does not exist|not found)"
                        + "|no such model|unknown model")) {
            dialect = "That model was not found on this connection. Pick "
                    + "another model, or check the model name.";
        }
        if (dialect != null) {
            return detail.length() > 0 && !dialect.contains(detail)
                    && !detail.trim().matches("[a-z0-9_]+")
                    ? dialect + " Provider said: " + detail : dialect;
        }
        String lead;
        if (status == 301 || status == 302 || status == 303
                || status == 307 || status == 308) {
            lead = "That address redirected somewhere Prizora would not carry your "
                    + "key or your request \u2014 a different server, a downgrade to "
                    + "plain http, or a loop. Nothing was sent there.";
        } else if (status == 401 || status == 403) {
            lead = "That API key was not accepted. Check the key for this "
                    + "connection and try again.";
        } else if (status == 404) {
            lead = "That model was not found on this connection. Pick another "
                    + "model, or check the model name.";
        } else if (status == 429) {
            lead = "The provider is rate-limiting or out of credit right now. "
                    + "Wait a little, or check your plan with them.";
        } else if (status == 400 || status == 422) {
            lead = "The provider rejected the request.";
        } else if (status == 529) {
            lead = "The provider is overloaded right now. Wait a little, "
                    + "then try again.";
        } else if (status == 501) {
            lead = "That server does not support something this request "
                    + "asked for. Another model may work.";
        } else if (status == 413) {
            lead = "That request was too large for the provider. A shorter "
                    + "message may work.";
        } else if (status == 503) {
            lead = "The provider is busy or unavailable right now (error "
                    + "503). Wait a little, then try again.";
        } else if (status >= 500) {
            lead = "The server had a problem on its side (error " + status
                    + "). Try again in a moment.";
        } else {
            lead = "Something went wrong (error " + status + ").";
        }
        return detail.length() > 0 && !detail.equals(lead)
                ? lead + " Provider said: " + detail : lead;
    }

    /** A local model switch can take a minute of silence. Say so. */
    static String waitingHint(long elapsedMs, boolean local) {
        if (elapsedMs < 8000) {
            return "";
        }
        long secs = Math.round(elapsedMs / 1000.0);
        String when = secs < 60 ? secs + "s"
                : (secs / 60) + "m " + (secs % 60) + "s";
        return "Still waiting \u2014 " + when + ". " + (local
                ? "Your computer may be loading the model; a first reply after a switch can take a while."
                : "The provider may be loading the model or busy.");
    }

    static boolean isLocal(String provider) {
        return "unsloth".equals(provider) || "llamacpp".equals(provider)
                || "ollama".equals(provider) || "custom".equals(provider);
    }

    // ------------------------------------------------------------------
    // Model names and the quick switch

    static String prettyModel(String id) {
        String s = orEmpty(id);
        int slash = s.lastIndexOf('/');
        return slash >= 0 ? s.substring(slash + 1) : s;
    }

    static String modelDisplayName(Connection conn, String id) {
        if (conn != null && id != null) {
            String named = conn.savedModels.get(id);
            if (named != null && named.trim().length() > 0) {
                return named;
            }
        }
        return prettyModel(id);
    }

    static final class Choice {
        String connId;
        String connName;
        String model;
        String label;
    }

    /**
     * What the quick switch may offer without asking any server:
     * each connection's own list as the app's picker would show it
     * (the user's saved models when curated, otherwise what the
     * server last listed, held to a sane number for a dialog), and
     * always the model in use, so it can never vanish mid-chat.
     */
    static List<Choice> modelChoices(Config config, Chat chat) {
        List<Choice> out = new ArrayList<Choice>();
        for (Connection conn : config.connections) {
            List<String> ids = new ArrayList<String>();
            if (conn.modelsCurated && !conn.savedModels.isEmpty()) {
                ids.addAll(conn.savedModels.keySet());
            } else if (!conn.knownModels.isEmpty()) {
                ids.addAll(conn.knownModels);
            } else {
                ids.addAll(conn.savedModels.keySet());
            }
            if (chat != null && conn.id.equals(chat.connId) && chat.model != null
                    && !ids.contains(chat.model)) {
                ids.add(0, chat.model);
            }
            int cap = Math.min(ids.size(), 40);
            for (int i = 0; i < cap; i++) {
                Choice choice = new Choice();
                choice.connId = conn.id;
                choice.connName = conn.name;
                choice.model = ids.get(i);
                choice.label = modelDisplayName(conn, choice.model);
                out.add(choice);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------
    // A reply on a small screen: basic markdown, escaped first

    static String escapeHtml(String s) {
        return orEmpty(s).replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;");
    }

    /**
     * Headings, bold, italic, inline code, lists, quotes, links and
     * code blocks -- the shape of a reply, for Android's Html. The
     * app keeps the full renderer (tables, previews, copy per
     * block); a table here stays readable lines and the expand
     * button is one tap away. Everything is escaped before any
     * markup is added, so a model cannot hand the dialog HTML.
     */
    static String markdownHtml(String src) {
        String[] lines = orEmpty(src).replace("\r\n", "\n")
                .replace("\r", "\n").split("\n", -1);
        StringBuilder html = new StringBuilder();
        boolean inCode = false;
        boolean first = true;
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.startsWith("```")) {
                if (!inCode) {
                    if (!first) {
                        html.append("<br>");
                    }
                    html.append("<tt>");
                    inCode = true;
                    first = true;
                } else {
                    html.append("</tt>");
                    inCode = false;
                    first = false;
                }
                continue;
            }
            if (inCode) {
                if (!first) {
                    html.append("<br>");
                }
                // Html collapses spaces; code keeps its shape.
                html.append(escapeHtml(line).replace("  ", "&nbsp;&nbsp;")
                        .replace("\t", "&nbsp;&nbsp;&nbsp;&nbsp;"));
                first = false;
                continue;
            }
            if (trimmed.length() == 0) {
                if (!first) {
                    html.append("<br><br>");
                    first = true; // one gap, however many blank lines
                }
                continue;
            }
            if (!first) {
                html.append("<br>");
            }
            first = false;
            Matcher heading = Pattern.compile("^(#{1,4})\\s+(.*)$")
                    .matcher(trimmed);
            Matcher bullet = Pattern.compile("^(\\s*)[-*+]\\s+(.*)$")
                    .matcher(line);
            Matcher numbered = Pattern.compile("^(\\s*)(\\d+)[.)]\\s+(.*)$")
                    .matcher(line);
            if (heading.matches()) {
                html.append("<b><big>").append(inlineHtml(heading.group(2)))
                        .append("</big></b>");
            } else if (trimmed.matches("^(-{3,}|\\*{3,}|_{3,})$")) {
                html.append("<font color=\"#9B97B5\">\u2014\u2014\u2014</font>");
            } else if (bullet.matches()) {
                html.append(indent(bullet.group(1))).append("\u2022&nbsp;")
                        .append(inlineHtml(bullet.group(2)));
            } else if (numbered.matches()) {
                html.append(indent(numbered.group(1)))
                        .append(escapeHtml(numbered.group(2))).append(".&nbsp;")
                        .append(inlineHtml(numbered.group(3)));
            } else if (trimmed.startsWith(">")) {
                html.append("<font color=\"#C9C4E4\"><i>")
                        .append(inlineHtml(trimmed.replaceFirst("^>\\s?", "")))
                        .append("</i></font>");
            } else {
                html.append(inlineHtml(line.trim()));
            }
        }
        if (inCode) {
            html.append("</tt>");
        }
        return html.toString();
    }

    private static String indent(String spaces) {
        int level = Math.min(3, orEmpty(spaces).replace("\t", "  ").length() / 2);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < level; i++) {
            out.append("&nbsp;&nbsp;&nbsp;&nbsp;");
        }
        return out.toString();
    }

    static String inlineHtml(String s) {
        // Code spans and links are held aside first, so emphasis can
        // never chew them; only http/https links survive as links.
        List<String> held = new ArrayList<String>();
        String work = orEmpty(s);
        Matcher code = Pattern.compile("`([^`\\n]+)`").matcher(work);
        StringBuffer sb = new StringBuffer();
        while (code.find()) {
            held.add("<tt>" + escapeHtml(code.group(1)) + "</tt>");
            code.appendReplacement(sb,
                    Matcher.quoteReplacement("\u0001" + (held.size() - 1) + "\u0001"));
        }
        code.appendTail(sb);
        work = sb.toString();

        Matcher link = Pattern.compile(
                "\\[([^\\]\\n]+)\\]\\((https?://[^\\s)]+)\\)").matcher(work);
        sb = new StringBuffer();
        while (link.find()) {
            held.add("<a href=\"" + escapeHtml(link.group(2)) + "\">"
                    + escapeHtml(link.group(1)) + "</a>");
            link.appendReplacement(sb,
                    Matcher.quoteReplacement("\u0001" + (held.size() - 1) + "\u0001"));
        }
        link.appendTail(sb);
        work = escapeHtml(sb.toString());
        work = work.replaceAll("\\*\\*([^*]+)\\*\\*", "<b>$1</b>")
                .replaceAll("__([^_]+)__", "<b>$1</b>")
                .replaceAll("(^|[^*])\\*([^*\\n]+)\\*", "$1<i>$2</i>")
                .replaceAll("~~([^~]+)~~", "<strike>$1</strike>");
        Matcher back = Pattern.compile("\u0001(\\d+)\u0001").matcher(work);
        sb = new StringBuffer();
        while (back.find()) {
            int i = Integer.parseInt(back.group(1));
            back.appendReplacement(sb, Matcher.quoteReplacement(
                    i < held.size() ? held.get(i) : ""));
        }
        back.appendTail(sb);
        return sb.toString();
    }

    // ------------------------------------------------------------------
    // A reply out loud

    /** The app's speech cleaning: no code, links, markdown or emoji
     *  read aloud, finished or still streaming. */
    static String stripForSpeech(String text) {
        String s = orEmpty(text);
        s = s.replaceAll("(?s)```.*?(```|$)", " ");
        s = s.replaceAll("!\\[[^\\]]*\\]\\([^)]*\\)", " ");
        s = s.replaceAll("\\[([^\\]]+)\\]\\([^)]*\\)", "$1");
        s = s.replaceAll("\\[[^\\]]*$", "");
        s = s.replaceAll("https?://\\S+", " ").replaceAll("www\\.\\S+", " ");
        s = s.replaceAll("\\[\\d+(?:\\s*,\\s*\\d+)*\\]", " ");  // [3] citations
        s = s.replaceAll("`([^`]*)`", "$1");
        s = s.replaceAll("(?m)^\\s{0,3}#{1,6}\\s+", "");
        s = s.replaceAll("(?m)^\\s*[-*+]\\s+", "");
        s = s.replaceAll("(?m)^\\s*\\d+[.)]\\s+", "");
        s = s.replaceAll("(?m)^\\s*>\\s?", "");
        s = s.replaceAll("(\\*\\*|__|\\*|_|~~)", "");
        s = s.replace("|", ", ");
        s = s.replaceAll("(?m)^\\s*[-=]{3,}\\s*$", " ");
        StringBuilder clean = new StringBuilder();
        for (int i = 0; i < s.length();) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            if ((cp >= 0x1F000 && cp <= 0x1FAFF)
                    || (cp >= 0x2600 && cp <= 0x27BF) || cp == 0xFE0F) {
                clean.append(' ');
            } else {
                clean.appendCodePoint(cp);
            }
        }
        return clean.toString().replaceAll("\\s+", " ")
                .replaceAll("\\s+([.,;:!?])", "$1").trim();
    }

    /**
     * Clauses out of a streaming reply, cleaned and in order. The
     * first is deliberately short so the voice starts fast; later
     * ones prefer whole sentences. Consumed length is tracked
     * against the cleaned text and clamped if cleaning shrinks it.
     */
    static final class SpeechStreamer {
        private int consumed;
        private boolean first = true;
        private int emitted;

        int emitted() {
            return emitted;
        }

        List<String> update(String raw, boolean fin) {
            List<String> out = new ArrayList<String>();
            String clean = stripForSpeech(raw);
            if (consumed > clean.length()) {
                consumed = clean.length();
            }
            int guard = 0;
            int limit = fin ? 500 : 60;
            while (guard++ < limit) {
                String rest = clean.substring(consumed);
                String[] got = extractClause(rest, first, fin);
                if (got == null || got[0].length() == 0) {
                    break;
                }
                consumed = clean.length() - got[1].length();
                first = false;
                emitted++;
                out.add(got[0]);
            }
            return out;
        }
    }

    /** {clause, rest}, or null to wait for more stream. */
    static String[] extractClause(String text, boolean first, boolean fin) {
        String s = orEmpty(text).replaceFirst("^\\s+", "");
        if (s.length() == 0) {
            return null;
        }
        if (fin) {
            /* The tail is bounded like every other clause (audit
               0.99.13): a reply that arrived in one chunk used to
               hand the whole remainder to TTS / the voice server
               as one utterance, which the phone voice rejects. */
            return cappedClause(s, s.trim().length());
        }
        Matcher sentence = Pattern.compile(
                "^[\\s\\S]{12,}?[.!?\u2026]+[\"')\\]]*(?=\\s)").matcher(s);
        String found = sentence.find() ? sentence.group() : null;
        if (first) {
            if (found != null && found.length() <= 90) {
                return clause(s, found.length());
            }
            Matcher comma = Pattern.compile("^[\\s\\S]{18,}?[,;:\u2014](?=\\s)")
                    .matcher(s.length() > 80 ? s.substring(0, 80) : s);
            if (comma.find()) {
                return clause(s, comma.group().length());
            }
            if (s.length() >= 72) {
                int cut = s.lastIndexOf(' ', 56);
                if (cut >= 24) {
                    return clause(s, cut);
                }
            }
            return found == null ? null : cappedClause(s, found.length());
        }
        if (found != null) {
            return cappedClause(s, found.length());
        }
        if (s.length() >= 190) {
            int cut = -1;
            for (int i = Math.min(175, s.length() - 1); i >= 40; i--) {
                char c = s.charAt(i);
                if ((c == ',' || c == ';' || c == ':' || c == '\u2014')
                        && i + 1 < s.length()
                        && Character.isWhitespace(s.charAt(i + 1))) {
                    cut = i + 1;
                    break;
                }
            }
            if (cut > 0) {
                return clause(s, cut);
            }
            int sp = s.lastIndexOf(' ', 165);
            if (sp >= 60) {
                return clause(s, sp);
            }
        }
        return null;
    }

    static final int MAX_CLAUSE_CHARS = 280;

    /** A clause no voice is asked to swallow whole: cut at a word
     *  boundary inside the cap, hard-cut only a word longer than it. */
    private static String[] cappedClause(String s, int length) {
        if (length <= MAX_CLAUSE_CHARS) {
            return clause(s, length);
        }
        int cut = -1;
        for (int i = Math.min(MAX_CLAUSE_CHARS, s.length() - 1);
                i >= 60; i--) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c) || c == ',' || c == ';') {
                cut = i;
                break;
            }
        }
        return clause(s, cut > 0 ? cut : MAX_CLAUSE_CHARS);
    }

    private static String[] clause(String s, int length) {
        return new String[]{s.substring(0, length).trim(), s.substring(length)};
    }

    /** Silence is not a failure: quiet restarts calmly, for ever. */
    static String speechErrorKind(int code) {
        if (code == 6 || code == 7) {
            return "silence";
        }
        if (code == 8 || code == 10) {
            return "busy";
        }
        return "fault";
    }

    static long speechRestartDelay(String kind, int errors) {
        if ("silence".equals(kind)) {
            return 350;
        }
        if ("busy".equals(kind)) {
            return 900;
        }
        return errors >= 5 ? 2500 : 300 + Math.min(errors, 4) * 220L;
    }

    /** Generous, but finite: live talk never sits on Speaking. */
    static long ttsWatchdogMs(int chars, double rate) {
        return ttsWatchdogMs(chars, rate, false);
    }

    static long ttsWatchdogMs(int chars, double rate, boolean server) {
        double r = Math.min(2.0, Math.max(0.5, rate > 0 ? rate : 1.0));
        // A voice server gets its fetch time too, like the app: its
        // own read timeout is 30s and the watchdog must outlast it.
        return Math.round(12000 + (server ? 34000 : 0)
                + Math.max(0, chars) * 115.0 / r);
    }
}
