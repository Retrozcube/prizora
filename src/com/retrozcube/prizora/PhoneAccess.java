package com.retrozcube.prizora;

import android.Manifest;
import android.app.AppOpsManager;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.ComponentName;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.CalendarContract;
import android.provider.CallLog;
import android.provider.ContactsContract;
import android.provider.Settings;
import android.provider.Telephony;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Phone access (0.11.14): what the AI may see of this phone, when
 * the user switched it on in Settings -> Permissions.
 *
 * Every kind is off until switched on there, and the Android
 * permission is asked only at that moment. Reading re-checks both
 * gates every time -- the saved toggle (core.json, the same file
 * the assistant dialog reads) and the Android grant -- so turning
 * a toggle off, or revoking in Android Settings, stops sharing
 * at once. Amounts are capped hard (recent few, never the lot),
 * and what is read goes only into the one model request the user
 * is making. No telemetry, no server of Prizora's: there is none.
 */
final class PhoneAccess {

    private PhoneAccess() { }

    /** Runtime permission per kind, or null for special access. */
    static String[] runtimePermissions(String kind) {
        if ("calendar".equals(kind)) {
            return new String[]{Manifest.permission.READ_CALENDAR};
        }
        if ("contacts".equals(kind)) {
            return new String[]{Manifest.permission.READ_CONTACTS};
        }
        if ("location".equals(kind)) {
            return new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION};
        }
        if ("sms".equals(kind)) {
            return new String[]{Manifest.permission.READ_SMS};
        }
        if ("calllog".equals(kind)) {
            return new String[]{Manifest.permission.READ_CALL_LOG};
        }
        return null;
    }

    static boolean granted(Context context, String kind) {
        try {
            if ("photos".equals(kind)) {
                return true; // the system picker asks every time
            }
            String[] perms = runtimePermissions(kind);
            if (perms != null) {
                for (String p : perms) {
                    if (context.checkSelfPermission(p)
                            == PackageManager.PERMISSION_GRANTED) {
                        return true;
                    }
                }
                return false;
            }
            if ("notifications".equals(kind)) {
                String enabled = Settings.Secure.getString(
                        context.getContentResolver(),
                        "enabled_notification_listeners");
                ComponentName me = new ComponentName(context,
                        PrizoraNotificationListener.class);
                return enabled != null
                        && enabled.contains(me.flattenToString());
            }
            if ("usage".equals(kind)) {
                AppOpsManager ops = (AppOpsManager) context
                        .getSystemService(Context.APP_OPS_SERVICE);
                int mode = ops.checkOpNoThrow(
                        AppOpsManager.OPSTR_GET_USAGE_STATS,
                        android.os.Process.myUid(),
                        context.getPackageName());
                return mode == AppOpsManager.MODE_ALLOWED;
            }
            if ("accessibility".equals(kind)) {
                String enabled = Settings.Secure.getString(
                        context.getContentResolver(),
                        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
                ComponentName me = new ComponentName(context,
                        PrizoraAccessibilityService.class);
                return enabled != null
                        && enabled.contains(me.flattenToString());
            }
        } catch (Exception ignored) { }
        return false;
    }

    /** Status for the Permissions tab: every kind, granted or not. */
    static String statusJson(Context context) {
        JSONObject out = new JSONObject();
        for (String kind : PhoneAccessCore.KINDS) {
            try {
                out.put(kind, granted(context, kind));
            } catch (Exception ignored) { }
        }
        return out.toString();
    }

    /** The Android screen where a special access is granted. */
    static Intent specialAccessIntent(Context context, String kind) {
        try {
            if ("notifications".equals(kind)) {
                return new Intent(
                        "android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS");
            }
            if ("usage".equals(kind)) {
                return new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
            }
            if ("accessibility".equals(kind)) {
                return new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
            }
        } catch (Exception ignored) { }
        return null;
    }

    /**
     * Toggles as saved by the web UI. Read from core.json so the
     * assistant dialog and this check agree, and so a toggle the
     * UI turned off stops sharing even if a caller asks.
     */
    static List<String> enabledKinds(Context context) {
        try {
            AssistantStore store =
                    new AssistantStore(context.getFilesDir());
            Map<String, Object> core = store.coreMap();
            if (core == null) {
                return new ArrayList<String>();
            }
            return PhoneAccessCore.enabledKinds(
                    AssistantJson.object(core.get("settings")));
        } catch (Exception e) {
            return new ArrayList<String>();
        }
    }

    static boolean enabled(Context context, String kind) {
        return enabledKinds(context).contains(kind);
    }

    /**
     * Context for one question: only kinds the question is about,
     * switched on, and granted. Returns {text, shared:[labels]}
     * as JSON; text is "" when nothing may be shared.
     */
    static String contextJson(Context context, String question) {
        List<String[]> items = contextItems(context, question);
        JSONObject out = new JSONObject();
        JSONArray shared = new JSONArray();
        for (String[] item : items) {
            shared.put(PhoneAccessCore.label(item[0]));
        }
        try {
            out.put("text", PhoneAccessCore.contextText(items));
            out.put("shared", shared);
        } catch (Exception ignored) { }
        return out.toString();
    }

    static List<String[]> contextItems(Context context, String question) {
        List<String[]> items = new ArrayList<String[]>();
        List<String> enabled = enabledKinds(context);
        for (String kind : PhoneAccessCore.kindsFor(question)) {
            if (!enabled.contains(kind) || !granted(context, kind)) {
                continue;
            }
            String text = null;
            try {
                text = read(context, kind, question);
            } catch (Exception ignored) { }
            if (text != null && text.trim().length() > 0) {
                items.add(new String[]{kind, cap(text, 4000)});
            }
        }
        return items;
    }

    private static String cap(String text, int max) {
        String t = text == null ? "" : text.trim();
        return t.length() <= max ? t : t.substring(0, max) + "\n[more not shared]";
    }

    private static String when(long ms) {
        return new SimpleDateFormat("EEE d MMM, h:mm a", Locale.US)
                .format(new Date(ms));
    }

    private static String whenUtcDay(long ms) {
        SimpleDateFormat f = new SimpleDateFormat(
                "EEE d MMM 'all day'", Locale.US);
        f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        return f.format(new Date(ms));
    }

    private static String read(Context context, String kind,
                               String question) {
        if ("calendar".equals(kind)) return calendar(context);
        if ("contacts".equals(kind)) return contacts(context, question);
        if ("location".equals(kind)) return location(context);
        if ("notifications".equals(kind)) {
            return PrizoraNotificationListener.recentText(context);
        }
        if ("sms".equals(kind)) return sms(context, question);
        if ("calllog".equals(kind)) return callLog(context);
        if ("usage".equals(kind)) return usage(context);
        if ("accessibility".equals(kind)) {
            return PrizoraAccessibilityService.screenSummary();
        }
        return null;
    }

    private static String calendar(Context context) {
        long now = System.currentTimeMillis();
        Uri.Builder builder = CalendarContract.Instances.CONTENT_URI
                .buildUpon();
        ContentUris.appendId(builder, now);
        ContentUris.appendId(builder, now + 14L * 24 * 3600 * 1000);
        Cursor c = context.getContentResolver().query(builder.build(),
                new String[]{CalendarContract.Instances.TITLE,
                        CalendarContract.Instances.BEGIN,
                        CalendarContract.Instances.END,
                        CalendarContract.Instances.EVENT_LOCATION,
                        CalendarContract.Instances.ALL_DAY},
                null, null, CalendarContract.Instances.BEGIN + " ASC");
        if (c == null) return null;
        StringBuilder out = new StringBuilder();
        int n = 0;
        try {
            while (c.moveToNext() && n < 20) {
                String title = c.getString(0);
                long begin = c.getLong(1);
                String place = c.getString(3);
                boolean allDay = c.getInt(4) != 0;
                /* All-day instances begin at UTC midnight; local
                   formatting showed the previous evening. */
                out.append("- ").append(allDay ? whenUtcDay(begin)
                        : when(begin)).append(": ")
                        .append(title == null ? "(no title)" : title);
                if (place != null && place.trim().length() > 0) {
                    out.append(" at ").append(place.trim());
                }
                out.append("\n");
                n++;
            }
        } finally {
            c.close();
        }
        return n == 0 ? "Nothing on the calendar in the next 14 days."
                : "Next 14 days:\n" + out.toString().trim();
    }

    private static String contacts(Context context, String question) {
        // Names the question mentions: words that are not the ask.
        String q = question == null ? "" : question;
        List<String> words = new ArrayList<String>();
        for (String w : q.replaceAll("[^\\p{L} ]", " ").split("\\s+")) {
            String lower = w.toLowerCase(Locale.US);
            if (w.length() > 2 && !lower.matches(
                    "text|message|call|ring|phone|number|contact|"
                    + "contacts|what|who|the|for|please|send|tell|ask")) {
                words.add(w);
            }
        }
        StringBuilder out = new StringBuilder();
        int found = 0;
        for (String word : words) {
            if (found >= 5) break;
            Cursor c = context.getContentResolver().query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    new String[]{
                            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                            ContactsContract.CommonDataKinds.Phone.NUMBER},
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
                            + " LIKE ?",
                    new String[]{"%" + word.replace("%", "").replace("_", "") + "%"}, null);
            if (c == null) continue;
            try {
                while (c.moveToNext() && found < 5) {
                    String name = c.getString(0);
                    String number = c.getString(1);
                    if (name == null || number == null) continue;
                    String line = "- " + name + ": " + number;
                    if (out.indexOf(line) < 0) {
                        out.append(line).append("\n");
                        found++;
                    }
                }
            } finally {
                c.close();
            }
        }
        return found == 0
                ? "No contact matched the name in the question."
                : out.toString().trim();
    }

    private static volatile Location lastFix;

    /** Ask for one fix in the background, for the next question. */
    static void warmLocation(final Context context) {
        if (!granted(context, "location")) {
            return;
        }
        try {
            final LocationManager lm = (LocationManager) context
                    .getSystemService(Context.LOCATION_SERVICE);
            LocationListener listener = new LocationListener() {
                @Override public void onLocationChanged(Location l) {
                    lastFix = l;
                    try { lm.removeUpdates(this); } catch (Exception ignored) { }
                }
                @Override public void onStatusChanged(String p, int s,
                                                      Bundle b) { }
                @Override public void onProviderEnabled(String p) { }
                @Override public void onProviderDisabled(String p) { }
            };
            String provider = lm.isProviderEnabled(
                    LocationManager.GPS_PROVIDER)
                    ? LocationManager.GPS_PROVIDER
                    : LocationManager.NETWORK_PROVIDER;
            lm.requestLocationUpdates(provider, 0, 0, listener,
                    Looper.getMainLooper());
            new Handler(Looper.getMainLooper()).postDelayed(
                    new Runnable() {
                        @Override public void run() {
                            try { lm.removeUpdates(listener); }
                            catch (Exception ignored) { }
                        }
                    }, 30000);
        } catch (Exception ignored) { }
    }

    private static String location(Context context) {
        Location best = lastFix;
        try {
            LocationManager lm = (LocationManager) context
                    .getSystemService(Context.LOCATION_SERVICE);
            for (String provider : lm.getProviders(true)) {
                Location l = lm.getLastKnownLocation(provider);
                if (l != null && (best == null
                        || l.getTime() > best.getTime())) {
                    best = l;
                }
            }
        } catch (Exception ignored) { }
        warmLocation(context);
        if (best == null) {
            return "Location is on but the phone has no fix yet; "
                    + "ask again in a moment.";
        }
        long ageMin = Math.max(0,
                (System.currentTimeMillis() - best.getTime()) / 60000);
        /* Three decimals is about 100 m -- plenty for "near me",
           without handing the model a doorstep (audit 0.99.4). */
        return String.format(Locale.US,
                "Latitude %.3f, longitude %.3f (about %d m accurate, "
                + "fix %d minutes old).",
                best.getLatitude(), best.getLongitude(),
                Math.round(best.getAccuracy()), ageMin);
    }

    private static String sms(Context context, String question) {
        Cursor c = context.getContentResolver().query(
                Telephony.Sms.Inbox.CONTENT_URI,
                new String[]{Telephony.Sms.ADDRESS, Telephony.Sms.BODY,
                        Telephony.Sms.DATE},
                null, null, Telephony.Sms.DATE + " DESC");
        if (c == null) return null;
        StringBuilder out = new StringBuilder("Most recent texts:\n");
        int n = 0;
        try {
            while (c.moveToNext() && n < 10) {
                String from = c.getString(0);
                String body = c.getString(1);
                long date = c.getLong(2);
                out.append("- ").append(when(date)).append(" from ")
                        .append(from == null ? "unknown" : from)
                        .append(": ")
                        .append(body == null ? "" : cap(body, 300))
                        .append("\n");
                n++;
            }
        } finally {
            c.close();
        }
        return n == 0 ? "No text messages in the inbox."
                : out.toString().trim();
    }

    private static String callLog(Context context) {
        Cursor c = context.getContentResolver().query(
                CallLog.Calls.CONTENT_URI,
                new String[]{CallLog.Calls.CACHED_NAME,
                        CallLog.Calls.NUMBER, CallLog.Calls.TYPE,
                        CallLog.Calls.DATE, CallLog.Calls.DURATION},
                null, null, CallLog.Calls.DATE + " DESC");
        if (c == null) return null;
        StringBuilder out = new StringBuilder("Most recent calls:\n");
        int n = 0;
        try {
            while (c.moveToNext() && n < 10) {
                String name = c.getString(0);
                String number = c.getString(1);
                int type = c.getInt(2);
                long date = c.getLong(3);
                long secs = c.getLong(4);
                String kind = type == CallLog.Calls.INCOMING_TYPE
                        ? "incoming"
                        : type == CallLog.Calls.OUTGOING_TYPE
                                ? "outgoing"
                                : type == CallLog.Calls.MISSED_TYPE
                                        ? "missed" : "call";
                out.append("- ").append(when(date)).append(" ")
                        .append(kind).append(": ")
                        .append(name != null && name.length() > 0
                                ? name + " (" + number + ")" : number);
                if (secs > 0) {
                    out.append(", ").append(secs / 60).append("m ")
                            .append(secs % 60).append("s");
                }
                out.append("\n");
                n++;
            }
        } finally {
            c.close();
        }
        return n == 0 ? "No calls in the call log."
                : out.toString().trim();
    }

    private static String usage(Context context) {
        UsageStatsManager manager = (UsageStatsManager) context
                .getSystemService(Context.USAGE_STATS_SERVICE);
        long now = System.currentTimeMillis();
        List<UsageStats> stats = manager.queryUsageStats(
                UsageStatsManager.INTERVAL_WEEKLY,
                now - 7L * 24 * 3600 * 1000, now);
        if (stats == null || stats.isEmpty()) {
            return "No app usage recorded in the last 7 days yet.";
        }
        Map<String, Long> totals = new HashMap<String, Long>();
        for (UsageStats s : stats) {
            long fg = s.getTotalTimeInForeground();
            if (fg <= 0) continue;
            Long had = totals.get(s.getPackageName());
            totals.put(s.getPackageName(), (had == null ? 0 : had) + fg);
        }
        List<Map.Entry<String, Long>> rows =
                new ArrayList<Map.Entry<String, Long>>(totals.entrySet());
        Collections.sort(rows,
                new Comparator<Map.Entry<String, Long>>() {
                    @Override public int compare(
                            Map.Entry<String, Long> a,
                            Map.Entry<String, Long> b) {
                        return b.getValue().compareTo(a.getValue());
                    }
                });
        PackageManager pm = context.getPackageManager();
        StringBuilder out = new StringBuilder(
                "Foreground time, last 7 days:\n");
        int n = 0;
        for (Map.Entry<String, Long> row : rows) {
            if (n >= 10) break;
            String label = row.getKey();
            try {
                label = String.valueOf(pm.getApplicationLabel(
                        pm.getApplicationInfo(row.getKey(), 0)));
            } catch (Exception ignored) { }
            long mins = row.getValue() / 60000;
            out.append("- ").append(label).append(": ")
                    .append(mins / 60).append("h ")
                    .append(mins % 60).append("m\n");
            n++;
        }
        return n == 0 ? "No app usage recorded in the last 7 days yet."
                : out.toString().trim();
    }
}
