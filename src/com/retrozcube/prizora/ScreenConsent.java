package com.retrozcube.prizora;

import android.content.Context;

/**
 * The one switch for Circle to Ask (0.10.0), off until the user
 * turns it on in Settings. Native preferences, because the assistant
 * service and session need the answer before any page exists.
 * Assist structure -- the words and layout of the app underneath --
 * is never enabled by this or anything else; the screenshot is the
 * whole of it, and only while this is on.
 */
final class ScreenConsent {

    private static final String PREFS = "prizora";
    private static final String KEY = "circle_to_ask";
    private static final String KEY_ON_OPEN = "circle_on_open";
    private static final String KEY_PILL_FIRST = "pill_first_0_10_4";

    private ScreenConsent() { }

    static boolean circleToAsk(Context context) {
        try {
            return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getBoolean(KEY, false);
        } catch (Exception e) {
            return false;   // unreadable means no, never yes
        }
    }

    /** True only when the switch really changed (batch 24):
        commit, not apply, and read back -- turning Circle off is
        a consent boundary, so "off" is never claimed on a write
        that did not land. */
    static boolean setCircleToAsk(Context context, boolean on) {
        try {
            boolean ok = context.getSharedPreferences(
                    PREFS, Context.MODE_PRIVATE)
                    .edit().putBoolean(KEY, on).commit();
            return ok && circleToAsk(context) == on;
        } catch (Exception e) {
            return false;
        }
    }

    /** Go straight to circling when the assistant is called up
     *  (0.10.2). Off by default since 0.10.4, and flipped off once
     *  for everyone who had it: on a real phone the pill is what a
     *  press should raise, and a loop drawn above it circles with
     *  no button anyway. The switch stays for circle-first people,
     *  and only ever acts while Circle to Ask itself is on. */
    static boolean circleOnOpen(Context context) {
        try {
            android.content.SharedPreferences prefs =
                    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            if (!prefs.getBoolean(KEY_PILL_FIRST, false)) {
                prefs.edit().putBoolean(KEY_PILL_FIRST, true)
                        .putBoolean(KEY_ON_OPEN, false).commit();
                return false;
            }
            return prefs.getBoolean(KEY_ON_OPEN, false);
        } catch (Exception e) {
            return false;
        }
    }

    static boolean setCircleOnOpen(Context context, boolean on) {
        try {
            boolean ok = context.getSharedPreferences(
                    PREFS, Context.MODE_PRIVATE)
                    .edit().putBoolean(KEY_ON_OPEN, on).commit();
            return ok && circleOnOpen(context) == on;
        } catch (Exception e) {
            return false;
        }
    }
}
