package com.retrozcube.prizora;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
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
        if (mime != null && mime.toLowerCase(Locale.US).startsWith("image/")
                && !mime.toLowerCase(Locale.US).contains("svg")) {
            return true;
        }
        if (data == null || data.length < 12) {
            return false;
        }
        // JPEG, PNG, GIF, WebP, BMP, HEIC-ish -- by magic, not by name.
        if ((data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8) {
            return true;
        }
        if ((data[0] & 0xFF) == 0x89 && data[1] == 'P' && data[2] == 'N' && data[3] == 'G') {
            return true;
        }
        String head = new String(data, 0, Math.min(12, data.length),
                Charset.forName("ISO-8859-1"));
        return head.startsWith("GIF8") || head.startsWith("BM")
                || (head.startsWith("RIFF") && head.substring(8).startsWith("WEBP"))
                || head.substring(4).startsWith("ftypheic")
                || head.substring(4).startsWith("ftypheix")
                || head.substring(4).startsWith("ftypmif1")
                || head.substring(4).startsWith("ftypavif");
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
            r.text = cap(rtfText(new String(data, Charset.forName("ISO-8859-1"))), r);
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
        String text = decodeText(data);
        if (text == null) {
            return fail("That file looks like binary -- a program, an archive or something else "
                    + "without readable text. PDFs, Word/PowerPoint/Excel documents, text, code, "
                    + "CSV, JSON and photos work.");
        }
        Result r = new Result();
        r.kind = "text";
        r.text = cap(text.replace("\r\n", "\n").replace('\r', '\n'), r);
        if (r.text.trim().length() == 0) {
            return fail("That file has no text in it.");
        }
        return r;
    }

    private static String cap(String text, Result r) {
        if (text.length() > MAX_TEXT_CHARS) {
            r.truncated = true;
            return text.substring(0, MAX_TEXT_CHARS);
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

    private static Map<String, byte[]> unzip(byte[] data) {
        Map<String, byte[]> out = new LinkedHashMap<String, byte[]>();
        long total = 0;
        ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(data));
        try {
            ZipEntry entry;
            byte[] buffer = new byte[16384];
            while ((entry = zip.getNextEntry()) != null && out.size() < 4000) {
                String name = entry.getName() == null ? "" : entry.getName();
                // Only the XML we read; pictures and fonts in a document
                // are not text, and skipping them is also the zip-bomb cap.
                boolean wanted = name.endsWith(".xml") || name.endsWith(".rels")
                        || "mimetype".equals(name);
                if (!wanted || entry.isDirectory()) {
                    continue;
                }
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                int n;
                while ((n = zip.read(buffer)) > 0) {
                    bytes.write(buffer, 0, n);
                    if (bytes.size() > MAX_ZIP_ENTRY) {
                        break;
                    }
                }
                total += bytes.size();
                if (total > MAX_ZIP_TOTAL) {
                    break;
                }
                out.put(name, bytes.toByteArray());
            }
        } catch (Exception ignored) {
            // Whatever came out before the damage is still worth trying.
        } finally {
            try { zip.close(); } catch (Exception ignored) { }
        }
        return out;
    }

    private static Result fromZip(String ext, byte[] data) {
        Map<String, byte[]> files = unzip(data);
        if (files.containsKey("word/document.xml")) {
            Result r = new Result();
            r.kind = "docx";
            StringBuilder text = new StringBuilder(
                    officeText(xml(files.get("word/document.xml")), "w"));
            // Footnotes and endnotes are part of the document; headers
            // and footers are the same line forty times, so they stay out.
            for (String extra : new String[]{"word/footnotes.xml", "word/endnotes.xml"}) {
                if (files.containsKey(extra)) {
                    String notes = officeText(xml(files.get(extra)), "w").trim();
                    if (notes.length() > 0) {
                        text.append("\n\n[Notes]\n").append(notes);
                    }
                }
            }
            r.text = cap(tidy(text.toString()), r);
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
            r.pages = slides.size();
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < slides.size(); i++) {
                if (text.length() > 0) {
                    text.append("\n\n");
                }
                text.append("[Slide ").append(i + 1).append("]\n");
                String slide = officeText(xml(files.get(slides.get(i))), "a").trim();
                text.append(slide.length() == 0 ? "[no text on this slide]" : slide);
            }
            r.text = cap(tidy(text.toString()), r);
            return r;
        }
        if (!sheets.isEmpty()) {
            Collections.sort(sheets, BY_NUMBER);
            Result r = new Result();
            r.kind = "xlsx";
            r.pages = sheets.size();
            List<String> shared = sharedStrings(files.get("xl/sharedStrings.xml"));
            List<String> names = sheetNames(files.get("xl/workbook.xml"));
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < sheets.size(); i++) {
                if (text.length() > 0) {
                    text.append("\n\n");
                }
                text.append("[Sheet: ")
                        .append(i < names.size() ? names.get(i) : String.valueOf(i + 1))
                        .append("]\n");
                text.append(sheetText(xml(files.get(sheets.get(i))), shared));
            }
            r.text = cap(tidy(text.toString()), r);
            return r.text.trim().length() == 0
                    ? fail("That spreadsheet came out empty.") : r;
        }
        if (files.containsKey("content.xml")) {
            Result r = new Result();
            r.kind = "odt";
            r.text = cap(tidy(openDocumentText(xml(files.get("content.xml")))), r);
            return r.text.trim().length() == 0
                    ? fail("No readable text came out of that document.") : r;
        }
        if ("epub".equals(ext)) {
            return fail("Prizora can't read ebooks (.epub) yet. A PDF or text copy of the part you need works.");
        }
        return fail("That's an archive, and Prizora doesn't open archives. "
                + "Unzip it and attach the document inside -- PDFs, Word, PowerPoint, Excel and text all work.");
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
        String text = decodeText(data);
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

    /**
     * Word and PowerPoint text: runs inside paragraphs, tabs between
     * table cells, a blank line between paragraphs. Walked by hand --
     * a real XML parser on a file from another app is a way to be told
     * to fetch things, and all we need is tags and the words between.
     */
    static String officeText(String xml, String ns) {
        StringBuilder out = new StringBuilder();
        Matcher m = Pattern.compile(
                "<(/?)" + ns + ":(t|p|tab|br|cr|tc|tr|tbl|tblGrid|del|instrText)"
                        + "(?:\\s[^>]*)?(/?)>|([^<]+)")
                .matcher(xml);
        boolean inText = false;
        int deleted = 0;
        while (m.find()) {
            if (m.group(4) != null) {
                if (inText && deleted == 0) {
                    out.append(unescapeXml(m.group(4)));
                }
                continue;
            }
            boolean closing = "/".equals(m.group(1));
            boolean selfClosing = "/".equals(m.group(3));
            String tag = m.group(2);
            if ("del".equals(tag) || "instrText".equals(tag)) {
                // Tracked deletions and field codes are not the document.
                if (!selfClosing) {
                    deleted = Math.max(0, deleted + (closing ? -1 : 1));
                }
            } else if ("t".equals(tag)) {
                inText = !closing && !selfClosing;
            } else if ("tab".equals(tag) && !closing) {
                out.append('\t');
            } else if (("br".equals(tag) || "cr".equals(tag)) && !closing) {
                out.append('\n');
            } else if ("p".equals(tag) && closing) {
                out.append("\n\n");
            } else if ("tc".equals(tag) && closing) {
                trimNewlines(out);
                out.append('\t');
            } else if ("tr".equals(tag) && closing) {
                trimNewlines(out);
                out.append('\n');
            } else if ("tbl".equals(tag) && closing) {
                out.append('\n');
            }
        }
        return out.toString();
    }

    private static void trimNewlines(StringBuilder out) {
        while (out.length() > 0) {
            char c = out.charAt(out.length() - 1);
            if (c == '\n' || c == '\t' || c == ' ') {
                out.deleteCharAt(out.length() - 1);
            } else {
                return;
            }
        }
    }

    private static List<String> sharedStrings(byte[] data) {
        List<String> out = new ArrayList<String>();
        if (data == null) {
            return out;
        }
        Matcher items = Pattern.compile("<si(?:\\s[^>]*)?>([\\s\\S]*?)</si>")
                .matcher(xml(data));
        while (items.find() && out.size() < 500000) {
            StringBuilder text = new StringBuilder();
            Matcher runs = Pattern.compile("<t(?:\\s[^>]*)?>([^<]*)</t>")
                    .matcher(items.group(1));
            while (runs.find()) {
                text.append(unescapeXml(runs.group(1)));
            }
            out.add(text.toString());
        }
        return out;
    }

    private static List<String> sheetNames(byte[] data) {
        List<String> out = new ArrayList<String>();
        if (data == null) {
            return out;
        }
        Matcher m = Pattern.compile("<sheet\\s[^>]*name=\"([^\"]*)\"").matcher(xml(data));
        while (m.find()) {
            out.add(unescapeXml(m.group(1)));
        }
        return out;
    }

    /**
     * One sheet as tab-separated rows: shared and inline strings, and
     * the value a formula last calculated (the file keeps it; Prizora
     * does not pretend to be a spreadsheet). Empty cells between full
     * ones keep their column, from the cell reference.
     */
    static String sheetText(String xml, List<String> shared) {
        StringBuilder out = new StringBuilder();
        Matcher rows = Pattern.compile("<row(?:\\s[^>]*)?>([\\s\\S]*?)</row>").matcher(xml);
        int rowCount = 0;
        while (rows.find() && rowCount++ < 100000) {
            List<String> cells = new ArrayList<String>();
            Matcher m = Pattern.compile(
                    "<c\\s([^>]*?)(?:/>|>([\\s\\S]*?)</c>)").matcher(rows.group(1));
            while (m.find()) {
                String attrs = m.group(1) == null ? "" : m.group(1);
                String body = m.group(2) == null ? "" : m.group(2);
                Matcher ref = Pattern.compile("r=\"([A-Z]+)\\d+\"").matcher(attrs);
                int column = ref.find() ? columnOf(ref.group(1)) : cells.size();
                while (cells.size() < Math.min(column, 512)) {
                    cells.add("");
                }
                Matcher type = Pattern.compile("t=\"([^\"]+)\"").matcher(attrs);
                String kind = type.find() ? type.group(1) : "";
                String value = "";
                Matcher inline = Pattern.compile("<t(?:\\s[^>]*)?>([^<]*)</t>").matcher(body);
                Matcher plain = Pattern.compile("<v>([^<]*)</v>").matcher(body);
                if ("inlineStr".equals(kind) || "str".equals(kind) && body.contains("<is")) {
                    StringBuilder text = new StringBuilder();
                    while (inline.find()) {
                        text.append(unescapeXml(inline.group(1)));
                    }
                    value = text.toString();
                } else if (plain.find()) {
                    value = unescapeXml(plain.group(1));
                    if ("s".equals(kind)) {
                        try {
                            int at = Integer.parseInt(value.trim());
                            value = at >= 0 && at < shared.size() ? shared.get(at) : "";
                        } catch (NumberFormatException e) {
                            value = "";
                        }
                    } else if ("b".equals(kind)) {
                        value = "1".equals(value.trim()) ? "TRUE" : "FALSE";
                    }
                } else if (inline.find()) {
                    value = unescapeXml(inline.group(1));
                }
                if (column < cells.size()) {
                    cells.set(column, oneLine(value));
                } else if (cells.size() < 512) {
                    cells.add(oneLine(value));
                }
            }
            while (!cells.isEmpty() && cells.get(cells.size() - 1).length() == 0) {
                cells.remove(cells.size() - 1);
            }
            if (!cells.isEmpty()) {
                for (int i = 0; i < cells.size(); i++) {
                    if (i > 0) {
                        out.append('\t');
                    }
                    out.append(cells.get(i));
                }
                out.append('\n');
            }
        }
        return out.toString();
    }

    private static int columnOf(String letters) {
        int column = 0;
        for (int i = 0; i < letters.length(); i++) {
            column = column * 26 + (letters.charAt(i) - 'A' + 1);
        }
        return Math.max(0, column - 1);
    }

    private static String oneLine(String s) {
        return s.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ').trim();
    }

    /** OpenDocument: paragraphs, headings, lists and table cells. */
    static String openDocumentText(String xml) {
        StringBuilder out = new StringBuilder();
        Matcher m = Pattern.compile(
                "<(/?)(text:p|text:h|text:s|text:tab|text:line-break|table:table-cell|table:table-row)"
                        + "(?:\\s[^>]*)?(/?)>|<[^>]+>|([^<]+)")
                .matcher(xml);
        boolean inBody = xml.indexOf("<office:body") < 0;
        int scan = 0;
        while (m.find()) {
            String whole = m.group();
            if (!inBody) {
                if (whole.startsWith("<office:body")) {
                    inBody = true;
                }
                continue;
            }
            if (m.group(4) != null) {
                out.append(unescapeXml(m.group(4)));
                continue;
            }
            String tag = m.group(2);
            if (tag == null) {
                continue;
            }
            boolean closing = "/".equals(m.group(1));
            if ("text:s".equals(tag) && !closing) {
                out.append(' ');
            } else if ("text:tab".equals(tag) && !closing) {
                out.append('\t');
            } else if ("text:line-break".equals(tag) && !closing) {
                out.append('\n');
            } else if (("text:p".equals(tag) || "text:h".equals(tag)) && closing) {
                out.append("\n\n");
            } else if ("table:table-cell".equals(tag) && closing) {
                trimNewlines(out);
                out.append('\t');
            } else if ("table:table-row".equals(tag) && closing) {
                trimNewlines(out);
                out.append('\n');
            }
            if (++scan > 2000000) {
                break;
            }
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
    static String rtfText(String s) {
        StringBuilder out = new StringBuilder();
        int depth = 0;
        int skipDepth = -1;
        int unicodeSkip = 1;
        int i = 0;
        while (i < s.length()) {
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
        return tidy(out.toString());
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
