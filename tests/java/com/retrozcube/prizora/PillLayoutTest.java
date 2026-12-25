package com.retrozcube.prizora;

/**
 * The pill over a real phone's bars. 0.8.0 gave it a fixed small
 * bottom margin in a full-screen window, and button navigation
 * hid half of it -- so that case leads.
 */
public class PillLayoutTest {

    private static int checks = 0;

    private static void ok(boolean condition, String name) {
        if (!condition) {
            throw new AssertionError(name);
        }
        checks++;
        System.out.println("  ok - " + name);
    }

    public static void main(String[] args) {
        // A 1080px phone at 2.75x: 14dp margins are 38px, a button
        // navigation bar about 132px, a gesture bar about 66px.
        int[] buttons = PillLayout.place(1080, 0, 0, 132, 0, 38, 38, 1760);
        ok(buttons[2] == 170 && buttons[2] > 132,
                "button navigation: the whole pill clears the bar, floating");
        ok(buttons[0] == 38 && buttons[1] == 38 && buttons[3] == 1004,
                "even side margins, width between them");

        int[] gesture = PillLayout.place(1080, 0, 0, 66, 0, 38, 38, 1760);
        ok(gesture[2] == 104, "gesture navigation: lower, still floating");

        int[] none = PillLayout.place(1080, 0, 0, 0, 0, 38, 38, 1760);
        ok(none[2] == 38, "no bar at all: just the floating margin");

        // Keyboard inset spans the bar's ground too.
        int[] typing = PillLayout.place(1080, 0, 0, 132, 900, 38, 38, 1760);
        ok(typing[2] == 938,
                "keyboard open: on top of the keyboard, bar not counted twice");
        int[] closing = PillLayout.place(1080, 0, 0, 132, 80, 38, 38, 1760);
        ok(closing[2] == 170,
                "keyboard nearly closed: never sinks below the bar");

        // Landscape: bar down the right side, wide window.
        int[] side = PillLayout.place(2400, 0, 132, 0, 0, 38, 38, 1760);
        ok(side[1] == 170 && side[0] == 38,
                "side navigation bar is honoured, the other side is not padded");
        ok(side[3] == 1760, "landscape: a pill, not a screen-wide strip");
        int[] cutout = PillLayout.place(2400, 90, 0, 66, 0, 38, 38, 1760);
        ok(cutout[0] == 128 && cutout[2] == 104,
                "cutout on the left and a bar below, both honoured");

        int[] unlaid = PillLayout.place(0, 0, 0, 132, 0, 38, 38, 1760);
        ok(unlaid[3] == -1 && unlaid[2] == 170,
                "before layout: match-parent, already above the bar");
        int[] narrow = PillLayout.place(60, 0, 0, 132, 0, 38, 38, 1760);
        ok(narrow[3] == 60 && narrow[0] == 0 && narrow[1] == 0,
                "an absurdly narrow window still gets a usable pill");
        int[] nonsense = PillLayout.place(1080, -50, -50, -50, -50, 38, 38, 1760);
        ok(nonsense[0] == 38 && nonsense[2] == 38 && nonsense[3] == 1004,
                "negative insets are ignored, not obeyed");

        ok(PillLayout.legacySystemBottom(132, 132) == 132
                && PillLayout.legacySystemBottom(66, 132) == 66,
                "old Android: the bar exactly as reported");
        ok(PillLayout.legacySystemBottom(0, 132) == 0,
                "no navigation bar is believed: no bar-sized empty gap");
        // Switching navigation mode between invocations is just
        // new insets: the same pill, a consistent 38px of air.
        ok(PillLayout.place(1080, 0, 0, 132, 0, 38, 38, 1760)[2] - 132 == 38
                && PillLayout.place(1080, 0, 0, 66, 0, 38, 38, 1760)[2] - 66 == 38
                && PillLayout.place(1080, 0, 0, 0, 0, 38, 38, 1760)[2] == 38,
                "buttons, gestures or nothing: the same comfortable float");
        ok(PillLayout.legacySystemBottom(1032, 132) == 132,
                "old Android: a resized window does not count the keyboard twice");

        // Batch 8: landscape + keyboard leaves little room; the
        // scroll floor must not push the header off-screen.
        ok(PillLayout.scrollCap(2000, 484, 1320, 264) == 1320,
                "roomy screen: scroll capped at the dialog max");
        ok(PillLayout.scrollCap(900, 484, 1320, 264) == 416,
                "short screen: scroll takes what is left");
        ok(PillLayout.scrollCap(600, 484, 1320, 264) == 116,
                "landscape keyboard: floor yields, input stays reachable");
        ok(PillLayout.scrollCap(400, 484, 1320, 264) == 0,
                "no room at all: no scroll area, never negative");
        ok(PillLayout.scrollCap(-50, -10, 1320, 264) == 0,
                "nonsense sizes stay sane");

        System.out.println("PillLayout: " + checks + " checks");
    }
}
