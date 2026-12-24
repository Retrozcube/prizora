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

        System.out.println("AppAction: " + checks + " checks");
    }
}
