package com.retrozcube.prizora;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Circle to Ask, the parts that must be right off a phone (0.10.0):
 * a finger's loop becomes a crop, a tap becomes a sensible box, the
 * crop never leaves the screenshot, and a model that probably cannot
 * see is named before anything is sent. No Android imports.
 *
 * The honesty rules live here too, as code: a screenshot may be kept
 * only with consent and only unlocked, and the crop is the only
 * thing that may ever be sent.
 */
final class CircleCore {

    private CircleCore() { }

    static boolean mayKeepScreenshot(boolean consent, boolean locked) {
        return consent && !locked;
    }

    /** A screenshot is for the minute it was taken (audit
     *  0.99.16): circling a stale screen asks about a place the
     *  user may have left. */
    static final long SCREENSHOT_MAX_AGE_MS = 60000L;

    static boolean screenshotFresh(long at, long now) {
        return at > 0 && now >= at && now - at <= SCREENSHOT_MAX_AGE_MS;
    }

    /** A crop data URL worth decoding at all (audit 0.99.16). */
    static boolean cropDataUrlOk(String url) {
        return url != null && url.length() <= 2500000
                && url.startsWith("data:image/")
                && url.indexOf(',') > 0;
    }

    /** A drawn loop, bounded (audit 0.99.13): touch moves arrive far
     *  faster than a loop needs, and a long scribble used to grow the
     *  point list (and the path) without limit. Keep a point only
     *  once the finger has really moved, and never past the cap --
     *  the bounds a crop needs survive decimation. */
    static final int MAX_LOOP_POINTS = 512;

    static boolean keepPoint(List<Float> points, float x, float y,
                             float minDistance) {
        if (points == null || Float.isNaN(x) || Float.isNaN(y)
                || Float.isInfinite(x) || Float.isInfinite(y)) {
            return false;
        }
        if (points.size() >= MAX_LOOP_POINTS * 2) {
            return false;
        }
        if (points.size() >= 2 && minDistance > 0) {
            float dx = x - points.get(points.size() - 2);
            float dy = y - points.get(points.size() - 1);
            if (dx * dx + dy * dy < minDistance * minDistance) {
                return false;
            }
        }
        return true;
    }

    /** Capture size, bounded: a huge display must not allocate two
     *  full-resolution bitmaps for one frozen frame. Aspect kept;
     *  the crop maths maps view to bitmap either way. */
    static int[] captureSize(int width, int height, int maxSide) {
        if (width <= 0 || height <= 0) {
            return new int[]{0, 0};
        }
        int cap = maxSide > 0 ? maxSide : 1600;
        int biggest = Math.max(width, height);
        if (biggest <= cap) {
            return new int[]{width, height};
        }
        float f = cap / (float) biggest;
        return new int[]{Math.max(1, Math.round(width * f)),
                Math.max(1, Math.round(height * f))};
    }

    /**
     * Points (x,y,x,y...) in view pixels to a crop in bitmap pixels:
     * the loop's bounds, a little breathing room so a tight circle
     * does not shave the words it meant, clamped to the picture. A
     * tap or a tiny scribble becomes a box around the spot instead --
     * circling one word should work too. Returns {x,y,w,h} or null.
     */
    static int[] cropBounds(List<Float> points, int viewW, int viewH,
                            int bitmapW, int bitmapH, float tapBox) {
        if (points == null || points.size() < 2
                || viewW <= 0 || viewH <= 0 || bitmapW <= 0 || bitmapH <= 0) {
            return null;
        }
        float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        for (int i = 0; i + 1 < points.size(); i += 2) {
            float x = points.get(i), y = points.get(i + 1);
            if (Float.isNaN(x) || Float.isNaN(y)) {
                continue;
            }
            minX = Math.min(minX, x); maxX = Math.max(maxX, x);
            minY = Math.min(minY, y); maxY = Math.max(maxY, y);
        }
        if (minX == Float.MAX_VALUE) {
            return null;
        }
        float box = tapBox > 0 ? tapBox : 160f;
        if (maxX - minX < box * 0.35f && maxY - minY < box * 0.35f) {
            float cx = (minX + maxX) / 2f, cy = (minY + maxY) / 2f;
            minX = cx - box / 2f; maxX = cx + box / 2f;
            minY = cy - box / 2f; maxY = cy + box / 2f;
        } else {
            float padX = Math.max(10f, (maxX - minX) * 0.06f);
            float padY = Math.max(10f, (maxY - minY) * 0.06f);
            minX -= padX; maxX += padX; minY -= padY; maxY += padY;
        }
        float sx = bitmapW / (float) viewW, sy = bitmapH / (float) viewH;
        int x = clamp(Math.round(minX * sx), 0, bitmapW - 1);
        int y = clamp(Math.round(minY * sy), 0, bitmapH - 1);
        int right = clamp(Math.round(maxX * sx), x + 1, bitmapW);
        int bottom = clamp(Math.round(maxY * sy), y + 1, bitmapH);
        return new int[]{x, y, right - x, bottom - y};
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /** A protected (FLAG_SECURE) screen arrives black or not at all.
     *  Sampled pixels, all but a few near black, means say so plainly
     *  rather than sending a model a black rectangle. */
    static boolean looksProtected(int[] sampledArgb) {
        if (sampledArgb == null || sampledArgb.length == 0) {
            return true;
        }
        int dark = 0;
        for (int p : sampledArgb) {
            int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
            if (r <= 12 && g <= 12 && b <= 12) {
                dark++;
            }
        }
        return dark >= sampledArgb.length * 0.98;
    }

    private static final Pattern VISION = Pattern.compile(
            "gemma-?[34]|gemini|gpt-4o|gpt-4\\.1|gpt-5|claude|qwen[^/]*vl"
            + "|vision|llava|pixtral|multimodal|moondream|smolvlm|internvl"
            + "|minicpm-v|phi-4-multi|(^|[\\-_:])o[34]([\\-\\d._]|$)|llama-?4"
            + "|grok-?[24]|mistral-medium|mistral-large|ministral|e4b|e2b");

    /** The app's own heuristic. A guess, so it warns and never blocks:
     *  a model it has never heard of may see perfectly well. */
    static boolean looksVisionCapable(String model) {
        return model != null
                && VISION.matcher(model.toLowerCase(Locale.US)).find();
    }

    static final String DEFAULT_QUESTION =
            "What is this? Read the circled part of my screen and explain it plainly.";
}
