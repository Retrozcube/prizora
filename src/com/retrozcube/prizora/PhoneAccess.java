package com.retrozcube.prizora;

import android.Manifest;
import android.app.AppOpsManager;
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
import android.os.SystemClock;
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
                return componentEnabled(enabled, new ComponentName(
                        context, PrizoraNotificationListener.class));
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
                return componentEnabled(enabled, new ComponentName(
                        context, PrizoraAccessibilityService.class));
            }
        } catch (Exception ignored) { }
        return false;
    }

    /** Exact component match in a colon-joined settings list:
     *  substring matching can false-positive on a lookalike. */
    private static boolean componentEnabled(String enabled,
                                            ComponentName me) {
        if (enabled == null) {
            return false;
        }
        for (String part : enabled.split(":")) {
            ComponentName c = ComponentName.unflattenFromString(
                    part.trim());
            if (me.equals(c)) {
                return true;
            }
        }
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
    /* The saved toggles, cached by core.json's stamp (audit
       0.99.16): the notification listener asked on every post,
       and each ask re-read and re-parsed the whole core. The
       deny list below is never cached -- turning a switch off
       must stop sharing at once, stamp or no stamp. */
    /* Stamp and kinds travel as one holder (batch 10): two
       separate volatiles could be read torn -- kinds from one
       save paired with the stamp of another -- by the listener,
       pill and bridge threads asking at once. */
    private static final class KindsCache {
        final String stamp;
        final List<String> kinds;
        KindsCache(String stamp, List<String> kinds) {
            this.stamp = stamp;
            this.kinds = kinds;
        }
    }
    private static volatile KindsCache kindsCache;

    static List<String> enabledKinds(Context context) {
        List<String> kinds;
        try {
            File dir = new File(context.getFilesDir(), "prizora-data");
            File coreFile = new File(dir, "core.json");
            File bakFile = new File(dir, "core.json.bak");
            String stamp = coreFile.lastModified() + ":" + coreFile.length()
                    + ":" + bakFile.lastModified() + ":" + bakFile.length();
            KindsCache cached = kindsCache;
            if (cached == null || !stamp.equals(cached.stamp)) {
                AssistantStore store =
                        new AssistantStore(context.getFilesDir());
                Map<String, Object> core = store.coreMap();
                kinds = core == null ? new ArrayList<String>()
                        : PhoneAccessCore.enabledKinds(
                                AssistantJson.object(core.get("settings")));
                kindsCache = new KindsCache(stamp, kinds);
            } else {
                kinds = cached.kinds;
            }
        } catch (Exception e) {
            kinds = new ArrayList<String>();
        }
        java.util.Set<String> denied = deniedKinds(context);
        if (denied.isEmpty()) {
            return new ArrayList<String>(kinds);
        }
        List<String> out = new ArrayList<String>();
        for (String kind : kinds) {
            if (!denied.contains(kind)) {
                out.add(kind);
            }
        }
        return out;
    }

    /**
     * The native deny list (audit 0.99.16): turning a switch off
     * records the no here, in native storage, before the UI may
     * say "off". Even if the web save then fails, or core.json is
     * damaged and an older .bak still says on, the kind stays
     * denied until the user turns it on again and that save is
     * verified. Fail closed, in that order.
     */
    private static android.content.SharedPreferences denyPrefs(
            Context context) {
        return context.getSharedPreferences("phone-access-deny",
                Context.MODE_PRIVATE);
    }

    static java.util.Set<String> deniedKinds(Context context) {
        try {
            return new java.util.HashSet<String>(denyPrefs(context)
                    .getStringSet("kinds",
                            new java.util.HashSet<String>()));
        } catch (Exception e) {
            // Fail closed (batch 12): an unreadable deny list must
            // not resurrect kinds the user switched off. Every
            // kind counts as denied until the list reads again;
            // deny() then records its kind into that full set, and
            // allow() can only clear the one kind the user just
            // switched on with a verified save.
            java.util.Set<String> all =
                    new java.util.HashSet<String>();
            for (String kind : PhoneAccessCore.KINDS) all.add(kind);
            return all;
        }
    }

    /* Deny/allow are read-modify-write on one preference set
       (batch 10): two switches flipped at once from different
       threads could each read the old set and one no was lost.
       One lock, so a recorded no is never overwritten away. */
    private static final Object DENY_LOCK = new Object();

    /** Record a no. True only when it is durably recorded. */
    static boolean deny(Context context, String kind) {
        if (kind == null) return false;
      synchronized (DENY_LOCK) {
        try {
            java.util.Set<String> kinds = deniedKinds(context);
            kinds.add(kind);
            boolean ok = denyPrefs(context).edit()
                    .putStringSet("kinds", kinds).commit();
            if ("location".equals(kind)) {
                clearLocation();
            }
            if ("notifications".equals(kind)) {
                PrizoraNotificationListener.purge(context);
            }
            return ok;
        } catch (Exception e) {
            return false;
        }
      }
    }

    /** Clear a no, only after a verified saved yes. */
    static boolean allow(Context context, String kind) {
        if (kind == null) return false;
      synchronized (DENY_LOCK) {
        try {
            java.util.Set<String> kinds = deniedKinds(context);
            kinds.remove(kind);
            return denyPrefs(context).edit()
                    .putStringSet("kinds", kinds).commit();
        } catch (Exception e) {
            return false;
        }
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
        return contextItems(context, question, false);
    }

    /**
     * allowScreenSnapshot is true only from the assistant
     * pill (0.99.68): the words noted as the pill opened may
     * answer a screen question when Android will not list
     * the windows under the pill. The main app never uses
     * that snapshot -- its screen is Prizora itself.
     */
    static List<String[]> contextItems(Context context, String question,
                                       boolean allowScreenSnapshot) {
        List<String[]> items = new ArrayList<String[]>();
        List<String> enabled = enabledKinds(context);
        for (String kind : PhoneAccessCore.kindsFor(question)) {
            if (!enabled.contains(kind) || !granted(context, kind)) {
                continue;
            }
            String text = null;
            try {
                text = read(context, kind, question,
                        allowScreenSnapshot);
            } catch (Exception ignored) { }
            if (text != null && text.trim().length() > 0) {
                items.add(new String[]{kind, cap(text, 4000)});
            }
        }
        return items;
    }

    private static String cap(String text, int max) {
        String t = text == null ? "" : text.trim();
        if (t.length() <= max) {
            return t;
        }
        int cut = max;
        if (cut > 0 && Character.isHighSurrogate(t.charAt(cut - 1))) {
            cut--;
        }
        return t.substring(0, cut) + "\n[more not shared]";
    }

    private static String when(long ms) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        int thisYear = c.get(java.util.Calendar.YEAR);
        c.setTimeInMillis(ms);
        String pattern = c.get(java.util.Calendar.YEAR) == thisYear
                ? "EEE d MMM, h:mm a" : "EEE d MMM yyyy, h:mm a";
        return new SimpleDateFormat(pattern, Locale.US)
                .format(new Date(ms));
    }

    private static String whenUtcDay(long ms) {
        SimpleDateFormat f = new SimpleDateFormat(
                "EEE d MMM 'all day'", Locale.US);
        f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        return f.format(new Date(ms));
    }

    /**
     * Note the screen under the pill as it opens, only when
     * Screen access is switched on and granted in Android.
     * The words stay in memory in the accessibility service,
     * are dropped when the pill closes, and are shared only
     * if a screen question is asked (0.99.68).
     */
    static void captureScreenSnapshot(Context context) {
        try {
            if (enabled(context, "accessibility")
                    && granted(context, "accessibility")) {
                PrizoraAccessibilityService.captureSnapshot();
            } else {
                PrizoraAccessibilityService.clearSnapshot();
            }
        } catch (Exception ignored) {
            PrizoraAccessibilityService.clearSnapshot();
        }
    }

    static void clearScreenSnapshot() {
        PrizoraAccessibilityService.clearSnapshot();
    }

    private static String read(Context context, String kind,
                               String question,
                               boolean allowScreenSnapshot) {
        if ("calendar".equals(kind)) return calendar(context);
        if ("contacts".equals(kind)) return contacts(context, question);
        if ("location".equals(kind)) return location(context);
        if ("notifications".equals(kind)) {
            return PrizoraNotificationListener.recentText(context, question);
        }
        if ("sms".equals(kind)) return sms(context, question);
        if ("calllog".equals(kind)) return callLog(context, question);
        if ("usage".equals(kind)) return usage(context);
        if ("accessibility".equals(kind)) {
            return PrizoraAccessibilityService.screenSummary(
                    allowScreenSnapshot);
        }
        return null;
    }

    private static String calendar(Context context) {
        long now = System.currentTimeMillis();
        Uri.Builder builder = CalendarContract.Instances.CONTENT_URI
                .buildUpon();
        /* Start a day back so an event already under way is not
           invisible; filter to end > now below. */
        ContentUris.appendId(builder, now - 24L * 3600 * 1000);
        ContentUris.appendId(builder, now + 14L * 24 * 3600 * 1000);
        Cursor c = context.getContentResolver().query(builder.build(),
                new String[]{CalendarContract.Instances.TITLE,
                        CalendarContract.Instances.BEGIN,
                        CalendarContract.Instances.END,
                        CalendarContract.Instances.EVENT_LOCATION,
                        CalendarContract.Instances.ALL_DAY,
                        "eventStatus"},
                null, null, CalendarContract.Instances.BEGIN + " ASC");
        if (c == null) return null;
        StringBuilder out = new StringBuilder();
        int n = 0;
        boolean more = false;
        java.util.Set<String> seen = new java.util.HashSet<String>();
        try {
            while (c.moveToNext()) {
                long begin = c.getLong(1);
                long end = c.getLong(2);
                if (end <= now) continue; // already over
                int status = c.isNull(5) ? -1 : c.getInt(5);
                if (status == CalendarContract.Events.STATUS_CANCELED) {
                    continue;
                }
                String title = c.getString(0);
                String key = begin + "|" + end + "|" + title;
                if (!seen.add(key)) continue; // duplicate calendar copy
                if (n >= 20) {
                    more = true;
                    break;
                }
                String place = c.getString(3);
                boolean allDay = c.getInt(4) != 0;
                /* All-day instances begin at UTC midnight; local
                   formatting showed the previous evening. */
                out.append("- ").append(allDay ? whenUtcDay(begin)
                        : when(begin));
                if (!allDay && end > begin) {
                    out.append(" to ").append(when(end));
                }
                if (begin <= now) {
                    out.append(" (happening now)");
                }
                out.append(": ")
                        .append(title == null ? "(no title)"
                                : cap(title.replaceAll("\\s+", " "), 120));
                if (place != null && place.trim().length() > 0) {
                    out.append(" at ").append(
                            cap(place.trim().replaceAll("\\s+", " "), 80));
                }
                out.append("\n");
                n++;
            }
        } finally {
            c.close();
        }
        if (n == 0) {
            return "Nothing on the calendar in the next 14 days.";
        }
        return "Next 14 days" + (more
                ? " (first 20 shown; more exist, so do not claim "
                        + "the user is free from this alone)" : "")
                + ":\n" + out.toString().trim();
    }

    private static String contacts(Context context, String question) {
        String asked = PhoneAccessCore.nameFilterFor("contacts", question);
        if (asked == null || asked.length() == 0) {
            return "No name was given to look up in contacts.";
        }
        String first = asked.split("\\s+")[0];
        Cursor c = context.getContentResolver().query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                new String[]{
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER,
                        ContactsContract.CommonDataKinds.Phone.TYPE,
                        ContactsContract.CommonDataKinds.Phone.CONTACT_ID},
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
                        + " LIKE ?",
                new String[]{"%" + first.replace("%", "").replace("_", "")
                        + "%"}, null);
        if (c == null) {
            return "No contact matched \"" + asked + "\".";
        }
        // rank, name, number, type label
        List<String[]> rows = new ArrayList<String[]>();
        java.util.Set<String> seen = new java.util.HashSet<String>();
        try {
            int scanned = 0;
            while (c.moveToNext() && scanned < 200) {
                scanned++;
                String name = c.getString(0);
                String number = c.getString(1);
                if (name == null || number == null) continue;
                int rank = PhoneAccessCore.contactRank(asked, name);
                if (rank == 0) continue;
                String key = name.toLowerCase(Locale.US) + "|" + number;
                if (!seen.add(key)) continue;
                int type = c.isNull(2) ? 0 : c.getInt(2);
                String typeLabel =
                        type == ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE
                                ? "mobile"
                        : type == ContactsContract.CommonDataKinds.Phone.TYPE_HOME
                                ? "home"
                        : type == ContactsContract.CommonDataKinds.Phone.TYPE_WORK
                                ? "work" : "";
                rows.add(new String[]{String.valueOf(rank), name, number,
                        typeLabel});
            }
        } finally {
            c.close();
        }
        if (rows.isEmpty()) {
            return "No contact matched \"" + asked + "\".";
        }
        /* An exact contact makes substring-only matches noise:
           asked "Ann" with an Ann saved, Hannah stays out. */
        int bestRank = 0;
        for (String[] row : rows) {
            bestRank = Math.max(bestRank, Integer.parseInt(row[0]));
        }
        java.util.Iterator<String[]> keep = rows.iterator();
        while (keep.hasNext()) {
            if (!PhoneAccessCore.showContactRank(
                    Integer.parseInt(keep.next()[0]), bestRank)) {
                keep.remove();
            }
        }
        Collections.sort(rows, new Comparator<String[]>() {
            @Override public int compare(String[] a, String[] b) {
                int byRank = Integer.parseInt(b[0])
                        - Integer.parseInt(a[0]);
                return byRank != 0 ? byRank
                        : a[1].compareToIgnoreCase(b[1]);
            }
        });
        StringBuilder out = new StringBuilder();
        java.util.Set<String> people = new java.util.HashSet<String>();
        int shown = 0;
        for (String[] row : rows) {
            if (shown >= 5) break;
            out.append("- ").append(row[1]).append(": ").append(row[2]);
            if (row[3].length() > 0) {
                out.append(" (").append(row[3]).append(")");
            }
            out.append("\n");
            people.add(row[1].toLowerCase(Locale.US));
            shown++;
        }
        if (people.size() > 1) {
            out.append("More than one person matches; ask which one "
                    + "before using a number.\n");
        }
        if (rows.size() > shown) {
            // Past the five shown there may be another person
            // entirely (batch 19): the model must not present
            // these as every match.
            out.append("More matches exist beyond these; ask for "
                    + "more of the name before using a number.\n");
        }
        return out.toString().trim();
    }

    /** Numbers for a named contact, for filtering texts/calls. */
    private static List<String> numbersForName(Context context,
                                               String asked) {
        List<String> numbers = new ArrayList<String>();
        if (asked == null) {
            return numbers;
        }
        String first = asked.split("\\s+")[0];
        Cursor c = context.getContentResolver().query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                new String[]{
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER},
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
                        + " LIKE ?",
                new String[]{"%" + first.replace("%", "").replace("_", "")
                        + "%"}, null);
        if (c == null) return numbers;
        try {
            int scanned = 0;
            while (c.moveToNext() && scanned < 200) {
                scanned++;
                if (PhoneAccessCore.contactRank(asked, c.getString(0)) >= 2
                        && c.getString(1) != null) {
                    numbers.add(c.getString(1).replaceAll("[^0-9]", ""));
                }
            }
        } finally {
            c.close();
        }
        return numbers;
    }

    private static boolean addressMatches(String address, String asked,
                                          List<String> numbers) {
        if (address == null) {
            return false;
        }
        if (PhoneAccessCore.addressMatchesName(address, asked)) {
            return true;
        }
        String digits = address.replaceAll("[^0-9]", "");
        if (digits.length() < 7) {
            return false;
        }
        for (String n : numbers) {
            if (n.length() >= 7 && (digits.endsWith(n.substring(
                    Math.max(0, n.length() - 10)))
                    || n.endsWith(digits.substring(
                            Math.max(0, digits.length() - 10))))) {
                return true;
            }
        }
        return false;
    }

    private static volatile Location lastFix;
    private static volatile boolean warming;
    private static volatile int warmGeneration;
    private static volatile LocationListener warmListener;
    private static volatile LocationManager warmManager;

    static boolean hasFineLocation(Context context) {
        try {
            return context.checkSelfPermission(
                    Manifest.permission.ACCESS_FINE_LOCATION)
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Exception e) {
            return false;
        }
    }

    /** Coarse-only means no GPS provider, ever (audit 0.99.16):
     *  asking GPS with only approximate permission either fails
     *  or quietly upgrades precision the user did not grant. */
    static String chooseLocationProvider(boolean fine, boolean gps,
                                         boolean network,
                                         boolean passive) {
        if (fine && gps) return LocationManager.GPS_PROVIDER;
        if (network) return LocationManager.NETWORK_PROVIDER;
        if (passive) return LocationManager.PASSIVE_PROVIDER;
        return fine && gps ? LocationManager.GPS_PROVIDER : null;
    }

    /* Warming state transitions under one lock (batch 10): the
       warming check-then-set raced, so two asks could stack
       listeners, and a warm that had passed its switch check
       could register a listener after switch-off cleared it --
       location updates running for a switch that is off. */
    private static final Object LOCATION_LOCK = new Object();

    /** Switch off means forget the fix and stop warming. */
    static void clearLocation() {
      synchronized (LOCATION_LOCK) {
        lastFix = null;
        warmGeneration++;
        warming = false;
        try {
            if (warmManager != null && warmListener != null) {
                warmManager.removeUpdates(warmListener);
            }
        } catch (Exception ignored) { }
        warmListener = null;
        warmManager = null;
      }
    }

    /** Ask for one fix in the background, for the next question.
     *  Single-flight: repeated asks must not stack listeners. */
    static void warmLocation(final Context context) {
      synchronized (LOCATION_LOCK) {
        warmLocationLocked(context);
      }
    }

    private static void warmLocationLocked(Context contextIn) {
        /* Application context only (batch 21): the listener is
           held in a static field, and callers pass the Activity
           -- a warm that never got a fix pinned that Activity
           and its WebView for the life of the process. */
        final Context context = contextIn == null ? null
                : contextIn.getApplicationContext();
        if (context == null) {
            return;
        }
        /* The toggle, not only the Android grant (audit 0.99.16):
           warming kept a fresh fix ready for a switch that was
           off, and the next read could use it. */
        if (warming || !enabled(context, "location")
                || !granted(context, "location")) {
            return;
        }
        // A fresh fix needs no warming (batch 26): every location
        // question used to start the GPS again even with a fix
        // seconds old, for up to thirty seconds a time. Two
        // minutes old is still "near me" by any honest measure;
        // the read path already calls thirty minutes usable.
        // Monotonic age, so a clock change cannot fake freshness.
        Location fresh = lastFix;
        if (fresh != null) {
            long ageMs = (SystemClock.elapsedRealtimeNanos()
                    - fresh.getElapsedRealtimeNanos()) / 1000000L;
            if (ageMs >= 0 && ageMs < 120000L) {
                return;
            }
        }
        warming = true;
        final int generation = ++warmGeneration;
        try {
            final LocationManager lm = (LocationManager) context
                    .getSystemService(Context.LOCATION_SERVICE);
            LocationListener listener = new LocationListener() {
                @Override public void onLocationChanged(Location l) {
                  synchronized (LOCATION_LOCK) {
                    /* A fix landing after switch-off is dropped. */
                    if (generation == warmGeneration
                            && enabled(context, "location")) {
                        lastFix = l;
                    }
                    if (generation == warmGeneration) {
                        warming = false;
                        warmListener = null;
                        warmManager = null;
                    }
                  }
                    try { lm.removeUpdates(this); } catch (Exception ignored) { }
                }
                @Override public void onStatusChanged(String p, int s,
                                                      Bundle b) { }
                @Override public void onProviderEnabled(String p) { }
                @Override public void onProviderDisabled(String p) { }
            };
            String provider = chooseLocationProvider(
                    hasFineLocation(context),
                    lm.isProviderEnabled(LocationManager.GPS_PROVIDER),
                    lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER),
                    lm.isProviderEnabled(LocationManager.PASSIVE_PROVIDER));
            if (provider == null) {
                warming = false;
                return;
            }
            warmManager = lm;
            warmListener = listener;
            lm.requestLocationUpdates(provider, 0, 0, listener,
                    Looper.getMainLooper());
            new Handler(Looper.getMainLooper()).postDelayed(
                    new Runnable() {
                        @Override public void run() {
                            synchronized (LOCATION_LOCK) {
                                if (generation == warmGeneration) {
                                    warming = false;
                                    warmListener = null;
                                    warmManager = null;
                                }
                            }
                            try { lm.removeUpdates(listener); }
                            catch (Exception ignored) { }
                        }
                    }, 30000);
        } catch (Exception ignored) {
            warming = false;
        }
    }

    private static String location(Context context) {
        boolean fine = hasFineLocation(context);
        Location best = lastFix;
        if (best != null && !fine && LocationManager.GPS_PROVIDER
                .equals(best.getProvider())) {
            best = null;
            lastFix = null;
        }
        try {
            LocationManager lm = (LocationManager) context
                    .getSystemService(Context.LOCATION_SERVICE);
            for (String provider : lm.getProviders(true)) {
                if (!fine && LocationManager.GPS_PROVIDER.equals(provider)) {
                    continue;
                }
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
        if (ageMin > 30) {
            return "The phone's last location fix is " + ageMin
                    + " minutes old, too old to call current. "
                    + "A fresh fix was requested; ask again shortly.";
        }
        /* Three decimals is about 100 m -- plenty for "near me",
           without handing the model a doorstep (audit 0.99.4).
           Coarse-only permission gets two decimals, about a
           kilometre, matching what was actually granted. */
        String accuracy = best.hasAccuracy() && best.getAccuracy() > 0
                ? "about " + Math.round(best.getAccuracy())
                        + " m accurate, " : "";
        return String.format(Locale.US,
                fine ? "Latitude %.3f, longitude %.3f (%sfix %d minutes old)."
                        : "Approximate latitude %.2f, longitude %.2f "
                                + "(%sfix %d minutes old).",
                best.getLatitude(), best.getLongitude(),
                accuracy, ageMin);
    }

    private static String sms(Context context, String question) {
        String asked = PhoneAccessCore.nameFilterFor("sms", question);
        if (asked != null && asked.length() == 0) {
            /* "texts from today" named no sender: share nothing
               rather than the unfiltered latest. */
            return "That did not name a sender to filter texts by, "
                    + "so no texts were shared.";
        }
        List<String> numbers = asked == null
                ? new ArrayList<String>()
                : numbersForName(context, asked);
        Cursor c = context.getContentResolver().query(
                Telephony.Sms.Inbox.CONTENT_URI,
                new String[]{Telephony.Sms.ADDRESS, Telephony.Sms.BODY,
                        Telephony.Sms.DATE},
                null, null, Telephony.Sms.DATE + " DESC");
        if (c == null) return null;
        StringBuilder out = new StringBuilder(asked == null
                ? "Most recent texts:\n"
                : "Most recent texts from " + asked + ":\n");
        int n = 0;
        int scanned = 0;
        try {
            while (c.moveToNext() && n < 10 && scanned < 300) {
                scanned++;
                String from = c.getString(0);
                if (asked != null
                        && !addressMatches(from, asked, numbers)) {
                    continue; // never share other people's texts
                }
                String body = c.getString(1);
                long date = c.getLong(2);
                // One-time codes never ride to a model (batch 12,
                // as notifications already were): "what are my
                // recent texts" must not hand over a live login
                // code that happened to be in the inbox.
                out.append("- ").append(when(date)).append(" from ")
                        .append(from == null ? "unknown" : from)
                        .append(": ")
                        .append(body == null ? ""
                                : cap(PhoneAccessCore.redactOtp(
                                        from, body), 300))
                        .append("\n");
                n++;
            }
        } finally {
            c.close();
        }
        if (n == 0) {
            return asked == null ? "No text messages in the inbox."
                    : "No texts from " + asked
                            + " in the recent inbox.";
        }
        return out.toString().trim();
    }

    private static String callLog(Context context, String question) {
        String asked = PhoneAccessCore.nameFilterFor("calllog", question);
        if (asked != null && asked.length() == 0) {
            return "That did not name a caller to filter calls by, "
                    + "so no calls were shared.";
        }
        List<String> numbers = asked == null
                ? new ArrayList<String>()
                : numbersForName(context, asked);
        Cursor c = context.getContentResolver().query(
                CallLog.Calls.CONTENT_URI,
                new String[]{CallLog.Calls.CACHED_NAME,
                        CallLog.Calls.NUMBER, CallLog.Calls.TYPE,
                        CallLog.Calls.DATE, CallLog.Calls.DURATION},
                null, null, CallLog.Calls.DATE + " DESC");
        if (c == null) return null;
        StringBuilder out = new StringBuilder(asked == null
                ? "Most recent calls:\n"
                : "Most recent calls with " + asked + ":\n");
        int n = 0;
        int scanned = 0;
        try {
            while (c.moveToNext() && n < 10 && scanned < 300) {
                scanned++;
                String name = c.getString(0);
                String number = c.getString(1);
                /* A substring-only name match (Ann in Hannah) is
                   not enough to share someone's calls. */
                if (asked != null
                        && PhoneAccessCore.contactRank(asked, name) < 2
                        && !addressMatches(number, asked, numbers)) {
                    continue;
                }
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
        if (n == 0) {
            return asked == null ? "No calls in the call log."
                    : "No calls with " + asked + " in the recent log.";
        }
        return out.toString().trim();
    }

    private static String usage(Context context) {
        UsageStatsManager manager = (UsageStatsManager) context
                .getSystemService(Context.USAGE_STATS_SERVICE);
        long now = System.currentTimeMillis();
        long from = now - 7L * 24 * 3600 * 1000;
        /* Aggregate foreground events clipped to the window.
           Summing INTERVAL_WEEKLY buckets double-counts: their
           totals are not clipped to the asked window. */
        Map<String, Long> totals = new HashMap<String, Long>();
        Map<String, Long> foregroundSince = new HashMap<String, Long>();
        try {
            android.app.usage.UsageEvents events =
                    manager.queryEvents(from, now);
            android.app.usage.UsageEvents.Event e =
                    new android.app.usage.UsageEvents.Event();
            int guard = 0;
            while (events.hasNextEvent() && guard++ < 200000) {
                events.getNextEvent(e);
                String pkg = e.getPackageName();
                if (pkg == null) continue;
                if (e.getEventType()
                        == android.app.usage.UsageEvents.Event
                                .MOVE_TO_FOREGROUND) {
                    foregroundSince.put(pkg,
                            Long.valueOf(Math.max(from, e.getTimeStamp())));
                } else if (e.getEventType()
                        == android.app.usage.UsageEvents.Event
                                .MOVE_TO_BACKGROUND) {
                    Long since = foregroundSince.remove(pkg);
                    if (since != null) {
                        long add = Math.min(now, e.getTimeStamp())
                                - since.longValue();
                        if (add > 0) {
                            Long had = totals.get(pkg);
                            totals.put(pkg, (had == null ? 0 : had) + add);
                        }
                    }
                }
            }
            for (Map.Entry<String, Long> open
                    : foregroundSince.entrySet()) {
                long add = now - open.getValue().longValue();
                if (add > 0) {
                    Long had = totals.get(open.getKey());
                    totals.put(open.getKey(),
                            (had == null ? 0 : had) + add);
                }
            }
        } catch (Exception ignored) { }
        if (totals.isEmpty()) {
            return "No app usage recorded in the last 7 days yet.";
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
                "Foreground time, last 7 days"
                + (rows.size() > 10 ? " (top 10 apps)" : "") + ":\n");
        int n = 0;
        for (Map.Entry<String, Long> row : rows) {
            if (n >= 10) break;
            String label = row.getKey();
            try {
                label = String.valueOf(pm.getApplicationLabel(
                        pm.getApplicationInfo(row.getKey(), 0)));
            } catch (Exception ignored) { }
            long mins = Math.min(row.getValue(), 7L * 24 * 3600 * 1000)
                    / 60000;
            out.append("- ").append(label).append(": ")
                    .append(mins / 60).append("h ")
                    .append(mins % 60).append("m\n");
            n++;
        }
        return n == 0 ? "No app usage recorded in the last 7 days yet."
                : out.toString().trim();
    }
}
