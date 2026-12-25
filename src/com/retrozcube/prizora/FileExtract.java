package com.retrozcube.prizora;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * A file the user attached or shared, turned into text (0.7.0).
 *
 * Everything happens on the phone, with the platform's own zip and
 * charset code and nothing downloaded: PDFs through PdfText, Word /
 * PowerPoint / Excel / OpenDocument by reading the XML inside the
 * zip they really are, RTF by walking its groups, and plain text of
 * every flavour (notes, markdown, code, CSV, JSON, logs, subtitles)
 * as itself. Pictures are recognised here and shrunk by the shell,
 * which is the part that needs Android.
 *
 * Honest edges, said in the error rather than discovered later:
 * old binary .doc/.xls/.ppt, archives, audio, video and programs are
 * refused by name; a spreadsheet gives its cell values, not its
 * formulas or formatting; a presentation gives slide text, not the
 * pictures on the slides. The original file is never kept -- only
 * the text a model can read, in Prizora's private storage.
 *
 * Files arrive from other apps, so they are treated as hostile:
 * sizes capped before and after unzipping, no XML parser to trick
 * into fetching anything (the XML is walked by hand), no path from
 * inside a zip ever touches the filesystem, and binary that claims
 * to be text is refused instead of being sent as soup.
 *
 * Pure Java, so the tests run it on a desktop JDK.
 */
public final class FileExtract {

    private FileExtract() { }

    public static class Result {
        /** "pdf" | "docx" | "pptx" | "xlsx" | "odt" | "rtf" | "text" | "image" */
        public String kind = "";
        public String text = "";
        public int pages;             // PDF pages, slides, sheets
        public String quality = "good";
        public boolean truncated;     // hit the stored-text cap
        public String error;          // plain reason, or null
    }

    /** Text kept per file. What is SENT is the user's smaller choice. */
    public static final int MAX_TEXT_CHARS = 2000000;
    private static final int MAX_ZIP_TOTAL = 48 * 1024 * 1024;
    private static final int MAX_ZIP_ENTRY = 24 * 1024 * 1024;
    private static final long MAX_ZIP_INFLATED = 128L * 1024 * 1024;
    private static final int MAX_ZIP_ENTRIES = 10000;
    private static final int MAX_SHARED_CHARS = 8 * 1024 * 1024;
    private static final int MAX_SHARED_ITEM = 100000;

    /** One extraction's remaining output allowance. Hostile files can
     *  repeat a small stored string millions of times, so every
     *  parser appends through a budget instead of building first and
     *  capping after the memory has already been spent. */
    static final class Budget {
        int left;
        boolean truncated;
        Budget(int left) { this.left = Math.max(0, left); }
        boolean append(StringBuilder out, String text) {
            if (text == null || text.length() == 0) return left > 0;
            if (text.length() <= left) {
                out.append(text);
                left -= text.length();
                return true;
            }
            if (left > 0) {
                int take = left;
                if (take > 0 && Character.isHighSurrogate(text.charAt(take - 1))) take--;
                out.append(text, 0, take);
                left = 0;
            }
            truncated = true;
            return false;
        }
        boolean append(StringBuilder out, char c) {
            if (left <= 0) { truncated = true; return false; }
            out.append(c); left--; return true;
        }
        /** Text a sub-parser already spent this budget on (officeText,
         *  sheetText): appending it to the document must not spend
         *  again, or every document shrinks as it grows (H1). */
        void appendPrepaid(StringBuilder out, String text) {
            if (text != null) out.append(text);
        }
    }

    private static final class ZipData {
        final Map<String, byte[]> files = new LinkedHashMap<String, byte[]>();
        boolean truncated;
    }

    private static Result fail(String error) {
        Result r = new Result();
        r.error = error;
        r.quality = "none";
        return r;
    }

    public static String extensionOf(String name) {
        String n = name == null ? "" : name.trim();
        int dot = n.lastIndexOf('.');
        if (dot < 0 || dot == n.length() - 1 || n.length() - dot > 12) {
            return "";
        }
        return n.substring(dot + 1).toLowerCase(Locale.US);
    }

    public static boolean looksLikeImage(String name, String mime, byte[] data) {
        if (data == null || data.length < 12) return false;
        String head = new String(data, 0, Math.min(1024, data.length),
                Charset.forName("ISO-8859-1"));
        // A provider can mislabel a document as a photo. The bytes win:
        // PDFs, zip documents, old Office and RTF are never photos.
        if (head.contains("%PDF-") || head.startsWith("{\rtf")
                || (data[0] == 'P' && data[1] == 'K')
                || ((data[0] & 0xFF) == 0xD0 && (data[1] & 0xFF) == 0xCF)) {
            return false;
        }
        if ((data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8) return true;
        if ((data[0] & 0xFF) == 0x89 && data[1] == 'P' && data[2] == 'N' && data[3] == 'G') return true;
        String magic = head.substring(0, 12);
        if (magic.startsWith("GIF8")) {
            int w = (data[6] & 0xFF) | ((data[7] & 0xFF) << 8);
            int h = (data[8] & 0xFF) | ((data[9] & 0xFF) << 8);
            return w > 0 && h > 0;
        }
        if (magic.startsWith("BM")) {
            long declared = (data[2] & 0xFFL) | ((data[3] & 0xFFL) << 8)
                    | ((data[4] & 0xFFL) << 16) | ((data[5] & 0xFFL) << 24);
            return data[6] == 0 && data[7] == 0 && data[8] == 0 && data[9] == 0
                    && declared >= 26 && declared <= data.length + 1024L;
        }
        if ((magic.startsWith("RIFF") && magic.substring(8).startsWith("WEBP"))
                || magic.substring(4).startsWith("ftypheic")
                || magic.substring(4).startsWith("ftypheix")
                || magic.substring(4).startsWith("ftypmif1")
                || magic.substring(4).startsWith("ftypavif")) {
            return true;
        }
        String type = mime == null ? "" : mime.toLowerCase(Locale.US);
        // Unknown image formats still get the photo path, but only
        // when the bytes are not plainly readable text.
        return type.startsWith("image/") && !type.contains("svg")
                && decodeText(data) == null;
    }

    public static Result extract(String name, String mime, byte[] data) {
        if (data == null || data.length == 0) {
            return fail("That file is empty.");
        }
        String ext = extensionOf(name);
        String type = mime == null ? "" : mime.toLowerCase(Locale.US);
        if (looksLikeImage(name, mime, data)) {
            Result r = new Result();
            r.kind = "image";
            return r;
        }
        String head = new String(data, 0, Math.min(1024, data.length),
                Charset.forName("ISO-8859-1"));
        if (head.contains("%PDF-") || "pdf".equals(ext)
                || "application/pdf".equals(type)) {
            PdfText.Result pdf = PdfText.extract(data, MAX_TEXT_CHARS);
            Result r = new Result();
            r.kind = "pdf";
            r.text = pdf.text;
            r.pages = pdf.pages;
            r.quality = pdf.quality;
            r.truncated = pdf.truncated;
            r.error = pdf.error;
            return r;
        }
        if (data.length > 4 && data[0] == 'P' && data[1] == 'K'
                && (data[2] == 3 || data[2] == 5 || data[2] == 7)) {
            return fromZip(ext, data);
        }
        if (head.startsWith("{\\rtf") || "rtf".equals(ext)) {
            Result r = new Result();
            r.kind = "rtf";
            Budget budget = new Budget(MAX_TEXT_CHARS);
            r.text = tidy(rtfText(new String(data, Charset.forName("ISO-8859-1")), budget));
            r.truncated = budget.truncated;
            if (r.text.trim().length() == 0) {
                return fail("No readable text came out of that RTF file.");
            }
            return r;
        }
        // Old binary Office: a real format, but a parser of its own.
        if ((data[0] & 0xFF) == 0xD0 && data.length > 4 && (data[1] & 0xFF) == 0xCF) {
            return fail("That's an old-style Office file (.doc/.xls/.ppt), which Prizora can't read. "
                    + "Open it and save a copy as .docx, .xlsx or PDF, then attach that.");
        }
        if ("epub".equals(ext)) {
            return fail("Prizora can't read ebooks (.epub) yet. A PDF or text copy of the part you need works.");
        }
        if (type.startsWith("audio/") || type.startsWith("video/")
                || ext.matches("mp3|wav|m4a|ogg|flac|mp4|mov|mkv|webm|avi")) {
            return fail("Prizora can't listen to or watch files yet -- text, PDFs, documents and photos are what it can take.");
        }
        byte[] textData = data;
        boolean textClipped = false;
        if (data.length > 4 * 1024 * 1024) {
            // Stored text is capped at 2M chars; decoding a whole
            // 64 MB text file first only spends memory to throw it away.
            int take = 4 * 1024 * 1024;
            if ((data[0] & 0xFF) == 0xFF || (data[0] & 0xFF) == 0xFE) take &= ~1;
            textData = java.util.Arrays.copyOf(data, take);
            textClipped = true;
        }
        String text = decodeText(textData);
        if (text == null) {
            return fail("That file looks like binary -- a program, an archive or something else "
                    + "without readable text. PDFs, Word/PowerPoint/Excel documents, text, code, "
                    + "CSV, JSON and photos work.");
        }
        Result r = new Result();
        r.kind = "text";
        r.text = cap(cleanExtracted(
                text.replace("\r\n", "\n").replace('\r', '\n')), r);
        if (textClipped) r.truncated = true;
        if (r.text.trim().length() == 0) {
            return fail("That file has no text in it.");
        }
        return r;
    }

    private static String cap(String text, Result r) {
        if (text.length() > MAX_TEXT_CHARS) {
            r.truncated = true;
            int take = MAX_TEXT_CHARS;
            if (take > 0 && Character.isHighSurrogate(text.charAt(take - 1))) take--;
            return text.substring(0, take);
        }
        return text;
    }

    /** The web app's token heuristic, so both sides agree on a file. */
    public static int estimateTokens(String text) {
        if (text == null || text.length() == 0) {
            return 0;
        }
        long cjk = 0, dense = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c >= 0x2E80 && c <= 0x9FFF) || (c >= 0xAC00 && c <= 0xD7AF)) {
                cjk++;
            } else if (c < 128 && !((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || c == ' ')) {
                dense++;
            }
        }
        long rest = text.length() - cjk - dense;
        return (int) Math.ceil(rest / 4.0 + dense / 3.0 + cjk / 1.5);
    }

    // ------------------------------------------------------------------
    // Plain text

    static String decodeText(byte[] data) {
        /* UTF-32 first: its LE mark starts with the UTF-16LE mark,
           and reading it as UTF-16 gave a null between every
           letter (batch 7). Only the one leading mark is stripped;
           a U+FEFF inside the text is the text's own. */
        if (data.length >= 4 && (data[0] & 0xFF) == 0xFF
                && (data[1] & 0xFF) == 0xFE && data[2] == 0 && data[3] == 0) {
            return stripOneBom(decodeWith(data, "UTF-32LE"));
        }
        if (data.length >= 4 && data[0] == 0 && data[1] == 0
                && (data[2] & 0xFF) == 0xFE && (data[3] & 0xFF) == 0xFF) {
            return stripOneBom(decodeWith(data, "UTF-32BE"));
        }
        if (data.length >= 3 && (data[0] & 0xFF) == 0xEF
                && (data[1] & 0xFF) == 0xBB && (data[2] & 0xFF) == 0xBF) {
            return new String(data, 3, data.length - 3, Charset.forName("UTF-8"));
        }
        if (data.length >= 2 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xFE) {
            return stripOneBom(new String(data, Charset.forName("UTF-16LE")));
        }
        if (data.length >= 2 && (data[0] & 0xFF) == 0xFE && (data[1] & 0xFF) == 0xFF) {
            return stripOneBom(new String(data, Charset.forName("UTF-16BE")));
        }
        // UTF-16 without a mark: every other byte a zero, on one side.
        int probe = Math.min(data.length, 4096);
        int zerosEven = 0, zerosOdd = 0, zeros = 0;
        for (int i = 0; i < probe; i++) {
            if (data[i] == 0) {
                zeros++;
                if (i % 2 == 0) {
                    zerosEven++;
                } else {
                    zerosOdd++;
                }
            }
        }
        if (probe > 40 && zerosOdd > probe / 4 && zerosEven < probe / 40) {
            return new String(data, Charset.forName("UTF-16LE"));
        }
        if (probe > 40 && zerosEven > probe / 4 && zerosOdd < probe / 40) {
            return new String(data, Charset.forName("UTF-16BE"));
        }
        if (zeros > 0) {
            return null;        // zeroes in "text" mean it is not text
        }
        try {
            return Charset.forName("UTF-8").newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(data)).toString();
        } catch (Exception notUtf8) {
            // Older Windows text. Control-character soup is still binary.
            int control = 0;
            for (int i = 0; i < probe; i++) {
                int b = data[i] & 0xFF;
                if (b < 0x20 && b != '\n' && b != '\r' && b != '\t' && b != 0x0C) {
                    control++;
                }
            }
            if (control * 50 > probe) {
                return null;
            }
            try {
                return new String(data, Charset.forName("windows-1252"));
            } catch (Exception e) {
                return new String(data, Charset.forName("ISO-8859-1"));
            }
        }
    }

    private static String stripOneBom(String text) {
        return text != null && text.startsWith("\uFEFF")
                ? text.substring(1) : text;
    }

    private static String decodeWith(byte[] data, String charset) {
        try {
            return new String(data, Charset.forName(charset));
        } catch (Exception e) {
            return new String(data, Charset.forName("UTF-8"));
        }
    }

    /** Extracted text hygiene: bidi overrides, BOMs, lone
     *  surrogates, noncharacters and control characters are not
     *  words a model should read, and an override in a document
     *  must not reorder what the user sees of it. ZWJ/ZWNJ and
     *  real scripts stay. */
    static String cleanExtracted(String text) {
        if (text == null) return "";
        StringBuilder out = null;
        for (int i = 0; i < text.length();) {
            int cp = text.codePointAt(i);
            int width = Character.charCount(cp);
            boolean bad = (cp >= 0xD800 && cp <= 0xDFFF)
                    || cp == 0xFEFF || cp == 0x061C
                    || (cp >= 0x202A && cp <= 0x202E)
                    || (cp >= 0x2066 && cp <= 0x2069)
                    || cp == 0xFFFE || cp == 0xFFFF
                    || (cp < 0x20 && cp != '\n' && cp != '\t')
                    || (cp >= 0x7F && cp <= 0x9F);
            if (bad) {
                if (out == null) {
                    out = new StringBuilder(text.length());
                    out.append(text, 0, i);
                }
            } else if (out != null) {
                out.appendCodePoint(cp);
            }
            i += width;
        }
        return out == null ? text : out.toString();
    }

    // ------------------------------------------------------------------
    // Zip documents: docx, pptx, xlsx, odt/ods/odp

    private static ZipData unzip(byte[] data) {
        ZipData out = new ZipData();
        long retained = 0;
        long inflated = 0;
        int entries = 0;
        ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(data));
        try {
            ZipEntry entry;
            byte[] buffer = new byte[16384];
            while ((entry = zip.getNextEntry()) != null) {
                if (++entries > MAX_ZIP_ENTRIES) {
                    out.truncated = true;
                    break;
                }
                String name = normalizeZipName(entry.getName());
                boolean wanted = !entry.isDirectory()
                        && (name.endsWith(".xml") || name.endsWith(".rels")
                        || "mimetype".equals(name))
                        && !out.files.containsKey(name);
                ByteArrayOutputStream bytes = wanted ? new ByteArrayOutputStream() : null;
                boolean entryClipped = false;
                int n;
                // Every inflated byte counts, wanted or skipped.
                // getNextEntry() alone would inflate a skipped bomb
                // without ever showing us its size.
                while ((n = zip.read(buffer)) > 0) {
                    inflated += n;
                    if (inflated > MAX_ZIP_INFLATED) {
                        out.truncated = true;
                        break;
                    }
                    if (bytes != null) {
                        int room = MAX_ZIP_ENTRY - bytes.size();
                        if (room > 0) bytes.write(buffer, 0, Math.min(room, n));
                        if (n > room) entryClipped = true;
                    }
                }
                if (inflated > MAX_ZIP_INFLATED) break;
                if (bytes != null) {
                    if (entryClipped) out.truncated = true;
                    if (retained + bytes.size() > MAX_ZIP_TOTAL) {
                        out.truncated = true;
                        break;
                    }
                    retained += bytes.size();
                    out.files.put(name, bytes.toByteArray());
                }
            }
        } catch (Exception ignored) {
            // Whatever came out before the damage is still worth trying.
            out.truncated = true;
        } finally {
            try { zip.close(); } catch (Exception ignored) { }
        }
        return out;
    }

    /** Zip entry names as generators actually write them: backslashes,
     *  ./ and ../ segments, doubled slashes, a leading slash, and
     *  case that differs from the spec's (Word/Document.XML). All
     *  lookups here are by the normalised lowercase name; no name
     *  from inside a zip ever touches the filesystem. */
    static String normalizeZipName(String name) {
        if (name == null) return "";
        String path = name.replace('\\', '/');
        List<String> parts = new ArrayList<String>();
        for (String part : path.split("/")) {
            if (part.length() == 0 || ".".equals(part)) continue;
            if ("..".equals(part)) {
                if (!parts.isEmpty()) parts.remove(parts.size() - 1);
                continue;
            }
            parts.add(part);
        }
        StringBuilder out = new StringBuilder();
        for (String part : parts) {
            if (out.length() > 0) out.append('/');
            out.append(part);
        }
        return out.toString().toLowerCase(Locale.US);
    }

    /** A relationship target, resolved against its part's folder:
     *  absolute (/xl/...), relative with ./ ../ segments, backslashes
     *  and percent-escapes all land on the normalised zip name.
     *  An external target (a URL) resolves to "" -- never fetched. */
    static String normalizeRelTarget(String target, String baseDir) {
        if (target == null) return "";
        String t = percentDecode(target.trim()).replace('\\', '/');
        if (t.length() == 0 || t.contains("://")) return "";
        if (t.startsWith("/")) return normalizeZipName(t);
        return normalizeZipName(baseDir + "/" + t);
    }

    private static String percentDecode(String s) {
        if (s.indexOf('%') < 0) return s;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '%' && i + 2 < s.length()) {
                int hi = Character.digit(s.charAt(i + 1), 16);
                int lo = Character.digit(s.charAt(i + 2), 16);
                if (hi >= 0 && lo >= 0) {
                    bytes.write((hi << 4) | lo);
                    i += 2;
                    continue;
                }
            }
            byte[] encoded = String.valueOf(c).getBytes(Charset.forName("UTF-8"));
            bytes.write(encoded, 0, encoded.length);
        }
        return new String(bytes.toByteArray(), Charset.forName("UTF-8"));
    }

    private static final class SheetInfo {
        String name = "";
        String state = "visible";
        String target = "";
    }

    private static Result fromZip(String ext, byte[] data) {
        ZipData zip = unzip(data);
        Map<String, byte[]> files = zip.files;
        Budget budget = new Budget(MAX_TEXT_CHARS);
        boolean partTruncated = false;
        if (files.containsKey("word/document.xml")) {
            Result r = new Result();
            r.kind = "docx";
            StringBuilder text = new StringBuilder();
            XmlPart document = xmlPart(files.get("word/document.xml"));
            partTruncated |= document.truncated;
            budget.appendPrepaid(text, officeText(document.text, "w", budget));
            for (String extra : new String[]{"word/footnotes.xml", "word/endnotes.xml"}) {
                if (files.containsKey(extra) && budget.left > 0) {
                    XmlPart notesPart = xmlPart(files.get(extra));
                    partTruncated |= notesPart.truncated;
                    String notes = officeText(notesPart.text, "w", budget).trim();
                    if (notes.length() > 0) {
                        budget.append(text, "\n\n[Notes]\n");
                        budget.appendPrepaid(text, notes);
                    }
                }
            }
            r.text = tidy(text.toString());
            r.truncated = zip.truncated || budget.truncated || partTruncated;
            return r.text.trim().length() == 0
                    ? fail("No readable text came out of that Word document -- it may be pictures of pages. A PDF copy would let Prizora offer page photos instead.")
                    : r;
        }
        List<String> slides = new ArrayList<String>();
        List<String> sheets = new ArrayList<String>();
        for (String name : files.keySet()) {
            if (name.matches("ppt/slides/slide\\d+\\.xml")) {
                slides.add(name);
            } else if (name.matches("xl/worksheets/sheet\\d+\\.xml")) {
                sheets.add(name);
            }
        }
        if (!slides.isEmpty()) {
            Collections.sort(slides, BY_NUMBER);
            Result r = new Result();
            r.kind = "pptx";
            StringBuilder text = new StringBuilder();
            int shown = 0;
            for (int i = 0; i < slides.size() && budget.left > 0; i++) {
                XmlPart slidePart = xmlPart(files.get(slides.get(i)));
                partTruncated |= slidePart.truncated;
                if (isHiddenSlide(slidePart.text)) continue;
                shown++;
                if (text.length() > 0) budget.append(text, "\n\n");
                budget.append(text, "[Slide " + shown + "]\n");
                String slide = officeText(slidePart.text, "a", budget).trim();
                if (slide.length() == 0) {
                    budget.append(text, "[no text on this slide]");
                } else {
                    budget.appendPrepaid(text, slide);
                }
            }
            if (shown == 0) {
                return fail("Every slide in that presentation is hidden, "
                        + "so there is no slide text to read. Unhide a slide "
                        + "or attach a PDF copy instead.");
            }
            r.pages = shown;
            r.text = tidy(text.toString());
            r.truncated = zip.truncated || budget.truncated || partTruncated;
            return r;
        }
        if (!sheets.isEmpty()) {
            Result r = new Result();
            r.kind = "xlsx";
            SharedStrings shared = sharedStrings(files.get("xl/sharedstrings.xml"));
            SheetInfos infos = sheetInfos(files);
            XlsxStyles styles = xlsxStyles(files.get("xl/styles.xml"));
            partTruncated |= shared.truncated || infos.truncated
                    || styles.truncated;
            StringBuilder text = new StringBuilder();
            int shown = 0;
            if (!infos.infos.isEmpty()) {
                Collections.sort(sheets, BY_NUMBER);
                java.util.Set<String> used = new HashSet<String>();
                for (int idx = 0; idx < infos.infos.size(); idx++) {
                    SheetInfo info = infos.infos.get(idx);
                    if (budget.left <= 0) break;
                    if (!"visible".equals(info.state)) continue;
                    String target = info.target;
                    if (target == null || !files.containsKey(target)
                            || used.contains(target)) {
                        /* The relationship named a part that is not
                           in the package (or named one twice): fall
                           back to workbook order rather than silently
                           dropping the sheet (M3). */
                        target = null;
                        String byOrder = "xl/worksheets/sheet"
                                + (idx + 1) + ".xml";
                        if (files.containsKey(byOrder)
                                && !used.contains(byOrder)) {
                            target = byOrder;
                        } else {
                            for (String candidate : sheets) {
                                if (!used.contains(candidate)) {
                                    target = candidate;
                                    break;
                                }
                            }
                        }
                    }
                    if (target == null) continue;
                    used.add(target);
                    XmlPart sheetPart = xmlPart(files.get(target));
                    partTruncated |= sheetPart.truncated;
                    shown++;
                    if (text.length() > 0) budget.append(text, "\n\n");
                    budget.append(text, "[Sheet: " + info.name + "]\n");
                    budget.appendPrepaid(text, sheetText(sheetPart.text,
                            shared.values, budget, styles, infos.date1904));
                }
            } else {
                Collections.sort(sheets, BY_NUMBER);
                for (int i = 0; i < sheets.size() && budget.left > 0; i++) {
                    XmlPart sheetPart = xmlPart(files.get(sheets.get(i)));
                    partTruncated |= sheetPart.truncated;
                    shown++;
                    if (text.length() > 0) budget.append(text, "\n\n");
                    budget.append(text, "[Sheet: " + (i + 1) + "]\n");
                    budget.appendPrepaid(text, sheetText(sheetPart.text,
                            shared.values, budget, styles, infos.date1904));
                }
            }
            r.pages = shown;
            r.text = tidy(text.toString());
            r.truncated = zip.truncated || budget.truncated || partTruncated;
            return r.text.trim().length() == 0
                    ? fail("That spreadsheet came out empty.") : r;
        }
        if (files.containsKey("content.xml")) {
            Result r = new Result();
            r.kind = "odt";
            XmlPart content = xmlPart(files.get("content.xml"));
            r.text = tidy(openDocumentText(content.text, budget));
            r.truncated = zip.truncated || budget.truncated || content.truncated;
            return r.text.trim().length() == 0
                    ? fail("No readable text came out of that document.") : r;
        }
        if ("epub".equals(ext)) {
            return fail("Prizora can't read ebooks (.epub) yet. A PDF or text copy of the part you need works.");
        }
        return fail("That's an archive, and Prizora doesn't open archives. "
                + "Unzip it and attach the document inside -- PDFs, Word, PowerPoint, Excel and text all work.");
    }

    private static boolean isHiddenSlide(String xml) {
        int at = xml.indexOf("<p:sld");
        if (at < 0) at = xml.indexOf("<sld");
        if (at < 0) return false;
        int end = xml.indexOf('>', at);
        if (end < 0) return false;
        String attrs = xml.substring(at, Math.min(end, at + 4096));
        return attrs.contains("show=\"0\"") || attrs.contains("show='0'");
    }

    private static final Comparator<String> BY_NUMBER = new Comparator<String>() {
        @Override
        public int compare(String a, String b) {
            return numberIn(a) - numberIn(b);
        }
    };

    private static int numberIn(String s) {
        Matcher m = Pattern.compile("(\\d+)").matcher(s);
        int last = 0;
        while (m.find()) {
            try {
                last = Integer.parseInt(m.group(1));
            } catch (NumberFormatException ignored) { }
        }
        return last;
    }

    /** One XML part, decoded. A part over the decode cap is cut --
     *  and says so in truncated, instead of the cut text posing as
     *  the whole document (H2). The same clipped bytes are decoded
     *  whichever way they decode; the old code fell back to decoding
     *  the full part as UTF-8, so one document could come out in
     *  two different encodings depending on where the cut fell. */
    static final class XmlPart {
        String text = "";
        boolean truncated;
    }

    private static final int MAX_XML_PART_BYTES = 4 * 1024 * 1024;

    static XmlPart xmlPart(byte[] data) {
        XmlPart part = new XmlPart();
        if (data == null) return part;
        byte[] textData = data;
        if (data.length > MAX_XML_PART_BYTES) {
            int take = MAX_XML_PART_BYTES;
            if ((data[0] & 0xFF) == 0xFF || (data[0] & 0xFF) == 0xFE) take &= ~1;
            textData = java.util.Arrays.copyOf(data, take);
            part.truncated = true;
        }
        String text = declaredEncodingText(textData);
        if (text == null) text = decodeText(textData);
        if (text == null && part.truncated) {
            // The cut may have split a UTF-8 sequence at the tail;
            // dropping those few bytes beats re-reading the whole
            // part as windows-1252 soup.
            for (int drop = 1; drop <= 4 && text == null; drop++) {
                text = decodeText(java.util.Arrays.copyOf(
                        textData, textData.length - drop));
            }
        }
        part.text = text == null
                ? new String(textData, Charset.forName("UTF-8")) : text;
        return part;
    }

    /** An XML part that declares its encoding means it: a part
     *  declared ISO-8859-1 or Shift_JIS decoded as UTF-8-or-1252
     *  came out as soup (batch 7). UTF-8/16 declarations keep the
     *  decodeText path, BOMs and all. */
    private static String declaredEncodingText(byte[] data) {
        if (data.length < 5 || data[0] != '<' || data[1] != '?') {
            return null;
        }
        String head = new String(data, 0, Math.min(1024, data.length),
                Charset.forName("ISO-8859-1"));
        java.util.regex.Matcher m = Pattern.compile(
                "(?i)<\\?xml[^>]*?encoding\\s*=\\s*[\"']([A-Za-z0-9._-]+)[\"']")
                .matcher(head);
        if (!m.find()) return null;
        String name = m.group(1);
        String lower = name.toLowerCase(Locale.US);
        if (lower.startsWith("utf-8") || lower.startsWith("utf-16")
                || lower.startsWith("utf-32") || lower.equals("us-ascii")) {
            return null;
        }
        try {
            return stripOneBom(new String(data, Charset.forName(name)));
        } catch (Exception e) {
            return null;
        }
    }

    static String unescapeXml(String s) {
        if (s.indexOf('&') < 0) {
            return s;
        }
        StringBuilder out = new StringBuilder();
        int at = 0;
        while (at < s.length()) {
            int amp = s.indexOf('&', at);
            if (amp < 0) {
                out.append(s.substring(at));
                break;
            }
            out.append(s, at, amp);
            int semi = s.indexOf(';', amp);
            if (semi < 0 || semi - amp > 34) {
                out.append('&');
                at = amp + 1;
                continue;
            }
            String entity = s.substring(amp + 1, semi);
            if ("amp".equals(entity)) {
                out.append('&');
            } else if ("lt".equals(entity)) {
                out.append('<');
            } else if ("gt".equals(entity)) {
                out.append('>');
            } else if ("quot".equals(entity)) {
                out.append('"');
            } else if ("apos".equals(entity)) {
                out.append('\'');
            } else if (entity.startsWith("#x") || entity.startsWith("#X")) {
                out.append(codePoint(entity.substring(2), 16));
            } else if (entity.startsWith("#")) {
                out.append(codePoint(entity.substring(1), 10));
            } else {
                out.append('&').append(entity).append(';');
            }
            at = semi + 1;
        }
        return out.toString();
    }

    private static String codePoint(String digits, int radix) {
        try {
            long v = Long.parseLong(digits, radix);
            /* A numeric reference to a surrogate, a noncharacter or
               a control is not a character the document contains;
               it becomes the replacement character rather than a
               lone surrogate loose in the extracted text. */
            if (v <= 0 || v > 0x10FFFF
                    || (v >= 0xD800 && v <= 0xDFFF)
                    || v == 0xFFFE || v == 0xFFFF
                    || (v < 0x20 && v != '\t' && v != '\n' && v != '\r')
                    || (v >= 0x7F && v <= 0x9F)) {
                return "\uFFFD";
            }
            return new String(Character.toChars((int) v));
        } catch (NumberFormatException e) {
            return "\uFFFD";
        }
    }

    /** A linear XML tag scanner. Regexes over hostile XML can be
     *  made quadratic with repeated unclosed tags; this walks each
     *  character once, caps one tag, and treats a '<' with no '>'
     *  before the next '<' as damaged text to skip past. */
    private static final class Tag {
        String name = "";
        String attrs = "";
        String cdata;        // <![CDATA[...]]> content, or null
        boolean closing;
        boolean selfClosing;
        int start;
        int end;       // just past '>'
    }

    private static Tag nextTag(String xml, int from) {
        int at = from;
        while (at < xml.length()) {
            int lt = xml.indexOf('<', at);
            if (lt < 0) return null;
            /* CDATA is text, not markup: its content is the words,
               angle brackets and all (batch 7). */
            if (xml.startsWith("<![CDATA[", lt)) {
                int close = xml.indexOf("]]>", lt + 9);
                Tag tag = new Tag();
                tag.name = "#cdata";
                tag.start = lt;
                if (close < 0) {
                    tag.cdata = xml.substring(lt + 9);
                    tag.end = xml.length();
                } else {
                    tag.cdata = xml.substring(lt + 9, close);
                    tag.end = close + 3;
                }
                return tag;
            }
            /* Comments and processing instructions are skipped
               whole: a comment holding example markup used to leak
               it into the document as real text. */
            if (xml.startsWith("<!--", lt)) {
                int close = xml.indexOf("-->", lt + 4);
                if (close < 0) return null;
                at = close + 3;
                continue;
            }
            if (xml.startsWith("<?", lt)) {
                int close = xml.indexOf("?>", lt + 2);
                if (close < 0) return null;
                at = close + 2;
                continue;
            }
            if (xml.startsWith("<!", lt)) {
                int end = declarationEnd(xml, lt);
                if (end < 0) return null;
                at = end;
                continue;
            }
            /* The '>' that ends the tag, respecting quoted
               attribute values: name="a>b" is one attribute. */
            int gt = -1;
            char quote = 0;
            int limit = Math.min(xml.length(), lt + 16384);
            for (int i = lt + 1; i < limit; i++) {
                char c = xml.charAt(i);
                if (quote != 0) {
                    if (c == quote) quote = 0;
                } else if (c == '"' || c == '\'') {
                    quote = c;
                } else if (c == '>') {
                    gt = i;
                    break;
                } else if (c == '<') {
                    break;
                }
            }
            if (gt < 0) {
                at = lt + 1;
                continue;
            }
            Tag tag = new Tag();
            tag.start = lt;
            tag.end = gt + 1;
            int i = lt + 1;
            if (i < gt && xml.charAt(i) == '/') { tag.closing = true; i++; }
            int nameStart = i;
            while (i < gt && !Character.isWhitespace(xml.charAt(i))
                    && xml.charAt(i) != '/') i++;
            tag.name = xml.substring(nameStart, i);
            tag.attrs = i < gt ? xml.substring(i, gt) : "";
            tag.selfClosing = gt > lt && xml.charAt(gt - 1) == '/';
            return tag;
        }
        return null;
    }

    /** Past a <!DOCTYPE ...> declaration, internal subset and all. */
    private static int declarationEnd(String xml, int lt) {
        int brackets = 0;
        char quote = 0;
        int limit = Math.min(xml.length(), lt + 65536);
        for (int i = lt + 2; i < limit; i++) {
            char c = xml.charAt(i);
            if (quote != 0) {
                if (c == quote) quote = 0;
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '[') {
                brackets++;
            } else if (c == ']') {
                brackets = Math.max(0, brackets - 1);
            } else if (c == '>' && brackets == 0) {
                return i + 1;
            }
        }
        return -1;
    }

    /** One attribute's value, parsed as XML writes it: spaces
     *  around the =, either quote, and literal tab/newline in the
     *  value normalised to a space while &#9; stays a tab. */
    private static String attr(String attrs, String name) {
        if (attrs == null) return null;
        int i = 0;
        while (i < attrs.length()) {
            while (i < attrs.length()
                    && Character.isWhitespace(attrs.charAt(i))) i++;
            if (i >= attrs.length()) break;
            if (attrs.charAt(i) == '/') { i++; continue; }
            int nameStart = i;
            while (i < attrs.length()
                    && !Character.isWhitespace(attrs.charAt(i))
                    && attrs.charAt(i) != '=') i++;
            String attrName = attrs.substring(nameStart, i);
            while (i < attrs.length()
                    && Character.isWhitespace(attrs.charAt(i))) i++;
            String value = null;
            if (i < attrs.length() && attrs.charAt(i) == '=') {
                i++;
                while (i < attrs.length()
                        && Character.isWhitespace(attrs.charAt(i))) i++;
                if (i < attrs.length()
                        && (attrs.charAt(i) == '"'
                            || attrs.charAt(i) == '\'')) {
                    char q = attrs.charAt(i++);
                    int valueStart = i;
                    while (i < attrs.length() && attrs.charAt(i) != q) i++;
                    value = attrs.substring(valueStart, i);
                    if (i < attrs.length()) i++;
                } else {
                    int valueStart = i;
                    while (i < attrs.length()
                            && !Character.isWhitespace(attrs.charAt(i))) i++;
                    value = attrs.substring(valueStart, i);
                }
            }
            if (attrName.equals(name)) {
                if (value == null) return "";
                return unescapeXml(value.replace('\t', ' ')
                        .replace('\n', ' ').replace('\r', ' '));
            }
            if (attrName.length() == 0) i++;
        }
        return null;
    }

    private static boolean truthyAttr(String attrs, String name) {
        String v = attr(attrs, name);
        return "1".equals(v) || "true".equalsIgnoreCase(v == null ? "" : v);
    }

    /**
     * Word and PowerPoint text: runs inside paragraphs, tabs between
     * table cells, a blank line between paragraphs. Walked by hand --
     * a real XML parser on a file from another app is a way to be told
     * to fetch things, and all we need is tags and the words between.
     */
    static String officeText(String xml, String ns, Budget budget) {
        StringBuilder out = new StringBuilder();
        boolean inText = false;
        int deleted = 0;
        int fallback = 0;
        boolean inRun = false;
        boolean inRunProps = false;
        boolean runHidden = false;
        int pos = 0;
        while (pos < xml.length() && budget.left > 0) {
            Tag tag = nextTag(xml, pos);
            int textEnd = tag == null ? xml.length() : tag.start;
            if (inText && !runHidden && deleted == 0 && fallback == 0 && textEnd > pos) {
                if (!budget.append(out, unescapeXml(xml.substring(pos, textEnd)))) break;
            }
            if (tag == null) break;
            pos = tag.end;
            if (tag.cdata != null) {
                if (inText && !runHidden && deleted == 0 && fallback == 0) {
                    if (!budget.append(out, tag.cdata)) break;
                }
                continue;
            }
            String name = tag.name;
            String local = name.startsWith(ns + ":") ? name.substring(ns.length() + 1) : null;
            if ("mc:Fallback".equals(name)) {
                if (!tag.selfClosing) fallback = Math.max(0, fallback + (tag.closing ? -1 : 1));
                continue;
            }
            if (local == null) continue;
            if ("r".equals(local)) {
                if (tag.closing) {
                    inRun = false; inRunProps = false; runHidden = false;
                } else if (!tag.selfClosing) {
                    inRun = true; inRunProps = false; runHidden = false;
                }
            } else if ("rPr".equals(local)) {
                // Only a run's own properties hide its text; a
                // paragraph mark's rPr (inside pPr) does not.
                inRunProps = inRun && !tag.closing && !tag.selfClosing;
            } else if ("vanish".equals(local) && inRunProps && !tag.closing) {
                // w:vanish: hidden text the reader never sees (M1).
                // w:val="false" explicitly un-hides it.
                String val = attr(tag.attrs, "w:val");
                if (val == null) val = attr(tag.attrs, "val");
                if (!"0".equals(val) && !"false".equalsIgnoreCase(val == null ? "" : val)
                        && !"off".equalsIgnoreCase(val == null ? "" : val)) {
                    runHidden = true;
                }
            } else if ("del".equals(local) || "instrText".equals(local)) {
                if (!tag.selfClosing) deleted = Math.max(0, deleted + (tag.closing ? -1 : 1));
            } else if ("t".equals(local)) {
                inText = !tag.closing && !tag.selfClosing;
            } else if (deleted > 0 || fallback > 0) {
                continue;
            } else if ("tab".equals(local) && !tag.closing) {
                budget.append(out, '\t');
            } else if (("br".equals(local) || "cr".equals(local)) && !tag.closing) {
                budget.append(out, '\n');
            } else if ("p".equals(local) && tag.closing) {
                budget.append(out, "\n\n");
            } else if ("tc".equals(local) && tag.closing) {
                trimNewlines(out); budget.append(out, '\t');
            } else if ("tr".equals(local) && tag.closing) {
                trimNewlines(out); budget.append(out, '\n');
            } else if ("tbl".equals(local) && tag.closing) {
                budget.append(out, '\n');
            }
        }
        return out.toString();
    }

    private static void trimNewlines(StringBuilder out) {
        while (out.length() > 0) {
            char c = out.charAt(out.length() - 1);
            if (c == '\n' || c == '\t' || c == ' ') out.deleteCharAt(out.length() - 1);
            else return;
        }
    }

    private static final class SharedStrings {
        final List<String> values = new ArrayList<String>();
        boolean truncated;
    }

    private static SharedStrings sharedStrings(byte[] data) {
        SharedStrings out = new SharedStrings();
        if (data == null) return out;
        XmlPart part = xmlPart(data);
        out.truncated = part.truncated;
        String xml = part.text;
        StringBuilder current = null;
        boolean inText = false;
        long total = 0;
        int pos = 0;
        while (pos < xml.length()) {
            Tag tag = nextTag(xml, pos);
            int textEnd = tag == null ? xml.length() : tag.start;
            if (current != null && inText && textEnd > pos) {
                String text = unescapeXml(xml.substring(pos, textEnd));
                int room = MAX_SHARED_ITEM - current.length();
                if (room > 0) current.append(text, 0, Math.min(room, text.length()));
                if (text.length() > room) out.truncated = true;
            }
            if (tag == null) break;
            pos = tag.end;
            if (tag.cdata != null) {
                if (current != null && inText) {
                    int room = MAX_SHARED_ITEM - current.length();
                    if (room > 0) {
                        current.append(tag.cdata, 0,
                                Math.min(room, tag.cdata.length()));
                    }
                    if (tag.cdata.length() > room) out.truncated = true;
                }
                continue;
            }
            if ("si".equals(tag.name) && !tag.closing) {
                current = new StringBuilder();
                if (tag.selfClosing) {
                    out.values.add("");
                    current = null;
                }
            } else if ("si".equals(tag.name) && tag.closing && current != null) {
                total += current.length();
                if (total > MAX_SHARED_CHARS || out.values.size() >= 500000) {
                    out.truncated = true;
                    break;
                }
                out.values.add(current.toString());
                current = null;
                inText = false;
            } else if ("t".equals(tag.name)) {
                inText = !tag.closing && !tag.selfClosing;
            }
        }
        return out;
    }

    private static final class SheetInfos {
        final List<SheetInfo> infos = new ArrayList<SheetInfo>();
        boolean truncated;
        boolean date1904;
    }

    private static SheetInfos sheetInfos(Map<String, byte[]> files) {
        SheetInfos result = new SheetInfos();
        List<SheetInfo> out = result.infos;
        byte[] workbook = files.get("xl/workbook.xml");
        if (workbook == null) return result;
        Map<String, String> rels = new LinkedHashMap<String, String>();
        byte[] relData = files.get("xl/_rels/workbook.xml.rels");
        if (relData != null) {
            XmlPart relPart = xmlPart(relData);
            result.truncated |= relPart.truncated;
            String relXml = relPart.text;
            int pos = 0;
            Tag tag;
            while ((tag = nextTag(relXml, pos)) != null) {
                pos = tag.end;
                if ("Relationship".equals(tag.name)) {
                    String id = attr(tag.attrs, "Id");
                    String target = attr(tag.attrs, "Target");
                    if (id != null && target != null) {
                        rels.put(id, normalizeRelTarget(target, "xl"));
                    }
                }
            }
        }
        XmlPart workbookPart = xmlPart(workbook);
        result.truncated |= workbookPart.truncated;
        String xml = workbookPart.text;
        int pos = 0;
        Tag tag;
        while ((tag = nextTag(xml, pos)) != null && out.size() < 1000) {
            pos = tag.end;
            if ("workbookPr".equals(tag.name) && !tag.closing) {
                String date1904 = attr(tag.attrs, "date1904");
                result.date1904 = "1".equals(date1904)
                        || "true".equalsIgnoreCase(date1904 == null ? "" : date1904);
                continue;
            }
            if (!"sheet".equals(tag.name) || tag.closing) continue;
            SheetInfo info = new SheetInfo();
            info.name = attr(tag.attrs, "name");
            if (info.name == null || info.name.length() == 0) info.name = String.valueOf(out.size() + 1);
            String state = attr(tag.attrs, "state");
            info.state = state == null ? "visible" : state;
            String rid = attr(tag.attrs, "r:id");
            if (rid == null) rid = attr(tag.attrs, "id");
            info.target = rid == null ? "" : rels.get(rid);
            if (info.target == null || info.target.length() == 0) {
                // Older generators omit relationships; fall back to
                // workbook order, which is all that can be known.
                info.target = "xl/worksheets/sheet" + (out.size() + 1) + ".xml";
            }
            out.add(info);
        }
        return result;
    }

    /**
     * One sheet as tab-separated rows, through the shared output
     * budget: a tiny file repeating one huge shared string stops at
     * the stored-text cap instead of expanding without bound.
     */
    static String sheetText(String xml, List<String> shared, Budget budget,
                            XlsxStyles styles, boolean date1904) {
        StringBuilder out = new StringBuilder();
        java.util.Set<Integer> hiddenCols = new HashSet<Integer>();
        List<String> cells = null;
        boolean rowHidden = false;
        String cellAttrs = null;
        StringBuilder cellText = null;
        String valueKind = "";
        boolean inValue = false;
        boolean inInline = false;
        int pos = 0;
        int rows = 0;
        while (pos < xml.length() && budget.left > 0) {
            Tag tag = nextTag(xml, pos);
            int textEnd = tag == null ? xml.length() : tag.start;
            if (cellText != null && (inValue || inInline) && textEnd > pos
                    && cellText.length() < MAX_SHARED_ITEM) {
                String text = unescapeXml(xml.substring(pos, textEnd));
                int room = MAX_SHARED_ITEM - cellText.length();
                cellText.append(text, 0, Math.min(room, text.length()));
                if (text.length() > room) budget.truncated = true;
            }
            if (tag == null) break;
            pos = tag.end;
            if (tag.cdata != null) {
                if (cellText != null && (inValue || inInline)) {
                    int room = MAX_SHARED_ITEM - cellText.length();
                    if (room > 0) {
                        cellText.append(tag.cdata, 0,
                                Math.min(room, tag.cdata.length()));
                    }
                    if (tag.cdata.length() > room) {
                        budget.truncated = true;
                    }
                }
                continue;
            }
            if ("col".equals(tag.name) && !tag.closing && truthyAttr(tag.attrs, "hidden")) {
                int min = parseInt(attr(tag.attrs, "min"), 1);
                int max = parseInt(attr(tag.attrs, "max"), min);
                for (int c = Math.max(1, min); c <= Math.min(max, 512); c++) hiddenCols.add(c - 1);
            } else if ("row".equals(tag.name) && !tag.closing) {
                if (++rows > 100000) { budget.truncated = true; break; }
                cells = new ArrayList<String>();
                rowHidden = truthyAttr(tag.attrs, "hidden");
                if (tag.selfClosing) cells = null;
            } else if ("row".equals(tag.name) && tag.closing) {
                if (cells != null && !rowHidden) {
                    while (!cells.isEmpty() && cells.get(cells.size() - 1).length() == 0) {
                        cells.remove(cells.size() - 1);
                    }
                    if (!cells.isEmpty()) {
                        for (int i = 0; i < cells.size(); i++) {
                            if (i > 0 && !budget.append(out, '\t')) break;
                            if (!budget.append(out, cells.get(i))) break;
                        }
                        budget.append(out, '\n');
                    }
                }
                cells = null;
                rowHidden = false;
            } else if ("c".equals(tag.name) && !tag.closing && cells != null) {
                cellAttrs = tag.attrs;
                cellText = new StringBuilder();
                valueKind = "";
                inValue = false;
                inInline = false;
                if (tag.selfClosing) {
                    finishCell(cells, cellAttrs, "", "", hiddenCols, shared,
                            styles, date1904);
                    cellAttrs = null;
                    cellText = null;
                }
            } else if ("c".equals(tag.name) && tag.closing && cells != null && cellAttrs != null) {
                finishCell(cells, cellAttrs, cellText == null ? "" : cellText.toString(),
                        valueKind, hiddenCols, shared, styles, date1904);
                cellAttrs = null;
                cellText = null;
                inValue = false;
                inInline = false;
            } else if ("v".equals(tag.name)) {
                inValue = !tag.closing && !tag.selfClosing;
                if (inValue) valueKind = "v";
            } else if ("t".equals(tag.name)) {
                inInline = !tag.closing && !tag.selfClosing;
                if (inInline) valueKind = "t";
            }
        }
        return out.toString();
    }

    private static void finishCell(List<String> cells, String attrs, String raw,
                                   String valueKind, java.util.Set<Integer> hiddenCols,
                                   List<String> shared, XlsxStyles styles,
                                   boolean date1904) {
        String ref = attr(attrs, "r");
        int column = cells.size();
        if (ref != null) {
            int i = 0;
            while (i < ref.length() && Character.isLetter(ref.charAt(i))) i++;
            if (i > 0) column = columnOf(ref.substring(0, i).toUpperCase(Locale.US));
        }
        if (column >= 512 || hiddenCols.contains(column)) return;
        while (cells.size() < column) cells.add("");
        String kind = attr(attrs, "t");
        String value = raw == null ? "" : raw;
        if ("s".equals(kind) && shared != null) {
            int at = parseInt(value.trim(), -1);
            value = at >= 0 && at < shared.size() ? shared.get(at) : "";
        } else if ("b".equals(kind)) {
            value = "1".equals(value.trim()) ? "TRUE" : "FALSE";
        } else if (kind == null || "n".equals(kind)) {
            // A bare serial is not what the reader sees: the cell's
            // number format says date, percent or currency (M2).
            value = formatCellNumber(value.trim(),
                    styles == null ? "" : styles.formatFor(attrs), date1904);
        }
        value = oneLine(value);
        if (column < cells.size()) cells.set(column, value);
        else cells.add(value);
    }

    /** xl/styles.xml: the number format each cell style (s="n")
     *  carries, custom formats and the built-in ids alike. */
    static final class XlsxStyles {
        final List<String> xfFormats = new ArrayList<String>();
        boolean truncated;

        String formatFor(String cellAttrs) {
            int at = parseInt(attr(cellAttrs, "s"), -1);
            return at >= 0 && at < xfFormats.size() ? xfFormats.get(at) : "";
        }
    }

    private static XlsxStyles xlsxStyles(byte[] data) {
        XlsxStyles out = new XlsxStyles();
        if (data == null) return out;
        XmlPart part = xmlPart(data);
        out.truncated = part.truncated;
        String xml = part.text;
        Map<Integer, String> custom = new LinkedHashMap<Integer, String>();
        boolean inCellXfs = false;
        int pos = 0;
        Tag tag;
        while ((tag = nextTag(xml, pos)) != null) {
            pos = tag.end;
            if ("numFmt".equals(tag.name) && !tag.closing) {
                int id = parseInt(attr(tag.attrs, "numFmtId"), -1);
                String code = attr(tag.attrs, "formatCode");
                if (id >= 0 && code != null) custom.put(id, code);
            } else if ("cellXfs".equals(tag.name)) {
                inCellXfs = !tag.closing && !tag.selfClosing;
            } else if (inCellXfs && "xf".equals(tag.name) && !tag.closing
                    && out.xfFormats.size() < 10000) {
                int id = parseInt(attr(tag.attrs, "numFmtId"), 0);
                String code = custom.get(id);
                out.xfFormats.add(code != null ? code : builtinFormat(id));
            }
        }
        return out;
    }

    private static String builtinFormat(int id) {
        switch (id) {
            case 1: return "0";
            case 2: return "0.00";
            case 3: return "#,##0";
            case 4: return "#,##0.00";
            case 9: return "0%";
            case 10: return "0.00%";
            case 11: return "0.00E+00";
            case 14: return "m/d/yyyy";
            case 15: return "d-mmm-yy";
            case 16: return "d-mmm";
            case 17: return "mmm-yy";
            case 18: return "h:mm AM/PM";
            case 19: return "h:mm:ss AM/PM";
            case 20: return "h:mm";
            case 21: return "h:mm:ss";
            case 22: return "m/d/yy h:mm";
            case 37: return "#,##0;(#,##0)";
            case 38: return "#,##0;[Red](#,##0)";
            case 39: return "#,##0.00;(#,##0.00)";
            case 40: return "#,##0.00;[Red](#,##0.00)";
            case 44: return "_(\"$\"* #,##0.00_);_(\"$\"* (#,##0.00);_(\"$\"* \"-\"??_);_(@_)";
            case 45: return "mm:ss";
            case 46: return "[h]:mm:ss";
            case 47: return "mm:ss.0";
            case 48: return "##0.0E+0";
            default: return "";
        }
    }

    /**
     * A numeric cell as its format shows it: a date serial becomes
     * a date, 0.15 under 0.00% becomes 15.00%, money keeps its
     * symbol and grouping. Anything unrecognised stays the raw
     * value -- a plain number needs no dressing up.
     */
    static String formatCellNumber(String raw, String format, boolean date1904) {
        if (raw == null || raw.length() == 0 || format == null
                || format.length() == 0) {
            return raw == null ? "" : raw;
        }
        double value;
        try {
            value = Double.parseDouble(raw);
        } catch (NumberFormatException e) {
            return raw;
        }
        if (Double.isNaN(value) || Double.isInfinite(value)) return raw;
        String code = format;
        // First section only, unless it is the negative section of
        // an accounting format, which the parens check below reads.
        boolean accountingParens = code.contains(";(")
                || code.contains(" (") && code.contains(")");
        String first = code;
        int semi = sectionBreak(code);
        if (semi >= 0) first = code.substring(0, semi);
        String currency = currencySymbol(first);
        boolean elapsed = first.contains("[h]") || first.contains("[H]")
                || first.contains("[m]") || first.contains("[s]");
        String clean = cleanFormat(first).toLowerCase(Locale.US);
        if (clean.contains("%")) {
            int decimals = decimalsIn(clean, clean.indexOf('%'));
            return grouped(value * 100.0, decimals, clean.contains(",")) + "%";
        }
        if (currency != null) {
            int decimals = decimalsIn(clean, clean.length());
            String amount = grouped(Math.abs(value), decimals, true);
            if (value < 0) {
                return accountingParens
                        ? "(" + currency + amount + ")"
                        : "-" + currency + amount;
            }
            return currency + amount;
        }
        if (elapsed) {
            long totalSeconds = Math.round(Math.abs(value) * 86400.0);
            long hours = totalSeconds / 3600;
            long minutes = (totalSeconds % 3600) / 60;
            long seconds = totalSeconds % 60;
            return (value < 0 ? "-" : "") + hours + ":"
                    + two(minutes) + ":" + two(seconds);
        }
        boolean hasDate = clean.contains("y") || clean.contains("d")
                || (clean.contains("m") && (clean.contains("/")
                        || clean.contains("-")));
        boolean hasTime = clean.contains("h") || clean.contains(":m")
                || clean.contains(":s") || clean.contains("am/pm")
                || clean.contains("a/p");
        if ((hasDate || hasTime) && value >= 0) {
            return formatSerial(value, date1904, hasDate, hasTime,
                    clean.contains("s"));
        }
        if (clean.contains("e+") || clean.contains("e-")) {
            int decimals = decimalsIn(clean, clean.indexOf('e'));
            return String.format(Locale.US, "%." + decimals + "E", value);
        }
        if (clean.contains("0") || clean.contains("#")) {
            if (clean.contains("?/")) return raw;   // fractions stay raw
            int decimals = decimalsIn(clean, clean.length());
            boolean grouping = clean.contains(",");
            if (!grouping && decimals == 0 && clean.indexOf('.') < 0) {
                return raw;     // a plain integer format changes nothing
            }
            String out = grouped(Math.abs(value), decimals, grouping);
            if (value < 0) {
                return accountingParens ? "(" + out + ")" : "-" + out;
            }
            return out;
        }
        return raw;
    }

    /** ';' outside quotes/brackets separates format sections. */
    private static int sectionBreak(String code) {
        boolean quoted = false;
        int brackets = 0;
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '"') quoted = !quoted;
            else if (!quoted && c == '[') brackets++;
            else if (!quoted && c == ']') brackets = Math.max(0, brackets - 1);
            else if (!quoted && brackets == 0 && c == ';') return i;
        }
        return -1;
    }

    private static String currencySymbol(String code) {
        int at = code.indexOf("[$");
        if (at >= 0) {
            int end = code.indexOf(']', at);
            String inside = end > at ? code.substring(at + 2, end) : "";
            int dash = inside.indexOf('-');
            String symbol = (dash >= 0 ? inside.substring(0, dash) : inside).trim();
            if (symbol.length() > 0) return symbol;
        }
        // The symbol is usually a quoted literal: "$"#,##0.00.
        for (String symbol : new String[]{"$", "\u20AC", "\u00A3", "\u00A5"}) {
            if (code.contains("\"" + symbol + "\"")
                    || code.contains("\\" + symbol)) return symbol;
        }
        String clean = cleanFormat(code);
        for (String symbol : new String[]{"$", "\u20AC", "\u00A3", "\u00A5"}) {
            if (clean.contains(symbol)) return symbol;
        }
        return null;
    }

    /** Format code with quoted literals, [colour]/[locale] blocks
     *  and backslash escapes removed, so token checks see only the
     *  pattern itself. */
    private static String cleanFormat(String code) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '"') {
                int end = code.indexOf('"', i + 1);
                i = end < 0 ? code.length() : end;
            } else if (c == '[') {
                int end = code.indexOf(']', i + 1);
                i = end < 0 ? code.length() : end;
            } else if (c == '\\' || c == '_' || c == '*') {
                i++;    // escape / pad / fill: the next char is literal
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    private static int decimalsIn(String clean, int before) {
        int dot = clean.indexOf('.');
        if (dot < 0 || dot >= before) return 0;
        int decimals = 0;
        for (int i = dot + 1; i < before && i < clean.length(); i++) {
            char c = clean.charAt(i);
            if (c == '0' || c == '#') decimals++;
            else break;
        }
        return Math.min(decimals, 10);
    }

    private static String grouped(double value, int decimals, boolean grouping) {
        return String.format(Locale.US,
                (grouping ? "%," : "%") + "." + decimals + "f", value);
    }

    private static String two(long value) {
        return value < 10 ? "0" + value : String.valueOf(value);
    }

    /** Excel serial -> ISO date/time, the unambiguous form. The
     *  1900 system keeps its famous fake 29 Feb 1900 (serial 60)
     *  mapped to 28 Feb so serial 61 is 1 Mar as Excel shows it. */
    private static String formatSerial(double serial, boolean date1904,
                                       boolean hasDate, boolean hasTime,
                                       boolean hasSeconds) {
        long days = (long) Math.floor(serial);
        long seconds = Math.round((serial - days) * 86400.0);
        if (seconds >= 86400) { days++; seconds -= 86400; }
        String time = two(seconds / 3600) + ":"
                + two((seconds % 3600) / 60)
                + (hasSeconds || seconds % 60 != 0
                        ? ":" + two(seconds % 60) : "");
        if (!hasDate) return time;
        long unixDays = date1904 ? days - 24107
                : days <= 59 ? days - 25568 : days - 25569;
        int[] ymd = civilFromDays(unixDays);
        String date = String.format(Locale.US, "%04d-%02d-%02d",
                ymd[0], ymd[1], ymd[2]);
        return hasTime ? date + " " + time : date;
    }

    /** Days since 1970-01-01 -> {year, month, day} (Hinnant's
     *  civil-from-days; no timezone anywhere near a spreadsheet). */
    private static int[] civilFromDays(long z) {
        z += 719468;
        long era = (z >= 0 ? z : z - 146096) / 146097;
        long doe = z - era * 146097;
        long yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
        long y = yoe + era * 400;
        long doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
        long mp = (5 * doy + 2) / 153;
        long d = doy - (153 * mp + 2) / 5 + 1;
        long m = mp < 10 ? mp + 3 : mp - 9;
        return new int[]{(int) (y + (m <= 2 ? 1 : 0)), (int) m, (int) d};
    }

    private static int parseInt(String s, int fallback) {
        try { return s == null ? fallback : Integer.parseInt(s.trim()); }
        catch (Exception e) { return fallback; }
    }

    private static int columnOf(String letters) {
        int column = 0;
        for (int i = 0; i < letters.length(); i++) {
            column = column * 26 + (letters.charAt(i) - 'A' + 1);
            if (column > 100000) return 100000;
        }
        return Math.max(0, column - 1);
    }

    private static String oneLine(String s) {
        return s.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ').trim();
    }

    /** OpenDocument: paragraphs, headings, lists and table cells.
     *  Tracked deletions are not the document the user sees. */
    static String openDocumentText(String xml, Budget budget) {
        StringBuilder out = new StringBuilder();
        boolean inBody = xml.indexOf("<office:body") < 0;
        int tracked = 0;
        int pos = 0;
        while (pos < xml.length() && budget.left > 0) {
            Tag tag = nextTag(xml, pos);
            int textEnd = tag == null ? xml.length() : tag.start;
            if (inBody && tracked == 0 && textEnd > pos) {
                if (!budget.append(out, unescapeXml(xml.substring(pos, textEnd)))) break;
            }
            if (tag == null) break;
            pos = tag.end;
            if (tag.cdata != null) {
                if (inBody && tracked == 0) {
                    if (!budget.append(out, tag.cdata)) break;
                }
                continue;
            }
            if (!inBody) {
                if ("office:body".equals(tag.name) && !tag.closing) inBody = true;
                continue;
            }
            if ("text:tracked-changes".equals(tag.name) && !tag.selfClosing) {
                tracked = Math.max(0, tracked + (tag.closing ? -1 : 1));
                continue;
            }
            if (tracked > 0) continue;
            String name = tag.name;
            if ("text:s".equals(name) && !tag.closing) budget.append(out, ' ');
            else if ("text:tab".equals(name) && !tag.closing) budget.append(out, '\t');
            else if ("text:line-break".equals(name) && !tag.closing) budget.append(out, '\n');
            else if (("text:p".equals(name) || "text:h".equals(name)) && tag.closing) budget.append(out, "\n\n");
            else if ("table:table-cell".equals(name) && tag.closing) { trimNewlines(out); budget.append(out, '\t'); }
            else if ("table:table-row".equals(name) && tag.closing) { trimNewlines(out); budget.append(out, '\n'); }
        }
        return out.toString();
    }

    // ------------------------------------------------------------------
    // RTF

    /**
     * RTF, the readable subset: words, paragraphs, tabs, unicode and
     * hex escapes in the document's own codepage (batch 7:
     * \ansicpg1251 Cyrillic and \ansicpg932 Japanese used to come
     * out as windows-1252 soup), font-table charsets, embedded
     * objects' visible result without their objdata, \bin binary
     * skipped by count, and every other destination group skipped
     * whole.
     */
    static String rtfText(String s, Budget budget) {
        StringBuilder out = new StringBuilder();
        ByteArrayOutputStream pendingBytes = new ByteArrayOutputStream();
        Charset documentCharset = Charset.forName("windows-1252");
        Charset currentCharset = documentCharset;
        java.util.Map<Integer, Charset> fontCharsets =
                new java.util.HashMap<Integer, Charset>();
        int depth = 0;
        int skipDepth = -1;
        int fontTblDepth = -1;
        int pendingFont = -1;
        int unicodeSkip = 1;
        /* Group state: the unicode-skip count and the current font are scoped to the
           group that set them. */
        java.util.List<int[]> groupState = new ArrayList<int[]>();
        java.util.List<Charset> groupCharsets = new ArrayList<Charset>();
        int i = 0;
        while (i < s.length() && out.length() < MAX_TEXT_CHARS) {
            char c = s.charAt(i);
            if (c == '{') {
                flushRtfBytes(out, pendingBytes, currentCharset);
                if (groupState.size() < 10000) {
                    groupState.add(new int[]{unicodeSkip});
                    groupCharsets.add(currentCharset);
                }
                depth++;
                i++;
                continue;
            }
            if (c == '}') {
                flushRtfBytes(out, pendingBytes, currentCharset);
                if (skipDepth == depth) skipDepth = -1;
                if (fontTblDepth == depth) fontTblDepth = -1;
                depth = Math.max(0, depth - 1);
                if (!groupState.isEmpty()) {
                    unicodeSkip = groupState.remove(
                            groupState.size() - 1)[0];
                    currentCharset = groupCharsets.remove(
                            groupCharsets.size() - 1);
                }
                i++;
                continue;
            }
            if (c == '\\') {
                i++;
                if (i >= s.length()) break;
                char next = s.charAt(i);
                if (next == '\'') {
                    if (i + 2 < s.length() && skipDepth < 0
                            && fontTblDepth < 0) {
                        try {
                            int b = Integer.parseInt(
                                    s.substring(i + 1, i + 3), 16);
                            pendingBytes.write(b);
                            if (pendingBytes.size() > 8192) {
                                flushRtfBytes(out, pendingBytes,
                                        currentCharset);
                            }
                        } catch (Exception ignored) { }
                    }
                    i += 3;
                    continue;
                }
                flushRtfBytes(out, pendingBytes, currentCharset);
                if (next == '\\' || next == '{' || next == '}') {
                    if (skipDepth < 0 && fontTblDepth < 0) out.append(next);
                    i++;
                    continue;
                }
                if (next == '*') {
                    if (skipDepth < 0 && fontTblDepth < 0 && depth > 0) {
                        skipDepth = depth;  // an ignorable destination
                    }
                    i++;
                    continue;
                }
                if (next == '~') {
                    if (skipDepth < 0 && fontTblDepth < 0) out.append(' ');
                    i++;
                    continue;
                }
                if (next == '_') {
                    if (skipDepth < 0 && fontTblDepth < 0) out.append('-');
                    i++;
                    continue;
                }
                if (next == '|') {
                    if (skipDepth < 0 && fontTblDepth < 0) out.append('|');
                    i++;
                    continue;
                }
                if (next == '-' || next == ':') {
                    i++;    // optional hyphen / subentry separator
                    continue;
                }
                if (next == '\n' || next == '\r') {
                    /* Backslash-newline is \par in RTF. */
                    if (skipDepth < 0 && fontTblDepth < 0) {
                        out.append("\n\n");
                    }
                    i++;
                    if (next == '\r' && i < s.length()
                            && s.charAt(i) == '\n') i++;
                    continue;
                }
                int start = i;
                while (i < s.length() && Character.isLetter(s.charAt(i))) {
                    i++;
                }
                String word = s.substring(start, i);
                int numStart = i;
                if (i < s.length() && (s.charAt(i) == '-'
                        || Character.isDigit(s.charAt(i)))) {
                    i++;
                    while (i < s.length()
                            && Character.isDigit(s.charAt(i))) i++;
                }
                int value = 0;
                boolean hasValue = i > numStart;
                if (hasValue) {
                    try {
                        value = Integer.parseInt(s.substring(numStart, i));
                    } catch (NumberFormatException ignored) { }
                }
                if (i < s.length() && s.charAt(i) == ' ') {
                    i++;                        // one delimiter space
                }
                if ("bin".equals(word) && hasValue) {
                    /* Binary data follows, braces and all: skip it
                       by count, never parse it (batch 7). */
                    i = Math.min(s.length(), i + Math.max(0, value));
                    continue;
                }
                if (fontTblDepth >= 0) {
                    /* The font table is read, not skipped: which
                       charset each \fN speaks decides how its
                       \'xx bytes decode in the body. */
                    if ("f".equals(word) && hasValue) {
                        pendingFont = value;
                    } else if ("fcharset".equals(word) && hasValue
                            && pendingFont >= 0) {
                        Charset cs = charsetForFontCharset(value);
                        if (cs != null) fontCharsets.put(pendingFont, cs);
                    } else if ("cpg".equals(word) && hasValue
                            && pendingFont >= 0) {
                        fontCharsets.put(pendingFont,
                                charsetForCodepage(value));
                    }
                    continue;
                }
                if (skipDepth >= 0) continue;
                if ("fonttbl".equals(word)) {
                    fontTblDepth = depth;
                } else if (isRtfDestination(word)) {
                    if (depth > 0) skipDepth = depth;
                } else if ("ansicpg".equals(word) && hasValue) {
                    documentCharset = charsetForCodepage(value);
                    currentCharset = documentCharset;
                } else if ("cpg".equals(word) && hasValue) {
                    currentCharset = charsetForCodepage(value);
                } else if ("mac".equals(word)) {
                    documentCharset = charsetNamed("MacRoman",
                            "x-MacRoman");
                    currentCharset = documentCharset;
                } else if ("pc".equals(word)) {
                    documentCharset = charsetForCodepage(437);
                    currentCharset = documentCharset;
                } else if ("pca".equals(word)) {
                    documentCharset = charsetForCodepage(850);
                    currentCharset = documentCharset;
                } else if ("f".equals(word) && hasValue) {
                    Charset cs = fontCharsets.get(value);
                    currentCharset = cs != null ? cs : documentCharset;
                } else if ("par".equals(word) || "sect".equals(word)
                        || "page".equals(word)) {
                    out.append("\n\n");
                } else if ("line".equals(word) || "row".equals(word)
                        || "nestrow".equals(word)
                        || "column".equals(word)) {
                    out.append('\n');
                } else if ("tab".equals(word) || "cell".equals(word)
                        || "nestcell".equals(word)) {
                    out.append('\t');
                } else if ("uc".equals(word) && hasValue) {
                    unicodeSkip = Math.max(0, Math.min(16, value));
                } else if ("u".equals(word) && hasValue) {
                    int code = value < 0 ? value + 65536 : value;
                    if (code > 0 && code <= 0xFFFF) {
                        out.append((char) code);
                    }
                    // The fallback characters that follow are the same
                    // letter again in the old encoding.
                    for (int k = 0; k < unicodeSkip && i < s.length(); k++) {
                        if (s.startsWith("\\'", i)) {
                            i += 4;
                        } else if (s.charAt(i) != '{' && s.charAt(i) != '}'
                                && s.charAt(i) != '\\') {
                            i++;
                        } else {
                            break;
                        }
                    }
                } else if ("bullet".equals(word)) {
                    out.append("- ");
                } else if ("endash".equals(word)) {
                    out.append('\u2013');
                } else if ("emdash".equals(word)) {
                    out.append('\u2014');
                } else if ("lquote".equals(word)) {
                    out.append('\u2018');
                } else if ("rquote".equals(word)) {
                    out.append('\u2019');
                } else if ("ldblquote".equals(word)) {
                    out.append('\u201C');
                } else if ("rdblquote".equals(word)) {
                    out.append('\u201D');
                } else if ("ellipsis".equals(word)) {
                    out.append('\u2026');
                } else if ("enspace".equals(word)
                        || "emspace".equals(word)
                        || "qmspace".equals(word)) {
                    out.append(' ');
                }
                continue;
            }
            if (skipDepth < 0 && fontTblDepth < 0) {
                if (c >= 0x80) {
                    /* A raw byte in the document codepage, decoded
                       with its neighbours so double-byte characters
                       stay one character. */
                    pendingBytes.write(c & 0xFF);
                    if (pendingBytes.size() > 8192) {
                        flushRtfBytes(out, pendingBytes, currentCharset);
                    }
                } else if (c != '\r' && c != '\n') {
                    flushRtfBytes(out, pendingBytes, currentCharset);
                    out.append(c);
                }
            }
            i++;
        }
        flushRtfBytes(out, pendingBytes, currentCharset);
        if (out.length() >= MAX_TEXT_CHARS) budget.truncated = true;
        return out.toString();
    }

    private static void flushRtfBytes(StringBuilder out,
                                      ByteArrayOutputStream pending,
                                      Charset charset) {
        if (pending.size() == 0) return;
        out.append(new String(pending.toByteArray(), charset));
        pending.reset();
    }

    private static Charset charsetNamed(String... names) {
        for (String name : names) {
            try {
                return Charset.forName(name);
            } catch (Exception ignored) { }
        }
        return Charset.forName("windows-1252");
    }

    /** A Windows codepage number as a charset, 1252 when unknown. */
    private static Charset charsetForCodepage(int codepage) {
        switch (codepage) {
            case 932: return charsetNamed("Shift_JIS", "windows-31j");
            case 936: return charsetNamed("GBK");
            case 949: return charsetNamed("EUC-KR", "windows-949");
            case 950: return charsetNamed("Big5");
            case 10000: return charsetNamed("MacRoman", "x-MacRoman");
            case 20866: return charsetNamed("KOI8-R");
            case 21866: return charsetNamed("KOI8-U");
            case 28591: return charsetNamed("ISO-8859-1");
            case 28592: return charsetNamed("ISO-8859-2");
            case 28595: return charsetNamed("ISO-8859-5");
            case 28597: return charsetNamed("ISO-8859-7");
            case 28599: return charsetNamed("ISO-8859-9");
            case 28605: return charsetNamed("ISO-8859-15");
            case 65001: return Charset.forName("UTF-8");
            default:
                if (codepage >= 1250 && codepage <= 1258) {
                    return charsetNamed("windows-" + codepage);
                }
                if (codepage == 874) return charsetNamed("windows-874");
                if (codepage >= 437 && codepage <= 950) {
                    return charsetNamed("IBM" + codepage);
                }
                return Charset.forName("windows-1252");
        }
    }

    /** A font-table \fcharset value as a charset, or null. */
    private static Charset charsetForFontCharset(int charset) {
        switch (charset) {
            case 0: return Charset.forName("windows-1252");
            case 77: return charsetNamed("MacRoman", "x-MacRoman");
            case 128: return charsetNamed("Shift_JIS", "windows-31j");
            case 129: return charsetNamed("EUC-KR", "windows-949");
            case 134: return charsetNamed("GBK");
            case 136: return charsetNamed("Big5");
            case 161: return charsetNamed("windows-1253");
            case 162: return charsetNamed("windows-1254");
            case 163: return charsetNamed("windows-1258");
            case 177: return charsetNamed("windows-1255");
            case 178: return charsetNamed("windows-1256");
            case 186: return charsetNamed("windows-1257");
            case 204: return charsetNamed("windows-1251");
            case 222: return charsetNamed("windows-874");
            case 238: return charsetNamed("windows-1250");
            case 255: return charsetForCodepage(437);
            default: return null;
        }
    }

    private static boolean isRtfDestination(String word) {
        /* "object" is deliberately not here: an embedded object's
           \result is what the reader sees, and only its objdata
           (and class/name) are machinery (batch 7). */
        return " colortbl stylesheet info pict header footer "
                .concat("headerl headerr headerf footerl footerr footerf footnote ")
                .concat("annotation fldinst datafield generator thead ")
                .concat("listtable listoverridetable rsidtbl mmathPr wgrffmtfilter ")
                .concat("datastore themedata colorschememapping latentstyles ")
                .concat("objdata objclass objname objtime filetbl revtbl ")
                .concat("pgptbl xmlnstbl bkmkstart bkmkend formfield ")
                .concat("shpinst tc xe atnauthor atnid ")
                .contains(" " + word + " ") && word.length() > 0;
    }

    private static String tidy(String text) {
        return cleanExtracted(text)
                .replace("\r\n", "\n").replace('\r', '\n')
                .replace("\u00A0", " ")
                .replaceAll("[ \\t]+\\n", "\n")
                .replaceAll("\\n{3,}", "\n\n")
                .trim();
    }
}
