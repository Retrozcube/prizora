package com.retrozcube.prizora;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.provider.AlarmClock;
import android.provider.CalendarContract;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * App actions (0.11.13), the native half: one validated action in,
 * one Android intent out, only ever from a tap on its card. Every
 * action lands in the user's own app with its own confirmation --
 * the calendar editor, the clock's set-alarm screen, a text draft
 * that is never auto-sent, the dialer that never auto-calls.
 * Prizora itself gains no new powers: no calendar, contacts, SMS or
 * phone permission, and no QUERY_ALL_PACKAGES -- the manifest
 * <queries> block names just the intent shapes used here, which is
 * also what makes the launcher list visible for open-app matching.
 *
 * Returns "ok" or a plain-words reason it could not.
 */
final class AppActions {

    private AppActions() { }

    static String run(Context context, String actionJson) {
        Map<String, Object> raw;
        try {
            raw = AssistantJson.object(AssistantJson.parse(actionJson));
        } catch (Exception e) {
            raw = null;
        }
        /* Re-validated here, always: the card was drawn from the
           same rules, but model output reaching an intent gets
           checked at the door regardless of who carried it. */
        Map<String, Object> a = AppActionCore.validate(raw);
        if (a == null) {
            return "That action was not understood, so nothing was opened.";
        }
        String type = String.valueOf(a.get("type"));
        if (type.startsWith("screen_")) {
            // One confirmed card, one action -- and both gates
            // re-checked here: the Permissions toggle and the
            // Android accessibility grant.
            if (!PhoneAccess.enabled(context, "accessibility")
                    || !PhoneAccess.granted(context, "accessibility")) {
                return "Screen access is off. Turn it on in "
                        + "Settings -> Permissions first.";
            }
            /* Bound to package + timestamp + one use (audit
               0.99.16): the token minted when the card was drawn
               must still match this action, this app in front,
               and its two-minute window. */
            String token = raw == null || raw.get("screenToken") == null
                    ? null : String.valueOf(raw.get("screenToken"));
            String front =
                    PrizoraAccessibilityService.foregroundPackage();
            String refused = AppActionCore.consumeScreenBinding(
                    token, a, front, android.os.SystemClock.elapsedRealtime());
            if (refused != null) {
                return refused;
            }
            if ("screen_tap".equals(type)) {
                Double x = a.get("x") instanceof Number
                        ? ((Number) a.get("x")).doubleValue() : null;
                Double y = a.get("y") instanceof Number
                        ? ((Number) a.get("y")).doubleValue() : null;
                return PrizoraAccessibilityService.tap(
                        a.get("text") == null ? null
                                : String.valueOf(a.get("text")), x, y,
                        front);
            }
            if ("screen_scroll".equals(type)) {
                return PrizoraAccessibilityService.scroll(
                        "down".equals(String.valueOf(a.get("direction"))),
                        front);
            }
            return PrizoraAccessibilityService.globalAction(
                    "screen_home".equals(type) ? "home" : "back", front);
        }
        try {
            Intent intent = intentFor(context, a);
            if (intent == null) {
                return "That app does not seem to be on this phone.";
            }
            if (!(context instanceof Activity)) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            context.startActivity(intent);
            return "ok";
        } catch (ActivityNotFoundException e) {
            return "No app on this phone can do that.";
        } catch (Exception e) {
            return "That could not be opened.";
        }
    }

    private static Intent intentFor(Context context,
                                    Map<String, Object> a) {
        String type = String.valueOf(a.get("type"));

        if ("calendar".equals(type)) {
            Intent intent = new Intent(Intent.ACTION_INSERT)
                    .setData(CalendarContract.Events.CONTENT_URI)
                    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME,
                            ((Number) a.get("startMs")).longValue())
                    .putExtra(CalendarContract.EXTRA_EVENT_END_TIME,
                            ((Number) a.get("endMs")).longValue())
                    .putExtra(CalendarContract.Events.TITLE,
                            String.valueOf(a.get("title")));
            if (a.get("location") != null) {
                intent.putExtra(CalendarContract.Events.EVENT_LOCATION,
                        String.valueOf(a.get("location")));
            }
            if (a.get("description") != null) {
                intent.putExtra(CalendarContract.Events.DESCRIPTION,
                        String.valueOf(a.get("description")));
            }
            return intent;
        }
        if ("maps".equals(type)) {
            String uri;
            if (a.get("lat") != null && a.get("lng") != null) {
                String coords = a.get("lat") + "," + a.get("lng");
                String label = a.get("label") != null
                        ? String.valueOf(a.get("label"))
                        : a.get("query") != null
                                ? String.valueOf(a.get("query")) : coords;
                uri = "geo:" + coords + "?q=" + coords
                        + "(" + Uri.encode(label) + ")";
            } else {
                uri = "geo:0,0?q=" + Uri.encode(String.valueOf(a.get("query")));
            }
            return new Intent(Intent.ACTION_VIEW, Uri.parse(uri));
        }
        if ("alarm".equals(type)) {
            Intent intent = new Intent(AlarmClock.ACTION_SET_ALARM)
                    .putExtra(AlarmClock.EXTRA_HOUR,
                            ((Number) a.get("hour")).intValue())
                    .putExtra(AlarmClock.EXTRA_MINUTES,
                            ((Number) a.get("minute")).intValue())
                    /* The clock app shows it first; the user confirms. */
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, false);
            if (a.get("label") != null) {
                intent.putExtra(AlarmClock.EXTRA_MESSAGE,
                        String.valueOf(a.get("label")));
            }
            List<Object> days = AssistantJson.array(a.get("days"));
            if (days != null && !days.isEmpty()) {
                ArrayList<Integer> list = new ArrayList<Integer>();
                for (Object d : days) {
                    list.add(Integer.valueOf(((Number) d).intValue()));
                }
                intent.putExtra(AlarmClock.EXTRA_DAYS, list);
            }
            return intent;
        }
        if ("timer".equals(type)) {
            Intent intent = new Intent(AlarmClock.ACTION_SET_TIMER)
                    .putExtra(AlarmClock.EXTRA_LENGTH,
                            ((Number) a.get("seconds")).intValue())
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, false);
            if (a.get("label") != null) {
                intent.putExtra(AlarmClock.EXTRA_MESSAGE,
                        String.valueOf(a.get("label")));
            }
            return intent;
        }
        if ("sms".equals(type)) {
            /* Compose only. There is no send path here at all. */
            String to = a.get("to") == null ? "" : String.valueOf(a.get("to"));
            Intent intent = new Intent(Intent.ACTION_SENDTO,
                    Uri.parse("smsto:" + Uri.encode(to)));
            String body = String.valueOf(a.get("body"));
            if (body.length() > 0) {
                intent.putExtra("sms_body", body);
            }
            return intent;
        }
        if ("call".equals(type)) {
            /* ACTION_DIAL, never ACTION_CALL: the number is shown,
               the user presses call. No phone permission either. */
            return new Intent(Intent.ACTION_DIAL,
                    Uri.parse("tel:" + Uri.encode(
                            String.valueOf(a.get("number")))));
        }
        if ("open_app".equals(type)) {
            return openAppIntent(context, String.valueOf(a.get("app")));
        }
        if ("share".equals(type)) {
            Intent intent = new Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT,
                            String.valueOf(a.get("text")));
            String title = a.get("title") == null
                    ? "Share" : String.valueOf(a.get("title"));
            if (a.get("title") != null) {
                intent.putExtra(Intent.EXTRA_SUBJECT, title);
            }
            return Intent.createChooser(intent, title);
        }
        return null;
    }

    /**
     * Open an installed app by the name the user said. The launcher
     * list is visible through the manifest <queries> MAIN/LAUNCHER
     * entry -- no QUERY_ALL_PACKAGES. Best fuzzy match wins; a tie
     * or a weak match opens nothing rather than the wrong app.
     */
    private static Intent openAppIntent(Context context, String wanted) {
        PackageManager pm = context.getPackageManager();
        Intent launcher = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> apps = pm.queryIntentActivities(launcher, 0);
        ResolveInfo best = null;
        int bestScore = 0;
        boolean tied = false;
        for (ResolveInfo info : apps) {
            if (info.activityInfo == null
                    || context.getPackageName().equals(
                            info.activityInfo.packageName)) {
                continue;
            }
            CharSequence label = info.loadLabel(pm);
            int score = AppActionCore.matchScore(wanted,
                    label == null ? "" : label.toString());
            if (score > bestScore) {
                bestScore = score;
                best = info;
                tied = false;
            } else if (score == bestScore && score > 0
                    && best != null
                    && !best.activityInfo.packageName.equals(
                            info.activityInfo.packageName)) {
                tied = true;
            }
        }
        if (best == null || bestScore < 40 || tied) {
            return null;
        }
        return pm.getLaunchIntentForPackage(best.activityInfo.packageName);
    }
}
