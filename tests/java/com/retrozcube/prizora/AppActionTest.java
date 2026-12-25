package com.retrozcube.prizora;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * App actions (0.11.13): extraction, strict validation, labels and
 * open-app matching. Driven on the JVM by tests/prizora.test.js.
 * The executor's intents are Android and checked structurally
 * there; everything that decides whether an action is allowed at
 * all is driven here.
 */
public class AppActionTest {

    private static int checks = 0;

    private static void ok(boolean condition, String name) {
        if (!condition) {
            System.out.println("FAILED - " + name);
            System.exit(1);
        }
        checks++;
        System.out.println("  ok - " + name);
    }

    private static String fence(String json) {
        return "Ready when you are.\n```prizora-action\n" + json + "\n```";
    }

    public static void main(String[] args) {
        String soon = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US)
                .format(new Date(System.currentTimeMillis()
                        + 7L * 24 * 3600 * 1000));

        List<Map<String, Object>> cal = AppActionCore.parseActions(fence(
                "{\"type\":\"calendar\",\"title\":\"Team practice\",\"start\":\""
                        + soon + "\",\"durationMinutes\":60}"));
        ok(cal.size() == 1 && "calendar".equals(cal.get(0).get("type")),
                "calendar action parsed");
        ok(((Number) cal.get(0).get("endMs")).longValue()
                        - ((Number) cal.get(0).get("startMs")).longValue()
                        == 3600000L,
                "duration becomes end time");
        ok("Add to calendar".equals(AppActionCore.title(cal.get(0)))
                        && AppActionCore.detail(cal.get(0)).startsWith("Team practice"),
                "calendar card labelled in plain words");
        /* The tap carries the normalised form back through validate. */
        ok(AppActionCore.validate(cal.get(0)) != null,
                "normalised calendar action re-validates on tap");

        ok(AppActionCore.parseActions(fence(
                "[{\"type\":\"alarm\",\"hour\":7,\"minute\":30,"
                        + "\"days\":[\"mon\",\"fri\"],\"label\":\"Work\"},"
                        + "{\"type\":\"timer\",\"seconds\":600}]")).size() == 2,
                "array of actions parsed");
        ok(AppActionCore.parseActions(fence(
                "{\"type\":\"alarm\",\"hour\":25,\"minute\":0}")).isEmpty(),
                "impossible alarm hour dropped");
        ok(AppActionCore.parseActions(fence(
                "{\"type\":\"timer\",\"seconds\":0}")).isEmpty(),
                "zero timer dropped");
        ok(AppActionCore.parseActions(fence(
                "{\"type\":\"maps\",\"query\":\"coffee near me\"}")).size() == 1,
                "maps query parsed");
        ok(AppActionCore.parseActions(fence(
                "{\"type\":\"maps\",\"lat\":999,\"lng\":0}")).isEmpty(),
                "impossible coordinates dropped");
        ok(AppActionCore.parseActions(fence(
                "{\"type\":\"sms\",\"to\":\"555-0100\","
                        + "\"body\":\"On my way\"}")).size() == 1,
                "text draft parsed");
        ok(AppActionCore.parseActions(fence(
                "{\"type\":\"sms\",\"to\":\"not a number\","
                        + "\"body\":\"hi\"}")).isEmpty(),
                "text to a non-number dropped");
        ok(AppActionCore.parseActions(fence(
                "{\"type\":\"call\",\"number\":\"+1 555 010 1234\"}"))
                        .size() == 1,
                "call parsed");
        ok(AppActionCore.parseActions(fence(
                "{\"type\":\"open_app\",\"app\":\"Spotify\"}")).size() == 1,
                "open app parsed");
        ok(AppActionCore.parseActions(fence(
                "{\"type\":\"share\",\"text\":\"hello\"}")).size() == 1,
                "share parsed");
        ok(AppActionCore.parseActions(fence(
                "{\"type\":\"delete_everything\"}")).isEmpty(),
                "unknown action type dropped");
        ok(AppActionCore.parseActions(fence("not json")).isEmpty(),
                "malformed JSON dropped, reply survives");
        ok(AppActionCore.parseActions(fence(
                "{\"type\":\"calendar\",\"title\":\"Old\","
                        + "\"start\":\"1970-01-01T09:00\"}")).isEmpty(),
                "hallucinated year dropped");

        String many = fence("[{\"type\":\"timer\",\"seconds\":60},"
                + "{\"type\":\"timer\",\"seconds\":60},"
                + "{\"type\":\"timer\",\"seconds\":60},"
                + "{\"type\":\"timer\",\"seconds\":60},"
                + "{\"type\":\"timer\",\"seconds\":60}]");
        ok(AppActionCore.parseActions(many).size() == 4,
                "actions capped at four");

        String stripped = AppActionCore.stripActions(fence(
                "{\"type\":\"timer\",\"seconds\":60}"));
        ok("Ready when you are.".equals(stripped),
                "action JSON stripped from the visible reply");
        ok(!AppActionCore.stripActions(
                "One sec.\n```prizora-action\n{\"type\":\"tim")
                .contains("prizora-action"),
                "half-streamed action fence hidden");

        ok(AppActionCore.matchScore("Spotify", "Spotify") == 100,
                "exact app match");
        ok(AppActionCore.matchScore("spotify", "Spotify Music") >= 60,
                "partial app match");
        ok(AppActionCore.matchScore("spotfy", "Spotify") >= 40,
                "typo app match");
        ok(AppActionCore.matchScore("Spotify", "Calculator") == 0,
                "unrelated app does not match");
        ok(AppActionCore.matchScore("", "Spotify") == 0,
                "empty app name does not match");


        // Round-2 audit: strict times, bounds, honest details.
        java.util.TimeZone oldTz = java.util.TimeZone.getDefault();
        java.util.TimeZone.setDefault(
                java.util.TimeZone.getTimeZone("America/Los_Angeles"));
        ok(AppActionCore.parseWhen("2027-03-14T02:30") == null,
                "DST-gap time rejected, never 9am");
        ok(AppActionCore.parseWhen("2027-01-01T25:00") == null,
                "hour 25 rejected");
        ok(AppActionCore.parseWhen("2027-01-01T10:60") == null,
                "minute 60 rejected");
        ok(AppActionCore.parseWhen("2027-01-01T10:00junk") == null,
                "trailing junk rejected");
        ok(AppActionCore.parseWhen("2027-01-01T10:00+99:99") == null,
                "impossible offset rejected");
        ok(AppActionCore.parseWhen("2027-01-01T10:00+0530") == null,
                "colon-less offset rejected like JS");
        ok(AppActionCore.parseWhen("2027-01-01T10:00+05:30") != null,
                "real offset accepted");
        java.util.TimeZone.setDefault(oldTz);
        ok(AppActionCore.parseActions(fence(
                "{\"type\":\"call\",\"number\":\"123\"}")).isEmpty(),
                "3-digit call number dropped");
        ok(AppActionCore.parseActions(fence(
                "{\"type\":\"alarm\",\"hour\":7,\"minute\":0,"
                        + "\"days\":[\"monsoon\",\"fri\",2.9]}"))
                        .get(0).get("days").toString().equals("[6]"),
                "alarm days exact names only");
        ok(AppActionCore.matchScore("\u5fae\u4fe1", "\u5fae\u4fe1") == 100,
                "non-Latin app name matches exactly");
        ok(AppActionCore.matchScore("a", "WhatsApp") == 0,
                "one-letter fragment opens nothing");
        ok(AppActionCore.matchScore("Bank", "FakeBank") == 0,
                "short contains match refused");
        ok(AppActionCore.matchScore("Cafe", "Caf\u00e9") == 100,
                "accented app name matches plain spelling");
        List<Map<String, Object>> alarm = AppActionCore.parseActions(fence(
                "{\"type\":\"alarm\",\"hour\":7,\"minute\":0,"
                        + "\"days\":[\"mon\",\"fri\"],\"label\":\"gym\"}"));
        ok(AppActionCore.detail(alarm.get(0)).contains("Mon, Fri"),
                "alarm card shows repeat days");
        ok(AppActionCore.stripActions(
                "Use this:\n```prizora-action\nthen explain it")
                .contains("then explain it"),
                "discussing action syntax keeps the text");

        // Audit 0.99.12: pill cards match the web chat -- one-use,
        // screen cards live only on the latest reply.
        List<Map<String, Object>> tap = AppActionCore.parseActions(fence(
                "{\"type\":\"screen_tap\",\"text\":\"Send\"}"));
        ok(tap.size() == 1
                && "live".equals(AppActionCore.cardState(
                        tap.get(0), false, true))
                && "expired".equals(AppActionCore.cardState(
                        tap.get(0), false, false))
                && "used".equals(AppActionCore.cardState(
                        tap.get(0), true, true)),
                "screen card: live latest, expired older, used once");
        ok("live".equals(AppActionCore.cardState(
                        alarm.get(0), false, false))
                && "used".equals(AppActionCore.cardState(
                        alarm.get(0), true, false)),
                "ordinary card: one-use, no latest-reply expiry");

        // Audit 0.99.16: screen binding package+time+one-use.
        AppActionCore.clearScreenBindings();
        ok(AppActionCore.bindScreenAction(tap.get(0), 1000) == null,
                "no fresh look, no binding");
        AppActionCore.noteScreenSummary(
                AppActionCore.OWN_PACKAGE, "Prizora", 1000);
        ok(AppActionCore.bindScreenAction(tap.get(0), 1000) == null,
                "Prizora's own window never binds");
        AppActionCore.noteScreenSummary(
                "com.example.messages", "Messages", 1000);
        AppActionCore.ScreenBinding binding =
                AppActionCore.bindScreenAction(tap.get(0), 2000);
        ok(binding != null && "Messages".equals(binding.label)
                && AppActionCore.detail(tap.get(0), binding.label)
                        .contains("in Messages"),
                "card binds and names its target app");
        ok(AppActionCore.bindScreenAction(tap.get(0), 3000) == binding,
                "re-drawing reuses, never extends, the binding");
        ok(AppActionCore.consumeScreenBinding(binding.token,
                tap.get(0), "com.example.other", 4000) != null,
                "a different app in front refuses");
        AppActionCore.noteScreenSummary(
                "com.example.messages", "Messages", 10000);
        AppActionCore.ScreenBinding second =
                AppActionCore.bindScreenAction(tap.get(0), 11000);
        ok(second != null && second != binding
                && AppActionCore.consumeScreenBinding(second.token,
                        tap.get(0), "com.example.messages", 12000) == null
                && AppActionCore.consumeScreenBinding(second.token,
                        tap.get(0), "com.example.messages", 13000) != null,
                "bound run goes once, replay refuses");
        AppActionCore.noteScreenSummary(
                "com.example.messages", "Messages", 20000);
        java.util.List<java.util.Map<String, Object>> scroll =
                AppActionCore.parseActions(fence(
                        "{\"type\":\"screen_scroll\",\"direction\":\"down\"}"));
        AppActionCore.ScreenBinding stale =
                AppActionCore.bindScreenAction(scroll.get(0), 21000);
        ok(stale != null && AppActionCore.consumeScreenBinding(
                stale.token, scroll.get(0), "com.example.messages",
                20000 + AppActionCore.SCREEN_BINDING_MS + 1) != null,
                "expired binding refuses");
        AppActionCore.clearScreenBindings();

        System.out.println("AppAction: " + checks + " checks");
    }
}
