package com.retrozcube.prizora;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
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

    /* Closing hashes only count after a space: "# C#" is a heading
       about C#, not a heading "C" with a closing sequence. */
    private static final Pattern HEADING_RE =
            Pattern.compile("^(#{1,6})[ \\t]+(.*?)(?:[ \\t]+#+)?[ \\t]*$");
    private static final Pattern SETEXT_RE =
            Pattern.compile("^\\s*(=+|-{2,})\\s*$");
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
            Pattern.compile("&#([xX][0-9a-fA-F]+|\\d+);");
    private static final Pattern NAMED_ENTITY_RE =
            Pattern.compile("&([A-Za-z][A-Za-z0-9]{1,31});");
    /* Bidi overrides/isolates and marks go (a filename must not
       lie about its extension), but ZWJ/ZWNJ stay: Persian names
       and emoji sequences need them (batch 7). */
    private static final Pattern FILENAME_BAD_RE = Pattern.compile(
            "[\\\\/:*?\"<>|\\p{Cntrl}\\u061C\\u200E\\u200F"
                    + "\\u202A-\\u202E\\u2066-\\u2069\\uFEFF"
                    + "\\uFFFE\\uFFFF]");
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
        /* A BOM is a file signature, not the first word of the
           document (it also stopped the first heading matching). */
        if (markdown.startsWith("\uFEFF")) markdown = markdown.substring(1);
        String[] lines = markdown.replace("\r\n", "\n").replace('\r', '\n')
                .split("\n", -1);
        StringBuilder para = new StringBuilder();
        int[] paraLines = {0};
        int i = 0;
        while (i < lines.length) {
            String line = lines[i];
            String trimmed = line.trim();

            // Fenced code: keep every line exactly as written. The
            // fence is a run: ```` opens a block a ``` line inside
            // cannot close (models wrap markdown examples that way).
            int fenceLen = fenceRun(trimmed);
            if (fenceLen >= 3) {
                flushPara(blocks, para, paraLines);
                char fenceChar = trimmed.charAt(0);
                Block code = new Block(CODE);
                String info = trimmed.substring(fenceLen).trim();
                int infoEnd = 0;
                while (infoEnd < info.length()
                        && !Character.isWhitespace(info.charAt(infoEnd))) {
                    infoEnd++;
                }
                code.lang = info.substring(0, Math.min(infoEnd, 30));
                StringBuilder body = new StringBuilder();
                i++;
                while (i < lines.length
                        && !isClosingFence(lines[i].trim(), fenceChar,
                                fenceLen)) {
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
                flushPara(blocks, para, paraLines);
                i++;
                continue;
            }

            Matcher heading = HEADING_RE.matcher(trimmed);
            if (heading.matches()) {
                flushPara(blocks, para, paraLines);
                Block b = new Block(HEADING);
                b.level = heading.group(1).length();
                b.runs.addAll(parseInline(heading.group(2)));
                blocks.add(b);
                i++;
                continue;
            }

            /* Setext headings: a title underlined with === or ---
               is a heading, not prose with a rule under it. The
               --- form only after a single short line, so a rule
               after a real paragraph stays a rule. */
            Matcher setext = SETEXT_RE.matcher(trimmed);
            if (para.length() > 0 && setext.matches()
                    && (setext.group(1).startsWith("=")
                        || (paraLines[0] == 1 && para.length() <= 120))) {
                Block b = new Block(HEADING);
                b.level = setext.group(1).startsWith("=") ? 1 : 2;
                b.runs.addAll(parseInline(para.toString().trim()));
                para.setLength(0);
                paraLines[0] = 0;
                if (b.plainText().trim().length() > 0) blocks.add(b);
                i++;
                continue;
            }

            if (trimmed.length() <= 80 && RULE_RE.matcher(line).matches()) {
                flushPara(blocks, para, paraLines);
                blocks.add(new Block(RULE));
                i++;
                continue;
            }

            // Table: a pipe row followed by a --- separator row.
            if (trimmed.contains("|") && i + 1 < lines.length
                    && lines[i + 1].length() <= 8192
                    && TABLE_SEP_RE.matcher(lines[i + 1]).matches()
                    && lines[i + 1].contains("-")) {
                flushPara(blocks, para, paraLines);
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
                flushPara(blocks, para, paraLines);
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
                flushPara(blocks, para, paraLines);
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
            paraLines[0]++;
            i++;
        }
        flushPara(blocks, para, paraLines);
        if (truncated) {
            Block note = new Block(PARAGRAPH);
            note.runs.add(new Run("[Export truncated: only the first "
                    + MAX_MARKDOWN_CHARS + " characters of this reply "
                    + "were exported.]", false, true, false));
            blocks.add(note);
        }
        return blocks;
    }

    private static int fenceRun(String trimmed) {
        if (trimmed.length() < 3) return 0;
        char c = trimmed.charAt(0);
        if (c != '`' && c != '~') return 0;
        int n = 0;
        while (n < trimmed.length() && trimmed.charAt(n) == c) n++;
        /* A backtick fence's info string cannot contain backticks:
           "```code```" on one line is inline code, not a fence. */
        if (c == '`' && trimmed.substring(n).indexOf('`') >= 0) return 0;
        return n;
    }

    private static boolean isClosingFence(String trimmed, char fenceChar,
                                          int fenceLen) {
        int n = 0;
        while (n < trimmed.length() && trimmed.charAt(n) == fenceChar) n++;
        return n >= fenceLen && trimmed.substring(n).trim().length() == 0;
    }

    private static void flushPara(List<Block> blocks, StringBuilder para,
                                  int[] paraLines) {
        String text = para.toString().trim();
        para.setLength(0);
        paraLines[0] = 0;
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
        /* Entities decode in the plain-text path only, as they are
           met: decoding the whole string first turned `&lt;` inside
           a code span into a real < and &#42; into emphasis. */
        parseInlineInto(runs, text, false, false, 0);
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
            /* Escaped punctuation is the punctuation itself, never
               markup: \* is a star, \[ opens no link, \# no
               heading (batch 7). A backslash before a letter is
               just a backslash -- Windows paths keep theirs. */
            if (c == '\\' && i + 1 < s.length()
                    && isAsciiPunct(s.charAt(i + 1))) {
                plain.append(s.charAt(i + 1));
                i += 2;
                continue;
            }
            if (c == '&') {
                String[] entity = entityAt(s, i);
                if (entity != null) {
                    plain.append(entity[0]);
                    i += Integer.parseInt(entity[1]);
                    continue;
                }
            }
            // `code` -- verbatim, no styling inside. A run of
            // backticks closes only on a run of the same length,
            // so ``code `with` ticks`` survives whole.
            if (c == '`') {
                int run = 0;
                while (i + run < s.length() && s.charAt(i + run) == '`') run++;
                int end = closingTicks(s, i + run, run);
                if (end > i + run) {
                    flushPlain(out, plain, bold, italic);
                    String code = s.substring(i + run, end)
                            .replace('\n', ' ').replace('\r', ' ');
                    if (code.length() > 1 && code.startsWith(" ")
                            && code.endsWith(" ")
                            && code.trim().length() > 0) {
                        code = code.substring(1, code.length() - 1);
                    }
                    out.add(new Run(code, false, false, true));
                    i = end + run;
                    continue;
                }
                plain.append(s.substring(i, i + run));
                i += run;
                continue;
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
                    String alt = decodeEntities(
                            s.substring(i + 2, link[0]).trim());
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
                    String url = linkDestination(
                            s.substring(link[0] + 2, link[1] - 1));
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
            // content, and so is a placeholder like <username> a
            // model tells the reader to replace: only tags HTML
            // actually has are dropped (batch 7).
            if (c == '<' && s.startsWith("<!--", i)) {
                int end = s.indexOf("-->", i + 4);
                if (end >= 0 && end - i < 2000) {
                    i = end + 3;
                    continue;
                }
            }
            if (c == '<' && i + 1 < s.length()
                    && (Character.isLetter(s.charAt(i + 1))
                        || s.charAt(i + 1) == '/')) {
                int end = tagEnd(s, i);
                if (end > i) {
                    String inside = s.substring(i + 1, end).trim();
                    String tag = inside.toLowerCase(Locale.US);
                    if (tag.startsWith("http://") || tag.startsWith("https://")
                            || tag.startsWith("mailto:")
                            || EMAIL_RE.matcher(inside).matches()) {
                        plain.append(decodeEntities(inside));
                        i = end + 1;
                        continue;
                    }
                    String name = tag.startsWith("/")
                            ? tag.substring(1) : tag;
                    int nameEnd = 0;
                    while (nameEnd < name.length()
                            && Character.isLetterOrDigit(name.charAt(nameEnd))) {
                        nameEnd++;
                    }
                    name = name.substring(0, nameEnd);
                    if (HTML_TAGS.contains(name)) {
                        if (name.equals("br")) plain.append(' ');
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


    private static final java.util.Set<String> HTML_TAGS =
            new java.util.HashSet<String>(java.util.Arrays.asList(
                    "a", "abbr", "b", "blockquote", "br", "cite", "code",
                    "dd", "del", "details", "div", "dl", "dt", "em",
                    "h1", "h2", "h3", "h4", "h5", "h6", "hr", "i", "img",
                    "ins", "kbd", "li", "mark", "ol", "p", "pre", "q",
                    "s", "small", "span", "strong", "sub", "summary",
                    "sup", "table", "tbody", "td", "tfoot", "th",
                    "thead", "tr", "u", "ul"));

    private static boolean isAsciiPunct(char c) {
        return c >= '!' && c <= '/' || c >= ':' && c <= '@'
                || c >= '[' && c <= '`' || c >= '{' && c <= '~';
    }

    /** The '>' ending a tag, respecting quoted attribute values. */
    private static int tagEnd(String s, int from) {
        int limit = Math.min(s.length(), from + 1000);
        char quote = 0;
        for (int i = from + 1; i < limit; i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                if (c == quote) quote = 0;
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '>') {
                return i;
            } else if (c == '<') {
                return -1;
            }
        }
        return -1;
    }

    private static int closingTicks(String s, int from, int run) {
        int limit = Math.min(s.length(), from + 10000);
        for (int i = from; i < limit; i++) {
            if (s.charAt(i) != '`') continue;
            int n = 0;
            while (i + n < s.length() && s.charAt(i + n) == '`') n++;
            if (n == run) return i;
            i += n - 1;
        }
        return -1;
    }

    /** A link destination: <url>, url, or url "title" -- the title
     *  is not part of the address printed beside the label. */
    private static String linkDestination(String raw) {
        String dest = raw.trim();
        if (dest.startsWith("<")) {
            int end = dest.indexOf('>');
            if (end > 0) dest = dest.substring(1, end);
        } else {
            int split = -1;
            for (int i = 0; i < dest.length(); i++) {
                char c = dest.charAt(i);
                if (Character.isWhitespace(c)) { split = i; break; }
            }
            if (split > 0) {
                String rest = dest.substring(split).trim();
                if (rest.startsWith("\"") || rest.startsWith("'")
                        || rest.startsWith("(")) {
                    dest = dest.substring(0, split);
                }
            }
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < dest.length(); i++) {
            char c = dest.charAt(i);
            if (c == '\\' && i + 1 < dest.length()
                    && isAsciiPunct(dest.charAt(i + 1))) {
                out.append(dest.charAt(++i));
            } else {
                out.append(c);
            }
        }
        return decodeEntities(out.toString()).trim();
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
            if (s.charAt(i) == '\\') { i++; continue; }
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
            if (s.charAt(i) == '\\') { i++; continue; }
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
        int close = -1;
        int limit = Math.min(s.length(), open + 1 + 2000);
        for (int i = open + 1; i < limit; i++) {
            char c = s.charAt(i);
            if (c == '\\') { i++; continue; }
            if (c == ']') { close = i; break; }
        }
        if (close < 0 || close + 1 >= s.length()
                || s.charAt(close + 1) != '(') return null;
        int depth = 0;
        int parenLimit = Math.min(s.length(), close + 2 + 2000);
        for (int i = close + 1; i < parenLimit; i++) {
            char c = s.charAt(i);
            if (c == '\\') { i++; continue; }
            if (c == '(') depth++;
            else if (c == ')' && --depth == 0) {
                return new int[]{close, i + 1};
            }
        }
        return null;
    }

    /* Named entities a model plausibly writes. The full HTML list
       is thousands; these are the ones that turn up in prose, and
       an unknown one stays literal rather than vanishing. */
    private static final java.util.Map<String, String> NAMED_ENTITIES =
            namedEntities();

    private static java.util.Map<String, String> namedEntities() {
        String table = "amp=& AMP=& lt=< LT=< gt=> GT=> quot=\" QUOT=\" "
                + "apos=' nbsp=\u00A0 ensp=\u2002 emsp=\u2003 thinsp=\u2009 "
                + "copy=\u00A9 COPY=\u00A9 reg=\u00AE trade=\u2122 deg=\u00B0 plusmn=\u00B1 "
                + "times=\u00D7 divide=\u00F7 minus=\u2212 hellip=\u2026 mdash=\u2014 ndash=\u2013 "
                + "lsquo=\u2018 rsquo=\u2019 ldquo=\u201C rdquo=\u201D laquo=\u00AB raquo=\u00BB "
                + "bull=\u2022 middot=\u00B7 dagger=\u2020 Dagger=\u2021 permil=\u2030 "
                + "prime=\u2032 Prime=\u2033 lsaquo=\u2039 rsaquo=\u203A euro=\u20AC pound=\u00A3 "
                + "yen=\u00A5 cent=\u00A2 curren=\u00A4 sect=\u00A7 para=\u00B6 micro=\u00B5 "
                + "iexcl=\u00A1 iquest=\u00BF szlig=\u00DF agrave=\u00E0 aacute=\u00E1 acirc=\u00E2 "
                + "atilde=\u00E3 auml=\u00E4 aring=\u00E5 aelig=\u00E6 ccedil=\u00E7 egrave=\u00E8 "
                + "eacute=\u00E9 ecirc=\u00EA euml=\u00EB igrave=\u00EC iacute=\u00ED icirc=\u00EE "
                + "iuml=\u00EF ntilde=\u00F1 ograve=\u00F2 oacute=\u00F3 ocirc=\u00F4 otilde=\u00F5 "
                + "ouml=\u00F6 oslash=\u00F8 ugrave=\u00F9 uacute=\u00FA ucirc=\u00FB uuml=\u00FC "
                + "yacute=\u00FD yuml=\u00FF Agrave=\u00C0 Aacute=\u00C1 Acirc=\u00C2 Atilde=\u00C3 "
                + "Auml=\u00C4 Aring=\u00C5 AElig=\u00C6 Ccedil=\u00C7 Egrave=\u00C8 Eacute=\u00C9 "
                + "Ecirc=\u00CA Euml=\u00CB Igrave=\u00CC Iacute=\u00CD Icirc=\u00CE Iuml=\u00CF "
                + "Ntilde=\u00D1 Ograve=\u00D2 Oacute=\u00D3 Ocirc=\u00D4 Otilde=\u00D5 Ouml=\u00D6 "
                + "Oslash=\u00D8 Ugrave=\u00D9 Uacute=\u00DA Ucirc=\u00DB Uuml=\u00DC Yacute=\u00DD "
                + "alpha=\u03B1 beta=\u03B2 gamma=\u03B3 delta=\u03B4 epsilon=\u03B5 theta=\u03B8 "
                + "lambda=\u03BB mu=\u03BC pi=\u03C0 sigma=\u03C3 tau=\u03C4 phi=\u03C6 omega=\u03C9 "
                + "Alpha=\u0391 Delta=\u0394 Omega=\u03A9 Sigma=\u03A3 Pi=\u03A0 infin=\u221E "
                + "ne=\u2260 le=\u2264 ge=\u2265 approx=\u2248 equiv=\u2261 larr=\u2190 uarr=\u2191 "
                + "rarr=\u2192 darr=\u2193 harr=\u2194 check=\u2713 cross=\u2717 star=\u2605 "
                + "heart=\u2665 spades=\u2660 clubs=\u2663 diams=\u2666 oline=\u203E frasl=\u2044 "
                + "sup1=\u00B9 sup2=\u00B2 sup3=\u00B3 frac12=\u00BD frac14=\u00BC frac34=\u00BE "
                + "ordf=\u00AA ordm=\u00BA shy=\u00AD zwnj=\u200C zwj=\u200D lrm=\u200E rlm=\u200F";
        java.util.Map<String, String> out =
                new java.util.HashMap<String, String>();
        for (String pair : table.split(" ")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && eq + 1 < pair.length()) {
                out.put(pair.substring(0, eq), pair.substring(eq + 1));
            }
        }
        out.put("nbsp", " ");
        out.put("ensp", " ");
        out.put("emsp", " ");
        out.put("thinsp", " ");
        out.put("shy", "");
        return out;
    }

    /** One entity at s[at]=='&' -> {decoded, chars consumed}, or
     *  null. Decoding is single-pass, so &amp;lt; is the text
     *  "&lt;", never a <. An impossible code point (&#0;,
     *  &#xD800;) is the replacement character, as HTML has it,
     *  not the raw entity printed in the document. */
    private static String[] entityAt(String s, int at) {
        int semi = s.indexOf(';', at + 1);
        if (semi < 0 || semi - at > 34) return null;
        String body = s.substring(at + 1, semi);
        if (body.startsWith("#")) {
            String digits = body.substring(1);
            int radix = 10;
            if (digits.startsWith("x") || digits.startsWith("X")) {
                radix = 16;
                digits = digits.substring(1);
            }
            if (digits.length() == 0 || digits.length() > 10) return null;
            long cp;
            try {
                cp = Long.parseLong(digits, radix);
            } catch (NumberFormatException e) {
                return null;
            }
            String rep = cp > 0 && cp <= 0x10FFFF
                    && !(cp >= 0xD800 && cp <= 0xDFFF)
                    && cp != 0xFFFE && cp != 0xFFFF
                    ? new String(Character.toChars((int) cp)) : "\uFFFD";
            return new String[]{rep, String.valueOf(semi - at + 1)};
        }
        String rep = NAMED_ENTITIES.get(body);
        return rep == null ? null
                : new String[]{rep, String.valueOf(semi - at + 1)};
    }

    private static String decodeEntities(String s) {
        if (!s.contains("&")) return s;
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length();) {
            if (s.charAt(i) == '&') {
                String[] entity = entityAt(s, i);
                if (entity != null) {
                    out.append(entity[0]);
                    i += Integer.parseInt(entity[1]);
                    continue;
                }
            }
            out.append(s.charAt(i));
            i++;
        }
        return out.toString();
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
        /* Lone surrogates and noncharacters cannot be a filename
           anywhere; a valid pair (an emoji) is fine and stays. */
        StringBuilder clean = new StringBuilder(base.length());
        for (int i = 0; i < base.length();) {
            int cp = base.codePointAt(i);
            i += Character.charCount(cp);
            if (cp >= 0xD800 && cp <= 0xDFFF) continue;
            clean.appendCodePoint(cp);
        }
        base = java.text.Normalizer.normalize(clean.toString(),
                java.text.Normalizer.Form.NFC);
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
        base = TRAILING_DOTS_RE.matcher(base).replaceAll("");
        if (base.length() == 0) base = "Prizora document";
        /* Windows device names stay reserved with any extension:
           CON.pdf cannot be created or copied there, and a file
           the user shares to a PC must not be named one. */
        String stem = base;
        int dot = stem.indexOf('.');
        if (dot > 0) stem = stem.substring(0, dot);
        String upper = stem.trim().toUpperCase(Locale.US);
        if (upper.equals("CON") || upper.equals("PRN")
                || upper.equals("AUX") || upper.equals("NUL")
                || upper.equals("CONIN$") || upper.equals("CONOUT$")
                || upper.matches("(COM|LPT)[1-9]")) {
            base = base + " document";
        }
        if (!base.toLowerCase(Locale.US).endsWith(ext)) base += ext;
        return base;
    }
}
