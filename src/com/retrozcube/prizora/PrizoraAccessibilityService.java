package com.retrozcube.prizora;

import android.accessibilityservice.AccessibilityService;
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

    @Override
    protected void onServiceConnected() {
        instance = this;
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
        // Nothing is recorded. The screen is read only when a
        // question about it is asked, never watched.
    }

    @Override
    public void onInterrupt() { }

    static boolean running() {
        return instance != null;
    }

    /**
     * Root of the app the user is asking about (0.99.67). The
     * assistant pill is Prizora's own window over that app, so
     * getRootInActiveWindow() alone returned Prizora itself:
     * "can u see my screen" over the home screen read nothing
     * and the model said it could not see the screen. Walk the
     * interactive windows instead -- application windows only,
     * focused/active/layer order (PhoneAccessCore scores them),
     * Prizora's own package skipped -- and fall back to the
     * active window only when no other app is there, so the
     * honest "Prizora itself is in front" answer still happens.
     * Caller recycles the returned root.
     */
    private AccessibilityNodeInfo foregroundRoot() {
        List<AccessibilityWindowInfo> windows = null;
        try {
            windows = getWindows();
        } catch (Exception ignored) { }
        if (windows != null && !windows.isEmpty()) {
            List<AccessibilityWindowInfo> ranked =
                    new ArrayList<AccessibilityWindowInfo>(windows);
            java.util.Collections.sort(ranked,
                    new java.util.Comparator<AccessibilityWindowInfo>() {
                        @Override public int compare(
                                AccessibilityWindowInfo a,
                                AccessibilityWindowInfo b) {
                            return PhoneAccessCore.screenWindowScore(
                                    b.getType()
                                        == AccessibilityWindowInfo
                                                .TYPE_APPLICATION,
                                    b.isFocused(), b.isActive(),
                                    b.getLayer())
                                - PhoneAccessCore.screenWindowScore(
                                    a.getType()
                                        == AccessibilityWindowInfo
                                                .TYPE_APPLICATION,
                                    a.isFocused(), a.isActive(),
                                    a.getLayer());
                        }
                    });
            AccessibilityNodeInfo chosen = null;
            for (AccessibilityWindowInfo window : ranked) {
                if (chosen != null) break;
                if (PhoneAccessCore.screenWindowScore(
                        window.getType()
                            == AccessibilityWindowInfo.TYPE_APPLICATION,
                        window.isFocused(), window.isActive(),
                        window.getLayer()) < 0) {
                    continue;
                }
                AccessibilityNodeInfo root = null;
                try {
                    root = window.getRoot();
                } catch (Exception ignored) { }
                if (root == null) continue;
                CharSequence pkg = root.getPackageName();
                if (pkg == null || getPackageName().equals(
                        pkg.toString())) {
                    try { root.recycle(); } catch (Exception ignored) { }
                    continue;
                }
                chosen = root;
            }
            for (AccessibilityWindowInfo window : windows) {
                try { window.recycle(); } catch (Exception ignored) { }
            }
            if (chosen != null) {
                return chosen;
            }
        }
        try {
            return getRootInActiveWindow();
        } catch (Exception e) {
            return null;
        }
    }

    /** Package in front right now, or null. */
    static String foregroundPackage() {
        PrizoraAccessibilityService service = instance;
        if (service == null) {
            return null;
        }
        AccessibilityNodeInfo root = null;
        try {
            root = service.foregroundRoot();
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

    /** The words on screen, capped, password fields skipped. */
    static String screenSummary() {
        PrizoraAccessibilityService service = instance;
        if (service == null) {
            return "Screen access is on in Prizora but the Android "
                    + "accessibility service is not running yet.";
        }
        AccessibilityNodeInfo root = null;
        /* Every child node obtained is borrowed from Android's
           pool and returned in the finally (batch 21): only the
           root was recycled before, so each summary left up to
           400 nodes -- with the screen's words in them -- for
           the GC instead of the pool. */
        List<AccessibilityNodeInfo> borrowed =
                new ArrayList<AccessibilityNodeInfo>();
        try {
            root = service.foregroundRoot();
            if (root == null) {
                return "No app window is in front right now.";
            }
            String app = root.getPackageName() == null ? ""
                    : root.getPackageName().toString();
            if (service.getPackageName().equals(app)) {
                /* Prizora's own window is never read or bound
                   (audit 0.99.16): the model must not summarise
                   -- or later tap -- Prizora itself. */
                AppActionCore.noteScreenSummary(null, null, 0);
                return "Prizora itself is in front, so there is no "
                        + "other app's screen to read. Bring the app "
                        + "you mean to the front and ask again.";
            }
            String label = service.appLabel(app);
            AppActionCore.noteScreenSummary(app, label,
                    android.os.SystemClock.elapsedRealtime());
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
                return "The screen in front (" + label
                        + ") has no readable words.";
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
        } catch (Exception e) {
            return null;
        } finally {
            for (AccessibilityNodeInfo node : borrowed) {
                try { node.recycle(); } catch (Exception ignored) { }
            }
            if (root != null) {
                try { root.recycle(); } catch (Exception ignored) { }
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
                        service.foregroundRoot();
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
