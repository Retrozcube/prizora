package com.retrozcube.prizora;

/**
 * Where the assistant pill sits, as plain arithmetic.
 *
 * The session window Android hands an assistant is the whole
 * screen, behind the navigation bar -- on a phone with button
 * navigation that bar is a solid strip, so a pill given only a
 * small bottom margin is half hidden under it. That is exactly
 * what shipped in 0.8.0 and what a real phone showed at once.
 *
 * So the pill is placed from the window insets instead: above
 * whichever is taller, the system bars or the keyboard, plus a
 * floating margin so it hovers rather than glues itself to the
 * edge. The keyboard inset already spans the navigation bar's
 * ground, so the two are never added together -- adding them
 * would float the pill a navigation bar too high every time the
 * keyboard opens. Side insets matter too: in landscape some
 * phones put the navigation bar down one side.
 *
 * No Android types here, so the cases that bite (button bar,
 * gesture bar, keyboard, side bar, nonsense) run on a plain JVM.
 */
final class PillLayout {

    private PillLayout() { }

    /**
     * @return {leftMargin, rightMargin, bottomMargin, width} in
     *         pixels. Width is capped so the pill stays a pill in
     *         landscape and on tablets instead of stretching the
     *         whole screen; a window too narrow for the margins
     *         still gets a usable pill rather than a negative one.
     */
    static int[] place(int windowWidth, int systemLeft, int systemRight,
                       int systemBottom, int keyboardBottom,
                       int sideMargin, int floatingMargin, int maxWidth) {
        int left = Math.max(0, sideMargin) + Math.max(0, systemLeft);
        int right = Math.max(0, sideMargin) + Math.max(0, systemRight);
        int ground = Math.max(Math.max(0, systemBottom),
                Math.max(0, keyboardBottom));
        int bottom = ground + Math.max(0, floatingMargin);
        int available = windowWidth - left - right;
        int width;
        if (windowWidth <= 0) {
            // Not laid out yet: the caller re-places the pill the
            // moment insets or a size arrive, so say "as wide as
            // the margins allow" with the width Android reads as
            // match-parent.
            width = -1;
        } else if (available <= 0) {
            width = windowWidth;
            left = 0;
            right = 0;
        } else {
            width = maxWidth > 0 ? Math.min(available, maxWidth) : available;
        }
        return new int[]{left, right, bottom, width};
    }

    /**
     * Before Android 11 there is no separate keyboard inset, and
     * the window is resized above the keyboard instead. A system
     * bottom inset far taller than the navigation bar there is the
     * keyboard being counted a second time, so it is held to the
     * bar: the pill may hover a little high over the keyboard on
     * an old phone, but it is never under the bar or off screen.
     */
    /**
     * How tall the scrolling part may be (batch 8). The floor is a
     * wish, not a promise: in landscape with the keyboard up there
     * may not be room for the floor plus the chrome around it, and
     * forcing it pushed the pill's header off the top of the screen.
     * The input row staying reachable beats a taller transcript.
     */
    static int scrollCap(int available, int chrome, int max, int floor) {
        int room = Math.max(0, available - Math.max(0, chrome));
        int cap = max > 0 ? Math.min(max, room) : room;
        if (cap < floor && room >= floor) {
            cap = floor;
        }
        return Math.max(0, cap);
    }

    static int legacySystemBottom(int systemBottom, int navigationBar) {
        if (systemBottom <= 0) {
            // No navigation bar is a real answer -- gesture
            // navigation with the hint off, or a hidden bar.
            // Inventing one here would leave a bar-sized empty
            // gap under the pill for exactly those users.
            return 0;
        }
        if (navigationBar > 0 && systemBottom > navigationBar * 2) {
            return navigationBar;
        }
        return systemBottom;
    }
}
