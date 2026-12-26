package com.retrozcube.prizora;

import android.app.Notification;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Notification summaries (0.11.14), only if the user switched
 * Notifications on in Settings -> Permissions and granted Android
 * notification access there. Keeps the last 15 notifications'
 * app, title and text in Prizora's private storage so a question
 * like "what did I miss?" can be answered; nothing is sent
 * anywhere until such a question is asked, and then only to the
 * model the user chose. Prizora's own notifications are skipped.
 */
public class PrizoraNotificationListener
        extends NotificationListenerService {

    private static final String PREFS = "prizora_notifications";
    private static final String KEY = "recent";
    private static final int MAX = 15;
    private static final long MAX_AGE_MS = 48L * 3600 * 1000;
    /* Serializes read-modify-write against purge: a post in
       flight during toggle-off must not resurrect the list. */
    private static final Object LOCK = new Object();

    /** Forget everything kept. Called when the switch goes off. */
    static void purge(Context context) {
        synchronized (LOCK) {
            try {
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                        .edit().remove(KEY).commit();
            } catch (Exception ignored) { }
        }
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (sbn == null) {
            return;
        }
        synchronized (LOCK) {
            if (!PhoneAccess.enabled(this, "notifications")) {
                purge(this);   // never resurrect a purged list
                return;
            }
            try {
                SharedPreferences prefs =
                        getSharedPreferences(PREFS, MODE_PRIVATE);
                JSONArray list = new JSONArray(
                        prefs.getString(KEY, "[]"));
                JSONArray next = new JSONArray();
                for (int i = 0; i < list.length(); i++) {
                    JSONObject item = list.optJSONObject(i);
                    if (item != null && !sbn.getKey().equals(
                            item.optString("key"))) {
                        next.put(item);
                    }
                }
                prefs.edit().putString(KEY, next.toString()).apply();
            } catch (Exception ignored) { }
        }
    }

    /**
     * The shade as it already is (audit 0.99.16): when the
     * listener (re)connects -- after a reboot, an update, Android
     * rebinding it -- what is already sitting there counts, not
     * only what posts next. Same gate, same filters, same cap.
     */
    @Override
    public void onListenerConnected() {
        try {
            if (!PhoneAccess.enabled(this, "notifications")) {
                purge(this);
                return;
            }
            StatusBarNotification[] active = getActiveNotifications();
            if (active == null) {
                return;
            }
            java.util.Arrays.sort(active,
                    new java.util.Comparator<StatusBarNotification>() {
                        @Override public int compare(
                                StatusBarNotification a,
                                StatusBarNotification b) {
                            long d = a.getPostTime() - b.getPostTime();
                            return d < 0 ? -1 : d > 0 ? 1 : 0;
                        }
                    });
            for (StatusBarNotification sbn : active) {
                onNotificationPosted(sbn);
            }
        } catch (Exception ignored) { }
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        try {
            /* Collection is gated, not just reading (audit 0.99.4):
               Android access alone never means Prizora keeps
               notifications -- the Permissions switch must be on,
               and anything kept from before it went off is purged. */
            if (!PhoneAccess.enabled(this, "notifications")) {
                purge(this);
                return;
            }
            if (sbn == null || getPackageName().equals(sbn.getPackageName())) {
                return;
            }
            Notification n = sbn.getNotification();
            if (n == null || (n.flags & Notification.FLAG_ONGOING_EVENT) != 0
                    || n.visibility == Notification.VISIBILITY_SECRET
                    || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) {
                return;
            }
            Bundle extras = n.extras;
            CharSequence titleCs = extras == null ? null
                    : extras.getCharSequence(Notification.EXTRA_TITLE);
            CharSequence textCs = extras == null ? null
                    : extras.getCharSequence(Notification.EXTRA_TEXT);
            CharSequence bigCs = extras == null ? null
                    : extras.getCharSequence(Notification.EXTRA_BIG_TEXT);
            String[] lines = null;
            if (extras != null) {
                CharSequence[] raw = extras.getCharSequenceArray(
                        Notification.EXTRA_TEXT_LINES);
                if (raw != null) {
                    lines = new String[raw.length];
                    for (int i = 0; i < raw.length; i++) {
                        lines[i] = raw[i] == null ? "" : raw[i].toString();
                    }
                }
            }
            String title = titleCs == null ? "" : titleCs.toString();
            String text = PhoneAccessCore.notificationText(
                    textCs == null ? "" : textCs.toString(), lines,
                    bigCs == null ? "" : bigCs.toString());
            if (PhoneAccessCore.looksLikeOtp(title, text)) {
                /* A live login code is never kept (audit 0.99.16):
                   "what did I miss" must not hand one to a model.
                   An update that turned into a code also removes
                   whatever was kept under this key before. */
                onNotificationRemoved(sbn);
                return;
            }
            if (title.trim().length() == 0 && text.trim().length() == 0) {
                /* An update that emptied the notification must not
                   leave its earlier words kept as if current. */
                onNotificationRemoved(sbn);
                return;
            }
            String app = sbn.getPackageName();
            try {
                app = String.valueOf(getPackageManager()
                        .getApplicationLabel(getPackageManager()
                                .getApplicationInfo(app, 0)));
            } catch (Exception ignored) { }
            synchronized (LOCK) {
                if (!PhoneAccess.enabled(this, "notifications")) {
                    purge(this);
                    return;
                }
                SharedPreferences prefs =
                        getSharedPreferences(PREFS, MODE_PRIVATE);
                JSONArray list;
                try {
                    list = new JSONArray(prefs.getString(KEY, "[]"));
                } catch (Exception e) {
                    list = new JSONArray();
                }
                JSONArray next = new JSONArray();
                JSONObject item = new JSONObject();
                item.put("key", sbn.getKey());
                item.put("app", app);
                item.put("title", cap(title.trim(), 200));
                item.put("text", cap(text.trim(), 300));
                item.put("at", Math.min(sbn.getPostTime(),
                        System.currentTimeMillis()));
                next.put(item);
                long cutoff = System.currentTimeMillis() - MAX_AGE_MS;
                for (int i = 0; i < list.length()
                        && next.length() < MAX; i++) {
                    JSONObject old = list.optJSONObject(i);
                    if (old == null
                            || sbn.getKey().equals(old.optString("key"))
                            || old.optLong("at") < cutoff) {
                        continue; // update replaces, stale expires
                    }
                    next.put(old);
                }
                prefs.edit().putString(KEY, next.toString()).apply();
            }
        } catch (Exception ignored) { }
    }

    private static String cap(String t, int max) {
        if (t.length() <= max) {
            return t;
        }
        int cut = max;
        if (cut > 0 && Character.isHighSurrogate(t.charAt(cut - 1))) {
            cut--;
        }
        return t.substring(0, cut);
    }

    static String recentText(Context context) {
        return recentText(context, null);
    }

    static String recentText(Context context, String question) {
        try {
            SharedPreferences prefs = context.getSharedPreferences(
                    PREFS, Context.MODE_PRIVATE);
            JSONArray list = new JSONArray(prefs.getString(KEY, "[]"));
            String asked = PhoneAccessCore.nameFilterFor(
                    "notifications", question);
            if (asked != null && asked.length() == 0) {
                /* "notifications from today" named no sender:
                   share nothing, not the unfiltered latest. */
                return "That did not name a sender to filter "
                        + "notifications by, so none were shared.";
            }
            long cutoff = System.currentTimeMillis() - MAX_AGE_MS;
            StringBuilder out = new StringBuilder(
                    "Recent notifications (last 48 hours, newest "
                    + "first):\n");
            SimpleDateFormat fmt = new SimpleDateFormat(
                    "EEE d MMM, h:mm a", Locale.US);
            int shown = 0;
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.getJSONObject(i);
                if (item.optLong("at") < cutoff) {
                    continue;
                }
                if (asked != null
                        && !PhoneAccessCore.addressMatchesName(
                                item.optString("app") + " "
                                        + item.optString("title"),
                                asked)) {
                    continue;
                }
                shown++;
                out.append("- ")
                        .append(fmt.format(new Date(item.optLong("at"))))
                        .append(" ").append(item.optString("app"))
                        .append(": ").append(PhoneAccessCore.redactOtp(
                                item.optString("title"),
                                item.optString("title")));
                /* Anything kept before the OTP rule is redacted
                   on the way out, title and text alike. */
                String text = PhoneAccessCore.redactOtp(
                        item.optString("title"), item.optString("text"));
                if (text.length() > 0) {
                    out.append(" -- ").append(text);
                }
                out.append("\n");
            }
            if (shown == 0) {
                return asked == null
                        ? "No notifications in the last 48 hours."
                        : "No notifications from " + asked
                                + " in the last 48 hours.";
            }
            return out.toString().trim();
        } catch (Exception e) {
            return null;
        }
    }
}
