package com.retrozcube.prizora;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * App actions (0.11.13): the model proposes, the user taps, Android
 * hands the job to the user's own app. A reply may carry a fenced
 * ```prizora-action block holding one JSON object (or a short array).
 * Nothing in here runs anything -- this class only extracts,
 * validates and labels. Validation is strict and shared: the web UI
 * mirrors it to draw cards, and the native executor runs it again
 * before any intent is built, because model output is never trusted
 * just because it parsed. Unknown types and malformed fields are
 * dropped silently; a bad action must never break a reply.
 *
 * Pure Java (AssistantJson, no Android types) so the rules are driven
 * on a plain JVM in tests/java.
 */
final class AppActionCore {

    private AppActionCore() { }

    static final int MAX_ACTIONS = 4;

    private static final Pattern FENCE = Pattern.compile(
            "```prizora-action[ \\t]*\\r?\\n(.*?)```",
            Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    /* A fence still streaming in (no closing ``` yet): hidden from
       the reader so half-written JSON never shows in the reply. */
    private static final Pattern OPEN_FENCE = Pattern.compile(
            "```prizora-action[ \\t]*\\r?\\n[\\s\\S]*$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PHONE = Pattern.compile(
            "^\\+?[0-9(][0-9\\s\\-().]{4,24}$");

    private static boolean phoneOk(String to) {
        if (to == null || !PHONE.matcher(to).matches()) {
            return false;
        }
        int digits = 0;
        for (int i = 0; i < to.length(); i++) {
            if (Character.isDigit(to.charAt(i))) digits++;
        }
        return digits >= 5 && digits <= 15;
    }

    /** Every valid action in a reply, in order, capped. */
    static List<Map<String, Object>> parseActions(String content) {
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        if (content == null) {
            return out;
        }
        Matcher m = FENCE.matcher(content);
        while (m.find() && out.size() < MAX_ACTIONS) {
            Object parsed;
            try {
                parsed = AssistantJson.parse(m.group(1).trim());
            } catch (Exception e) {
                continue;
            }
            List<Object> items = AssistantJson.array(parsed);
            if (items == null) {
                items = new ArrayList<Object>();
                items.add(parsed);
            }
            for (Object item : items) {
                if (out.size() >= MAX_ACTIONS) {
                    break;
                }
                Map<String, Object> valid =
                        validate(AssistantJson.object(item));
                if (valid != null) {
                    /* One screen action per reply (audit 0.99.4):
                       a pre-planned tap chain acts on screens the
                       model never re-checked. */
                    if (String.valueOf(valid.get("type"))
                            .startsWith("screen_")) {
                        boolean already = false;
                        for (Map<String, Object> kept : out) {
                            if (String.valueOf(kept.get("type"))
                                    .startsWith("screen_")) already = true;
                        }
                        if (already) continue;
                    }
                    out.add(valid);
                }
            }
        }
        return out;
    }

    /** The reply as the reader should see it: no action JSON. */
    static String stripActions(String content) {
        if (content == null) {
            return "";
        }
        String out = FENCE.matcher(content).replaceAll("");
        Matcher open = OPEN_FENCE.matcher(out);
        if (open.find()) {
            String rest = out.substring(open.start());
            int nl = rest.indexOf('\n');
            String after = nl >= 0 ? rest.substring(nl + 1).trim() : "";
            if (after.startsWith("{") || after.startsWith("[")) {
                out = out.substring(0, open.start());
            }
        }
        return out.replaceAll("\\n{3,}", "\n\n").trim();
    }

    /**
     * One action, checked field by field, or null. The returned map
     * is a fresh, normalised copy holding only known fields -- the
     * executor reads this, never the model's raw object.
     */
    static Map<String, Object> validate(Map<String, Object> raw) {
        if (raw == null) {
            return null;
        }
        String type = text(raw, "type", 24);
        if (type == null) {
            return null;
        }
        type = type.toLowerCase(Locale.US).replace('-', '_');
        Map<String, Object> a = new LinkedHashMap<String, Object>();
        a.put("type", type);

        if ("calendar".equals(type)) {
            String title = text(raw, "title", 200);
            Long start = parseWhen(text(raw, "start", 40));
            if (start == null) {
                /* A card carries the normalised form; its tap comes
                   back through here and must validate the same. */
                long ms = whole(raw, "startMs", -1);
                long year = 365L * 24 * 3600 * 1000;
                long now = System.currentTimeMillis();
                if (ms >= now - year && ms <= now + 5 * year) {
                    start = Long.valueOf(ms);
                }
            }
            if (title == null || start == null) {
                return null;
            }
            a.put("title", title);
            a.put("startMs", start);
            Long end = parseWhen(text(raw, "end", 40));
            if (end == null && whole(raw, "endMs", -1) > 0) {
                end = Long.valueOf(whole(raw, "endMs", -1));
            }
            long duration = whole(raw, "durationMinutes", 60);
            if (duration < 1 || duration > 7 * 24 * 60) {
                duration = 60;
            }
            a.put("endMs", end != null && end.longValue() > start.longValue()
                    && end.longValue() - start.longValue()
                            <= 7L * 24 * 3600 * 1000
                    ? end : Long.valueOf(start.longValue() + duration * 60000L));
            putText(a, raw, "location", 300);
            putText(a, raw, "description", 2000);
            return a;
        }
        if ("maps".equals(type)) {
            String query = text(raw, "query", 300);
            Double lat = numberOrNull(raw, "lat");
            Double lng = numberOrNull(raw, "lng");
            boolean coords = lat != null && lng != null
                    && lat.doubleValue() >= -90 && lat.doubleValue() <= 90
                    && lng.doubleValue() >= -180 && lng.doubleValue() <= 180;
            if (query == null && !coords) {
                return null;
            }
            if (query != null) {
                a.put("query", query);
            }
            if (coords) {
                a.put("lat", lat);
                a.put("lng", lng);
            }
            putText(a, raw, "label", 120);
            return a;
        }
        if ("alarm".equals(type)) {
            long hour = whole(raw, "hour", -1);
            long minute = whole(raw, "minute", -1);
            if (hour < 0 || hour > 23 || minute < 0 || minute > 59) {
                return null;
            }
            a.put("hour", Long.valueOf(hour));
            a.put("minute", Long.valueOf(minute));
            putText(a, raw, "label", 120);
            List<Object> days = new ArrayList<Object>();
            List<Object> rawDays = AssistantJson.array(raw.get("days"));
            if (rawDays != null) {
                for (Object d : rawDays) {
                    Integer day = dayOf(d);
                    if (day != null && !days.contains(day)) {
                        days.add(day);
                    }
                }
            }
            if (!days.isEmpty()) {
                a.put("days", days);
            }
            return a;
        }
        if ("timer".equals(type)) {
            long seconds = whole(raw, "seconds", -1);
            if (seconds < 1 || seconds > 24 * 3600) {
                return null;
            }
            a.put("seconds", Long.valueOf(seconds));
            putText(a, raw, "label", 120);
            return a;
        }
        if ("sms".equals(type)) {
            String body = text(raw, "body", 2000);
            String to = text(raw, "to", 32);
            if (body == null && to == null) {
                return null;
            }
            if (to != null && !phoneOk(to)) {
                return null;
            }
            if (to != null) {
                a.put("to", to);
            }
            a.put("body", body == null ? "" : body);
            return a;
        }
        if ("call".equals(type)) {
            String number = text(raw, "number", 32);
            if (number == null || !phoneOk(number)) {
                return null;
            }
            a.put("number", number);
            putText(a, raw, "label", 120);
            return a;
        }
        if ("open_app".equals(type)) {
            String app = text(raw, "app", 80);
            if (app == null) {
                return null;
            }
            a.put("app", app);
            return a;
        }
        if ("share".equals(type)) {
            String shareText = text(raw, "text", 10000);
            if (shareText == null) {
                return null;
            }
            a.put("text", shareText);
            putText(a, raw, "title", 200);
            return a;
        }
        // Screen actions (0.11.14): one confirmed card, one action.
        // The native half re-checks the Permissions toggle and the
        // accessibility grant before anything moves.
        if ("screen_tap".equals(type)) {
            String tapText = text(raw, "text", 120);
            Double x = numberOrNull(raw, "x");
            Double y = numberOrNull(raw, "y");
            boolean coords = x != null && y != null
                    && x > 0 && x < 100 && y > 0 && y < 100;
            if (tapText == null && !coords) {
                return null;
            }
            if (tapText != null) {
                a.put("text", tapText);
            }
            if (coords) {
                a.put("x", x);
                a.put("y", y);
            }
            return a;
        }
        if ("screen_scroll".equals(type)) {
            String direction = text(raw, "direction", 10);
            if (!"down".equals(direction) && !"up".equals(direction)) {
                return null;
            }
            a.put("direction", direction);
            return a;
        }
        if ("screen_back".equals(type) || "screen_home".equals(type)) {
            return a;
        }
        return null;
    }

    /**
     * Whether a card may still be tapped, matching the web chat:
     * every card is one-use ("used"), and a screen card is live
     * only on the latest reply ("expired" once a newer message
     * exists -- it was proposed against that screen, not this
     * one). Anything else is "live".
     */
    static String cardState(Map<String, Object> a, boolean used,
                            boolean isLatestReply) {
        if (used) return "used";
        String type = a == null ? "" : String.valueOf(a.get("type"));
        if (type.startsWith("screen_") && !isLatestReply) {
            return "expired";
        }
        return "live";
    }

    /* ---- screen-action binding (audit 0.99.16) ----
       A screen card used to act on whatever was in front when it
       was tapped, however much later and in whatever app. Now a
       card is bound natively to the package the model actually
       saw, the moment it saw it, and one use: the summary notes
       the foreground app, drawing the card mints (or reuses) a
       token for that exact action against that look, and running
       it consumes the token only if the same app is still in
       front inside the window. Prizora's own window never binds. */
    static final long SCREEN_BINDING_MS = 120000L;
    static final String OWN_PACKAGE = "com.retrozcube.prizora";

    static final class ScreenBinding {
        String token;
        String pkg;
        String label;
        String fingerprint;
        long issuedAt;
        long expiresAt;
        boolean consumed;
    }

    private static String summaryPkg;
    private static String summaryLabel;
    private static long summaryAt;
    private static final Map<String, ScreenBinding> BINDINGS =
            new LinkedHashMap<String, ScreenBinding>();

    static synchronized void noteScreenSummary(String pkg, String label,
                                               long now) {
        if (pkg == null || pkg.length() == 0 || OWN_PACKAGE.equals(pkg)) {
            summaryPkg = null;
            summaryLabel = null;
            summaryAt = 0;
            return;
        }
        summaryPkg = pkg;
        summaryLabel = label == null || label.length() == 0 ? pkg : label;
        summaryAt = now;
    }

    static synchronized void clearScreenBindings() {
        BINDINGS.clear();
        summaryPkg = null;
        summaryLabel = null;
        summaryAt = 0;
    }

    private static String fingerprint(Map<String, Object> a) {
        Map<String, Object> copy = new LinkedHashMap<String, Object>(a);
        copy.remove("screenToken");
        return AssistantJson.write(copy);
    }

    /** The binding for this card, or null when there is no fresh
     *  look at another app to bind it to. Re-drawing a card
     *  reuses its binding; it never extends the window. */
    static synchronized ScreenBinding bindScreenAction(
            Map<String, Object> a, long now) {
        if (a == null || !String.valueOf(a.get("type"))
                .startsWith("screen_")) {
            return null;
        }
        String fp = fingerprint(a);
        for (ScreenBinding b : BINDINGS.values()) {
            if (b.fingerprint.equals(fp) && !b.consumed
                    && now >= b.issuedAt && now <= b.expiresAt) {
                return b;
            }
        }
        if (summaryPkg == null || now - summaryAt > SCREEN_BINDING_MS
                || summaryAt > now) {
            return null;
        }
        ScreenBinding b = new ScreenBinding();
        byte[] bytes = new byte[12];
        new java.security.SecureRandom().nextBytes(bytes);
        StringBuilder token = new StringBuilder();
        for (byte x : bytes) {
            token.append(Character.forDigit((x >> 4) & 0xF, 16));
            token.append(Character.forDigit(x & 0xF, 16));
        }
        b.token = token.toString();
        b.pkg = summaryPkg;
        b.label = summaryLabel;
        b.fingerprint = fp;
        b.issuedAt = summaryAt;
        b.expiresAt = summaryAt + SCREEN_BINDING_MS;
        BINDINGS.put(b.token, b);
        if (BINDINGS.size() > 32) {
            java.util.Iterator<String> it = BINDINGS.keySet().iterator();
            while (BINDINGS.size() > 32 && it.hasNext()) {
                it.next();
                it.remove();
            }
        }
        return b;
    }

    /**
     * Consume a binding for one run. Null means go; anything else
     * is the plain reason not to. Consumption happens before the
     * action, so a double-tap or a replay can never fire twice.
     */
    static synchronized String consumeScreenBinding(
            String token, Map<String, Object> a, String currentPkg,
            long now) {
        ScreenBinding b = token == null ? null : BINDINGS.get(token);
        if (b == null) {
            return "That screen action was not bound to a fresh look "
                    + "at the screen, so nothing was done. Ask again "
                    + "while the app is in front.";
        }
        if (b.consumed) {
            return "That screen action was already used, so nothing "
                    + "was done again.";
        }
        if (now < b.issuedAt || now > b.expiresAt) {
            b.consumed = true;
            return "That screen action expired -- it was proposed "
                    + "against " + b.label + " a while ago. Ask again "
                    + "for a fresh one.";
        }
        if (!b.fingerprint.equals(fingerprint(a))) {
            return "That screen action does not match the card that "
                    + "was confirmed, so nothing was done.";
        }
        if (currentPkg == null || OWN_PACKAGE.equals(currentPkg)
                || !b.pkg.equals(currentPkg)) {
            b.consumed = true;
            return "That card was for " + b.label + ", which is no "
                    + "longer in front, so nothing was done. Ask "
                    + "again while it is.";
        }
        b.consumed = true;
        return null;
    }

    /** Card heading, plain words. */
    static String title(Map<String, Object> a) {
        String type = String.valueOf(a.get("type"));
        if ("calendar".equals(type)) {
            return "Add to calendar";
        }
        if ("maps".equals(type)) {
            return "Open in Maps";
        }
        if ("alarm".equals(type)) {
            return "Set an alarm";
        }
        if ("timer".equals(type)) {
            return "Start a timer";
        }
        if ("sms".equals(type)) {
            return "Draft a text";
        }
        if ("call".equals(type)) {
            return "Call";
        }
        if ("open_app".equals(type)) {
            return "Open " + a.get("app");
        }
        if ("share".equals(type)) {
            return "Share";
        }
        if ("screen_tap".equals(type)) {
            return "Tap on screen";
        }
        if ("screen_scroll".equals(type)) {
            return "Scroll " + a.get("direction");
        }
        if ("screen_back".equals(type)) {
            return "Press Back";
        }
        if ("screen_home".equals(type)) {
            return "Press Home";
        }
        return "App action";
    }

    static String detail(Map<String, Object> a) {
        return detail(a, null);
    }

    /** Card detail line: exactly what the tap will hand over. A
     *  screen card names its target app (audit 0.99.16). */
    static String detail(Map<String, Object> a, String targetLabel) {
        String type = String.valueOf(a.get("type"));
        if ("calendar".equals(type)) {
            String when = whenText(((Number) a.get("startMs")).longValue());
            String loc = text(a, "location", 300);
            String desc = text(a, "description", 2000);
            String endWhen = a.get("endMs") instanceof Number
                    ? whenText(((Number) a.get("endMs")).longValue())
                    : null;
            return a.get("title") + " \u00b7 " + when
                    + (endWhen == null ? "" : " \u2192 " + endWhen)
                    + (loc == null ? "" : " \u00b7 " + loc)
                    + (desc == null ? "" : " \u00b7 " + shorten(desc, 120));
        }
        if ("maps".equals(type)) {
            String label = text(a, "label", 120);
            String query = text(a, "query", 300);
            StringBuilder sb = new StringBuilder();
            if (label != null) sb.append(label);
            if (query != null && !query.equals(label)) {
                if (sb.length() > 0) sb.append(" \u00b7 ");
                sb.append(query);
            }
            if (a.get("lat") != null) {
                if (sb.length() > 0) sb.append(" \u00b7 ");
                sb.append(a.get("lat")).append(", ").append(a.get("lng"));
            }
            return sb.toString();
        }
        if ("alarm".equals(type)) {
            long hour = ((Number) a.get("hour")).longValue();
            long minute = ((Number) a.get("minute")).longValue();
            String label = text(a, "label", 120);
            String[] dayNames = dayNames();
            StringBuilder days = new StringBuilder();
            List<Object> rawDays = AssistantJson.array(a.get("days"));
            if (rawDays != null && !rawDays.isEmpty()) {
                java.util.Collections.sort(rawDays,
                        new java.util.Comparator<Object>() {
                            @Override public int compare(Object x, Object y) {
                                return ((Number) x).intValue()
                                        - ((Number) y).intValue();
                            }
                        });
                for (Object d : rawDays) {
                    int n = ((Number) d).intValue();
                    if (n >= 1 && n <= 7) {
                        if (days.length() > 0) days.append(", ");
                        days.append(dayNames[n]);
                    }
                }
            }
            return clock(hour, minute)
                    + (days.length() == 0 ? "" : " \u00b7 " + days)
                    + (label == null ? "" : " \u00b7 " + label);
        }
        if ("timer".equals(type)) {
            long s = ((Number) a.get("seconds")).longValue();
            String label = text(a, "label", 120);
            String amount = s < 60 ? s + (s == 1 ? " second" : " seconds")
                    : s % 3600 == 0 ? (s / 3600) + (s == 3600 ? " hour" : " hours")
                    : s > 3600 ? (s / 3600) + " hr " + (s % 3600 / 60) + " min"
                            + (s % 60 > 0 ? " " + (s % 60) + " sec" : "")
                    : s % 60 == 0 ? (s / 60) + (s == 60 ? " minute" : " minutes")
                    : (s / 60) + " min " + (s % 60) + " sec";
            return amount + (label == null ? "" : " \u00b7 " + label);
        }
        if ("sms".equals(type)) {
            String to = text(a, "to", 32);
            String body = text(a, "body", 2000);
            return (to == null ? "" : "To " + to + " \u00b7 ")
                    + (body == null || body.length() == 0
                            ? "Opens your messaging app"
                            : "\u201c" + shorten(body, 300) + "\u201d");
        }
        if ("call".equals(type)) {
            String label = text(a, "label", 120);
            return (label == null ? "" : label + " \u00b7 ") + a.get("number")
                    + " \u00b7 opens the dialer, never auto-calls";
        }
        if ("open_app".equals(type)) {
            return "Opens the app on this phone";
        }
        if ("share".equals(type)) {
            return "\u201c" + shorten(String.valueOf(a.get("text")), 300) + "\u201d";
        }
        String in = targetLabel == null || targetLabel.length() == 0
                ? "the current screen" : targetLabel;
        if ("screen_tap".equals(type)) {
            String tapText = text(a, "text", 120);
            return tapText != null
                    ? "Taps \u201c" + tapText + "\u201d in " + in
                    : "Taps " + in + " at " + a.get("x")
                            + "%, " + a.get("y") + "%";
        }
        if ("screen_scroll".equals(type)) {
            return "Scrolls " + in + " " + a.get("direction");
        }
        if ("screen_back".equals(type)) {
            return "One Back press in " + in
                    + ", like the system button";
        }
        if ("screen_home".equals(type)) {
            return "Goes to the home screen from " + in;
        }
        return "";
    }

    /** The phone's own clock format (batch 8): a 24-hour phone was
     *  shown "7:30 PM" on the pill card. */
    private static String clock(long hour, long minute) {
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, (int) hour);
        cal.set(Calendar.MINUTE, (int) minute);
        cal.set(Calendar.SECOND, 0);
        return java.text.DateFormat.getTimeInstance(
                java.text.DateFormat.SHORT, Locale.getDefault())
                .format(cal.getTime());
    }

    private static String[] dayNames() {
        String[] names = new String[8];
        names[0] = "";
        Calendar cal = Calendar.getInstance();
        SimpleDateFormat fmt = new SimpleDateFormat(
                "EEE", Locale.getDefault());
        for (int d = 1; d <= 7; d++) {
            cal.set(Calendar.DAY_OF_WEEK, d);
            names[d] = fmt.format(cal.getTime());
        }
        return names;
    }

    /** Calendar card time; the year shows when it is not this year. */
    private static String whenText(long ms) {
        java.util.Date date = new java.util.Date(ms);
        Calendar cal = Calendar.getInstance();
        cal.setTime(date);
        boolean otherYear = cal.get(Calendar.YEAR)
                != Calendar.getInstance().get(Calendar.YEAR);
        String pattern = otherYear
                ? "EEE d MMM yyyy, h:mm a" : "EEE d MMM, h:mm a";
        // Locale time style still wins for the clock part via a
        // locale-aware pattern is overkill here; the date order and
        // month names already follow the phone.
        return new SimpleDateFormat(pattern, Locale.getDefault())
                .format(date);
    }

    private static String shorten(String s, int max) {
        String one = s.replaceAll("\\s+", " ").trim();
        if (one.length() <= max) {
            return one;
        }
        int cut = max - 1;
        if (cut > 0 && Character.isHighSurrogate(one.charAt(cut - 1))) {
            cut--;
        }
        return one.substring(0, cut) + "\u2026 (+"
                + (one.length() - max + 1) + " more characters)";
    }

    /* "mon".."sun" (or full names, or Calendar numbers) to the
       Calendar constants AlarmClock expects: SUNDAY=1 .. SATURDAY=7. */
    private static Integer dayOf(Object value) {
        if (value instanceof Number) {
            double dv = ((Number) value).doubleValue();
            int n = ((Number) value).intValue();
            return dv == Math.floor(dv) && n >= 1 && n <= 7
                    ? Integer.valueOf(n) : null;
        }
        if (!(value instanceof String)) {
            return null;
        }
        String d = ((String) value).trim().toLowerCase(Locale.US);
        if (d.equals("sun") || d.equals("sunday")) return Integer.valueOf(Calendar.SUNDAY);
        if (d.equals("mon") || d.equals("monday")) return Integer.valueOf(Calendar.MONDAY);
        if (d.equals("tue") || d.equals("tues") || d.equals("tuesday")) return Integer.valueOf(Calendar.TUESDAY);
        if (d.equals("wed") || d.equals("wednesday")) return Integer.valueOf(Calendar.WEDNESDAY);
        if (d.equals("thu") || d.equals("thur") || d.equals("thurs") || d.equals("thursday")) return Integer.valueOf(Calendar.THURSDAY);
        if (d.equals("fri") || d.equals("friday")) return Integer.valueOf(Calendar.FRIDAY);
        if (d.equals("sat") || d.equals("saturday")) return Integer.valueOf(Calendar.SATURDAY);
        return null;
    }

    /**
     * "2026-12-25T18:00", with optional seconds and offset, or a bare
     * date (9 AM local -- a reminder with no time still lands
     * somewhere sensible, and the calendar app shows it for editing
     * before anything is saved). Local time unless an offset says
     * otherwise; the model is told to write local time.
     */
    private static final Pattern WHEN = Pattern.compile(
            "^(\\d{4})-(\\d{2})-(\\d{2})"
            + "(?:T(\\d{2})(?::(\\d{2})(?::(\\d{2}))?)?"
            + "(Z|[+-]\\d{2}:\\d{2})?)?$");

    static Long parseWhen(String when) {
        if (when == null) {
            return null;
        }
        String w = when.trim().replace(' ', 'T');
        Matcher m = WHEN.matcher(w);
        if (!m.matches()) {
            return null;
        }
        int year = Integer.parseInt(m.group(1));
        int month = Integer.parseInt(m.group(2));
        int day = Integer.parseInt(m.group(3));
        int hour = m.group(4) == null ? 9 : Integer.parseInt(m.group(4));
        int minute = m.group(5) == null ? 0 : Integer.parseInt(m.group(5));
        int second = m.group(6) == null ? 0 : Integer.parseInt(m.group(6));
        if (month < 1 || month > 12 || day < 1 || day > 31
                || hour > 23 || minute > 59 || second > 59) {
            return null;
        }
        String offset = m.group(7);
        long ms;
        if (offset != null) {
            int oh = 0, om = 0, sign = 1;
            if (!"Z".equals(offset)) {
                sign = offset.charAt(0) == '-' ? -1 : 1;
                oh = Integer.parseInt(offset.substring(1, 3));
                om = Integer.parseInt(offset.substring(4, 6));
                if (oh > 14 || om > 59 || (oh == 14 && om > 0)) {
                    return null;
                }
            }
            Calendar c = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
            c.setLenient(false);
            try {
                c.set(year, month - 1, day, hour, minute, second);
                c.set(Calendar.MILLISECOND, 0);
                ms = c.getTimeInMillis()
                        - sign * (oh * 3600000L + om * 60000L);
            } catch (Exception e) {
                return null;
            }
        } else {
            Calendar c = Calendar.getInstance();
            c.setLenient(false);
            try {
                c.set(year, month - 1, day, hour, minute, second);
                c.set(Calendar.MILLISECOND, 0);
                ms = c.getTimeInMillis();
            } catch (Exception e) {
                return null;
            }
            /* Nonexistent local time (DST gap): Calendar shifts it.
               Reject rather than promise a time that never happens;
               the JS validator does the same. */
            Calendar back = Calendar.getInstance();
            back.setTimeInMillis(ms);
            if (back.get(Calendar.YEAR) != year
                    || back.get(Calendar.MONTH) != month - 1
                    || back.get(Calendar.DAY_OF_MONTH) != day
                    || back.get(Calendar.HOUR_OF_DAY) != hour
                    || back.get(Calendar.MINUTE) != minute
                    || back.get(Calendar.SECOND) != second) {
                return null;
            }
        }
        long now = System.currentTimeMillis();
        long yearMs = 365L * 24 * 3600 * 1000;
        if (ms < now - yearMs || ms > now + 5 * yearMs) {
            return null;
        }
        return Long.valueOf(ms);
    }

    /* ---- open-app matching ---------------------------------------- */

    static String normalizeName(String name) {
        if (name == null) {
            return "";
        }
        String n = java.text.Normalizer.normalize(
                name.toLowerCase(Locale.US),
                java.text.Normalizer.Form.NFKD)
                .replaceAll("\\p{Mn}+", "");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n.length();) {
            int cp = n.codePointAt(i);
            if (Character.isLetterOrDigit(cp)) {
                sb.appendCodePoint(cp);
            } else if (sb.length() > 0
                    && sb.charAt(sb.length() - 1) != ' ') {
                sb.append(' ');
            }
            i += Character.charCount(cp);
        }
        return sb.toString().trim();
    }

    /**
     * How well an installed app's label matches what was asked for:
     * exact > starts-with > contains > close edit distance. 0 means
     * no match worth offering -- opening the wrong app is worse than
     * saying it was not found.
     */
    static int matchScore(String wanted, String label) {
        String wWords = normalizeName(wanted);
        String lWords = normalizeName(label);
        String w = wWords.replace(" ", "");
        String l = lWords.replace(" ", "");
        if (w.length() == 0 || l.length() == 0) {
            return 0;
        }
        if (w.equals(l)) {
            return 100;
        }
        /* Short fragments match half the launcher ("a", "Go",
           "Bank" inside a lookalike): only exact counts there. */
        if (w.length() < 3 || l.length() < 3) {
            return 0;
        }
        if (l.startsWith(w) || w.startsWith(l)) {
            return 80;
        }
        /* Contains only at a word boundary: "Bank" inside
           "FakeBank" is a lookalike, not a match. */
        if ((" " + lWords + " ").contains(" " + wWords + " ")
                || (" " + wWords + " ").contains(" " + lWords + " ")) {
            return 60;
        }
        int distance = editDistance(w, l);
        int longest = Math.max(w.length(), l.length());
        if (longest >= 4 && distance <= Math.max(1, longest / 4)) {
            return 45 - distance;
        }
        return 0;
    }

    private static int editDistance(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1),
                        prev[j - 1] + cost);
            }
            int[] swap = prev;
            prev = cur;
            cur = swap;
        }
        return prev[b.length()];
    }

    /* ---- field helpers --------------------------------------------- */

    private static String text(Map<String, Object> map, String key, int max) {
        Object v = map == null ? null : map.get(key);
        if (!(v instanceof String)) {
            return null;
        }
        String s = ((String) v)
                .replaceAll("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F"
                        + "\\u007F-\\u009F\\u202A-\\u202E\\u2066-\\u2069\\uFEFF]", "");
        if (!"body".equals(key) && !"description".equals(key)
                && !"text".equals(key)) {
            s = s.replaceAll("\\s+", " ");
        }
        s = s.trim();
        if (s.length() == 0 || s.length() > max) {
            return null;
        }
        return s;
    }

    private static void putText(Map<String, Object> into,
                                Map<String, Object> from,
                                String key, int max) {
        String s = text(from, key, max);
        if (s != null) {
            into.put(key, s);
        }
    }

    private static long whole(Map<String, Object> map, String key,
                              long fallback) {
        Object v = map == null ? null : map.get(key);
        if (!(v instanceof Number)) {
            return fallback;
        }
        double d = ((Number) v).doubleValue();
        if (d != Math.floor(d) || Double.isNaN(d) || Double.isInfinite(d)) {
            return fallback;
        }
        return ((Number) v).longValue();
    }

    private static Double numberOrNull(Map<String, Object> map, String key) {
        Object v = map == null ? null : map.get(key);
        if (!(v instanceof Number)) {
            return null;
        }
        double d = ((Number) v).doubleValue();
        return Double.isNaN(d) || Double.isInfinite(d)
                ? null : Double.valueOf(d);
    }
}
