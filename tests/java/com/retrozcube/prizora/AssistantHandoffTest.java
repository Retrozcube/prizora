package com.retrozcube.prizora;

/**
 * Who may make the assistant pill do what. MainActivity is exported,
 * so the interesting cases are the forged ones: no other app gets a
 * model request or a microphone out of an intent that merely looks
 * like the pill's.
 */
public class AssistantHandoffTest {

    private static int checks = 0;

    private static void ok(boolean condition, String name) {
        if (!condition) {
            throw new AssertionError(name);
        }
        checks++;
        System.out.println("  ok - " + name);
    }

    public static void main(String[] args) {
        String token = AssistantHandoff.issueToken();
        ok(token.length() >= 32 && AssistantHandoff.spendToken(token),
                "a minted token spends once");
        ok(!AssistantHandoff.spendToken(token),
                "and never twice: a replayed intent is untrusted");
        ok(!AssistantHandoff.spendToken(null)
                && !AssistantHandoff.spendToken("")
                && !AssistantHandoff.spendToken("guessed"),
                "missing and guessed tokens are refused");
        String first = AssistantHandoff.issueToken();
        String second = AssistantHandoff.issueToken();
        ok(!first.equals(second) && AssistantHandoff.spendToken(first)
                && AssistantHandoff.spendToken(second),
                "concurrent pill taps each keep their own token");

        ok("ask".equals(AssistantHandoff.decide("ask", "why?", true))
                && "voice".equals(AssistantHandoff.decide("voice", "", true))
                && "live".equals(AssistantHandoff.decide("live", "", true))
                && "attach".equals(AssistantHandoff.decide("attach", "", true))
                && "new-chat".equals(AssistantHandoff.decide("new-chat", "", true)),
                "the user's own tap does exactly what was tapped");
        ok("staged".equals(AssistantHandoff.decide("ask", "why?", false)),
                "unproven words are staged unsent, never sent");
        ok(AssistantHandoff.decide("voice", "", false) == null
                && AssistantHandoff.decide("live", "", false) == null
                && AssistantHandoff.decide("attach", "", false) == null
                && AssistantHandoff.decide("new-chat", "", false) == null,
                "and no microphone, live talk or picker for another app");
        ok("open-chat".equals(AssistantHandoff.decide("open-chat", "", true))
                && "open-live".equals(AssistantHandoff.decide("open-live", "", true))
                && "setup".equals(AssistantHandoff.decide("setup", "", true)),
                "the dialog may open its own chat, its camera, or setup");
        ok(AssistantHandoff.decide("open-chat", "", false) == null
                && AssistantHandoff.decide("open-live", "", false) == null
                && AssistantHandoff.decide("setup", "", false) == null,
                "but no other app may name a chat to open");
        ok("a123abc".equals(AssistantHandoff.chatId(" a123abc "))
                && AssistantHandoff.chatId("../../core.json") == null
                && AssistantHandoff.chatId("a b") == null
                && AssistantHandoff.chatId(null) == null
                && AssistantHandoff.chatId("") == null,
                "a chat id must look like one; a path is not an id");

        ok(AssistantHandoff.decide("ask", "  ", true) == null
                && AssistantHandoff.decide("ask", null, true) == null
                && AssistantHandoff.decide("everything", "x", true) == null
                && AssistantHandoff.decide(null, "x", true) == null,
                "empty questions and unknown kinds do nothing");

        StringBuilder long_ = new StringBuilder();
        for (int i = 0; i < 20000; i++) {
            long_.append('x');
        }
        ok(AssistantHandoff.capText(long_.toString()).length()
                        == AssistantHandoff.MAX_TEXT
                && "hi".equals(AssistantHandoff.capText("  hi  "))
                && "".equals(AssistantHandoff.capText(null)),
                "a pill question is capped and trimmed");

        ok(AssistantHandoff.isOwnComponent(
                        "com.retrozcube.prizora/.PrizoraAssistantService",
                        "com.retrozcube.prizora")
                && AssistantHandoff.isOwnComponent(
                        "com.retrozcube.prizora/com.retrozcube.prizora.PrizoraAssistantService",
                        "com.retrozcube.prizora")
                && !AssistantHandoff.isOwnComponent(
                        "com.google.android.googlequicksearchbox/.SearchActivity",
                        "com.retrozcube.prizora")
                && !AssistantHandoff.isOwnComponent(
                        "com.retrozcube.prizora2/.Fake", "com.retrozcube.prizora")
                && !AssistantHandoff.isOwnComponent(null, "com.retrozcube.prizora")
                && !AssistantHandoff.isOwnComponent("", "com.retrozcube.prizora"),
                "status reads the system component, lookalike packages included");

        String t1 = AssistantHandoff.issueToken();
        String t2 = AssistantHandoff.issueToken();
        ok(!AssistantHandoff.spendToken("bogus-bogus-bogus"),
                "bogus token refused");
        ok(AssistantHandoff.spendToken(t1),
                "bogus token does not burn the real one");
        ok(AssistantHandoff.spendToken(t2),
                "second live token still works");
        ok(!AssistantHandoff.spendToken(t1),
                "spent token cannot replay");

        String nt = AssistantHandoff.issueNotificationToken("chat42");
        ok(nt != null
                        && !AssistantHandoff.spendNotificationToken(nt, "other"),
                "B7: notification token is bound to its chat");
        ok(AssistantHandoff.spendNotificationToken(nt, "chat42"),
                "B7: notification token opens its own chat");
        ok(!AssistantHandoff.spendNotificationToken(nt, "chat42"),
                "B7: notification token cannot replay");
        ok(AssistantHandoff.issueNotificationToken("../etc") == null,
                "B7: a non-id chat gets no notification token");

        System.out.println("AssistantHandoff: " + checks + " checks");
    }
}
