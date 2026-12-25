package com.retrozcube.prizora;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.Inflater;

/**
 * PDF text, extracted on the phone with no library (0.7.0).
 *
 * Why by hand: the whole APK was under half a megabyte. pdf.js would
 * have multiplied it several times over for one feature, Android's
 * PdfRenderer draws pages but exposes no text at all, and the big
 * Java parsers are desktop-sized. What a chat app actually needs is
 * narrower than a PDF engine: the words, in reading order, honestly
 * labelled when they cannot be had.
 *
 * What this understands, because real files use all of it:
 *   - plain and incremental files (a later object replaces an
 *     earlier one), object streams, Flate/ASCIIHex/ASCII85 streams
 *   - the page tree in document order, inherited resources, content
 *     split over several streams, and form XObjects (some generators
 *     put the whole page in one)
 *   - ToUnicode maps -- the thing that makes subset fonts readable at
 *     all -- for both CID (Type0) and simple fonts, plus Differences
 *     arrays, WinAnsi-ish encodings and UCS2 CID encodings
 *   - Tj/TJ kerning (a wide kern is a space), Td/Tm/T* line moves
 *
 * What it deliberately does not pretend:
 *   - a scanned page has no text, and a CID font with no ToUnicode
 *     map is glyph numbers, not letters. Those characters are
 *     counted as unmapped instead of being shipped as confident
 *     garbage, and the result says "poor" or "none" so the UI can
 *     offer page photos for a vision model instead.
 *   - password-protected files are refused by name. No decryption.
 *   - layout is approximate: columns can interleave the way the file
 *     stored them, and tables come out as lines of words. Models read
 *     that fine; a facsimile was never the point.
 *   - LZW and JPEG2000 streams, Type3 glyphs and ActualText are not
 *     decoded. LZW content is rare in files made this century.
 *
 * Bounds everywhere: this parses files other apps handed us, so
 * decoded streams, object counts, map sizes, page counts and the
 * text itself are all capped, and every loop makes progress or ends.
 * Pure Java, no Android, so the tests drive it on a desktop JDK
 * against PDFs they build byte by byte.
 */
public final class PdfText {

    private PdfText() { }

    public static class Result {
        public String text = "";
        public int pages;
        public int pagesWithText;
        public boolean encrypted;
        /** "good" | "poor" | "none" -- see judge(). */
        public String quality = "none";
        /** The text hit the caller's character cap. */
        public boolean truncated;
        /** Plain reason when there is nothing usable, else null. */
        public String error;
    }

    private static final Charset LATIN1 = Charset.forName("ISO-8859-1");
    private static final int MAX_OBJECTS = 200000;
    private static final int MAX_STREAM_BYTES = 32 * 1024 * 1024;
    private static final int MAX_PAGES = 5000;
    private static final int MAX_MAP_ENTRIES = 200000;
    private static final long MAX_DECODED_TOTAL = 96L * 1024 * 1024;
    private static final int MAX_FORM_INVOCATIONS = 10000;
    private static final int MAX_CONTENT_OPS = 2000000;
    private static final int MAX_RUN_CHARS = 200000;

    // ------------------------------------------------------------------
    // Objects

    private static class Obj {
        final int num;
        String body;              // everything before "stream", latin-1
        byte[] stream;            // raw, still filtered, or null
        byte[] decoded;           // cache; empty array means "failed"
        Map<String, String> dict; // top-level dictionary, parsed once

        Obj(int num, String body, byte[] stream) {
            this.num = num;
            this.body = body;
            this.stream = stream;
        }
    }

    private final Map<Integer, Obj> objects = new LinkedHashMap<Integer, Obj>();
    private final Map<Integer, Font> fonts = new HashMap<Integer, Font>();
    /* Inline dictionaries parsed once per identity: a form invoked
       ten thousand times re-parsed its resources (and the page's
       font dictionary) on every invocation (batch 7). */
    private final Map<String, Map<String, String>> dictCache =
            new java.util.IdentityHashMap<String, Map<String, String>>();
    private long shownChars;      // characters fonts were asked to show
    private long unmappedChars;   // of those, ones no map could name
    private int maxChars;
    private boolean budgetTruncated;
    private long decodedTotal;
    private int formInvocations;
    private int contentOps;

    // A PdfText instance per document; the public face stays static.
    private PdfText(boolean document) { }

    public static Result extract(byte[] data, int maxChars) {
        return new PdfText(true).run(data, Math.max(1000, maxChars));
    }

    private Result run(byte[] data, int maxChars) {
        this.maxChars = maxChars;
        Result result = new Result();
        if (data == null || data.length < 8) {
            result.error = "That PDF is empty or cut short.";
            return result;
        }
        String all = new String(data, LATIN1);
        int header = all.indexOf("%PDF-");
        if (header < 0 || header > 1024) {
            result.error = "That file says PDF, but its insides aren't one.";
            return result;
        }
        scanObjects(all, data);
        expandObjectStreams();
        if (objects.isEmpty()) {
            result.error = "That PDF couldn't be read -- it may be damaged or cut short.";
            return result;
        }
        result.encrypted = looksEncrypted(all);
        if (result.encrypted) {
            result.error = "That PDF is password-protected, so Prizora can't read its text. "
                    + "Open it in a PDF reader, remove the password or export a copy, then attach that.";
            result.pages = pageCountHint();
            return result;
        }

        List<Page> pages = pagesInOrder();
        result.pages = pages.size();
        if (pages.isEmpty()) {
            result.error = "That PDF has no pages Prizora can find -- it may be damaged.";
            return result;
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < pages.size(); i++) {
            if (out.length() >= maxChars) {
                result.truncated = true;
                break;
            }
            String pageText = pageText(pages.get(i), Math.max(0, maxChars - out.length()));
            if (pageText.trim().length() > 0) {
                result.pagesWithText++;
            }
            if (pages.size() > 1) {
                if (out.length() > 0) {
                    out.append("\n\n");
                }
                out.append("[Page ").append(i + 1).append("]\n");
            }
            out.append(pageText.trim().length() == 0
                    ? (pages.size() > 1 ? "[no readable text on this page]" : "")
                    : pageText.trim());
        }
        if (budgetTruncated) result.truncated = true;
        String text = tidy(out.toString());
        if (text.length() > maxChars) {
            text = text.substring(0, maxChars);
            result.truncated = true;
        }
        result.text = text;
        result.quality = judge(text, result.pages, shownChars, unmappedChars);
        return result;
    }

    /**
     * Is this text worth sending to a model as the document?
     * "none" is a scan; "poor" is glyph numbers, a broken encoding or
     * a page or two of headers over a long file. The UI says so and
     * offers page photos, instead of letting the model hallucinate
     * over mojibake. Thresholds err towards "poor": being offered
     * photos for a readable file costs one tap, the other way costs
     * a confidently wrong answer.
     */
    static String judge(String text, int pages, long shown, long unmapped) {
        String body = text == null ? "" : text.replaceAll(
                "\\[(Page \\d+|no readable text on this page)\\]", "");
        int solid = 0, weird = 0, spaces = 0, letters = 0;
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (c == ' ' || c == '\t') {
                spaces++;
            } else if (c != '\n') {
                solid++;
                if (Character.isLetter(c)) {
                    letters++;
                }
                if (c < 0x20 || (c >= 0x7F && c <= 0x9F) || c == 0xFFFD
                        || (c >= 0xE000 && c <= 0xF8FF)) {
                    weird++;
                }
            }
        }
        if (solid < 10) {
            return "none";
        }
        if (shown > 40 && unmapped * 4 > shown) {
            return "poor";       // a quarter of the glyphs had no name
        }
        if (weird * 16 > solid) {
            return "poor";       // control/private-use soup
        }
        if (pages > 1 && solid < pages * 25 && solid < 400) {
            // Headers over scanned pages. One short page is a note,
            // not a scan, so a single page never fails this way.
            return "poor";
        }
        if (solid > 600 && spaces * 50 < solid) {
            return "poor";       // a wall with no word breaks at all
        }
        if (solid > 200 && letters * 5 < solid) {
            return "poor";       // almost no letters: symbols or numbers soup
        }
        return "good";
    }

    private static final Pattern OBJ_HEADER =
            Pattern.compile("(?m)(?:^|[\\r\\n\\s])(\\d{1,7})\\s+(\\d{1,5})\\s+obj(?![A-Za-z])");

    /**
     * Walk the file object by object. Streams are skipped by their
     * declared length where that checks out, so binary that happens
     * to contain "12 0 obj" is never mistaken for structure.
     */
    private void scanObjects(String all, byte[] data) {
        Matcher m = OBJ_HEADER.matcher(all);
        int pos = 0;
        while (pos < all.length() && objects.size() < MAX_OBJECTS && m.find(pos)) {
            int num;
            try {
                num = Integer.parseInt(m.group(1));
            } catch (NumberFormatException e) {
                pos = m.end();
                continue;
            }
            int bodyStart = m.end();
            int endobj = all.indexOf("endobj", bodyStart);
            if (endobj < 0) {
                endobj = all.length();
            }
            int streamAt = findStreamKeyword(all, bodyStart, endobj);
            byte[] stream = null;
            String body;
            int next;
            if (streamAt >= 0) {
                body = all.substring(bodyStart, streamAt);
                int dataStart = streamAt + 6;
                // The keyword is followed by CRLF or one LF, never a
                // lone CR that belongs to the data.
                if (dataStart < all.length() && all.charAt(dataStart) == '\r'
                        && dataStart + 1 < all.length() && all.charAt(dataStart + 1) == '\n') {
                    dataStart += 2;
                } else if (dataStart < all.length()
                        && (all.charAt(dataStart) == '\n' || all.charAt(dataStart) == '\r')) {
                    dataStart += 1;
                }
                int dataEnd = -1;
                Integer declared = directInt(parseDict(body).get("Length"));
                if (declared != null && declared >= 0
                        && dataStart + declared <= all.length()) {
                    int after = dataStart + declared;
                    // Trust the length only if endstream really is next.
                    int probe = after;
                    while (probe < all.length() && probe < after + 4
                            && (all.charAt(probe) == '\r' || all.charAt(probe) == '\n')) {
                        probe++;
                    }
                    if (all.startsWith("endstream", probe)) {
                        dataEnd = after;
                    }
                }
                if (dataEnd < 0) {
                    int es = all.indexOf("endstream", dataStart);
                    dataEnd = es < 0 ? all.length() : es;
                    while (dataEnd > dataStart
                            && (all.charAt(dataEnd - 1) == '\n'
                                    || all.charAt(dataEnd - 1) == '\r')) {
                        dataEnd--;
                    }
                }
                if (dataEnd > dataStart) {
                    stream = new byte[dataEnd - dataStart];
                    System.arraycopy(data, dataStart, stream, 0, stream.length);
                } else {
                    stream = new byte[0];
                }
                int eo = all.indexOf("endobj", dataEnd);
                next = eo < 0 ? all.length() : eo + 6;
            } else {
                body = all.substring(bodyStart, endobj);
                next = Math.min(all.length(), endobj + 6);
            }
            if (num > 0) {
                // Incremental updates: the last copy in the file wins.
                objects.put(num, new Obj(num, body, stream));
            }
            pos = Math.max(next, m.end());
        }
    }

    private static int findStreamKeyword(String all, int from, int limit) {
        int at = all.indexOf("stream", from);
        while (at >= 0 && at < limit) {
            boolean beforeOk = at == from || " \t\r\n>".indexOf(all.charAt(at - 1)) >= 0;
            int after = at + 6;
            boolean afterOk = after >= all.length()
                    || all.charAt(after) == '\n' || all.charAt(after) == '\r';
            if (beforeOk && afterOk) {
                return at;
            }
            at = all.indexOf("stream", at + 6);
        }
        return -1;
    }

    /** Objects packed into /ObjStm streams (most modern generators). */
    private void expandObjectStreams() {
        List<Obj> packed = new ArrayList<Obj>();
        for (Obj o : objects.values()) {
            if (o.stream != null && "ObjStm".equals(nameOf(dict(o).get("Type")))) {
                packed.add(o);
            }
        }
        for (Obj o : packed) {
            byte[] data = decodedStream(o);
            Integer count = directInt(dict(o).get("N"));
            Integer first = directInt(dict(o).get("First"));
            if (data == null || count == null || first == null
                    || first < 0 || first > data.length || count < 0 || count > 100000) {
                continue;
            }
            String head = new String(data, 0, first, LATIN1).trim();
            if (head.length() == 0) {
                continue;
            }
            String[] parts = head.split("\\s+");
            for (int i = 0; i < count && (i * 2 + 1) < parts.length; i++) {
                int num, offset;
                try {
                    num = Integer.parseInt(parts[i * 2]);
                    offset = Integer.parseInt(parts[i * 2 + 1]);
                } catch (NumberFormatException e) {
                    continue;
                }
                int start = first + offset;
                int end = data.length;
                if ((i * 2 + 3) < parts.length) {
                    try {
                        end = Math.min(data.length, first + Integer.parseInt(parts[i * 2 + 3]));
                    } catch (NumberFormatException ignored) { }
                }
                if (num > 0 && start >= first && start <= end && end <= data.length
                        && !objects.containsKey(num) && objects.size() < MAX_OBJECTS) {
                    objects.put(num, new Obj(num,
                            new String(data, start, end - start, LATIN1), null));
                }
            }
        }
    }

    private boolean looksEncrypted(String all) {
        // /Encrypt in a trailer or an xref stream dictionary -- not
        // the word turning up inside a page about encryption.
        int at = 0;
        while ((at = all.indexOf("trailer", at)) >= 0) {
            int end = Math.min(all.length(), at + 4096);
            if (parseDict(all.substring(at, end)).containsKey("Encrypt")) {
                return true;
            }
            at += 7;
        }
        for (Obj o : objects.values()) {
            Map<String, String> d = dict(o);
            if ("XRef".equals(nameOf(d.get("Type"))) && d.containsKey("Encrypt")) {
                return true;
            }
        }
        return false;
    }

    private int pageCountHint() {
        for (Obj o : objects.values()) {
            Map<String, String> d = dict(o);
            if ("Pages".equals(nameOf(d.get("Type")))) {
                Integer n = directInt(d.get("Count"));
                if (n != null && n > 0 && n <= MAX_PAGES) {
                    return n;
                }
            }
        }
        return 0;
    }

    // ------------------------------------------------------------------
    // Dictionaries and references. Values stay raw strings; the few
    // shapes we need (name, number, reference, array, nested dict)
    // are read out of them on demand.

    private Map<String, String> dict(Obj o) {
        if (o == null) {
            return new LinkedHashMap<String, String>();
        }
        if (o.dict == null) {
            o.dict = parseDict(o.body);
        }
        return o.dict;
    }

    static Map<String, String> parseDict(String s) {
        Map<String, String> out = new LinkedHashMap<String, String>();
        if (s == null) {
            return out;
        }
        int at = s.indexOf("<<");
        if (at < 0) {
            return out;
        }
        int[] pos = {at + 2};
        while (pos[0] < s.length()) {
            skipSpaceAndComments(s, pos);
            if (s.startsWith(">>", pos[0]) || pos[0] >= s.length()) {
                break;
            }
            if (s.charAt(pos[0]) != '/') {
                pos[0]++;       // damaged entry: move on, never spin
                continue;
            }
            String key = readName(s, pos);
            skipSpaceAndComments(s, pos);
            String value = readRawValue(s, pos);
            if (key.length() > 0 && value != null) {
                out.put(key, value);
            }
        }
        return out;
    }

    private static void skipSpaceAndComments(String s, int[] pos) {
        while (pos[0] < s.length()) {
            char c = s.charAt(pos[0]);
            if (c == '%') {
                while (pos[0] < s.length() && s.charAt(pos[0]) != '\n'
                        && s.charAt(pos[0]) != '\r') {
                    pos[0]++;
                }
            } else if (c <= ' ' || c == '\0') {
                pos[0]++;
            } else {
                return;
            }
        }
    }

    private static boolean isDelimiter(char c) {
        return c <= ' ' || "()<>[]{}/%".indexOf(c) >= 0;
    }

    private static String readName(String s, int[] pos) {
        // pos is on '/'. #xx escapes included (font names love them).
        pos[0]++;
        StringBuilder name = new StringBuilder();
        while (pos[0] < s.length() && !isDelimiter(s.charAt(pos[0]))) {
            char c = s.charAt(pos[0]);
            if (c == '#' && pos[0] + 2 < s.length()) {
                try {
                    name.append((char) Integer.parseInt(
                            s.substring(pos[0] + 1, pos[0] + 3), 16));
                    pos[0] += 3;
                    continue;
                } catch (NumberFormatException ignored) { }
            }
            name.append(c);
            pos[0]++;
        }
        return name.toString();
    }

    /** One raw value: dict, array, string, hex, name, ref or word. */
    private static String readRawValue(String s, int[] pos) {
        if (pos[0] >= s.length()) {
            return null;
        }
        int start = pos[0];
        if (s.startsWith("<<", pos[0])) {
            int depth = 0;
            while (pos[0] < s.length()) {
                if (s.startsWith("<<", pos[0])) {
                    depth++;
                    pos[0] += 2;
                } else if (s.startsWith(">>", pos[0])) {
                    depth--;
                    pos[0] += 2;
                    if (depth == 0) {
                        break;
                    }
                } else if (s.charAt(pos[0]) == '(') {
                    skipLiteralString(s, pos);
                } else {
                    pos[0]++;
                }
            }
            return s.substring(start, Math.min(pos[0], s.length()));
        }
        char c = s.charAt(pos[0]);
        if (c == '[') {
            int depth = 0;
            while (pos[0] < s.length()) {
                char ch = s.charAt(pos[0]);
                if (ch == '(') {
                    skipLiteralString(s, pos);
                    continue;
                }
                if (s.startsWith("<<", pos[0]) || s.startsWith(">>", pos[0])) {
                    pos[0] += 2;
                    continue;
                }
                if (ch == '[') {
                    depth++;
                } else if (ch == ']') {
                    depth--;
                    pos[0]++;
                    if (depth == 0) {
                        break;
                    }
                    continue;
                }
                pos[0]++;
            }
            return s.substring(start, Math.min(pos[0], s.length()));
        }
        if (c == '(') {
            skipLiteralString(s, pos);
            return s.substring(start, Math.min(pos[0], s.length()));
        }
        if (c == '<') {
            int end = s.indexOf('>', pos[0]);
            pos[0] = end < 0 ? s.length() : end + 1;
            return s.substring(start, pos[0]);
        }
        if (c == '/') {
            return "/" + readName(s, pos);
        }
        // A word, a number, or a reference "12 0 R".
        String first = readWord(s, pos);
        if (first.matches("\\d+")) {
            int save = pos[0];
            skipSpaceAndComments(s, pos);
            String second = readWord(s, pos);
            if (second.matches("\\d+")) {
                skipSpaceAndComments(s, pos);
                if (pos[0] < s.length() && s.charAt(pos[0]) == 'R'
                        && (pos[0] + 1 >= s.length() || isDelimiter(s.charAt(pos[0] + 1)))) {
                    pos[0]++;
                    return first + " " + second + " R";
                }
            }
            pos[0] = save;
        }
        return first;
    }

    private static String readWord(String s, int[] pos) {
        int start = pos[0];
        while (pos[0] < s.length() && !isDelimiter(s.charAt(pos[0]))) {
            pos[0]++;
        }
        if (pos[0] == start && pos[0] < s.length()) {
            pos[0]++;           // a stray delimiter still makes progress
        }
        return s.substring(start, pos[0]);
    }

    private static void skipLiteralString(String s, int[] pos) {
        int depth = 0;
        while (pos[0] < s.length()) {
            char c = s.charAt(pos[0]++);
            if (c == '\\') {
                pos[0] = Math.min(s.length(), pos[0] + 1);
            } else if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
                if (depth == 0) {
                    return;
                }
            }
        }
    }

    private static final Pattern REF = Pattern.compile("^(\\d+)\\s+(\\d+)\\s+R$");
    private static final Pattern REF_IN =
            Pattern.compile("(\\d+)\\s+(\\d+)\\s+R(?![A-Za-z])");
    private static final Pattern FILTER_NAME =
            Pattern.compile("/([^\\s\\[\\]<>()/%]+)");
    private static final Pattern CONTENT_NUMBER =
            Pattern.compile("[+-]?(\\d+\\.?\\d*|\\.\\d+)");
    private static final Pattern DIFFERENCE_TOKEN =
            Pattern.compile("(\\d+)|/([^\\s\\[\\]<>()/%]+)");

    private Obj refOf(String raw) {
        if (raw == null) {
            return null;
        }
        Matcher m = REF.matcher(raw.trim());
        if (!m.matches()) {
            return null;
        }
        try {
            return objects.get(Integer.parseInt(m.group(1)));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String nameOf(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        return s.startsWith("/") ? s.substring(1) : null;
    }

    private static Integer directInt(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** References inside a raw array (or one bare reference). */
    private List<Obj> refsIn(String raw) {
        List<Obj> out = new ArrayList<Obj>();
        if (raw == null) {
            return out;
        }
        Matcher m = REF_IN.matcher(raw);
        while (m.find() && out.size() < MAX_PAGES + 100) {
            try {
                Obj o = objects.get(Integer.parseInt(m.group(1)));
                if (o != null) {
                    out.add(o);
                }
            } catch (NumberFormatException ignored) { }
        }
        return out;
    }

    /** A dictionary that may be inline or one reference away. */
    private Map<String, String> dictOf(String raw) {
        if (raw == null) {
            return new LinkedHashMap<String, String>();
        }
        Obj o = refOf(raw);
        if (o != null) return dict(o);
        Map<String, String> hit = dictCache.get(raw);
        if (hit != null) return hit;
        Map<String, String> parsed = parseDict(raw);
        if (dictCache.size() > 512) dictCache.clear();
        dictCache.put(raw, parsed);
        return parsed;
    }

    // ------------------------------------------------------------------
    // Stream filters

    private byte[] decodedStream(Obj o) {
        if (o == null || o.stream == null) {
            return null;
        }
        if (o.decoded != null) {
            return o.decoded.length == 0 ? null : o.decoded;
        }
        byte[] data = o.stream;
        String filter = dict(o).get("Filter");
        List<String> filters = new ArrayList<String>();
        if (filter != null) {
            Matcher m = FILTER_NAME.matcher(filter);
            while (m.find()) {
                filters.add(m.group(1));
            }
        }
        for (String f : filters) {
            if (data == null) {
                break;
            }
            if ("FlateDecode".equals(f) || "Fl".equals(f)) {
                data = inflate(data);
            } else if ("ASCIIHexDecode".equals(f) || "AHx".equals(f)) {
                data = asciiHex(data);
            } else if ("ASCII85Decode".equals(f) || "A85".equals(f)) {
                data = ascii85(data);
            } else if ("RunLengthDecode".equals(f) || "RL".equals(f)) {
                data = runLength(data);
            } else {
                data = null;    // LZW, DCT, JPX... not text we can read
            }
        }
        if (data != null) {
            decodedTotal += data.length;
            if (decodedTotal > MAX_DECODED_TOTAL) {
                budgetTruncated = true;
                data = null;
            }
        }
        o.decoded = data == null ? new byte[0] : data;
        return data;
    }

    private static byte[] inflate(byte[] data) {
        for (boolean nowrap : new boolean[]{false, true}) {
            Inflater inflater = new Inflater(nowrap);
            try {
                inflater.setInput(data);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[16384];
                while (!inflater.finished()) {
                    int n = inflater.inflate(buffer);
                    if (n == 0) {
                        break;  // needs more input than there is
                    }
                    out.write(buffer, 0, n);
                    if (out.size() > MAX_STREAM_BYTES) {
                        return null;    // a zip bomb is not a document
                    }
                }
                if (out.size() > 0) {
                    return out.toByteArray();
                }
            } catch (Exception ignored) {
            } finally {
                inflater.end();
            }
        }
        return null;
    }

    private static byte[] asciiHex(byte[] data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int hi = -1;
        for (byte b : data) {
            char c = (char) (b & 0xFF);
            if (c == '>') {
                break;
            }
            int v = Character.digit(c, 16);
            if (v < 0) {
                continue;
            }
            if (hi < 0) {
                hi = v;
            } else {
                out.write((hi << 4) | v);
                hi = -1;
            }
            if (out.size() > MAX_STREAM_BYTES) {
                return null;
            }
        }
        if (hi >= 0) {
            out.write(hi << 4);
        }
        return out.toByteArray();
    }

    private static byte[] ascii85(byte[] data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        long value = 0;
        int count = 0;
        for (byte b : data) {
            char c = (char) (b & 0xFF);
            if (c == '~') {
                break;
            }
            if (c <= ' ') {
                continue;
            }
            if (c == 'z' && count == 0) {
                out.write(0); out.write(0); out.write(0); out.write(0);
                continue;
            }
            if (c < '!' || c > 'u') {
                continue;
            }
            value = value * 85 + (c - '!');
            if (++count == 5) {
                out.write((int) (value >> 24) & 0xFF);
                out.write((int) (value >> 16) & 0xFF);
                out.write((int) (value >> 8) & 0xFF);
                out.write((int) value & 0xFF);
                value = 0;
                count = 0;
            }
            if (out.size() > MAX_STREAM_BYTES) {
                return null;
            }
        }
        if (count > 1) {
            for (int i = count; i < 5; i++) {
                value = value * 85 + 84;
            }
            for (int i = 0; i < count - 1; i++) {
                out.write((int) (value >> (24 - 8 * i)) & 0xFF);
            }
        }
        return out.toByteArray();
    }

    private static byte[] runLength(byte[] data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int i = 0;
        while (i < data.length) {
            int n = data[i++] & 0xFF;
            if (n == 128) {
                break;
            }
            if (n < 128) {
                int take = Math.min(n + 1, data.length - i);
                out.write(data, i, take);
                i += take;
            } else if (i < data.length) {
                byte b = data[i++];
                for (int k = 0; k < 257 - n; k++) {
                    out.write(b);
                }
            }
            if (out.size() > MAX_STREAM_BYTES) {
                return null;
            }
        }
        return out.toByteArray();
    }

    // ------------------------------------------------------------------
    // Pages

    private static class Page {
        Obj obj;
        String inheritedResources;
    }

    private List<Page> pagesInOrder() {
        List<Page> out = new ArrayList<Page>();
        Obj root = null;
        for (Obj o : objects.values()) {
            if ("Catalog".equals(nameOf(dict(o).get("Type")))) {
                root = refOf(dict(o).get("Pages"));
                break;
            }
        }
        if (root != null) {
            walkPages(root, null, out, new HashSet<Integer>(), 0);
        }
        if (out.isEmpty()) {
            // No usable tree (damaged catalog): every page object, in
            // file order, beats refusing the document outright.
            for (Obj o : objects.values()) {
                if ("Page".equals(nameOf(dict(o).get("Type"))) && out.size() < MAX_PAGES) {
                    Page p = new Page();
                    p.obj = o;
                    out.add(p);
                }
            }
        }
        return out;
    }

    private void walkPages(Obj node, String inherited, List<Page> out,
                           Set<Integer> seen, int depth) {
        if (node == null || depth > 40 || out.size() >= MAX_PAGES
                || !seen.add(node.num)) {
            return;
        }
        Map<String, String> d = dict(node);
        String resources = d.containsKey("Resources") ? d.get("Resources") : inherited;
        String type = nameOf(d.get("Type"));
        List<Obj> kids = refsIn(d.get("Kids"));
        if ("Page".equals(type) || kids.isEmpty()) {
            if (!"Pages".equals(type)) {
                Page p = new Page();
                p.obj = node;
                p.inheritedResources = inherited;
                out.add(p);
            }
            return;
        }
        for (Obj kid : kids) {
            walkPages(kid, resources, out, seen, depth + 1);
        }
    }

    private String pageText(Page page, int limit) {
        Map<String, String> d = dict(page.obj);
        String resourcesRaw = d.containsKey("Resources")
                ? d.get("Resources") : page.inheritedResources;
        Map<String, String> resources = dictOf(resourcesRaw);
        List<Obj> contents = new ArrayList<Obj>();
        String raw = d.get("Contents");
        Obj single = refOf(raw);
        if (single != null) {
            contents.add(single);
        } else {
            contents.addAll(refsIn(raw));
        }
        Canvas canvas = new Canvas();
        canvas.limit = Math.max(0, limit);
        if (contents.size() > 1000) {
            contents = new ArrayList<Obj>(contents.subList(0, 1000));
            budgetTruncated = true;
        }
        for (Obj content : contents) {
            if (canvas.text.length() >= canvas.limit) { budgetTruncated = true; break; }
            byte[] data = decodedStream(content);
            if (data != null) {
                runContent(new String(data, LATIN1), resources, canvas, 0);
            }
        }
        return canvas.text.toString();
    }

    // ------------------------------------------------------------------
    // Fonts

    private static class Font {
        boolean cid;
        boolean codesAreUnicode;          // UCS2/UTF16 CID encoding
        int codeBytes = 1;
        /* (width << 32) | code -> text: a 1-byte code 0x01 and a
           2-byte code 0x0001 are different glyphs (batch 7). */
        Map<Long, String> toUnicode;
        int[] codeWidths;                 // widths to try, longest first
        String[] differences;             // 256 entries, or null
    }

    private Font fontOf(Obj obj) {
        if (obj == null) {
            return new Font();
        }
        Font cached = fonts.get(obj.num);
        if (cached != null) {
            return cached;
        }
        Font font = new Font();
        fonts.put(obj.num, font);          // before recursing anywhere
        Map<String, String> d = dict(obj);
        String subtype = nameOf(d.get("Subtype"));
        font.cid = "Type0".equals(subtype) || "CIDFontType0".equals(subtype)
                || "CIDFontType2".equals(subtype);
        font.codeBytes = font.cid ? 2 : 1;
        String encoding = d.get("Encoding");
        String encodingName = nameOf(encoding);
        if (encodingName != null && (encodingName.contains("UCS2")
                || encodingName.contains("UTF16") || encodingName.contains("UTF-16"))) {
            font.codesAreUnicode = true;
        }
        Obj toUnicode = refOf(d.get("ToUnicode"));
        if (toUnicode != null) {
            byte[] cmap = decodedStream(toUnicode);
            if (cmap != null) {
                parseToUnicode(new String(cmap, LATIN1), font);
            }
        }
        if (!font.cid && encoding != null && encodingName == null) {
            // << /BaseEncoding /WinAnsiEncoding /Differences [...] >>
            Map<String, String> enc = dictOf(encoding);
            String differences = enc.get("Differences");
            Obj diffObj = refOf(differences);
            if (diffObj != null) {
                differences = diffObj.body;
            }
            if (differences != null) {
                font.differences = parseDifferences(differences);
            }
        }
        return font;
    }

    /**
     * A ToUnicode CMap, scanned linearly (batch 7). The old section
     * regex -- begin(bfchar|bfrange)([\s\S]*?)end\1 -- rescanned
     * the rest of the map from every unclosed "begin", so a hostile
     * or damaged CMap with thousands of them took seconds. Codes
     * keep their width: mixed 1- and 2-byte codespaces are real,
     * and <01> is not <0001>. Destinations may be hex or literal
     * strings, as the spec allows both.
     */
    private static void parseToUnicode(String cmap, Font font) {
        font.toUnicode = new HashMap<Long, String>();
        java.util.Set<Integer> widths = new java.util.TreeSet<Integer>();
        int at = 0;
        while (at < cmap.length()) {
            int space = cmap.indexOf("begincodespacerange", at);
            int bfchar = cmap.indexOf("beginbfchar", at);
            int bfrange = cmap.indexOf("beginbfrange", at);
            int next = -1;
            String kind = null;
            if (space >= 0) { next = space; kind = "space"; }
            if (bfchar >= 0 && (next < 0 || bfchar < next)) {
                next = bfchar; kind = "bfchar";
            }
            if (bfrange >= 0 && (next < 0 || bfrange < next)) {
                next = bfrange; kind = "bfrange";
            }
            if (next < 0) break;
            String endMark = kind.equals("space")
                    ? "endcodespacerange"
                    : kind.equals("bfchar") ? "endbfchar" : "endbfrange";
            int bodyStart = next + (kind.equals("space")
                    ? "begincodespacerange".length()
                    : kind.equals("bfchar") ? "beginbfchar".length()
                    : "beginbfrange".length());
            int bodyEnd = cmap.indexOf(endMark, bodyStart);
            if (bodyEnd < 0) bodyEnd = cmap.length();
            List<Object> tokens = cmapTokens(
                    cmap.substring(bodyStart, bodyEnd));
            if (kind.equals("space")) {
                for (Object token : tokens) {
                    if (token instanceof CmapCode) {
                        widths.add(((CmapCode) token).width);
                    }
                }
            } else if (kind.equals("bfchar")) {
                for (int i = 0; i + 1 < tokens.size()
                        && font.toUnicode.size() < MAX_MAP_ENTRIES; i += 2) {
                    if (tokens.get(i) instanceof CmapCode) {
                        CmapCode src = (CmapCode) tokens.get(i);
                        widths.add(src.width);
                        font.toUnicode.put(src.key(),
                                dstText(tokens.get(i + 1)));
                    }
                }
            } else {
                int i = 0;
                while (i + 2 < tokens.size()
                        && font.toUnicode.size() < MAX_MAP_ENTRIES) {
                    if (!(tokens.get(i) instanceof CmapCode)
                            || !(tokens.get(i + 1) instanceof CmapCode)) {
                        i++;
                        continue;
                    }
                    CmapCode lo = (CmapCode) tokens.get(i);
                    CmapCode hi = (CmapCode) tokens.get(i + 1);
                    widths.add(lo.width);
                    Object dst = tokens.get(i + 2);
                    if (dst instanceof String || dst instanceof CmapHex) {
                        String base = dstText(dst);
                        long last = Math.min(hi.code, lo.code + 65535);
                        for (long code = lo.code; code <= last
                                && font.toUnicode.size()
                                        < MAX_MAP_ENTRIES; code++) {
                            font.toUnicode.put(
                                    ((long) lo.width << 32) | code,
                                    bumpLast(base,
                                            (int) (code - lo.code)));
                        }
                        i += 3;
                    } else if (dst instanceof List) {
                        List<?> items = (List<?>) dst;
                        for (int k = 0; k < items.size()
                                && lo.code + k <= hi.code
                                && font.toUnicode.size()
                                        < MAX_MAP_ENTRIES; k++) {
                            if (items.get(k) instanceof String) {
                                font.toUnicode.put(
                                        ((long) lo.width << 32)
                                                | (lo.code + k),
                                        (String) items.get(k));
                            }
                        }
                        i += 3;
                    } else {
                        i++;
                    }
                }
            }
            if (bodyEnd >= cmap.length()) break;
            at = bodyEnd + endMark.length();
        }
        if (font.toUnicode.isEmpty()) {
            font.toUnicode = null;
            return;
        }
        if (widths.isEmpty()) widths.add(font.codeBytes);
        List<Integer> sorted = new ArrayList<Integer>(widths);
        java.util.Collections.sort(sorted,
                java.util.Collections.reverseOrder());
        font.codeWidths = new int[sorted.size()];
        for (int i = 0; i < sorted.size(); i++) {
            font.codeWidths[i] = Math.max(1, Math.min(4, sorted.get(i)));
        }
        font.codeBytes = font.codeWidths[0];
    }

    private static class CmapCode {
        final long code;
        final int width;
        CmapCode(long code, int width) {
            this.code = code;
            this.width = width;
        }
        long key() { return ((long) width << 32) | code; }
    }

    /** CMap body tokens: CmapCode for <hex> sources, String for
     *  destinations (hex decoded as UTF-16BE, or a literal string),
     *  List<String> for a bfrange destination array. A token's role
     *  is positional, so <0048> as a destination is read by the
     *  caller through dstText when it lands in a String slot --
     *  here hex tokens carry both readings. */
    private static List<Object> cmapTokens(String body) {
        return cmapTokens(body, 0);
    }

    private static List<Object> cmapTokens(String body, int depth) {
        List<Object> tokens = new ArrayList<Object>();
        int i = 0;
        while (i < body.length() && tokens.size() < MAX_MAP_ENTRIES * 2) {
            char c = body.charAt(i);
            if (c == '%') {
                while (i < body.length() && body.charAt(i) != '\n') i++;
            } else if (c == '<' && !body.startsWith("<<", i)) {
                int end = body.indexOf('>', i);
                if (end < 0) break;
                String hex = body.substring(i + 1, end).trim();
                tokens.add(new CmapHex(hex));
                i = end + 1;
            } else if (c == '(') {
                int[] pos = {i};
                tokens.add(utf16Bytes(readLiteralString(body, pos)));
                i = pos[0];
            } else if (c == '[') {
                int end = body.indexOf(']', i);
                if (end < 0) break;
                List<String> items = new ArrayList<String>();
                if (depth < 4) {
                    for (Object inner : cmapTokens(
                            body.substring(i + 1, end), depth + 1)) {
                        items.add(dstText(inner));
                    }
                }
                tokens.add(items);
                i = end + 1;
            } else {
                i++;
            }
        }
        return tokens;
    }

    private static final class CmapHex extends CmapCode {
        final String hex;
        CmapHex(String hex) {
            super(hexValue(hex), Math.max(1, (hex.length() + 1) / 2));
            this.hex = hex;
        }
    }

    private static long hexValue(String hex) {
        String clean = hex.length() > 8
                ? hex.substring(hex.length() - 8) : hex;
        try {
            return Long.parseLong(clean.length() == 0 ? "0" : clean, 16);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String dstText(Object token) {
        if (token instanceof CmapHex) {
            return utf16Hex(((CmapHex) token).hex);
        }
        return token instanceof String ? (String) token : "";
    }

    private static String utf16Bytes(String bytes) {
        if (bytes.length() <= 1) return bytes;
        StringBuilder out = new StringBuilder();
        for (int i = 0; i + 2 <= bytes.length() && out.length() < 64;
                i += 2) {
            out.append((char) (((bytes.charAt(i) & 0xFF) << 8)
                    | (bytes.charAt(i + 1) & 0xFF)));
        }
        return out.toString();
    }

    private static int hexInt(String hex) {
        try {
            return (int) Long.parseLong(
                    hex.length() > 8 ? hex.substring(0, 8) : hex, 16);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String utf16Hex(String hex) {
        String s = hex.length() % 2 == 1 ? "0" + hex : hex;
        if (s.length() <= 2) {
            return String.valueOf((char) hexInt(s));
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i + 4 <= s.length() && out.length() < 64; i += 4) {
            out.append((char) hexInt(s.substring(i, i + 4)));
        }
        return out.toString();
    }

    private static String bumpLast(String base, int by) {
        if (base.length() == 0 || by == 0) {
            return base;
        }
        return base.substring(0, base.length() - 1)
                + (char) (base.charAt(base.length() - 1) + by);
    }

    private static String[] parseDifferences(String raw) {
        String[] out = new String[256];
        Matcher m = DIFFERENCE_TOKEN.matcher(raw);
        int at = 0;
        boolean any = false;
        while (m.find()) {
            if (m.group(1) != null) {
                try {
                    at = Integer.parseInt(m.group(1));
                } catch (NumberFormatException ignored) { }
            } else if (at >= 0 && at < 256) {
                String text = glyphName(m.group(2));
                if (text != null) {
                    out[at] = text;
                    any = true;
                }
                at++;
            }
        }
        return any ? out : null;
    }

    /** Adobe glyph names a document is plausibly made of. */
    private static String glyphName(String raw) {
        String name = raw;
        int dot = name.indexOf('.');
        if (dot > 0) {
            name = name.substring(0, dot);      // A.swash is still A
        }
        if (name.length() == 1) {
            return name;
        }
        if (name.startsWith("uni") && name.length() >= 7) {
            StringBuilder out = new StringBuilder();
            for (int i = 3; i + 4 <= name.length(); i += 4) {
                int v = hexInt(name.substring(i, i + 4));
                if (v > 0) {
                    out.append((char) v);
                }
            }
            return out.length() > 0 ? out.toString() : null;
        }
        if ((name.startsWith("u") || name.startsWith("U"))
                && name.length() >= 5 && name.substring(1).matches("[0-9A-Fa-f]+")) {
            int v = hexInt(name.substring(1));
            return v > 0 && v <= 0x10FFFF
                    ? new String(Character.toChars(v)) : null;
        }
        return GLYPHS.get(name);
    }

    private static final Map<String, String> GLYPHS = glyphTable();

    private static Map<String, String> glyphTable() {
        // name=codepoint(s), the Latin document set: punctuation,
        // digits, currency, ligatures and the accented letters.
        String table =
                "space=20 exclam=21 quotedbl=22 numbersign=23 dollar=24 percent=25 "
                + "ampersand=26 quotesingle=27 parenleft=28 parenright=29 asterisk=2A "
                + "plus=2B comma=2C hyphen=2D minus=2D period=2E slash=2F "
                + "zero=30 one=31 two=32 three=33 four=34 five=35 six=36 seven=37 "
                + "eight=38 nine=39 colon=3A semicolon=3B less=3C equal=3D greater=3E "
                + "question=3F at=40 bracketleft=5B backslash=5C bracketright=5D "
                + "asciicircum=5E underscore=5F grave=60 braceleft=7B bar=7C "
                + "braceright=7D asciitilde=7E bullet=2022 ellipsis=2026 endash=2013 "
                + "emdash=2014 quoteleft=2018 quoteright=2019 quotedblleft=201C "
                + "quotedblright=201D quotedblbase=201E guilsinglleft=2039 "
                + "guilsinglright=203A guillemotleft=AB guillemotright=BB "
                + "Euro=20AC sterling=A3 yen=A5 cent=A2 currency=A4 copyright=A9 "
                + "registered=AE trademark=2122 degree=B0 plusminus=B1 multiply=D7 "
                + "divide=F7 fraction=2044 onehalf=BD onequarter=BC threequarters=BE "
                + "exclamdown=A1 questiondown=BF section=A7 paragraph=B6 dagger=2020 "
                + "daggerdbl=2021 perthousand=2030 minute=2032 second=2033 "
                + "not=AC brokenbar=A6 dieresis=A8 macron=AF acute=B4 cedilla=B8 "
                + "ordfeminine=AA ordmasculine=BA logicalnot=AC softhyphen=AD "
                + "fi=FB01 fl=FB02 ff=FB00 ffi=FB03 ffl=FB04 "
                + "AE=C6 OE=152 Oslash=D8 Scaron=160 Zcaron=17D Ydieresis=178 "
                + "ae=E6 oe=153 oslash=F8 scaron=161 zcaron=17E fhook=192 "
                + "Eth=D0 eth=F0 Thorn=DE thorn=FE germandbls=DF Lslash=141 lslash=142 "
                + "Idot=130 dotlessi=131 IJ=132 ij=133 "
                + "Agrave=C0 Aacute=C1 Acircumflex=C2 Atilde=C3 Adieresis=C4 Aring=C5 "
                + "Ccedilla=C7 Egrave=C8 Eacute=C9 Ecircumflex=CA Edieresis=CB "
                + "Igrave=CC Iacute=CD Icircumflex=CE Idieresis=CF Ntilde=D1 "
                + "Ograve=D2 Oacute=D3 Ocircumflex=D4 Otilde=D5 Odieresis=D6 "
                + "Ugrave=D9 Uacute=DA Ucircumflex=DB Udieresis=DC Yacute=DD "
                + "agrave=E0 aacute=E1 acircumflex=E2 atilde=E3 adieresis=E4 aring=E5 "
                + "ccedilla=E7 egrave=E8 eacute=E9 ecircumflex=EA edieresis=EB "
                + "igrave=EC iacute=ED icircumflex=EE idieresis=EF ntilde=F1 "
                + "ograve=F2 oacute=F3 ocircumflex=F4 otilde=F5 odieresis=F6 "
                + "ugrave=F9 uacute=FA ucircumflex=FB udieresis=FC yacute=FD ydieresis=FF "
                + "Amacron=100 amacron=101 Abreve=102 abreve=103 Aogonek=104 aogonek=105 "
                + "Cacute=106 cacute=107 Ccaron=10C ccaron=10D Dcaron=10E dcaron=10F "
                + "Ecaron=11A ecaron=11B Eogonek=118 eogonek=119 Gbreve=11E gbreve=11F "
                + "Lacute=139 lacute=13A Lcaron=13D lcaron=13E Nacute=143 nacute=144 "
                + "Ncaron=147 ncaron=148 Ohungarumlaut=150 ohungarumlaut=151 "
                + "Racute=154 racute=155 Rcaron=158 rcaron=159 Sacute=15A sacute=15B "
                + "Scedilla=15E scedilla=15F Tcaron=164 tcaron=165 Tcedilla=162 tcedilla=163 "
                + "Uring=16E uring=16F Uhungarumlaut=170 uhungarumlaut=171 "
                + "Zacute=179 zacute=17A Zdot=17B zdot=17C "
                + "alpha=3B1 beta=3B2 gamma=3B3 delta=3B4 epsilon=3B5 theta=3B8 "
                + "lambda=3BB mu=3BC pi=3C0 sigma=3C3 tau=3C4 phi=3C6 omega=3C9 "
                + "Alpha=391 Delta=394 Omega=3A9 Sigma=3A3 Pi=3A0 "
                + "arrowleft=2190 arrowup=2191 arrowright=2192 arrowdown=2193 "
                + "checkmark=2713 cross=2717 star=2605 heart=2665 nbsp=A0";
        Map<String, String> out = new HashMap<String, String>();
        for (String pair : table.split(" ")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                out.put(pair.substring(0, eq),
                        String.valueOf((char) Integer.parseInt(pair.substring(eq + 1), 16)));
            }
        }
        // Ligatures read better spelled out than as one codepoint.
        out.put("fi", "fi");
        out.put("fl", "fl");
        out.put("ff", "ff");
        out.put("ffi", "ffi");
        out.put("ffl", "ffl");
        return out;
    }

    /** Windows-1252 for 0x80-0x9F; the rest of WinAnsi is Latin-1. */
    private static final String CP1252_HIGH =
            "\u20AC\u0081\u201A\u0192\u201E\u2026\u2020\u2021"
            + "\u02C6\u2030\u0160\u2039\u0152\u008D\u017D\u008F"
            + "\u0090\u2018\u2019\u201C\u201D\u2022\u2013\u2014"
            + "\u02DC\u2122\u0161\u203A\u0153\u009D\u017E\u0178";

    private String decode(Font font, String bytes) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < bytes.length()) {
            if (out.length() >= MAX_RUN_CHARS) {
                budgetTruncated = true;
                break;
            }
            if (font.toUnicode != null && font.codeWidths != null) {
                /* Longest code that the map actually names wins;
                   a code it does not name consumes the widest
                   width and counts unmapped, rather than being
                   re-read as two narrower glyphs. */
                String mapped = null;
                int used = 0;
                for (int width : font.codeWidths) {
                    if (i + width > bytes.length()) continue;
                    long code = 0;
                    for (int k = 0; k < width; k++) {
                        code = (code << 8) | (bytes.charAt(i + k) & 0xFF);
                    }
                    mapped = font.toUnicode.get(
                            ((long) width << 32) | code);
                    if (mapped != null) {
                        used = width;
                        break;
                    }
                }
                shownChars++;
                if (mapped != null) {
                    out.append(mapped);
                    i += used;
                } else {
                    unmappedChars++;
                    i += Math.min(font.codeBytes, bytes.length() - i);
                }
                continue;
            }
            int width = Math.max(1, font.codeBytes);
            if (i + width > bytes.length()) break;
            int code = 0;
            for (int k = 0; k < width; k++) {
                code = (code << 8) | (bytes.charAt(i + k) & 0xFF);
            }
            i += width;
            shownChars++;
            if (font.cid) {
                if (font.codesAreUnicode && code >= 0x20) {
                    out.append((char) code);
                } else if (code >= 0x20 && code <= 0x7E
                        && font.toUnicode == null) {
                    // Some CID fonts really do carry ASCII codes. Keep
                    // those, count the rest unmapped rather than
                    // inventing letters out of glyph numbers.
                    out.append((char) code);
                    unmappedChars++;
                } else {
                    unmappedChars++;
                }
            } else if (code < 256) {
                String difference = font.differences == null ? null
                        : font.differences[code];
                if (difference != null) {
                    out.append(difference);
                } else if (code >= 0x80 && code <= 0x9F) {
                    out.append(CP1252_HIGH.charAt(code - 0x80));
                } else if (code >= 0x20 && code != 0x7F) {
                    out.append((char) code);
                } else if (code == 9 || code == 10 || code == 13) {
                    out.append(' ');
                } else {
                    unmappedChars++;
                }
            } else {
                unmappedChars++;
            }
        }
        return out.toString();
    }

    // ------------------------------------------------------------------
    // Content streams

    private static class Canvas {
        final StringBuilder text = new StringBuilder();
        int limit = Integer.MAX_VALUE;
        double x, y;              // where the next glyph goes
        double shownX, shownY;    // where the last run started
        boolean haveShown;
        boolean moved;            // position changed since the last run
        double fontSize = 12;
        double scaleY = 1;        // Tm can carry the size instead
        double leading;
        Font font = new Font();
        int renderMode;           // Tr: 3 and 7 paint nothing
        final java.util.List<Integer> modeStack =
                new ArrayList<Integer>();
    }

    private void runContent(String s, Map<String, String> resources,
                            Canvas canvas, int depth) {
        Map<String, String> fontDict = dictOf(resources.get("Font"));
        Map<String, Font> pageFonts = new HashMap<String, Font>();
        List<Object> stack = new ArrayList<Object>();
        int[] pos = {0};
        while (pos[0] < s.length()) {
            if (canvas.text.length() >= canvas.limit) { budgetTruncated = true; return; }
            if (++contentOps > MAX_CONTENT_OPS) { budgetTruncated = true; return; }
            skipSpaceAndComments(s, pos);
            if (pos[0] >= s.length()) {
                break;
            }
            char c = s.charAt(pos[0]);
            if (c == '(') {
                stack.add(new Str(readLiteralString(s, pos)));
            } else if (c == '<' && !s.startsWith("<<", pos[0])) {
                int end = s.indexOf('>', pos[0]);
                if (end < 0) {
                    break;
                }
                if (end - pos[0] > 2 * MAX_RUN_CHARS + 2) budgetTruncated = true;
                stack.add(new Str(hexBytes(s.substring(pos[0] + 1,
                        Math.min(end, pos[0] + 1 + 2 * MAX_RUN_CHARS)))));
                pos[0] = end + 1;
            } else if (c == '[') {
                stack.add(readArray(s, pos, 0));
            } else if (s.startsWith("<<", pos[0])) {
                readRawValue(s, pos);
                stack.add("");
            } else if (c == '/') {
                stack.add(new Name(readName(s, pos)));
            } else if (c == ']' || c == '>') {
                pos[0]++;
            } else {
                String word = readWord(s, pos);
                if (word.length() == 0) {
                    pos[0]++;
                    continue;
                }
                Double number = numberOf(word);
                if (number != null) {
                    stack.add(number);
                } else if ("true".equals(word) || "false".equals(word) || "null".equals(word)) {
                    stack.add(word);
                } else {
                    operator(word, stack, canvas, fontDict, pageFonts, resources, depth);
                    stack.clear();
                }
            }
            if (stack.size() > 200) {
                stack.clear();    // damaged stream: resync at the next operator
            }
        }
    }

    private static class Str {
        final String bytes;
        Str(String bytes) { this.bytes = bytes; }
    }

    private static class Name {
        final String name;
        Name(String name) { this.name = name; }
    }

    private static Double numberOf(String word) {
        try {
            if (CONTENT_NUMBER.matcher(word).matches()) {
                return Double.parseDouble(word);
            }
        } catch (NumberFormatException ignored) { }
        return null;
    }

    private static double num(List<Object> stack, int fromEnd, double fallback) {
        int at = stack.size() - 1 - fromEnd;
        return at >= 0 && stack.get(at) instanceof Double
                ? (Double) stack.get(at) : fallback;
    }

    private void operator(String op, List<Object> stack, Canvas canvas,
                          Map<String, String> fontDict, Map<String, Font> pageFonts,
                          Map<String, String> resources, int depth) {
        if ("Tr".equals(op)) {
            canvas.renderMode = (int) num(stack, 0, 0);
        } else if ("q".equals(op)) {
            canvas.modeStack.add(canvas.renderMode);
        } else if ("Q".equals(op)) {
            if (!canvas.modeStack.isEmpty()) {
                canvas.renderMode = canvas.modeStack.remove(
                        canvas.modeStack.size() - 1);
            }
        } else if ("gs".equals(op)) {
            // An ExtGState can carry the render mode as /TR.
            for (Object o : stack) {
                if (o instanceof Name) {
                    Map<String, String> states =
                            dictOf(resources.get("ExtGState"));
                    Map<String, String> state =
                            dictOf(states.get(((Name) o).name));
                    Integer mode = directInt(state.get("TR"));
                    if (mode != null) canvas.renderMode = mode;
                }
            }
        } else if ("BT".equals(op)) {
            canvas.x = 0;
            canvas.y = 0;
            canvas.scaleY = 1;
            canvas.moved = true;
        } else if ("Tf".equals(op)) {
            canvas.fontSize = Math.abs(num(stack, 0, canvas.fontSize));
            if (canvas.fontSize == 0) {
                canvas.fontSize = 12;
            }
            for (Object o : stack) {
                if (o instanceof Name) {
                    String key = ((Name) o).name;
                    Font font = pageFonts.get(key);
                    if (font == null) {
                        String raw = fontDict.get(key);
                        Obj obj = refOf(raw);
                        font = obj != null ? fontOf(obj) : new Font();
                        pageFonts.put(key, font);
                    }
                    canvas.font = font;
                }
            }
        } else if ("Td".equals(op) || "TD".equals(op)) {
            double tx = num(stack, 1, 0), ty = num(stack, 0, 0);
            canvas.x += tx;
            canvas.y += ty;
            if ("TD".equals(op)) {
                canvas.leading = -ty;
            }
            canvas.moved = true;
        } else if ("Tm".equals(op)) {
            double d = num(stack, 2, 1);
            canvas.scaleY = Math.abs(d) > 0.01 ? Math.abs(d) : 1;
            canvas.x = num(stack, 1, canvas.x);
            canvas.y = num(stack, 0, canvas.y);
            canvas.moved = true;
        } else if ("T*".equals(op)) {
            canvas.y -= canvas.leading != 0 ? canvas.leading
                    : Math.max(1, canvas.fontSize * canvas.scaleY * 1.2);
            canvas.x = 0;
            canvas.moved = true;
        } else if ("TL".equals(op)) {
            canvas.leading = num(stack, 0, canvas.leading);
        } else if ("Tj".equals(op) || "'".equals(op) || "\"".equals(op)) {
            if (!"Tj".equals(op)) {
                operator("T*", new ArrayList<Object>(), canvas, fontDict,
                        pageFonts, resources, depth);
            }
            if (invisible(canvas)) return;
            for (int i = stack.size() - 1; i >= 0; i--) {
                if (stack.get(i) instanceof Str) {
                    show(canvas, decode(canvas.font, ((Str) stack.get(i)).bytes));
                    break;
                }
            }
        } else if ("TJ".equals(op)) {
            if (invisible(canvas)) return;
            for (Object o : stack) {
                if (o instanceof List) {
                    StringBuilder run = new StringBuilder();
                    for (Object item : (List<?>) o) {
                        if (run.length() >= MAX_RUN_CHARS) { budgetTruncated = true; break; }
                        if (item instanceof Str) {
                            run.append(decode(canvas.font, ((Str) item).bytes));
                        } else if (item instanceof Double && (Double) item < -110) {
                            // A kern wider than about a ninth of an em
                            // is a word break the file did not spell.
                            if (run.length() > 0 && run.charAt(run.length() - 1) != ' ') {
                                run.append(' ');
                            }
                        }
                    }
                    show(canvas, run.toString());
                }
            }
        } else if ("Do".equals(op) && depth < 3) {
            if (++formInvocations > MAX_FORM_INVOCATIONS) {
                budgetTruncated = true;
                return;
            }
            // A form XObject: headers, stamps, and in some generators
            // the entire page. Its own resources win; the page's are
            // the fallback. Image XObjects have no text to give.
            for (Object o : stack) {
                if (o instanceof Name) {
                    Map<String, String> xobjects = dictOf(resources.get("XObject"));
                    Obj form = refOf(xobjects.get(((Name) o).name));
                    if (form != null && "Form".equals(nameOf(dict(form).get("Subtype")))) {
                        byte[] data = decodedStream(form);
                        if (data != null) {
                            /* The form's resources win category by
                               category, the page's fill the gaps: a
                               form with its own XObjects but no Font
                               of its own still uses the page's
                               fonts (batch 7). The graphics state
                               is the form's to change, not the
                               page's to inherit back. */
                            Map<String, String> merged = mergeResources(
                                    resources,
                                    dictOf(dict(form).get("Resources")));
                            double savedX = canvas.x, savedY = canvas.y;
                            double savedSize = canvas.fontSize;
                            double savedScale = canvas.scaleY;
                            double savedLeading = canvas.leading;
                            Font savedFont = canvas.font;
                            int savedMode = canvas.renderMode;
                            int savedModes = canvas.modeStack.size();
                            int textBefore = canvas.text.length();
                            runContent(new String(data, LATIN1),
                                    merged, canvas, depth + 1);
                            boolean formShown =
                                    canvas.text.length() > textBefore;
                            double shownX = canvas.shownX;
                            double shownY = canvas.shownY;
                            canvas.x = savedX;
                            canvas.y = savedY;
                            canvas.fontSize = savedSize;
                            canvas.scaleY = savedScale;
                            canvas.leading = savedLeading;
                            canvas.font = savedFont;
                            canvas.renderMode = savedMode;
                            while (canvas.modeStack.size() > savedModes) {
                                canvas.modeStack.remove(
                                        canvas.modeStack.size() - 1);
                            }
                            if (formShown) {
                                canvas.shownX = shownX;
                                canvas.shownY = shownY;
                                canvas.haveShown = true;
                            }
                            canvas.moved = true;
                        }
                    }
                }
            }
        }
        // Everything else draws; drawing is PdfRenderer's job.
    }

    private Map<String, String> mergeResources(
            Map<String, String> page, Map<String, String> own) {
        if (own == null || own.isEmpty()) return page;
        if (page == null || page.isEmpty()) return own;
        Map<String, String> merged =
                new LinkedHashMap<String, String>(page);
        merged.putAll(own);
        for (String category : new String[]{"Font", "XObject",
                "ExtGState", "ColorSpace", "Pattern", "Shading",
                "Properties"}) {
            if (!page.containsKey(category)
                    || !own.containsKey(category)) {
                continue;
            }
            Map<String, String> entries = new LinkedHashMap<String, String>(
                    dictOf(page.get(category)));
            entries.putAll(dictOf(own.get(category)));
            StringBuilder raw = new StringBuilder("<<");
            for (Map.Entry<String, String> e : entries.entrySet()) {
                raw.append(" /").append(e.getKey()).append(' ')
                        .append(e.getValue());
            }
            raw.append(" >>");
            merged.put(category, raw.toString());
        }
        return merged;
    }

    /** Tr 3 (invisible, the OCR-layer mode) and Tr 7 (clip only)
     *  paint no glyphs: text under them is not what the reader
     *  sees, so it is not extracted either (M1). */
    private static boolean invisible(Canvas canvas) {
        return canvas.renderMode == 3 || canvas.renderMode == 7;
    }

    /**
     * One run of text, with the separator its position implies.
     * Line breaks come from vertical moves, spaces from horizontal
     * ones. Approximate on purpose -- the alternative is a layout
     * engine -- but words are never glued together just because the
     * generator positioned them separately.
     */
    private void show(Canvas canvas, String run) {
        if (run == null || run.length() == 0) {
            return;
        }
        if (canvas.haveShown && canvas.moved && canvas.text.length() > 0) {
            double eff = Math.max(1, canvas.fontSize * canvas.scaleY);
            double dy = Math.abs(canvas.y - canvas.shownY);
            char last = canvas.text.charAt(canvas.text.length() - 1);
            if (dy > Math.max(2, eff * 0.45)) {
                if (last != '\n') {
                    canvas.text.append('\n');
                }
                if (dy > eff * 2.4) {
                    canvas.text.append('\n');   // a paragraph gap
                }
            } else if (canvas.x < canvas.shownX - eff) {
                if (last != '\n') {
                    canvas.text.append('\n');   // wrapped or next column
                }
            } else if (last != ' ' && last != '\n' && last != '(' && last != '-'
                    && ".,;:!?%)]}'\u2019".indexOf(run.charAt(0)) < 0) {
                canvas.text.append(' ');
            }
        }
        int room = canvas.limit - canvas.text.length();
        if (room <= 0) { budgetTruncated = true; return; }
        if (run.length() > room) {
            int take = room;
            if (take > 0 && Character.isHighSurrogate(run.charAt(take - 1))) take--;
            canvas.text.append(run, 0, take);
            budgetTruncated = true;
        } else {
            canvas.text.append(run);
        }
        canvas.shownX = canvas.x;
        canvas.shownY = canvas.y;
        canvas.haveShown = true;
        canvas.moved = false;
    }

    private static String readLiteralString(String s, int[] pos) {
        StringBuilder out = new StringBuilder();
        int depth = 0;
        // Appends below are capped by length checks on return; the
        // builder itself is bounded by the stream cap, and decode()
        // and show() enforce the run/output budgets.
        while (pos[0] < s.length()) {
            char c = s.charAt(pos[0]++);
            if (c == '\\' && pos[0] < s.length()) {
                char e = s.charAt(pos[0]++);
                if (e == 'n') {
                    out.append('\n');
                } else if (e == 'r') {
                    out.append('\r');
                } else if (e == 't') {
                    out.append('\t');
                } else if (e == 'b') {
                    out.append('\b');
                } else if (e == 'f') {
                    out.append('\f');
                } else if (e == '(' || e == ')' || e == '\\') {
                    out.append(e);
                } else if (e >= '0' && e <= '7') {
                    int value = e - '0';
                    for (int k = 0; k < 2 && pos[0] < s.length()
                            && s.charAt(pos[0]) >= '0' && s.charAt(pos[0]) <= '7'; k++) {
                        value = value * 8 + (s.charAt(pos[0]++) - '0');
                    }
                    out.append((char) (value & 0xFF));
                } else if (e == '\r') {
                    if (pos[0] < s.length() && s.charAt(pos[0]) == '\n') {
                        pos[0]++;       // a line continuation, not text
                    }
                } else if (e != '\n') {
                    out.append(e);
                }
            } else if (c == '(') {
                if (++depth > 1) {
                    out.append(c);
                }
            } else if (c == ')') {
                if (--depth == 0) {
                    break;
                }
                out.append(c);
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    private static String hexBytes(String hex) {
        StringBuilder filtered = new StringBuilder(hex.length());
        for (int i = 0; i < hex.length(); i++) {
            char c = hex.charAt(i);
            if (Character.digit(c, 16) >= 0) filtered.append(c);
        }
        String clean = filtered.toString();
        if (clean.length() % 2 == 1) {
            clean += "0";
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i + 2 <= clean.length(); i += 2) {
            out.append((char) Integer.parseInt(clean.substring(i, i + 2), 16));
        }
        return out.toString();
    }

    private List<Object> readArray(String s, int[] pos, int depth) {
        List<Object> out = new ArrayList<Object>();
        pos[0]++;                       // '['
        while (pos[0] < s.length()) {
            skipSpaceAndComments(s, pos);
            if (pos[0] >= s.length()) {
                break;
            }
            char c = s.charAt(pos[0]);
            if (c == ']') {
                pos[0]++;
                break;
            } else if (c == '(') {
                out.add(new Str(readLiteralString(s, pos)));
            } else if (c == '<' && !s.startsWith("<<", pos[0])) {
                int end = s.indexOf('>', pos[0]);
                if (end < 0) {
                    break;
                }
                if (end - pos[0] > 2 * MAX_RUN_CHARS + 2) budgetTruncated = true;
                out.add(new Str(hexBytes(s.substring(pos[0] + 1,
                        Math.min(end, pos[0] + 1 + 2 * MAX_RUN_CHARS)))));
                pos[0] = end + 1;
            } else if (c == '[') {
                if (depth >= 20) {
                    // Skip a hostile nested array without recursing.
                    int nest = 0;
                    while (pos[0] < s.length()) {
                        char ch = s.charAt(pos[0]++);
                        if (ch == '[') nest++;
                        else if (ch == ']' && --nest <= 0) break;
                    }
                    budgetTruncated = true;
                } else {
                    out.add(readArray(s, pos, depth + 1));
                }
            } else if (c == '/') {
                out.add(new Name(readName(s, pos)));
            } else {
                String word = readWord(s, pos);
                Double number = numberOf(word);
                if (number != null) {
                    out.add(number);
                } else if (word.length() == 0) {
                    pos[0]++;
                }
            }
            if (out.size() > 20000) {
                break;
            }
        }
        return out;
    }

    private static String tidy(String text) {
        String s = text.replace("\r\n", "\n").replace('\r', '\n')
                .replace("\u00A0", " ").replace("\u00AD", "")
                .replaceAll("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]", "")
                .replaceAll("[ \\t]+\\n", "\n")
                .replaceAll(" {3,}", "  ")
                .replaceAll("\\n{3,}", "\n\n");
        return s.trim();
    }
}
