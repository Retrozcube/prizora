package com.retrozcube.prizora;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Markdown reply -> document blocks for PDF export (0.11.9).
 *
 * Pure Java, no Android imports, so tests/java can drive it on the
 * JVM. The Android half (PdfExport) only draws these blocks; every
 * decision about what a heading, list, table or code block is lives
 * here where it can be tested without a phone.
 *
 * Deliberately a forgiving subset: models write loose markdown, and a
 * PDF that renders the words cleanly beats a strict parser that gives
 * up. Anything unrecognised becomes a paragraph, never dropped.
 */
final class PdfExportCore {

    static final int HEADING = 1;
    static final int PARAGRAPH = 2;
    static final int LIST_ITEM = 3;
    static final int CODE = 4;
    static final int TABLE = 5;
    static final int QUOTE = 6;
    static final int RULE = 7;

    /** One styled span of text inside a block. */
    static final class Run {
        final String text;
        final boolean bold;
        final boolean italic;
        final boolean code;

        Run(String text, boolean bold, boolean italic, boolean code) {
            this.text = text;
            this.bold = bold;
            this.italic = italic;
            this.code = code;
        }
    }

    static final class Block {
        final int type;
        int level;                       // heading level / list indent
        String marker = "";              // list bullet or number
        String code = "";                // CODE: raw text
        String lang = "";                // CODE: fence language
        final List<Run> runs = new ArrayList<Run>();
        final List<List<Run>> rows = new ArrayList<List<Run>>(); // TABLE cells flattened row-major
        int columns;                     // TABLE

        Block(int type) { this.type = type; }

        String plainText() {
            StringBuilder out = new StringBuilder();
            for (Run r : runs) out.append(r.text);
            return out.toString();
        }
    }

    private static final Pattern HEADING_RE =
            Pattern.compile("^(#{1,6})\\s+(.*?)\\s*#*\\s*$");
    private static final Pattern RULE_RE =
            Pattern.compile("^\\s*([-*_])(\\s*\\1){2,}\\s*$");
    private static final Pattern BULLET_RE =
            Pattern.compile("^(\\s*)[-*+]\\s+(.*)$");
    private static final Pattern NUMBER_RE =
            Pattern.compile("^(\\s*)(\\d{1,3})[.)]\\s+(.*)$");
    private static final Pattern TABLE_SEP_RE =
            Pattern.compile("^\\s*\\|?[\\s:|-]+\\|?\\s*$");
    private static final Pattern EMAIL_RE =
            Pattern.compile("[^@\\s<>]+@[^@\\s<>]+\\.[^@\\s<>]+");
    private static final Pattern NUM_ENTITY_RE =
            Pattern.compile("&#(x[0-9a-fA-F]+|\\d+);");
    private static final Pattern FILENAME_BAD_RE =
            Pattern.compile("[\\\\/:*?\"<>|\\p{Cntrl}\\p{Cf}]");
    private static final Pattern WHITESPACE_RE = Pattern.compile("\\s+");
    private static final Pattern LEADING_DOTS_RE = Pattern.compile("^[. ]+");
    private static final Pattern TRAILING_DOTS_RE = Pattern.compile("[. ]+$");

    /** Export input cap (H4): a reply past this is cut, and the
     *  document says so, instead of the parser and renderer chewing
     *  unbounded markdown on the phone. */
    static final int MAX_MARKDOWN_CHARS = 1000000;

    static List<Block> parse(String markdown) {
        List<Block> blocks = new ArrayList<Block>();
        if (markdown == null) return blocks;
        boolean truncated = markdown.length() > MAX_MARKDOWN_CHARS;
        if (truncated) {
            int take = MAX_MARKDOWN_CHARS;
            if (Character.isHighSurrogate(markdown.charAt(take - 1))) take--;
            markdown = markdown.substring(0, take);
        }
        String[] lines = markdown.replace("\r\n", "\n").replace('\r', '\n')
                .split("\n", -1);
        StringBuilder para = new StringBuilder();
        int i = 0;
        while (i < lines.length) {
            String line = lines[i];
            String trimmed = line.trim();

            // Fenced code: keep every line exactly as written.
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                flushPara(blocks, para);
                String fence = trimmed.substring(0, 3);
                Block code = new Block(CODE);
                code.lang = trimmed.substring(3).trim();
                if (code.lang.length() > 30) {
                    code.lang = code.lang.substring(0, 30).trim();
                }
                StringBuilder body = new StringBuilder();
                i++;
                while (i < lines.length
                        && !lines[i].trim().startsWith(fence)) {
                    if (body.length() > 0) body.append('\n');
                    body.append(lines[i]);
                    i++;
                }
                i++; // closing fence (or past the end)
                code.code = body.toString();
                blocks.add(code);
                continue;
            }

            if (trimmed.length() == 0) {
                flushPara(blocks, para);
                i++;
                continue;
            }

            Matcher heading = HEADING_RE.matcher(trimmed);
            if (heading.matches()) {
                flushPara(blocks, para);
                Block b = new Block(HEADING);
                b.level = heading.group(1).length();
                b.runs.addAll(parseInline(heading.group(2)));
                blocks.add(b);
                i++;
                continue;
            }

            if (trimmed.length() <= 80 && RULE_RE.matcher(line).matches()) {
                flushPara(blocks, para);
                blocks.add(new Block(RULE));
                i++;
                continue;
            }

            // Table: a pipe row followed by a --- separator row.
            if (trimmed.contains("|") && i + 1 < lines.length
                    && lines[i + 1].length() <= 8192
                    && TABLE_SEP_RE.matcher(lines[i + 1]).matches()
                    && lines[i + 1].contains("-")) {
                flushPara(blocks, para);
                Block table = new Block(TABLE);
                List<List<String>> rawRows =
                        new ArrayList<List<String>>();
                rawRows.add(splitRow(trimmed));
                int columns = Math.max(rawRows.get(0).size(),
                        splitRow(lines[i + 1].trim()).size());
                i += 2;
                while (i < lines.length && lines[i].trim().contains("|")
                        && lines[i].trim().length() > 0) {
                    List<String> cells = splitRow(lines[i].trim());
                    columns = Math.max(columns, cells.size());
                    rawRows.add(cells);
                    i++;
                }
                /* Widest row wins: truncating to the header silently
                   dropped cells (round-2 audit). */
                table.columns = Math.min(columns, 64);
                for (List<String> cells : rawRows) {
                    List<String> padded =
                            new ArrayList<String>(cells);
                    while (padded.size() < table.columns) padded.add("");
                    if (padded.size() > table.columns) {
                        padded = new ArrayList<String>(
                                padded.subList(0, table.columns));
                    }
                    addRow(table, padded);
                }
                blocks.add(table);
                continue;
            }

            if (trimmed.startsWith(">")) {
                flushPara(blocks, para);
                StringBuilder quote = new StringBuilder();
                while (i < lines.length
                        && lines[i].trim().startsWith(">")) {
                    String q = lines[i].trim().substring(1).trim();
                    if (quote.length() > 0 && q.length() > 0) quote.append(' ');
                    quote.append(q);
                    i++;
                }
                Block b = new Block(QUOTE);
                b.runs.addAll(parseInline(quote.toString()));
                if (b.plainText().trim().length() > 0) blocks.add(b);
                continue;
            }

            Matcher bullet = BULLET_RE.matcher(line);
            Matcher number = NUMBER_RE.matcher(line);
            if (bullet.matches() || number.matches()) {
                flushPara(blocks, para);
                Block b = new Block(LIST_ITEM);
                String indent;
                String text;
                if (bullet.matches()) {
                    indent = bullet.group(1);
                    text = bullet.group(2);
                    b.marker = "\u2022";
                } else {
                    indent = number.group(1);
                    text = number.group(3);
                    b.marker = number.group(2) + ".";
                }
                b.level = Math.min(3, indent.replace("\t", "  ").length() / 2);
                // Task-list checkboxes read as boxes in print.
                if (text.startsWith("[ ] ")) {
                    b.marker = "[ ]";
                    text = text.substring(4);
                } else if (text.startsWith("[x] ") || text.startsWith("[X] ")) {
                    b.marker = "[x]";
                    text = text.substring(4);
                }
                b.runs.addAll(parseInline(text));
                blocks.add(b);
                i++;
                continue;
            }

            if (para.length() > 0) para.append(' ');
            para.append(trimmed);
            i++;
        }
        flushPara(blocks, para);
        if (truncated) {
            Block note = new Block(PARAGRAPH);
            note.runs.add(new Run("[Export truncated: only the first "
                    + MAX_MARKDOWN_CHARS + " characters of this reply "
                    + "were exported.]", false, true, false));
            blocks.add(note);
        }
        return blocks;
    }

    private static void flushPara(List<Block> blocks, StringBuilder para) {
        String text = para.toString().trim();
        para.setLength(0);
        if (text.length() == 0) return;
        Block b = new Block(PARAGRAPH);
        b.runs.addAll(parseInline(text));
        if (b.plainText().trim().length() > 0) blocks.add(b);
    }

    private static List<String> splitRow(String line) {
        String s = line.trim();
        if (s.startsWith("|")) s = s.substring(1);
        if (s.endsWith("|") && !s.endsWith("\\|")) {
            s = s.substring(0, s.length() - 1);
        }
        List<String> cells = new ArrayList<String>();
        StringBuilder cell = new StringBuilder();
        boolean inCode = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '`') {
                inCode = !inCode;
                cell.append(c);
            } else if (!inCode && c == '\\' && i + 1 < s.length()
                    && s.charAt(i + 1) == '|') {
                cell.append('|');
                i++;
            } else if (c == '|' && !inCode) {
                cells.add(cell.toString().trim());
                cell.setLength(0);
            } else {
                cell.append(c);
            }
        }
        cells.add(cell.toString().trim());
        return cells;
    }

    private static void addRow(Block table, List<String> cells) {
        for (String cell : cells) table.rows.add(parseInline(cell));
    }

    /**
     * Inline markdown -> styled runs. Handles **bold**, *italic*,
     * `code`, [text](url), ![alt](url), ~~strike~~ and bare HTML tags
     * (dropped). Underscore emphasis only at word edges, so
     * snake_case_names survive untouched -- Linux command lists are
     * full of them.
     */
    static List<Run> parseInline(String text) {
        List<Run> runs = new ArrayList<Run>();
        if (text == null) return runs;
        parseInlineInto(runs, decodeEntities(text), false, false, 0);
        // Merge neighbours with the same style; drop empties.
        List<Run> merged = new ArrayList<Run>();
        for (Run r : runs) {
            if (r.text.length() == 0) continue;
            if (!merged.isEmpty()) {
                Run last = merged.get(merged.size() - 1);
                if (last.bold == r.bold && last.italic == r.italic
                        && last.code == r.code) {
                    merged.set(merged.size() - 1, new Run(
                            last.text + r.text, last.bold, last.italic,
                            last.code));
                    continue;
                }
            }
            merged.add(r);
        }
        return merged;
    }

    private static void parseInlineInto(List<Run> out, String s,
                                        boolean bold, boolean italic,
                                        int depth) {
        int i = 0;
        StringBuilder plain = new StringBuilder();
        while (i < s.length()) {
            char c = s.charAt(i);
            // `code` -- verbatim, no styling inside.
            if (c == '`') {
                int end = indexOfBounded(s, '`', i + 1, 10000);
                if (end > i + 1) {
                    flushPlain(out, plain, bold, italic);
                    out.add(new Run(s.substring(i + 1, end), false, false, true));
                    i = end + 1;
                    continue;
                }
            }
            // **bold** / __bold__
            if (depth < 16 && (c == '*' || c == '_') && i + 1 < s.length()
                    && s.charAt(i + 1) == c
                    && (c == '*' || atWordEdge(s, i))) {
                String mark = s.substring(i, i + 2);
                int end = boundedIndexOf(s, mark, i + 2);
                if (end > i + 2) {
                    flushPlain(out, plain, bold, italic);
                    parseInlineInto(out, s.substring(i + 2, end), true, italic, depth + 1);
                    i = end + 2;
                    continue;
                }
            }
            // *italic* / _italic_
            if (depth < 16 && (c == '*' || c == '_')
                    && (c == '*' || atWordEdge(s, i))) {
                int end = findClosing(s, c, i + 1);
                if (end > i + 1) {
                    flushPlain(out, plain, bold, italic);
                    parseInlineInto(out, s.substring(i + 1, end), bold, true, depth + 1);
                    i = end + 1;
                    continue;
                }
            }
            // ~~strike~~ -- printed as plain text; the words matter.
            if (depth < 16 && c == '~' && i + 1 < s.length()
                    && s.charAt(i + 1) == '~') {
                int end = boundedIndexOf(s, "~~", i + 2);
                if (end > i + 2) {
                    flushPlain(out, plain, bold, italic);
                    parseInlineInto(out, s.substring(i + 2, end), bold, italic, depth + 1);
                    i = end + 2;
                    continue;
                }
            }
            // ![alt](url) and [text](url)
            if (depth < 16 && c == '!' && i + 1 < s.length() && s.charAt(i + 1) == '[') {
                int[] link = linkAt(s, i + 1);
                if (link != null) {
                    String alt = s.substring(i + 2, link[0]).trim();
                    plain.append(alt.length() > 0
                            ? "[Image: " + alt + "]" : "[Image]");
                    i = link[1];
                    continue;
                }
            }
            if (depth < 16 && c == '[') {
                int[] link = linkAt(s, i);
                if (link != null) {
                    String label = s.substring(i + 1, link[0]);
                    String url = s.substring(link[0] + 2, link[1] - 1).trim();
                    flushPlain(out, plain, bold, italic);
                    parseInlineInto(out, label, bold, italic, depth + 1);
                    if (url.length() > 0 && !url.equals(label.trim())
                            && !url.startsWith("#")) {
                        out.add(new Run(" (" + url + ")", bold, italic, false));
                    }
                    i = link[1];
                    continue;
                }
            }
            // Bare HTML tags are markup, not words -- but an
            // autolink <https://...> or <name@example.com> is
            // content, and dropping it lost the address entirely
            // (audit 0.99.4).
            if (c == '<' && i + 1 < s.length()
                    && (Character.isLetter(s.charAt(i + 1))
                        || s.charAt(i + 1) == '/')) {
                int end = indexOfBounded(s, '>', i + 1, 300);
                if (end > i && end - i < 300) {
                    String inside = s.substring(i + 1, end).trim();
                    String tag = inside.toLowerCase();
                    if (tag.startsWith("http://") || tag.startsWith("https://")
                            || tag.startsWith("mailto:")
                            || EMAIL_RE.matcher(inside).matches()) {
                        plain.append(inside);
                        i = end + 1;
                        continue;
                    }
                    if (end - i < 80) {
                        if (tag.equals("br") || tag.equals("br/")) plain.append(' ');
                        i = end + 1;
                        continue;
                    }
                }
            }
            plain.append(c);
            i++;
        }
        flushPlain(out, plain, bold, italic);
    }

    private static void flushPlain(List<Run> out, StringBuilder plain,
                                   boolean bold, boolean italic) {
        if (plain.length() == 0) return;
        out.add(new Run(plain.toString(), bold, italic, false));
        plain.setLength(0);
    }

    private static boolean atWordEdge(String s, int i) {
        return i == 0 || !Character.isLetterOrDigit(s.charAt(i - 1));
    }

    /* Emphasis spans are short; bounding the search keeps a
       hostile reply ("_a " x 100k) from going quadratic. */
    private static final int INLINE_WINDOW = 4000;

    private static int boundedIndexOf(String s, String mark, int from) {
        int limit = Math.min(s.length(), from + INLINE_WINDOW);
        for (int i = from; i + mark.length() <= limit; i++) {
            if (s.startsWith(mark, i)) return i;
        }
        return -1;
    }

    /** indexOf that gives up after maxDist chars: an unbounded scan
     *  from every '[' or '<' is quadratic on "[a](" / "<a" floods
     *  (H4), and no real label, URL or tag is thousands of chars. */
    private static int indexOfBounded(String s, char wanted, int from,
                                      int maxDist) {
        int limit = Math.min(s.length(), from + maxDist);
        for (int i = from; i < limit; i++) {
            if (s.charAt(i) == wanted) return i;
        }
        return -1;
    }

    private static int findClosing(String s, char mark, int from) {
        int limit = Math.min(s.length(), from + INLINE_WINDOW);
        for (int i = from; i < limit; i++) {
            if (s.charAt(i) == mark) {
                // Not half of a ** pair, and not mid-word for _.
                if (i + 1 < s.length() && s.charAt(i + 1) == mark) continue;
                if (mark == '_' && i + 1 < s.length()
                        && Character.isLetterOrDigit(s.charAt(i + 1))) continue;
                return i;
            }
        }
        return -1;
    }

    /** [label](url) starting at s[open]=='[' -> {labelEnd, afterParen}. */
    private static int[] linkAt(String s, int open) {
        int close = indexOfBounded(s, ']', open + 1, 2000);
        if (close < 0 || close + 1 >= s.length()
                || s.charAt(close + 1) != '(') return null;
        int paren = indexOfBounded(s, ')', close + 2, 2000);
        if (paren < 0) return null;
        return new int[]{close, paren + 1};
    }

    private static String decodeEntities(String s) {
        if (!s.contains("&")) return s;
        /* &amp; last: decoding it first double-decodes &amp;lt;
           into a real < that then gets eaten as a tag. */
        java.util.regex.Matcher num = NUM_ENTITY_RE.matcher(s);
        StringBuffer decoded = new StringBuffer();
        while (num.find()) {
            String body = num.group(1);
            int cp;
            try {
                cp = body.startsWith("x")
                        ? Integer.parseInt(body.substring(1), 16)
                        : Integer.parseInt(body, 10);
            } catch (Exception e) {
                cp = -1;
            }
            String rep = cp > 0 && cp <= 0x10FFFF
                    && !(cp >= 0xD800 && cp <= 0xDFFF)
                    ? new String(Character.toChars(cp)) : num.group(0);
            num.appendReplacement(decoded,
                    java.util.regex.Matcher.quoteReplacement(rep));
        }
        num.appendTail(decoded);
        s = decoded.toString();
        return s.replace("&lt;", "<")
                .replace("&gt;", ">").replace("&quot;", "\"")
                .replace("&#39;", "'").replace("&apos;", "'")
                .replace("&nbsp;", " ").replace("&amp;", "&");
    }

    /**
     * The document's title: its first heading, else the caller's
     * fallback (the chat title), else its first line of prose. A
     * preamble like "Here is your PDF:" must never become the title.
     */
    /** Index of the heading titleOf chose, or -1: renderers skip
     *  exactly that block so the title never prints twice. */
    static int titleBlockIndex(List<Block> blocks) {
        for (int i = 0; i < blocks.size(); i++) {
            Block b = blocks.get(i);
            if (b.type == HEADING && b.plainText().trim().length() > 0) {
                return i;
            }
        }
        return -1;
    }

    static String titleOf(List<Block> blocks, String fallback) {
        for (Block b : blocks) {
            if (b.type == HEADING) {
                String t = b.plainText().trim();
                if (t.length() > 0) return clip(t, 90);
            }
        }
        String f = fallback == null ? "" : fallback.trim();
        if (f.length() > 0) return clip(f, 90);
        for (Block b : blocks) {
            if (b.type == PARAGRAPH) {
                String t = b.plainText().trim();
                if (t.length() > 0) return clip(t, 60);
            }
        }
        return "Prizora document";
    }

    private static String clip(String s, int max) {
        if (s.length() <= max) return s;
        int cut = s.lastIndexOf(' ', max);
        int end = cut > max / 2 ? cut : max;
        if (end > 0 && Character.isHighSurrogate(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(0, end).trim() + "\u2026";
    }

    /** A safe Downloads filename from a title: "Linux Commands.pdf". */
    static String filenameFor(String title) {
        return filenameFor(title, ".pdf");
    }

    /** Same, for the other exports (0.11.12): ".docx", ".xlsx". */
    static String filenameFor(String title, String ext) {
        String base = title == null ? "" : title;
        base = WHITESPACE_RE.matcher(
                FILENAME_BAD_RE.matcher(base).replaceAll(" "))
                .replaceAll(" ").trim();
        base = TRAILING_DOTS_RE.matcher(
                LEADING_DOTS_RE.matcher(base).replaceAll(""))
                .replaceAll("");
        if (base.length() > 80) base = base.substring(0, 80).trim();
        /* Byte cap too: 80 multibyte chars can pass 255 bytes,
           and a substring can split a surrogate pair. */
        while (base.length() > 0
                && (base.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 180
                    || Character.isHighSurrogate(base.charAt(base.length() - 1)))) {
            base = base.substring(0, base.length() - 1).trim();
        }
        if (base.length() == 0) base = "Prizora document";
        if (!base.toLowerCase().endsWith(ext)) base += ext;
        return base;
    }
}
