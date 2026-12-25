package com.retrozcube.prizora;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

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

    /** The words on screen, capped, password fields skipped. */
    static String screenSummary() {
        PrizoraAccessibilityService service = instance;
        if (service == null) {
            return "Screen access is on in Prizora but the Android "
                    + "accessibility service is not running yet.";
        }
        AccessibilityNodeInfo root = null;
        try {
            root = service.getRootInActiveWindow();
            if (root == null) {
                return "No app window is in front right now.";
            }
            String app = root.getPackageName() == null ? ""
                    : root.getPackageName().toString();
            List<String> lines = new ArrayList<String>();
            ArrayDeque<AccessibilityNodeInfo> queue =
                    new ArrayDeque<AccessibilityNodeInfo>();
            queue.add(root);
            int seen = 0;
            while (!queue.isEmpty() && seen < 400 && lines.size() < 60) {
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
                    String line = text.toString().trim();
                    if (line.length() > 200) {
                        line = line.substring(0, 200);
                    }
                    lines.add((node.isClickable() ? "[tappable] " : "")
                            + line);
                }
                for (int i = 0; i < node.getChildCount(); i++) {
                    AccessibilityNodeInfo child = node.getChild(i);
                    if (child != null) {
                        queue.add(child);
                    }
                }
            }
            if (lines.isEmpty()) {
                return "The screen in front (" + app
                        + ") has no readable words.";
            }
            StringBuilder out = new StringBuilder(
                    "Words on the current screen (" + app + "):\n");
            for (String line : lines) {
                out.append("- ").append(line).append("\n");
            }
            return out.toString().trim();
        } catch (Exception e) {
            return null;
        } finally {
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
        PrizoraAccessibilityService service = instance;
        if (service == null) {
            return "Screen access is not running. Check Settings "
                    + "-> Permissions -> Screen access.";
        }
        try {
            if (text != null && text.trim().length() > 0) {
                AccessibilityNodeInfo root =
                        service.getRootInActiveWindow();
                if (root == null) {
                    return "No app window is in front right now.";
                }
                AccessibilityNodeInfo found = findByText(root,
                        text.trim().toLowerCase(Locale.US));
                if (found == null) {
                    return "Nothing on this screen says \""
                            + text.trim() + "\", so nothing was tapped.";
                }
                AccessibilityNodeInfo target = found;
                while (target != null && !target.isClickable()) {
                    target = target.getParent();
                }
                if (target != null && target.performAction(
                        AccessibilityNodeInfo.ACTION_CLICK)) {
                    return "ok";
                }
                Rect bounds = new Rect();
                found.getBoundsInScreen(bounds);
                if (bounds.width() <= 0 || bounds.height() <= 0
                        || bounds.centerX() < 0 || bounds.centerY() < 0) {
                    return "That is on the screen but not somewhere "
                            + "tappable, so nothing was tapped.";
                }
                return gestureTap(service, bounds.centerX(),
                        bounds.centerY());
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
        }
    }

    private static AccessibilityNodeInfo findByText(
            AccessibilityNodeInfo root, String wanted) {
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
                        return node;
                    }
                }
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    queue.add(child);
                }
            }
        }
        return null;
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
        PrizoraAccessibilityService service = instance;
        if (service == null) {
            return "Screen access is not running.";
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
        PrizoraAccessibilityService service = instance;
        if (service == null) {
            return "Screen access is not running.";
        }
        int action = "home".equals(which) ? GLOBAL_ACTION_HOME
                : GLOBAL_ACTION_BACK;
        return service.performGlobalAction(action)
                ? "ok" : "That could not be done.";
    }
}
