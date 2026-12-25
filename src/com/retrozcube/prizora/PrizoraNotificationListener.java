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

    /** Forget everything kept. Called when the switch goes off. */
    static void purge(Context context) {
        try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().remove(KEY).apply();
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
            if (n == null || (n.flags & Notification.FLAG_ONGOING_EVENT) != 0) {
                return;
            }
            Bundle extras = n.extras;
            String title = extras == null ? ""
                    : String.valueOf(extras.getCharSequence(
                            Notification.EXTRA_TITLE, ""));
            String text = extras == null ? ""
                    : String.valueOf(extras.getCharSequence(
                            Notification.EXTRA_TEXT, ""));
            if (title.trim().length() == 0 && text.trim().length() == 0) {
                return;
            }
            String app = sbn.getPackageName();
            try {
                app = String.valueOf(getPackageManager()
                        .getApplicationLabel(getPackageManager()
                                .getApplicationInfo(app, 0)));
            } catch (Exception ignored) { }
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
            item.put("app", app);
            item.put("title", title.trim().length() > 200
                    ? title.trim().substring(0, 200) : title.trim());
            item.put("text", text.trim().length() > 300
                    ? text.trim().substring(0, 300) : text.trim());
            item.put("at", sbn.getPostTime());
            next.put(item);
            for (int i = 0; i < list.length() && next.length() < MAX; i++) {
                next.put(list.get(i));
            }
            prefs.edit().putString(KEY, next.toString()).apply();
        } catch (Exception ignored) { }
    }

    static String recentText(Context context) {
        try {
            SharedPreferences prefs = context.getSharedPreferences(
                    PREFS, Context.MODE_PRIVATE);
            JSONArray list = new JSONArray(prefs.getString(KEY, "[]"));
            if (list.length() == 0) {
                return "No notifications have arrived since "
                        + "notification access was switched on.";
            }
            StringBuilder out = new StringBuilder("Recent notifications:\n");
            SimpleDateFormat fmt = new SimpleDateFormat(
                    "EEE d MMM, h:mm a", Locale.US);
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.getJSONObject(i);
                out.append("- ")
                        .append(fmt.format(new Date(item.optLong("at"))))
                        .append(" ").append(item.optString("app"))
                        .append(": ").append(item.optString("title"));
                String text = item.optString("text");
                if (text.length() > 0) {
                    out.append(" -- ").append(text);
                }
                out.append("\n");
            }
            return out.toString().trim();
        } catch (Exception e) {
            return null;
        }
    }
}
