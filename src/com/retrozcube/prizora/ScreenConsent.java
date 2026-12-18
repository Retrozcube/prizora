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

    private ScreenConsent() { }

    static boolean circleToAsk(Context context) {
        try {
            return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getBoolean(KEY, false);
        } catch (Exception e) {
            return false;   // unreadable means no, never yes
        }
    }

    static void setCircleToAsk(Context context, boolean on) {
        try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putBoolean(KEY, on).apply();
        } catch (Exception ignored) { }
    }

    /** Go straight to circling when the assistant is called up
     *  (0.10.2), no button tap. On by default, but it only ever
     *  acts while Circle to Ask itself is on above. */
    static boolean circleOnOpen(Context context) {
        try {
            return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getBoolean(KEY_ON_OPEN, true);
        } catch (Exception e) {
            return false;
        }
    }

    static void setCircleOnOpen(Context context, boolean on) {
        try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putBoolean(KEY_ON_OPEN, on).apply();
        } catch (Exception ignored) { }
    }
}
