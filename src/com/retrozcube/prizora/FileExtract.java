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
        r.text = cap(text.replace("\r\n", "\n").replace('\r', '\n'), r);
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
        if (data.length >= 3 && (data[0] & 0xFF) == 0xEF
                && (data[1] & 0xFF) == 0xBB && (data[2] & 0xFF) == 0xBF) {
            return new String(data, 3, data.length - 3, Charset.forName("UTF-8"));
        }
        if (data.length >= 2 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xFE) {
            return new String(data, Charset.forName("UTF-16LE")).replace("\uFEFF", "");
        }
        if (data.length >= 2 && (data[0] & 0xFF) == 0xFE && (data[1] & 0xFF) == 0xFF) {
            return new String(data, Charset.forName("UTF-16BE")).replace("\uFEFF", "");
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
                String name = entry.getName() == null ? "" : entry.getName();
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

    private static final class SheetInfo {
        String name = "";
        String state = "visible";
        String target = "";
    }

    private static Result fromZip(String ext, byte[] data) {
        ZipData zip = unzip(data);
        Map<String, byte[]> files = zip.files;
        Budget budget = new Budget(MAX_TEXT_CHARS);
        if (files.containsKey("word/document.xml")) {
            Result r = new Result();
            r.kind = "docx";
            StringBuilder text = new StringBuilder();
            budget.append(text, officeText(xml(files.get("word/document.xml")), "w", budget));
            for (String extra : new String[]{"word/footnotes.xml", "word/endnotes.xml"}) {
                if (files.containsKey(extra) && budget.left > 0) {
                    String notes = officeText(xml(files.get(extra)), "w", budget).trim();
                    if (notes.length() > 0) {
                        budget.append(text, "\n\n[Notes]\n");
                        budget.append(text, notes);
                    }
                }
            }
            r.text = tidy(text.toString());
            r.truncated = zip.truncated || budget.truncated;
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
                String slideXml = xml(files.get(slides.get(i)));
                if (isHiddenSlide(slideXml)) continue;
                shown++;
                if (text.length() > 0) budget.append(text, "\n\n");
                budget.append(text, "[Slide " + shown + "]\n");
                String slide = officeText(slideXml, "a", budget).trim();
                budget.append(text, slide.length() == 0 ? "[no text on this slide]" : slide);
            }
            r.pages = shown;
            r.text = tidy(text.toString());
            r.truncated = zip.truncated || budget.truncated;
            return r;
        }
        if (!sheets.isEmpty()) {
            Result r = new Result();
            r.kind = "xlsx";
            SharedStrings shared = sharedStrings(files.get("xl/sharedStrings.xml"));
            List<SheetInfo> infos = sheetInfos(files);
            StringBuilder text = new StringBuilder();
            int shown = 0;
            if (!infos.isEmpty()) {
                for (SheetInfo info : infos) {
                    if (budget.left <= 0) break;
                    if (!"visible".equals(info.state)) continue;
                    byte[] sheet = files.get(info.target);
                    if (sheet == null) continue;
                    shown++;
                    if (text.length() > 0) budget.append(text, "\n\n");
                    budget.append(text, "[Sheet: " + info.name + "]\n");
                    budget.append(text, sheetText(xml(sheet), shared.values, budget));
                }
            } else {
                Collections.sort(sheets, BY_NUMBER);
                for (int i = 0; i < sheets.size() && budget.left > 0; i++) {
                    shown++;
                    if (text.length() > 0) budget.append(text, "\n\n");
                    budget.append(text, "[Sheet: " + (i + 1) + "]\n");
                    budget.append(text, sheetText(xml(files.get(sheets.get(i))), shared.values, budget));
                }
            }
            r.pages = shown;
            r.text = tidy(text.toString());
            r.truncated = zip.truncated || budget.truncated || shared.truncated;
            return r.text.trim().length() == 0
                    ? fail("That spreadsheet came out empty.") : r;
        }
        if (files.containsKey("content.xml")) {
            Result r = new Result();
            r.kind = "odt";
            r.text = tidy(openDocumentText(xml(files.get("content.xml")), budget));
            r.truncated = zip.truncated || budget.truncated;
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

    private static String xml(byte[] data) {
        if (data == null) {
            return "";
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
        return text == null ? new String(data, Charset.forName("UTF-8")) : text;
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
            if (semi < 0 || semi - amp > 12) {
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
            int v = Integer.parseInt(digits, radix);
            return v > 0 && v <= 0x10FFFF ? new String(Character.toChars(v)) : "";
        } catch (NumberFormatException e) {
            return "";
        }
    }

    /** A linear XML tag scanner. Regexes over hostile XML can be
     *  made quadratic with repeated unclosed tags; this walks each
     *  character once, caps one tag, and treats a '<' with no '>'
     *  before the next '<' as damaged text to skip past. */
    private static final class Tag {
        String name = "";
        String attrs = "";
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
            int gt = xml.indexOf('>', lt + 1);
            int nextLt = xml.indexOf('<', lt + 1);
            if (gt < 0 || gt - lt > 16384 || (nextLt >= 0 && nextLt < gt)) {
                at = lt + 1;
                continue;
            }
            Tag tag = new Tag();
            tag.start = lt;
            tag.end = gt + 1;
            int i = lt + 1;
            if (i < gt && xml.charAt(i) == '/') { tag.closing = true; i++; }
            if (i < gt && (xml.charAt(i) == '!' || xml.charAt(i) == '?')) {
                tag.name = "!";
                tag.attrs = xml.substring(i, gt);
                return tag;
            }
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

    private static String attr(String attrs, String name) {
        if (attrs == null) return null;
        String[] needles = {name + "=\"", name + "='"};
        for (String needle : needles) {
            int at = 0;
            while ((at = attrs.indexOf(needle, at)) >= 0) {
                if (at == 0 || Character.isWhitespace(attrs.charAt(at - 1))) {
                    int start = at + needle.length();
                    int end = attrs.indexOf(needle.charAt(needle.length() - 1), start);
                    return end < 0 ? "" : unescapeXml(attrs.substring(start, end));
                }
                at += needle.length();
            }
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
        int pos = 0;
        while (pos < xml.length() && budget.left > 0) {
            Tag tag = nextTag(xml, pos);
            int textEnd = tag == null ? xml.length() : tag.start;
            if (inText && deleted == 0 && fallback == 0 && textEnd > pos) {
                if (!budget.append(out, unescapeXml(xml.substring(pos, textEnd)))) break;
            }
            if (tag == null) break;
            pos = tag.end;
            String name = tag.name;
            String local = name.startsWith(ns + ":") ? name.substring(ns.length() + 1) : null;
            if ("mc:Fallback".equals(name)) {
                if (!tag.selfClosing) fallback = Math.max(0, fallback + (tag.closing ? -1 : 1));
                continue;
            }
            if (local == null) continue;
            if ("del".equals(local) || "instrText".equals(local)) {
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
        String xml = xml(data);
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

    private static List<SheetInfo> sheetInfos(Map<String, byte[]> files) {
        List<SheetInfo> out = new ArrayList<SheetInfo>();
        byte[] workbook = files.get("xl/workbook.xml");
        if (workbook == null) return out;
        Map<String, String> rels = new LinkedHashMap<String, String>();
        byte[] relData = files.get("xl/_rels/workbook.xml.rels");
        if (relData != null) {
            String relXml = xml(relData);
            int pos = 0;
            Tag tag;
            while ((tag = nextTag(relXml, pos)) != null) {
                pos = tag.end;
                if ("Relationship".equals(tag.name)) {
                    String id = attr(tag.attrs, "Id");
                    String target = attr(tag.attrs, "Target");
                    if (id != null && target != null) {
                        if (target.startsWith("/")) target = target.substring(1);
                        else if (!target.startsWith("xl/")) target = "xl/" + target;
                        rels.put(id, target.replace("/./", "/"));
                    }
                }
            }
        }
        String xml = xml(workbook);
        int pos = 0;
        Tag tag;
        while ((tag = nextTag(xml, pos)) != null && out.size() < 1000) {
            pos = tag.end;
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
        return out;
    }

    /**
     * One sheet as tab-separated rows, through the shared output
     * budget: a tiny file repeating one huge shared string stops at
     * the stored-text cap instead of expanding without bound.
     */
    static String sheetText(String xml, List<String> shared, Budget budget) {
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
            }
            if (tag == null) break;
            pos = tag.end;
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
                    finishCell(cells, cellAttrs, "", "", hiddenCols);
                    cellAttrs = null;
                    cellText = null;
                }
            } else if ("c".equals(tag.name) && tag.closing && cells != null && cellAttrs != null) {
                finishCell(cells, cellAttrs, cellText == null ? "" : cellText.toString(),
                        valueKind, hiddenCols, shared);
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
                                   String valueKind, java.util.Set<Integer> hiddenCols) {
        finishCell(cells, attrs, raw, valueKind, hiddenCols, null);
    }

    private static void finishCell(List<String> cells, String attrs, String raw,
                                   String valueKind, java.util.Set<Integer> hiddenCols,
                                   List<String> shared) {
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
        }
        value = oneLine(value);
        if (column < cells.size()) cells.set(column, value);
        else cells.add(value);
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
     * hex escapes, with font tables, stylesheets, pictures and every
     * other destination group skipped whole.
     */
    static String rtfText(String s, Budget budget) {
        StringBuilder out = new StringBuilder();
        int depth = 0;
        int skipDepth = -1;
        int unicodeSkip = 1;
        int i = 0;
        while (i < s.length() && out.length() < MAX_TEXT_CHARS) {
            char c = s.charAt(i);
            if (c == '{') {
                depth++;
                i++;
                continue;
            }
            if (c == '}') {
                if (skipDepth == depth) {
                    skipDepth = -1;
                }
                depth = Math.max(0, depth - 1);
                i++;
                continue;
            }
            if (c == '\\') {
                i++;
                if (i >= s.length()) {
                    break;
                }
                char next = s.charAt(i);
                if (next == '\'') {
                    if (i + 2 < s.length() && skipDepth < 0) {
                        try {
                            int b = Integer.parseInt(s.substring(i + 1, i + 3), 16);
                            out.append(new String(new byte[]{(byte) b},
                                    Charset.forName("windows-1252")));
                        } catch (Exception ignored) { }
                    }
                    i += 3;
                    continue;
                }
                if (next == '\\' || next == '{' || next == '}') {
                    if (skipDepth < 0) {
                        out.append(next);
                    }
                    i++;
                    continue;
                }
                if (next == '*') {
                    if (skipDepth < 0) {
                        skipDepth = depth;      // an ignorable destination
                    }
                    i++;
                    continue;
                }
                if (next == '~') {
                    if (skipDepth < 0) {
                        out.append(' ');
                    }
                    i++;
                    continue;
                }
                if (next == '-' || next == '_') {
                    i++;
                    continue;
                }
                int start = i;
                while (i < s.length() && Character.isLetter(s.charAt(i))) {
                    i++;
                }
                String word = s.substring(start, i);
                int numStart = i;
                if (i < s.length() && (s.charAt(i) == '-' || Character.isDigit(s.charAt(i)))) {
                    i++;
                    while (i < s.length() && Character.isDigit(s.charAt(i))) {
                        i++;
                    }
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
                if (skipDepth >= 0) {
                    continue;
                }
                if (isRtfDestination(word)) {
                    skipDepth = depth;
                } else if ("par".equals(word) || "sect".equals(word)
                        || "page".equals(word)) {
                    out.append("\n\n");
                } else if ("line".equals(word) || "row".equals(word)) {
                    out.append('\n');
                } else if ("tab".equals(word) || "cell".equals(word)) {
                    out.append('\t');
                } else if ("uc".equals(word) && hasValue) {
                    unicodeSkip = Math.max(0, value);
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
                }
                continue;
            }
            if (skipDepth < 0 && c != '\r' && c != '\n') {
                out.append(c);
            }
            i++;
        }
        if (out.length() >= MAX_TEXT_CHARS) budget.truncated = true;
        return out.toString();
    }

    private static boolean isRtfDestination(String word) {
        return " fonttbl colortbl stylesheet info pict object header footer "
                .concat("headerl headerr headerf footerl footerr footerf footnote ")
                .concat("annotation fldinst datafield generator thead ")
                .concat("listtable listoverridetable rsidtbl mmathPr wgrffmtfilter ")
                .concat("datastore themedata colorschememapping latentstyles ")
                .contains(" " + word + " ") && word.length() > 0;
    }

    private static String tidy(String text) {
        return text.replace("\r\n", "\n").replace('\r', '\n')
                .replace("\u00A0", " ")
                .replaceAll("[ \\t]+\\n", "\n")
                .replaceAll("\\n{3,}", "\n\n")
                .trim();
    }
}
