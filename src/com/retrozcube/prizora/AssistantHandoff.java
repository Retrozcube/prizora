package com.retrozcube.prizora;

import java.security.SecureRandom;

/**
 * The assistant pill's handoff into the app, and who may ask for what.
 *
 * MainActivity is exported (it is the launcher, share target and
 * shortcut target), so any app on the phone could send it an intent
 * that merely looks like the assistant pill's. That matters here in a
 * way it does not for a shortcut: the pill can send a typed question
 * straight to a model, can open the microphone, and since 0.9.0 can
 * hand over a chat it just had -- and no other app gets to do any
 * of those on the user's behalf, or to name a chat to open.
 *
 * So the pill mints a one-time random token in this process, puts it
 * in the intent it launches, and MainActivity spends it. The session
 * and the activity are the same process, so a real tap always has a
 * live token; if the process was rebuilt in between, the token is
 * gone and the request is treated as untrusted -- typed words are
 * staged unsent rather than lost, and voice actions are dropped.
 *
 * No Android imports on purpose: the tests compile and run this file
 * on a plain JVM.
 */
final class AssistantHandoff {

    static final String ACTION = "com.retrozcube.prizora.action.ASSISTANT";
    static final String EXTRA_KIND = "prizora.assistant.kind";
    static final String EXTRA_TEXT = "prizora.assistant.text";
    static final String EXTRA_TOKEN = "prizora.assistant.token";
    static final String EXTRA_CHAT = "prizora.assistant.chat";

    /** A question typed in a pill, not a document. */
    static final int MAX_TEXT = 8000;

    private static final java.util.Map<String, Long> pendingTokens =
            new java.util.LinkedHashMap<String, Long>();
    private static final long TOKEN_TTL_MS = 60000;

    /* Reply-notification taps (batch 7): a token bound to one chat,
       good for the notification's 24-hour life, spent once. Without
       it any app could craft an open-chat intent naming a chat id;
       with it the tap proves Prizora posted that notification. */
    private static final java.util.Map<String, String[]> notificationTokens =
            new java.util.LinkedHashMap<String, String[]>();
    private static final long NOTIFICATION_TTL_MS = 24L * 3600 * 1000;

    private AssistantHandoff() { }

    /* Token life is elapsed time, not wall time (batch 24): a
       clock set backwards must not keep a one-time token alive
       until the wall catches up, and a jump forwards must not
       kill a tap already in flight. */
    private static long monotonicMs() {
        return System.nanoTime() / 1000000L;
    }

    static synchronized String issueToken() {
        byte[] bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            out.append(Character.forDigit((b >> 4) & 0xF, 16));
            out.append(Character.forDigit(b & 0xF, 16));
        }
        long now = monotonicMs();
        java.util.Iterator<java.util.Map.Entry<String, Long>> it =
                pendingTokens.entrySet().iterator();
        while (it.hasNext()) {
            if (now - it.next().getValue() > TOKEN_TTL_MS) it.remove();
        }
        while (pendingTokens.size() >= 8) {
            pendingTokens.remove(pendingTokens.keySet().iterator().next());
        }
        String token = out.toString();
        pendingTokens.put(token, now);
        return token;
    }

    /** One use only: a replayed intent is untrusted. */
    static synchronized boolean spendToken(String token) {
        if (token == null || token.length() == 0) return false;
        long now = monotonicMs();
        String match = null;
        for (java.util.Map.Entry<String, Long> e
                : pendingTokens.entrySet()) {
            if (now - e.getValue() > TOKEN_TTL_MS) continue;
            if (java.security.MessageDigest.isEqual(
                    token.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    e.getKey().getBytes(
                            java.nio.charset.StandardCharsets.UTF_8))) {
                match = e.getKey();
            }
        }
        /* A bogus token burns nothing; only a match is spent. */
        if (match != null) pendingTokens.remove(match);
        return match != null;
    }

    static synchronized String issueNotificationToken(String chatId) {
        if (chatId(chatId) == null) return null;
        byte[] bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            out.append(Character.forDigit((b >> 4) & 0xF, 16));
            out.append(Character.forDigit(b & 0xF, 16));
        }
        long now = monotonicMs();
        java.util.Iterator<java.util.Map.Entry<String, String[]>> it =
                notificationTokens.entrySet().iterator();
        while (it.hasNext()) {
            if (now - Long.parseLong(it.next().getValue()[1])
                    > NOTIFICATION_TTL_MS) it.remove();
        }
        while (notificationTokens.size() >= 32) {
            notificationTokens.remove(
                    notificationTokens.keySet().iterator().next());
        }
        String token = out.toString();
        notificationTokens.put(token,
                new String[]{chatId, String.valueOf(now)});
        return token;
    }

    /** One use, and only for the chat the notification was about. */
    static synchronized boolean spendNotificationToken(String token,
                                                       String chatId) {
        if (token == null || token.length() == 0 || chatId == null) {
            return false;
        }
        long now = monotonicMs();
        String match = null;
        for (java.util.Map.Entry<String, String[]> e
                : notificationTokens.entrySet()) {
            if (now - Long.parseLong(e.getValue()[1])
                    > NOTIFICATION_TTL_MS) continue;
            if (e.getValue()[0].equals(chatId)
                    && java.security.MessageDigest.isEqual(
                    token.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    e.getKey().getBytes(
                            java.nio.charset.StandardCharsets.UTF_8))) {
                match = e.getKey();
            }
        }
        if (match != null) notificationTokens.remove(match);
        return match != null;
    }

    static boolean isKind(String kind) {
        return "ask".equals(kind) || "voice".equals(kind)
                || "live".equals(kind) || "attach".equals(kind)
                || "new-chat".equals(kind) || "open-chat".equals(kind)
                || "open-live".equals(kind) || "setup".equals(kind);
    }

    /**
     * What the app should actually do, or null for nothing.
     * Trusted (the user's own tap in the pill): exactly what was
     * tapped. Untrusted: words may be staged unsent for the user to
     * look at, like a share, and everything else -- microphone, live
     * talk, file picker, a named chat, setup -- is refused outright.
     */
    static String decide(String kind, String text, boolean trusted) {
        if (!isKind(kind)) {
            return null;
        }
        if ("ask".equals(kind) && (text == null || text.trim().length() == 0)) {
            return null;
        }
        if (trusted) {
            return kind;
        }
        return "ask".equals(kind) ? "staged" : null;
    }

    /** A chat id the dialog could have minted, or null. The id is
     *  only ever looked up among the user's own chats, but a path
     *  or a paragraph in an intent is not an id and is not carried. */
    static String chatId(String value) {
        if (value == null) {
            return null;
        }
        String id = value.trim();
        return id.matches("[A-Za-z0-9_-]{1,80}") ? id : null;
    }

    static String capText(String text) {
        if (text == null) {
            return "";
        }
        String trimmed = text.trim();
        return trimmed.length() > MAX_TEXT
                ? trimmed.substring(0, MAX_TEXT) : trimmed;
    }

    /**
     * Is a Settings.Secure component string ("pkg/class", with the
     * class sometimes abbreviated to ".Class") this app's?
     */
    static boolean isOwnComponent(String flattened, String packageName) {
        if (flattened == null || packageName == null) {
            return false;
        }
        int slash = flattened.indexOf('/');
        String pkg = slash < 0 ? flattened : flattened.substring(0, slash);
        return packageName.equals(pkg.trim());
    }
}
