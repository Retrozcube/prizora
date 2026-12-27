package com.retrozcube.prizora;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Screen access (0.11.14), the strongest switch in Settings ->
 * Permissions, off by default and granted only in Android's
 * accessibility settings. It can read the words on the current
 * screen so a question about it can be answered, and it can tap
 * -- but only from a tap-to-confirm card the user taps, one
 * action at a time, never silently and never in a loop. Password
 * fields are never read. Google Play restricts accessibility use
 * to apps that need it for accessibility; Prizora is sideloaded,
 * and the settings screen says so plainly.
 */
public class PrizoraAccessibilityService extends AccessibilityService {

    private static volatile PrizoraAccessibilityService instance;

    /* Last app that was in front before Prizora's own window,
       from window-state events (package name only, never
       content). It orders the window walk and names the app
       in the honest failure note. */
    private static volatile String lastExternalPackage;
    private static volatile long lastExternalAt;

    /* Pill-open snapshot (0.99.68): the words under the pill,
       read as it opens -- the one moment the active window is
       still the other app -- kept in memory only, dropped
       when the pill closes, and used only when a screen
       question is asked and the live window walk finds
       nothing but Prizora itself. */
    private static volatile String snapshotText;
    private static volatile String snapshotPackage;
    private static volatile String snapshotLabel;
    private static volatile long snapshotAt;

    /* What the last window walk saw, for the failure note:
       "no windows at all" and "only Prizora's pill" are
       different faults with different fixes. */
    private static volatile int lastWindowCount = -1;
    private static volatile boolean lastFlagPresent;

    @Override
    protected void onServiceConnected() {
        instance = this;
        ensureInteractiveWindows();
    }

    /**
     * Apply the interactive-windows flag at runtime
     * (0.99.68). The XML has carried it since 0.99.67 and the
     * compiled APK checks out, yet on the phone the pill
     * still read only itself over another app: a service
     * enabled before that update can keep the configuration
     * Android cached when it was switched on, and without
     * this flag getWindows() returns an empty list by
     * design. setServiceInfo is the documented runtime
     * route and the flag is one of the properties it can
     * change, so a stale cached config no longer needs the
     * user to toggle the service off and on. Everything
     * else in the info is left exactly as Android gave it;
     * capabilities (retrieve content, gestures) come from
     * the meta-data and are not touched here.
     * Returns true when the flag is in effect afterwards.
     */
    private boolean ensureInteractiveWindows() {
        try {
            AccessibilityServiceInfo info = getServiceInfo();
            if (info == null) {
                lastFlagPresent = false;
                return false;
            }
            int want = AccessibilityServiceInfo
                    .FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
            boolean changed = false;
            if ((info.flags & want) == 0) {
                info.flags |= want;
                changed = true;
            }
            int events = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                    | AccessibilityEvent.TYPE_WINDOWS_CHANGED;
            if ((info.eventTypes & events) != events) {
                info.eventTypes |= events;
                changed = true;
            }
            if (changed) {
                setServiceInfo(info);
                AccessibilityServiceInfo after = getServiceInfo();
                lastFlagPresent = after != null
                        && (after.flags & want) != 0;
                return lastFlagPresent;
            }
            lastFlagPresent = true;
            return true;
        } catch (Exception e) {
            lastFlagPresent = false;
            return false;
        }
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        /* Unbound is not running (batch 21): without this the
           static instance outlived the binding until onDestroy,
           and running()/screen reads judged a service Android
           had already disconnected. */
        if (instance == this) {
            instance = null;
        }
        return false;
    }

    @Override
    public void onDestroy() {
        if (instance == this) {
            instance = null;
        }
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // No content is recorded. Only which app came to the
        // front (package name, from window-state events), so
        // the window walk can prefer that app and the failure
        // note can name it. The screen's words are read only
        // as the pill opens (snapshot, dropped on close) or
        // when a question about the screen is asked.
        try {
            if (event == null || event.getEventType()
                    != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                return;
            }
            CharSequence pkg = event.getPackageName();
            if (pkg == null || pkg.length() == 0
                    || getPackageName().equals(pkg.toString())
                    || "com.android.systemui".equals(pkg.toString())) {
                return;
            }
            lastExternalPackage = pkg.toString();
            lastExternalAt = android.os.SystemClock.elapsedRealtime();
        } catch (Exception ignored) { }
    }

    @Override
    public void onInterrupt() { }

    static boolean running() {
        return instance != null;
    }

    /**
     * Root of the app the user is asking about (0.99.67,
     * hardened 0.99.68). The assistant pill is Prizora's own
     * window over that app, so getRootInActiveWindow() alone
     * returned Prizora itself. Walk the interactive windows
     * instead: application windows first, then (only when no
     * application window outside Prizora exists) window types
     * this build does not know, never the keyboard, system
     * bars or overlays (PhoneAccessCore tiers them);
     * focused/active/layer order, the last app seen coming to
     * the front preferred, Prizora's own package skipped. A
     * root with no package name still counts when it is a
     * big application window -- some vendor windows report
     * none -- but it is never bound for tap cards. Falls back
     * to the active window only when no other app is there,
     * so the honest "Prizora itself is in front" answer still
     * happens in the main app. Caller recycles the root.
     */
    private AccessibilityNodeInfo foregroundRoot() {
        return foregroundRoot(true);
    }

    private AccessibilityNodeInfo foregroundRoot(
            boolean allowUnknownPackage) {
        boolean flagJustApplied = false;
        try {
            AccessibilityServiceInfo info = getServiceInfo();
            flagJustApplied = info == null || (info.flags
                    & AccessibilityServiceInfo
                            .FLAG_RETRIEVE_INTERACTIVE_WINDOWS) == 0;
        } catch (Exception ignored) { }
        ensureInteractiveWindows();
        for (int attempt = 0; attempt < 3; attempt++) {
            List<AccessibilityWindowInfo> windows = null;
            try {
                windows = getWindows();
            } catch (Exception ignored) { }
            lastWindowCount = windows == null ? 0 : windows.size();
            if (windows != null && !windows.isEmpty()) {
                AccessibilityNodeInfo chosen = pickWindow(
                        windows, allowUnknownPackage);
                for (AccessibilityWindowInfo window : windows) {
                    try { window.recycle(); }
                    catch (Exception ignored) { }
                }
                if (chosen != null) {
                    return chosen;
                }
                break;
            }
            /* Empty list is exactly what Android returns when
               the flag is not in effect. If it was only just
               applied at runtime, give the system a beat to
               register it and ask again before giving up. */
            if (!flagJustApplied || attempt == 2) {
                break;
            }
            try {
                Thread.sleep(150);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        try {
            return getRootInActiveWindow();
        } catch (Exception e) {
            return null;
        }
    }

    /** Best external window root from the list, or null. */
    private AccessibilityNodeInfo pickWindow(
            List<AccessibilityWindowInfo> windows,
            boolean allowUnknownPackage) {
        List<AccessibilityWindowInfo> ranked =
                new ArrayList<AccessibilityWindowInfo>(windows);
        java.util.Collections.sort(ranked,
                new java.util.Comparator<AccessibilityWindowInfo>() {
                    @Override public int compare(
                            AccessibilityWindowInfo a,
                            AccessibilityWindowInfo b) {
                        return windowRank(b) - windowRank(a);
                    }
                });
        AccessibilityNodeInfo unknown = null;
        AccessibilityNodeInfo held = null;
        String wanted = lastExternalPackage;
        boolean wantedFresh = wanted != null
                && android.os.SystemClock.elapsedRealtime()
                        - lastExternalAt < 10L * 60 * 1000;
        for (AccessibilityWindowInfo window : ranked) {
            int tier = PhoneAccessCore.screenWindowTier(
                    window.getType());
            if (tier == 0) {
                continue;
            }
            AccessibilityNodeInfo root = null;
            try {
                root = window.getRoot();
            } catch (Exception ignored) { }
            if (root == null) {
                continue;
            }
            CharSequence pkg = root.getPackageName();
            if (pkg != null && getPackageName().equals(
                    pkg.toString())) {
                try { root.recycle(); } catch (Exception ignored) { }
                continue;
            }
            if (pkg == null || pkg.length() == 0) {
                /* No package name: keep only a big application
                   window as a last resort, and only for
                   reading -- never as a tap target. */
                Rect bounds = new Rect();
                try {
                    window.getBoundsInScreen(bounds);
                } catch (Exception ignored) { }
                android.util.DisplayMetrics dm = getResources()
                        .getDisplayMetrics();
                if (!allowUnknownPackage || tier != 2
                        || unknown != null
                        || bounds.width() < dm.widthPixels / 2
                        || bounds.height() < dm.heightPixels / 3) {
                    try { root.recycle(); }
                    catch (Exception ignored) { }
                    continue;
                }
                unknown = root;
                continue;
            }
            if (tier == 2) {
                /* The app that was in front before the pill
                   opened wins over another app window (split
                   screen): hold the first candidate and keep
                   looking for that package. */
                if (wantedFresh && wanted.equals(pkg.toString())) {
                    if (unknown != null) {
                        try { unknown.recycle(); }
                        catch (Exception ignored) { }
                    }
                    if (held != null) {
                        try { held.recycle(); }
                        catch (Exception ignored) { }
                    }
                    return root;
                }
                if (held == null) {
                    held = root;
                    continue;
                }
                try { root.recycle(); } catch (Exception ignored) { }
                continue;
            }
            /* Second-pass type. Ranked order puts tier 2
               ahead, so reaching here means no named
               application window was found; a held tier-2
               candidate (above) still wins. */
            if (held != null) {
                try { root.recycle(); } catch (Exception ignored) { }
                continue;
            }
            if (unknown != null) {
                try { unknown.recycle(); }
                catch (Exception ignored) { }
            }
            return root;
        }
        if (held != null) {
            if (unknown != null) {
                try { unknown.recycle(); }
                catch (Exception ignored) { }
            }
            return held;
        }
        return unknown;
    }

    private int windowRank(AccessibilityWindowInfo window) {
        int tier = PhoneAccessCore.screenWindowTier(window.getType());
        int score = PhoneAccessCore.screenWindowScore(
                tier == 2, window.isFocused(), window.isActive(),
                window.getLayer());
        if (tier == 1) {
            score = (window.isFocused() ? 10000 : 0)
                    + (window.isActive() ? 5000 : 0)
                    + Math.max(0, Math.min(window.getLayer(), 999));
        }
        return tier * 1000000 + Math.max(0, score);
    }

    /** Package in front right now, or null. */
    static String foregroundPackage() {
        PrizoraAccessibilityService service = instance;
        if (service == null) {
            return null;
        }
        AccessibilityNodeInfo root = null;
        try {
            root = service.foregroundRoot(false);
            return root == null || root.getPackageName() == null ? null
                    : root.getPackageName().toString();
        } catch (Exception e) {
            return null;
        } finally {
            if (root != null) {
                try { root.recycle(); } catch (Exception ignored) { }
            }
        }
    }

    private String appLabel(String pkg) {
        try {
            return String.valueOf(getPackageManager()
                    .getApplicationLabel(getPackageManager()
                            .getApplicationInfo(pkg, 0)));
        } catch (Exception e) {
            return pkg;
        }
    }

    /**
     * Note the screen under the pill as it opens (0.99.68).
     * Called from the assistant session before its window
     * takes focus, when the active window is still the other
     * app -- the one moment that is guaranteed even on a
     * phone that will not list the windows under the pill.
     * The caller has already checked the Screen access
     * switch and Android grant; the words stay in memory,
     * are dropped when the pill closes, and are shared only
     * if a screen question is asked during this invocation
     * and the live walk cannot see past the pill.
     */
    static void captureSnapshot() {
        clearSnapshot();
        PrizoraAccessibilityService service = instance;
        if (service == null) {
            return;
        }
        AccessibilityNodeInfo root = null;
        try {
            try {
                root = service.getRootInActiveWindow();
            } catch (Exception ignored) { }
            CharSequence pkg = root == null ? null
                    : root.getPackageName();
            if (root == null || pkg == null
                    || service.getPackageName().equals(
                            pkg.toString())) {
                if (root != null) {
                    try { root.recycle(); }
                    catch (Exception ignored) { }
                    root = null;
                }
                root = service.foregroundRoot();
                pkg = root == null ? null : root.getPackageName();
                if (root == null || pkg == null
                        || service.getPackageName().equals(
                                pkg.toString())) {
                    return;
                }
            }
            String app = pkg.toString();
            String label = service.appLabel(app);
            String text = service.summarizeRoot(root, label);
            if (text == null) {
                return;
            }
            snapshotText = text;
            snapshotPackage = app;
            snapshotLabel = label;
            snapshotAt = android.os.SystemClock.elapsedRealtime();
            lastExternalPackage = app;
            lastExternalAt = snapshotAt;
        } catch (Exception ignored) {
            clearSnapshot();
        } finally {
            if (root != null) {
                try { root.recycle(); } catch (Exception ignored) { }
            }
        }
    }

    static void clearSnapshot() {
        snapshotText = null;
        snapshotPackage = null;
        snapshotLabel = null;
        snapshotAt = 0;
    }

    /** The words on screen, capped, password fields skipped. */
    static String screenSummary() {
        return screenSummary(false);
    }

    static String screenSummary(boolean allowSnapshot) {
        PrizoraAccessibilityService service = instance;
        if (service == null) {
            return "Screen access is on in Prizora but the Android "
                    + "accessibility service is not running yet.";
        }
        AccessibilityNodeInfo root = null;
        try {
            root = service.foregroundRoot();
            String app = root == null
                    || root.getPackageName() == null ? ""
                    : root.getPackageName().toString();
            if (root != null
                    && !service.getPackageName().equals(app)) {
                String label = app.length() == 0
                        ? "the app in front" : service.appLabel(app);
                String text = service.summarizeRoot(root, label);
                if (text != null) {
                    AppActionCore.noteScreenSummary(
                            app.length() == 0 ? null : app, label,
                            android.os.SystemClock
                                    .elapsedRealtime());
                    return text;
                }
                if (!allowSnapshot) {
                    AppActionCore.noteScreenSummary(
                            app.length() == 0 ? null : app, label,
                            android.os.SystemClock
                                    .elapsedRealtime());
                    return "The screen in front (" + label
                            + ") has no readable words.";
                }
                /* No readable words live: the pill-open
                   snapshot of the same app may still answer. */
            }
            if (allowSnapshot) {
                String snap = service.snapshotSummary();
                if (snap != null) {
                    return snap;
                }
            }
            /* Prizora's own window is never read or bound
               (audit 0.99.16): the model must not summarise
               -- or later tap -- Prizora itself. */
            AppActionCore.noteScreenSummary(null, null, 0);
            return service.failureNote();
        } catch (Exception e) {
            return null;
        } finally {
            if (root != null) {
                try { root.recycle(); } catch (Exception ignored) { }
            }
        }
    }

    private String snapshotSummary() {
        String text = snapshotText;
        if (text == null) {
            return null;
        }
        long age = android.os.SystemClock.elapsedRealtime()
                - snapshotAt;
        if (!PhoneAccessCore.screenSnapshotFresh(age)) {
            clearSnapshot();
            return null;
        }
        AppActionCore.noteScreenSummary(snapshotPackage,
                snapshotLabel,
                android.os.SystemClock.elapsedRealtime());
        if (age < 60L * 1000) {
            return text;
        }
        return text + "\n[Read when the pill opened, about "
                + Math.max(1, age / 60000)
                + " minute(s) ago; the screen may have changed "
                + "since.]";
    }

    /**
     * Why no other app's screen could be read, in words the
     * model can relay and a screenshot can diagnose: no
     * window list at all (the flag is not in effect -- the
     * toggle fix) is a different fault from a window list
     * holding only Prizora's pill.
     */
    private String failureNote() {
        String wanted = lastExternalPackage;
        boolean wantedFresh = wanted != null
                && android.os.SystemClock.elapsedRealtime()
                        - lastExternalAt < 10L * 60 * 1000;
        String app = wantedFresh ? " (" + appLabel(wanted) + ")"
                : "";
        if (lastWindowCount == 0) {
            return "Prizora itself is in front and Android gave "
                    + "Prizora no list of the other windows, so "
                    + "there is no other app's screen" + app
                    + " to read. Toggling Screen access off and "
                    + "back on in Android's accessibility "
                    + "settings usually fixes this; then ask "
                    + "again.";
        }
        return "Prizora itself is in front, so there is no "
                + "other app's screen" + app + " to read ("
                + Math.max(0, lastWindowCount)
                + " window(s) seen, none of them another app). "
                + "Bring the app you mean to the front and ask "
                + "again.";
    }

    /**
     * Words under one root, capped, password fields skipped,
     * or null when the screen has no readable words. The
     * caller owns and recycles the root; every child node
     * obtained is borrowed from Android's pool and returned
     * here (batch 21).
     */
    private String summarizeRoot(AccessibilityNodeInfo root,
                                 String label) {
        List<AccessibilityNodeInfo> borrowed =
                new ArrayList<AccessibilityNodeInfo>();
        try {
            List<String> lines = new ArrayList<String>();
            java.util.Set<String> seenLines =
                    new java.util.HashSet<String>();
            boolean truncated = false;
            ArrayDeque<AccessibilityNodeInfo> queue =
                    new ArrayDeque<AccessibilityNodeInfo>();
            queue.add(root);
            int seen = 0;
            while (!queue.isEmpty() && seen < 400) {
                if (lines.size() >= 60) {
                    truncated = true;
                    break;
                }
                AccessibilityNodeInfo node = queue.poll();
                seen++;
                if (node.isPassword() || !node.isVisibleToUser()) {
                    continue;
                }
                CharSequence text = node.getText();
                if (text == null || text.length() == 0) {
                    text = node.getContentDescription();
                }
                if (text != null && text.toString().trim().length() > 0) {
                    // One line per entry (batch 19): a node whose
                    // text carries newlines could forge extra
                    // screen lines or a fake section below.
                    String line = text.toString()
                            .replaceAll("\\s+", " ").trim();
                    if (line.length() > 200) {
                        line = line.substring(0, 200);
                    }
                    String entry = (node.isClickable()
                            ? "[tappable] " : "") + line;
                    if (seenLines.add(entry)) {
                        lines.add(entry);
                    }
                }
                for (int i = 0; i < node.getChildCount(); i++) {
                    AccessibilityNodeInfo child = node.getChild(i);
                    if (child != null) {
                        borrowed.add(child);
                        queue.add(child);
                    }
                }
            }
            if (lines.isEmpty()) {
                return null;
            }
            StringBuilder out = new StringBuilder(
                    "Words on the current screen (" + label + "):\n");
            for (String line : lines) {
                out.append("- ").append(line).append("\n");
            }
            if (truncated || seen >= 400) {
                out.append("[Screen text truncated; more is on "
                        + "the screen than shown.]\n");
            }
            // A live one-time code on screen is not the model's
            // to receive (batch 12, as with texts/notifications).
            // Judged over the whole summary: the words and the
            // digits are often separate lines. Tap-by-words reads
            // the tree itself and is unaffected.
            return PhoneAccessCore.redactOtp(label,
                    out.toString().trim());
        } finally {
            for (AccessibilityNodeInfo node : borrowed) {
                try { node.recycle(); } catch (Exception ignored) { }
            }
        }
    }

    /**
     * One tap, from one confirmed card. By words on screen when
     * text is given (the tappable thing saying that), else by
     * position as a percentage of the screen.
     */
    static String tap(String text, Double xPct, Double yPct) {
        return tap(text, xPct, yPct, null);
    }

    static String tap(String text, Double xPct, Double yPct,
                      String expectedPkg) {
        PrizoraAccessibilityService service = instance;
        if (service == null) {
            return "Screen access is not running. Check Settings "
                    + "-> Permissions -> Screen access.";
        }
        AccessibilityNodeInfo tapRoot = null;
        List<AccessibilityNodeInfo> borrowed =
                new ArrayList<AccessibilityNodeInfo>();
        List<AccessibilityNodeInfo> parents =
                new ArrayList<AccessibilityNodeInfo>();
        try {
            String front = foregroundPackage();
            if (front == null || service.getPackageName().equals(front)
                    || (expectedPkg != null
                            && !expectedPkg.equals(front))) {
                return "The app that card was for is no longer in "
                        + "front, so nothing was tapped.";
            }
            if (text != null && text.trim().length() > 0) {
                AccessibilityNodeInfo root =
                        service.foregroundRoot(false);
                tapRoot = root;
                if (root == null) {
                    return "No app window is in front right now.";
                }
                List<AccessibilityNodeInfo> matches = findByText(root,
                        borrowed,
                        text.trim().toLowerCase(Locale.US));
                if (matches.isEmpty()) {
                    return "Nothing on this screen says \""
                            + text.trim() + "\", so nothing was tapped.";
                }
                if (matches.size() > 1) {
                    return "More than one thing on this screen says \""
                            + text.trim() + "\", so nothing was tapped. "
                            + "Tap the right one yourself, or ask "
                            + "more specifically.";
                }
                AccessibilityNodeInfo found = matches.get(0);
                Rect foundBounds = new Rect();
                found.getBoundsInScreen(foundBounds);
                AccessibilityNodeInfo target = found;
                int climbs = 0;
                while (target != null && !target.isClickable()
                        && climbs < 4) {
                    target = target.getParent();
                    if (target != null) {
                        parents.add(target);
                    }
                    climbs++;
                }
                if (target != null && target.isClickable()) {
                    if (!target.isEnabled() || !target.isVisibleToUser()) {
                        return "That is on the screen but disabled, "
                                + "so nothing was tapped.";
                    }
                    Rect targetBounds = new Rect();
                    target.getBoundsInScreen(targetBounds);
                    /* A huge clickable ancestor (a whole card or
                       ad) is not the button the card promised. */
                    long foundArea = (long) Math.max(1, foundBounds.width())
                            * Math.max(1, foundBounds.height());
                    long targetArea = (long) targetBounds.width()
                            * targetBounds.height();
                    if (targetArea > foundArea * 12) {
                        return "That words sits inside a much bigger "
                                + "tappable area, so nothing was tapped.";
                    }
                    return target.performAction(
                            AccessibilityNodeInfo.ACTION_CLICK)
                            ? "ok"
                            : "That tap was refused by the app, so "
                                    + "nothing else was tapped.";
                }
                if (foundBounds.width() <= 0 || foundBounds.height() <= 0
                        || foundBounds.centerX() < 0
                        || foundBounds.centerY() < 0) {
                    return "That is on the screen but not somewhere "
                            + "tappable, so nothing was tapped.";
                }
                return gestureTap(service, foundBounds.centerX(),
                        foundBounds.centerY());
            }
            if (xPct != null && yPct != null) {
                android.util.DisplayMetrics dm = service.getResources()
                        .getDisplayMetrics();
                int x = (int) (dm.widthPixels * xPct / 100.0);
                int y = (int) (dm.heightPixels * yPct / 100.0);
                return gestureTap(service, x, y);
            }
            return "That tap had nothing to tap.";
        } catch (Exception e) {
            return "That tap could not be done.";
        } finally {
            /* Borrowed nodes go back exactly once (batch 21):
               parents may already be in the borrowed list, and
               a double recycle is its own error. The action
               above has already run by the time this does. */
            for (AccessibilityNodeInfo node : parents) {
                boolean seen = node == tapRoot;
                for (AccessibilityNodeInfo other : borrowed) {
                    if (other == node) seen = true;
                }
                if (!seen) {
                    try { node.recycle(); }
                    catch (Exception ignored) { }
                }
            }
            for (AccessibilityNodeInfo node : borrowed) {
                try { node.recycle(); } catch (Exception ignored) { }
            }
            if (tapRoot != null) {
                try { tapRoot.recycle(); }
                catch (Exception ignored) { }
            }
        }
    }

    private static List<AccessibilityNodeInfo> findByText(
            AccessibilityNodeInfo root,
            List<AccessibilityNodeInfo> borrowed, String wanted) {
        List<AccessibilityNodeInfo> matches =
                new ArrayList<AccessibilityNodeInfo>();
        ArrayDeque<AccessibilityNodeInfo> queue =
                new ArrayDeque<AccessibilityNodeInfo>();
        queue.add(root);
        int seen = 0;
        while (!queue.isEmpty() && seen < 500) {
            AccessibilityNodeInfo node = queue.poll();
            seen++;
            if (!node.isPassword() && node.isVisibleToUser()) {
                CharSequence text = node.getText();
                if (text == null || text.length() == 0) {
                    text = node.getContentDescription();
                }
                if (text != null) {
                    String value = text.toString().trim()
                            .toLowerCase(Locale.US);
                    /* Exact words only (audit 0.99.4): the card
                       said Taps "OK" and a contains-match could
                       tap "Book"; Taps "Delete" could tap
                       "Delete account permanently". */
                    if (value.equals(wanted)) {
                        matches.add(node);
                        if (matches.size() > 1) {
                            return matches;
                        }
                    }
                }
            }
            if (node.isPassword() || !node.isVisibleToUser()) {
                continue; // never descend into hidden/password trees
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    borrowed.add(child);
                    queue.add(child);
                }
            }
        }
        return matches;
    }

    private static String gestureTap(PrizoraAccessibilityService service,
                                     int x, int y) {
        Path path = new Path();
        path.moveTo(x, y);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(
                        path, 0, 80))
                .build();
        return service.dispatchGesture(gesture, null, null)
                ? "ok" : "That tap could not be done.";
    }

    static String scroll(boolean down) {
        return scroll(down, null);
    }

    static String scroll(boolean down, String expectedPkg) {
        PrizoraAccessibilityService service = instance;
        if (service == null) {
            return "Screen access is not running.";
        }
        String front = foregroundPackage();
        if (front == null || service.getPackageName().equals(front)
                || (expectedPkg != null && !expectedPkg.equals(front))) {
            return "The app that card was for is no longer in "
                    + "front, so nothing was scrolled.";
        }
        try {
            android.util.DisplayMetrics dm = service.getResources()
                    .getDisplayMetrics();
            int x = dm.widthPixels / 2;
            int from = (int) (dm.heightPixels * (down ? 0.75 : 0.25));
            int to = (int) (dm.heightPixels * (down ? 0.25 : 0.75));
            Path path = new Path();
            path.moveTo(x, from);
            path.lineTo(x, to);
            GestureDescription gesture = new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(
                            path, 0, 300))
                    .build();
            return service.dispatchGesture(gesture, null, null)
                    ? "ok" : "That scroll could not be done.";
        } catch (Exception e) {
            return "That scroll could not be done.";
        }
    }

    static String globalAction(String which) {
        return globalAction(which, null);
    }

    static String globalAction(String which, String expectedPkg) {
        PrizoraAccessibilityService service = instance;
        if (service == null) {
            return "Screen access is not running.";
        }
        String front = foregroundPackage();
        if (front == null || service.getPackageName().equals(front)
                || (expectedPkg != null && !expectedPkg.equals(front))) {
            return "The app that card was for is no longer in "
                    + "front, so nothing was done.";
        }
        int action = "home".equals(which) ? GLOBAL_ACTION_HOME
                : GLOBAL_ACTION_BACK;
        return service.performGlobalAction(action)
                ? "ok" : "That could not be done.";
    }
}
