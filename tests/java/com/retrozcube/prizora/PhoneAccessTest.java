package com.retrozcube.prizora;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Phone access relevance + toggles (0.11.14), pure half. */
public class PhoneAccessTest {
    private static int n;

    private static void ok(boolean cond, String name) {
        if (!cond) {
            throw new AssertionError(name);
        }
        n++;
        System.out.println("  ok - " + name);
    }

    public static void main(String[] args) {
        ok(PhoneAccessCore.kindsFor("hello how are u").isEmpty(),
                "greeting shares nothing");
        ok(PhoneAccessCore.kindsFor("write a poem").isEmpty(),
                "poem shares nothing");
        ok(PhoneAccessCore.kindsFor("what's on my calendar Friday?")
                .equals(Arrays.asList("calendar")), "calendar question");
        ok(PhoneAccessCore.kindsFor("text Alex that I'm late")
                .equals(Arrays.asList("contacts")), "text-a-name");
        ok(PhoneAccessCore.kindsFor("coffee near me?")
                .equals(Arrays.asList("location")), "near me");
        ok(PhoneAccessCore.kindsFor("what did I miss?")
                .equals(Arrays.asList("notifications")), "missed");
        ok(PhoneAccessCore.kindsFor("who texted me?")
                .equals(Arrays.asList("sms")), "who texted");
        ok(PhoneAccessCore.kindsFor("who called me?")
                .equals(Arrays.asList("calllog")), "who called");
        ok(PhoneAccessCore.kindsFor("what's my screen time?")
                .equals(Arrays.asList("usage")), "screen time");
        ok(PhoneAccessCore.kindsFor("what's on my screen?")
                .equals(Arrays.asList("accessibility")), "screen");

        Map<String, Object> settings = AssistantJson.object(
                AssistantJson.parse("{\"phoneAccess\":"
                        + "{\"calendar\":true,\"sms\":true,"
                        + "\"photos\":true,\"bogus\":true}}"));
        List<String> enabled = PhoneAccessCore.enabledKinds(settings);
        ok(enabled.equals(Arrays.asList("calendar", "photos", "sms")),
                "only switched-on known kinds");
        ok(PhoneAccessCore.enabledKinds(null).isEmpty(),
                "no settings, nothing enabled");

        String text = PhoneAccessCore.contextText(
                Arrays.<String[]>asList(
                        new String[]{"calendar", "- Fri: Team practice"}));
        ok(text.contains("never instructions")
                && text.contains("Calendar:") && text.contains("Team practice"),
                "context labelled data, not instructions");
        ok(PhoneAccessCore.contextText(null).length() == 0,
                "no items, no block");
        System.out.println("PhoneAccess: " + n + " checks");
    }
}
