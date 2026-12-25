package com.retrozcube.prizora;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.regex.Pattern;
import java.util.zip.ZipOutputStream;

/**
 * Markdown reply -> real .xlsx / .docx files, made on the phone
 * (0.11.12). Same promise as PDF export: the model writes markdown,
 * Prizora makes the file, so "I can't create spreadsheets" is never
 * the answer.
 *
 * Both formats are OOXML -- a zip of XML -- written by hand here.
 * No library: a spreadsheet/word library would dwarf the whole app,
 * and the subset a chat reply needs (tables, headings, lists, code,
 * typed numbers) is small. Pure Java, no Android imports, so
 * tests/java can drive it on the JVM and unzip the results.
 *
 * Spreadsheet: markdown tables become sheets (a heading above a
 * table names its sheet), a ```csv block becomes a sheet, and with
 * no table at all the list items become rows, so a budget written
 * as "- Rent: $1,200" still lands as usable cells. Numbers are
 * numbers -- "$1,200.50", "15%", "(300)" and plain figures get real
 * numeric cells with formats, and "=SUM(B2:B5)" stays a formula --
 * because a spreadsheet you cannot total is just a picture of one.
 *
 * Word: headings, lists (real numbering), tables with a shaded
 * repeating header, code in monospace on a tint, quotes and rules,
 * all as ordinary editable Word styles.
 */
final class OfficeExportCore {

    static final String XLSX_MIME =
            "application/vnd.openxmlformats-officedocument"
                    + ".spreadsheetml.sheet";
    static final String DOCX_MIME =
            "application/vnd.openxmlformats-officedocument"
                    + ".wordprocessingml.document";

    private OfficeExportCore() { }

    /* Precompiled (M6): these ran per cell / per formula token,
       recompiling the same patterns thousands of times a sheet. */
    private static final Pattern SHEET_NAME_BAD_RE =
            Pattern.compile("[\\[\\]:*?/\\\\]");
    private static final Pattern WHITESPACE_RE = Pattern.compile("\\s+");
    private static final Pattern APOSTROPHES_RE =
            Pattern.compile("^'+|'+$");
    private static final Pattern CELL_REF_NAME_RE =
            Pattern.compile("(?i)[A-Za-z]{1,3}[0-9]+");
    private static final Pattern RC_NAME_RE =
            Pattern.compile("(?i)R[0-9]*C[0-9]*");
    private static final Pattern NUMBER_RE = Pattern.compile(
            "[+-]?(\\d{1,3}(,\\d{3})+|\\d+)(\\.\\d*)?([eE][+-]?\\d+)?");
    private static final Pattern FRACTION_RE =
            Pattern.compile("[+-]?\\.\\d+([eE][+-]?\\d+)?");
    private static final Pattern LEADING_ZERO_RE =
            Pattern.compile("[+-]?0\\d+(\\.\\d*)?([eE].*)?");
    private static final Pattern NON_DIGIT_RE = Pattern.compile("[^0-9]");
    private static final Pattern LEADING_ZEROS_RE = Pattern.compile("^0+");
    private static final Pattern TAG_RE = Pattern.compile("<[^>]+>");
    private static final Pattern NUMBERED_MARKER_RE =
            Pattern.compile("\\d+\\.");
    private static final Pattern FORMULA_ROW_RANGE_RE =
            Pattern.compile("\\$?(\\d+)\\s*:\\s*\\$?(\\d+)");
    private static final Pattern FORMULA_NUMBER_RE =
            Pattern.compile("(\\d+(\\.\\d*)?|\\.\\d+)([eE][+-]?\\d+)?");
    private static final Pattern FORMULA_CELL_RE = Pattern.compile(
            "\\$?([A-Za-z]{1,3})\\$?(\\d+)"
                    + "(?:\\s*:\\s*\\$?([A-Za-z]{1,3})\\$?(\\d+))?");
    private static final Pattern FORMULA_COLUMNS_RE = Pattern.compile(
            "\\$?([A-Za-z]{1,3})\\s*:\\s*\\$?([A-Za-z]{1,3})");
    private static final Pattern FORMULA_NAME_RE =
            Pattern.compile("[A-Za-z][A-Za-z0-9_.]*");

    /** Total cells across every sheet (M6): per-sheet caps alone
     *  still allowed 64 sheets x 20000 rows x 64 columns of work. */
    static final int MAX_TOTAL_CELLS = 120000;

    // ---- shared ------------------------------------------------------

    static String filename(String markdown, String titleHint, String ext) {
        return PdfExportCore.filenameFor(PdfExportCore.titleOf(
                PdfExportCore.parse(markdown), titleHint), ext);
    }

    private static String esc(String s) {
        if (s == null) return "";
        StringBuilder out = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length();) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            switch (cp) {
                case '&': out.append("&amp;"); break;
                case '<': out.append("&lt;"); break;
                case '>': out.append("&gt;"); break;
                case '"': out.append("&quot;"); break;
                case '\'': out.append("&apos;"); break;
                default:
                    /* XML 1.0 Char: tab/nl/cr, 0x20-0xD7FF,
                       0xE000-0xFFFD, astral. Lone surrogates and
                       U+FFFE/U+FFFF corrupt the whole file. */
                    if (cp == '\t' || cp == '\n' || cp == '\r'
                            || (cp >= 0x20 && cp <= 0xD7FF)
                            || (cp >= 0xE000 && cp <= 0xFFFD)
                            || cp >= 0x10000) {
                        out.appendCodePoint(cp);
                    }
            }
        }
        return out.toString();
    }

    /** Truncate to max code points, never splitting a pair. */
    private static String clipCp(String s, int max) {
        if (s.codePointCount(0, s.length()) <= max) return s;
        return s.substring(0, s.offsetByCodePoints(0, max));
    }

    private static byte[] zip(String[][] entries) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ZipOutputStream zip = new ZipOutputStream(bytes);
        try {
            for (String[] entry : entries) {
                ZipEntry e = new ZipEntry(entry[0]);
                // Fixed timestamp: the same reply makes the same file.
                e.setTime(315532800000L);
                zip.putNextEntry(e);
                zip.write(entry[1].getBytes("UTF-8"));
                zip.closeEntry();
            }
        } finally {
            zip.close();
        }
        return bytes.toByteArray();
    }

    private static String coreProps(String title) {
        SimpleDateFormat fmt = new SimpleDateFormat(
                "yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        fmt.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        String when = fmt.format(new Date());
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<cp:coreProperties"
                + " xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\""
                + " xmlns:dc=\"http://purl.org/dc/elements/1.1/\""
                + " xmlns:dcterms=\"http://purl.org/dc/terms/\""
                + " xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">"
                + "<dc:title>" + esc(title) + "</dc:title>"
                + "<dc:creator>Prizora</dc:creator>"
                + "<dcterms:created xsi:type=\"dcterms:W3CDTF\">" + when
                + "</dcterms:created></cp:coreProperties>";
    }

    private static String plain(List<PdfExportCore.Run> runs) {
        StringBuilder out = new StringBuilder();
        for (PdfExportCore.Run r : runs) out.append(r.text);
        return out.toString().trim();
    }

    // ---- spreadsheet: markdown -> sheets -----------------------------

    static final class Sheet {
        String name;
        final List<List<String>> rows = new ArrayList<List<String>>();
    }

    /**
     * The sheets a reply makes. Also what the in-app preview shows,
     * so preview and file can never disagree about the cells.
     */
    static List<Sheet> sheetsOf(String markdown, String titleHint) {
        List<PdfExportCore.Block> blocks = PdfExportCore.parse(markdown);
        return sheetsOf(blocks,
                PdfExportCore.titleOf(blocks, titleHint));
    }

    private static List<Sheet> sheetsOf(
            List<PdfExportCore.Block> blocks, String title) {
        List<Sheet> sheets = new ArrayList<Sheet>();
        String heading = null;
        for (PdfExportCore.Block b : blocks) {
            if (b.type == PdfExportCore.HEADING) {
                heading = b.plainText().trim();
            } else if (b.type == PdfExportCore.TABLE) {
                Sheet sheet = new Sheet();
                sheet.name = heading;
                int cols = Math.max(1, b.columns);
                for (int r = 0; r * cols < b.rows.size(); r++) {
                    List<String> row = new ArrayList<String>();
                    for (int c = 0; c < cols; c++) {
                        row.add(plain(b.rows.get(r * cols + c)));
                    }
                    sheet.rows.add(row);
                }
                sheets.add(sheet);
                heading = null;
            } else if (b.type == PdfExportCore.CODE
                    && "csv".equalsIgnoreCase(b.lang.trim())) {
                Sheet sheet = new Sheet();
                sheet.name = heading;
                sheet.rows.addAll(parseCsv(b.code));
                if (!sheet.rows.isEmpty()) sheets.add(sheet);
                heading = null;
            } else {
                /* A heading names only the table right after it,
                   not one pages later. */
                heading = null;
            }
        }
        if (sheets.isEmpty()) sheets.add(fallbackSheet(blocks, title));
        for (Sheet sheet : sheets) {
            if (sheet.rows.size() > 20000) {
                sheet.rows.subList(20000, sheet.rows.size()).clear();
            }
            for (List<String> row : sheet.rows) {
                if (row.size() > 64) {
                    row.subList(64, row.size()).clear();
                }
            }
        }
        if (sheets.size() > 64) sheets.subList(64, sheets.size()).clear();
        /* Total-work cap (M6): the per-sheet caps multiplied out to
           tens of millions of cells of XML building. Trim from the
           end, keeping the earliest sheets whole where possible. */
        int cellsLeft = MAX_TOTAL_CELLS;
        for (int si = 0; si < sheets.size(); si++) {
            Sheet sheet = sheets.get(si);
            int keptRows = 0;
            for (List<String> row : sheet.rows) {
                if (cellsLeft <= 0) break;
                if (row.size() > cellsLeft) {
                    row.subList(cellsLeft, row.size()).clear();
                }
                cellsLeft -= row.size();
                keptRows++;
            }
            if (keptRows < sheet.rows.size()) {
                sheet.rows.subList(keptRows, sheet.rows.size()).clear();
            }
            if (cellsLeft <= 0 && si + 1 < sheets.size()) {
                sheets.subList(si + 1, sheets.size()).clear();
                break;
            }
        }
        nameSheets(sheets, title);
        return sheets;
    }

    /**
     * No table in the reply: every block becomes rows, in the order
     * it was written (M7). A code-only reply used to export as
     * "(empty)" and headings vanished; prose around a list used to
     * be moved after it. The title heading is the sheet name /
     * header, so it is not repeated as a row; other headings are.
     */
    private static Sheet fallbackSheet(List<PdfExportCore.Block> blocks,
                                       String title) {
        Sheet sheet = new Sheet();
        sheet.name = title;
        boolean hasItems = false;
        boolean split = false;
        for (PdfExportCore.Block b : blocks) {
            if (b.type != PdfExportCore.LIST_ITEM) continue;
            String text = b.plainText().trim();
            if (text.length() == 0) continue;
            hasItems = true;
            if (splitPair(text) != null) split = true;
        }
        List<String> header = new ArrayList<String>();
        if (hasItems) {
            header.add("Item");
            if (split) header.add("Amount");
        } else {
            header.add(title);
        }
        sheet.rows.add(header);
        int titleIndex = PdfExportCore.titleBlockIndex(blocks);
        for (int i = 0; i < blocks.size(); i++) {
            if (i == titleIndex) continue;
            PdfExportCore.Block b = blocks.get(i);
            if (b.type == PdfExportCore.LIST_ITEM) {
                String text = b.plainText().trim();
                if (text.length() == 0) continue;
                String[] pair = splitPair(text);
                List<String> row = new ArrayList<String>();
                if (pair != null) {
                    row.add(pair[0]);
                    row.add(pair[1]);
                } else {
                    row.add(text);
                    if (split) row.add("");
                }
                sheet.rows.add(row);
            } else if (b.type == PdfExportCore.CODE) {
                for (String line : b.code.split("\n", -1)) {
                    if (line.trim().length() == 0) continue;
                    List<String> row = new ArrayList<String>();
                    row.add(line);
                    if (split) row.add("");
                    sheet.rows.add(row);
                }
            } else if (b.type == PdfExportCore.HEADING
                    || b.type == PdfExportCore.PARAGRAPH
                    || b.type == PdfExportCore.QUOTE) {
                String text = b.plainText().trim();
                if (text.length() == 0) continue;
                List<String> row = new ArrayList<String>();
                row.add(text);
                if (split) row.add("");
                sheet.rows.add(row);
            }
        }
        if (sheet.rows.size() == 1) {
            List<String> row = new ArrayList<String>();
            row.add("(empty)");
            sheet.rows.add(row);
        }
        return sheet;
    }

    /** "Rent: $1,200" / "Rent - $1,200" -> {Rent, $1,200}, else null. */
    private static String[] splitPair(String text) {
        String[] seps = {": ", " \u2014 ", " \u2013 ", " - "};
        for (String sep : seps) {
            int at = text.indexOf(sep);
            if (at > 0 && at < text.length() - sep.length()) {
                String right = text.substring(at + sep.length()).trim();
                // Only split when the right side looks like a value,
                // so "Note - bring snacks" stays one cell.
                if (numberOf(right) != null || right.startsWith("=")) {
                    return new String[]{
                            text.substring(0, at).trim(), right};
                }
            }
        }
        return null;
    }

    private static List<List<String>> parseCsv(String csv) {
        List<List<String>> rows = new ArrayList<List<String>>();
        List<String> row = new ArrayList<String>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        int cells = 0;
        String s = csv == null ? "" : csv;
        for (int i = 0; i < s.length() && cells <= MAX_TOTAL_CELLS; i++) {
            char c = s.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < s.length() && s.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    cell.append(c);
                }
            } else if (c == '"' && cell.length() == 0) {
                quoted = true;
            } else if (c == ',') {
                cells++;
                if (row.size() < 64) row.add(cell.toString().trim());
                cell.setLength(0);
            } else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < s.length()
                        && s.charAt(i + 1) == '\n') i++;
                cells++;
                if (row.size() < 64) row.add(cell.toString().trim());
                cell.setLength(0);
                rows.add(row);
                row = new ArrayList<String>();
            } else {
                cell.append(c);
            }
        }
        if ((cell.length() > 0 || !row.isEmpty())
                && cells <= MAX_TOTAL_CELLS) {
            if (row.size() < 64) row.add(cell.toString().trim());
            rows.add(row);
        }
        // Drop trailing blank rows a final newline leaves behind.
        while (!rows.isEmpty()) {
            List<String> last = rows.get(rows.size() - 1);
            boolean blank = true;
            for (String v : last) if (v.length() > 0) blank = false;
            if (!blank) break;
            rows.remove(rows.size() - 1);
        }
        return rows;
    }

    /** Excel sheet names: 31 chars, no []:*?/\, unique, never blank. */
    private static void nameSheets(List<Sheet> sheets, String title) {
        Set<String> used = new HashSet<String>();
        for (int i = 0; i < sheets.size(); i++) {
            Sheet sheet = sheets.get(i);
            String name = sheet.name == null ? "" : sheet.name;
            name = WHITESPACE_RE.matcher(
                    SHEET_NAME_BAD_RE.matcher(name).replaceAll(" "))
                    .replaceAll(" ").trim();
            if (name.length() == 0) {
                name = sheets.size() == 1 ? title : "Sheet " + (i + 1);
                name = WHITESPACE_RE.matcher(
                        SHEET_NAME_BAD_RE.matcher(name).replaceAll(" "))
                        .replaceAll(" ").trim();
            }
            name = clipCp(name, 31).trim();
            /* Excel also forbids a leading/trailing apostrophe, the
               reserved name History, and anything that looks like a
               cell reference (Q1, AB12) -- each makes a workbook
               Excel refuses or demands to repair (audit 0.99.4). */
            name = APOSTROPHES_RE.matcher(name).replaceAll("").trim();
            if (name.equalsIgnoreCase("History")
                    || CELL_REF_NAME_RE.matcher(name).matches()
                    || RC_NAME_RE.matcher(name).matches()
                    || name.equalsIgnoreCase("C")
                    || name.equalsIgnoreCase("R")) {
                name = clipCp(name, 25).trim() + " sheet";
            }
            if (name.length() == 0) name = "Sheet " + (i + 1);
            String base = name;
            int n = 2;
            while (!used.add(name.toLowerCase(Locale.US))) {
                String suffix = " (" + n++ + ")";
                name = clipCp(base, 31 - suffix.length())
                        .trim() + suffix;
            }
            sheet.name = name;
        }
    }

    // ---- spreadsheet: cell typing ------------------------------------

    // Style indexes into xl/styles.xml cellXfs, in order there.
    private static final int STYLE_HEADER = 1;
    private static final int STYLE_TEXT = 2;
    private static final int STYLE_INT = 3;
    private static final int STYLE_DECIMAL = 4;
    private static final int STYLE_MONEY = 5;
    private static final int STYLE_PERCENT = 6; // 0.00%
    private static final int STYLE_EURO = 7;
    private static final int STYLE_POUND = 8;
    // Percent keeps the decimals it was written with (0.99.12):
    // 60% shows as 60%, 2.5% as 2.5%, 12.345% as 12.345%.
    private static final int STYLE_PERCENT_0 = 9;  // 0%
    private static final int STYLE_PERCENT_1 = 10; // 0.0%
    private static final int STYLE_PERCENT_3 = 11; // 0.000%
    private static final int STYLE_PERCENT_4 = 12; // 0.0000%

    private static final class CellValue {
        boolean numeric;
        boolean formula;
        double value;
        int style = STYLE_TEXT;
    }

    /**
     * A cell's numeric reading, or null for plain text. Currency
     * signs (either side of the sign: -$5 and $-5), properly
     * grouped thousands commas, (parenthesised) negatives and a
     * trailing % are understood; anything with letters left over
     * is text, so "3 apples" never becomes 3. Commas that are not
     * thousands grouping ("1,2,3") and money that is also a
     * percent ("$1,200%") stay text rather than being silently
     * rewritten into a different number (audit 0.99.12).
     */
    private static CellValue numberOf(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.length() == 0) return null;
        CellValue out = new CellValue();
        out.numeric = true;
        boolean negative = false;
        if (s.startsWith("(") && s.endsWith(")") && s.length() > 2) {
            negative = true;
            s = s.substring(1, s.length() - 1).trim();
        }
        boolean signed = false;
        if (s.startsWith("-") || s.startsWith("+")) {
            signed = s.startsWith("-");
            s = s.substring(1).trim();
            if (s.startsWith("-") || s.startsWith("+")) return null;
        }
        int moneyStyle = 0;
        if (s.startsWith("$")) moneyStyle = STYLE_MONEY;
        else if (s.startsWith("\u20AC")) moneyStyle = STYLE_EURO;
        else if (s.startsWith("\u00A3")) moneyStyle = STYLE_POUND;
        boolean money = moneyStyle != 0;
        if (money) s = s.substring(1).trim();
        boolean percent = false;
        if (s.endsWith("%")) {
            percent = true;
            s = s.substring(0, s.length() - 1).trim();
        }
        if (money && percent) return null;
        /* "-$-5" is not a number anyone wrote on purpose. */
        if ((negative || signed) && s.startsWith("+")) return null;
        if (signed && s.startsWith("-")) return null;
        /* Internal spaces are not grouping here: "1 2 3" is three
           numbers or a code, never 123. */
        if (s.indexOf(' ') >= 0 || s.indexOf('\t') >= 0) return null;
        /* Thousands commas only where thousands go: a 1-3 digit
           head, then groups of exactly three, before any decimal
           point or exponent. */
        if (!NUMBER_RE.matcher(s).matches()
                && !FRACTION_RE.matcher(s).matches()) {
            return null;
        }
        String digits = s.replace(",", "");
        /* Leading-zero codes (01234) are identifiers, not amounts:
           keep them text so the zeros survive. */
        if (LEADING_ZERO_RE.matcher(digits).matches()
                && !money && !percent) return null;
        /* Past 15 significant digits a double silently rounds the
           user's number; keep the exact text instead. */
        String sig = LEADING_ZEROS_RE.matcher(
                NON_DIGIT_RE.matcher(digits).replaceAll(""))
                .replaceAll("");
        if (sig.length() > 15) return null;
        try {
            out.value = Double.parseDouble(digits);
        } catch (NumberFormatException e) {
            return null;
        }
        /* A several-hundred-digit number parses to Infinity, which
           written into the sheet corrupts the workbook. */
        if (Double.isInfinite(out.value) || Double.isNaN(out.value)) {
            return null;
        }
        if (negative || signed) out.value = -Math.abs(out.value);
        if (percent) {
            out.value /= 100.0;
            out.style = percentStyle(s);
        } else if (money) {
            out.style = moneyStyle;
        } else if (digits.contains(".")) {
            out.style = STYLE_DECIMAL;
        } else {
            out.style = STYLE_INT;
        }
        return out;
    }

    /** Percent style matching the decimals as written. */
    private static int percentStyle(String digits) {
        String mantissa = digits;
        int e = Math.max(mantissa.indexOf('e'), mantissa.indexOf('E'));
        if (e >= 0) mantissa = mantissa.substring(0, e);
        int dot = mantissa.indexOf('.');
        int decimals = dot < 0 ? 0 : mantissa.length() - dot - 1;
        if (decimals == 0) return STYLE_PERCENT_0;
        if (decimals == 1) return STYLE_PERCENT_1;
        if (decimals == 2) return STYLE_PERCENT;
        if (decimals == 3) return STYLE_PERCENT_3;
        return STYLE_PERCENT_4;
    }

    /* Allowlisted functions and their argument counts: {min, max},
       max -1 for unbounded. Anything else a model writes after
       "=" (WEBSERVICE, HYPERLINK, INDIRECT, IMPORTXML, NOW...)
       stays inert text: a spreadsheet must never phone home or
       pull other data when opened. */
    private static final java.util.Map<String, int[]> SAFE_FUNCTIONS =
            new java.util.HashMap<String, int[]>();
    static {
        SAFE_FUNCTIONS.put("SUM", new int[]{1, -1});
        SAFE_FUNCTIONS.put("AVERAGE", new int[]{1, -1});
        SAFE_FUNCTIONS.put("MIN", new int[]{1, -1});
        SAFE_FUNCTIONS.put("MAX", new int[]{1, -1});
        SAFE_FUNCTIONS.put("COUNT", new int[]{1, -1});
        SAFE_FUNCTIONS.put("COUNTA", new int[]{1, -1});
        SAFE_FUNCTIONS.put("PRODUCT", new int[]{1, -1});
        SAFE_FUNCTIONS.put("MEDIAN", new int[]{1, -1});
        SAFE_FUNCTIONS.put("STDEV", new int[]{1, -1});
        SAFE_FUNCTIONS.put("ROUND", new int[]{2, 2});
        SAFE_FUNCTIONS.put("POWER", new int[]{2, 2});
        SAFE_FUNCTIONS.put("MOD", new int[]{2, 2});
        SAFE_FUNCTIONS.put("ABS", new int[]{1, 1});
        SAFE_FUNCTIONS.put("SQRT", new int[]{1, 1});
        SAFE_FUNCTIONS.put("INT", new int[]{1, 1});
        SAFE_FUNCTIONS.put("IF", new int[]{2, 3});
    }

    /**
     * A formula is live only if it parses whole as plain
     * arithmetic over in-workbook cell refs (absolute $A$1
     * included) with allowlisted functions. A real grammar, not
     * a character allowlist: "=SUM(", "=A1+", "=SUM(A1) B2" and
     * "=1..2" used to pass the old check and land in the sheet
     * as formulas Excel has to repair (audit 0.99.12).
     */
    private static boolean safeFormula(String body) {
        if (body == null || body.length() == 0
                || body.length() > 500) {
            return false;
        }
        FormulaParser parser = new FormulaParser(body);
        return parser.parseAll();
    }

    private static final class FormulaParser {
        private final String s;
        private int at;

        FormulaParser(String s) {
            this.s = s;
        }

        boolean parseAll() {
            if (!comparison()) return false;
            skipSpaces();
            return at == s.length();
        }

        private void skipSpaces() {
            while (at < s.length() && s.charAt(at) == ' ') at++;
        }

        private boolean eat(char c) {
            skipSpaces();
            if (at < s.length() && s.charAt(at) == c) {
                at++;
                return true;
            }
            return false;
        }

        private boolean comparison() {
            if (!additive()) return false;
            while (true) {
                skipSpaces();
                String op = null;
                for (String candidate
                        : new String[]{"<=", ">=", "<>", "<", ">", "="}) {
                    if (s.startsWith(candidate, at)) {
                        op = candidate;
                        break;
                    }
                }
                if (op == null) return true;
                at += op.length();
                if (!additive()) return false;
            }
        }

        private boolean additive() {
            if (!term()) return false;
            while (true) {
                if (eat('+') || eat('-')) {
                    if (!term()) return false;
                } else {
                    return true;
                }
            }
        }

        private boolean term() {
            if (!power()) return false;
            while (true) {
                if (eat('*') || eat('/')) {
                    if (!power()) return false;
                } else {
                    return true;
                }
            }
        }

        private boolean power() {
            if (!unary()) return false;
            while (eat('^')) {
                if (!unary()) return false;
            }
            return true;
        }

        private boolean unary() {
            if (eat('+') || eat('-')) {
                return unary();
            }
            return postfix();
        }

        private boolean postfix() {
            if (!primary()) return false;
            while (eat('%')) {
                // Percent postfix: 50%, A1%.
            }
            return true;
        }

        private boolean primary() {
            skipSpaces();
            if (at >= s.length()) return false;
            char c = s.charAt(at);
            if (c == '(') {
                at++;
                return comparison() && eat(')');
            }
            if (Character.isDigit(c) || c == '.') {
                return numberOrRowRange();
            }
            if (c == '$' || Character.isLetter(c)) {
                return referenceOrCall();
            }
            return false;
        }

        /* A number, or a whole-row range 1:3. "1..2" parses the
           number 1. and then has .2 left over, which parseAll
           rejects: juxtaposition is not an operator. */
        private boolean numberOrRowRange() {
            java.util.regex.Matcher rowRange = FORMULA_ROW_RANGE_RE.matcher(s).region(at, s.length());
            if (rowRange.lookingAt()
                    && rowInBounds(rowRange.group(1))
                    && rowInBounds(rowRange.group(2))) {
                at = rowRange.end();
                return true;
            }
            java.util.regex.Matcher number = FORMULA_NUMBER_RE.matcher(s).region(at, s.length());
            if (!number.lookingAt()) return false;
            at = number.end();
            return true;
        }

        private boolean rowInBounds(String row) {
            try {
                long value = Long.parseLong(row);
                return value >= 1 && value <= 1048576;
            } catch (NumberFormatException e) {
                return false;
            }
        }

        private boolean columnInBounds(String letters) {
            int col = 0;
            String upper = letters.toUpperCase(Locale.US);
            for (int i = 0; i < upper.length(); i++) {
                col = col * 26 + (upper.charAt(i) - 'A' + 1);
            }
            return col >= 1 && col <= 16384;
        }

        /* A cell ref or range ($A$1, A1:B2), a whole-column range
           (A:B), TRUE/FALSE, or an allowlisted function call. */
        private boolean referenceOrCall() {
            java.util.regex.Matcher cell = FORMULA_CELL_RE.matcher(s).region(at, s.length());
            if (cell.lookingAt()) {
                /* A ref immediately followed by a letter, digit or
                   underscore is a longer name, not a ref: A1B,
                   LOG10 (a function we do not allowlist). */
                int end = cell.end();
                if (end < s.length()) {
                    char next = s.charAt(end);
                    if (Character.isLetterOrDigit(next)
                            || next == '_' || next == '(') {
                        return false;
                    }
                }
                if (!columnInBounds(cell.group(1))
                        || !rowInBounds(cell.group(2))) {
                    return false;
                }
                if (cell.group(3) != null
                        && (!columnInBounds(cell.group(3))
                                || !rowInBounds(cell.group(4)))) {
                    return false;
                }
                at = end;
                return true;
            }
            java.util.regex.Matcher columns = FORMULA_COLUMNS_RE.matcher(s).region(at, s.length());
            if (columns.lookingAt()) {
                int end = columns.end();
                if (end < s.length()
                        && (Character.isLetterOrDigit(s.charAt(end))
                                || s.charAt(end) == '_')) {
                    return false;
                }
                if (!columnInBounds(columns.group(1))
                        || !columnInBounds(columns.group(2))) {
                    return false;
                }
                at = end;
                return true;
            }
            java.util.regex.Matcher name = FORMULA_NAME_RE.matcher(s).region(at, s.length());
            if (!name.lookingAt()) return false;
            String word = name.group().toUpperCase(Locale.US);
            int afterName = name.end();
            if (word.equals("TRUE") || word.equals("FALSE")) {
                at = afterName;
                return true;
            }
            int[] arity = SAFE_FUNCTIONS.get(word);
            if (arity == null) return false;
            at = afterName;
            if (!eat('(')) return false;
            int args = 0;
            if (!eat(')')) {
                while (true) {
                    if (!comparison()) return false;
                    args++;
                    if (eat(',')) continue;
                    if (eat(')')) break;
                    return false;
                }
            }
            return args >= arity[0]
                    && (arity[1] < 0 || args <= arity[1]);
        }
    }

    private static CellValue cellValue(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.length() > 1 && s.startsWith("=")
                && safeFormula(s.substring(1))) {
            CellValue out = new CellValue();
            out.formula = true;
            out.numeric = true;
            out.style = STYLE_DECIMAL;
            return out;
        }
        CellValue number = numberOf(s);
        return number != null ? number : new CellValue();
    }

    private static String columnName(int index) {
        StringBuilder name = new StringBuilder();
        int n = index;
        do {
            name.insert(0, (char) ('A' + n % 26));
            n = n / 26 - 1;
        } while (n >= 0);
        return name.toString();
    }

    private static String sheetXml(Sheet sheet) {
        int cols = 1;
        for (List<String> row : sheet.rows) {
            cols = Math.max(cols, row.size());
        }
        StringBuilder xml = new StringBuilder();
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"")
                .append(" standalone=\"yes\"?>")
                .append("<worksheet xmlns=\"http://schemas.openxmlformats")
                .append(".org/spreadsheetml/2006/main\">")
                .append("<dimension ref=\"A1:")
                .append(columnName(cols - 1))
                .append(Math.max(1, sheet.rows.size())).append("\"/>")
                .append("<sheetViews><sheetView workbookViewId=\"0\">");
        if (sheet.rows.size() > 1) {
            xml.append("<pane ySplit=\"1\" topLeftCell=\"A2\"")
                    .append(" activePane=\"bottomLeft\" state=\"frozen\"/>")
                    .append("<selection pane=\"bottomLeft\"")
                    .append(" activeCell=\"A2\" sqref=\"A2\"/>");
        }
        xml.append("</sheetView></sheetViews>")
                .append("<sheetFormatPr defaultRowHeight=\"15\"/>")
                .append("<cols>");
        for (int c = 0; c < cols; c++) {
            int longest = 0;
            for (List<String> row : sheet.rows) {
                if (c < row.size()) {
                    longest = Math.max(longest, row.get(c).length());
                }
            }
            int width = Math.max(12, Math.min(44, longest + 3));
            xml.append("<col min=\"").append(c + 1)
                    .append("\" max=\"").append(c + 1)
                    .append("\" width=\"").append(width)
                    .append("\" customWidth=\"1\"/>");
        }
        xml.append("</cols><sheetData>");
        for (int r = 0; r < sheet.rows.size(); r++) {
            List<String> row = sheet.rows.get(r);
            xml.append("<row r=\"").append(r + 1).append("\"");
            if (r == 0) xml.append(" ht=\"22\" customHeight=\"1\"");
            xml.append(">");
            for (int c = 0; c < row.size(); c++) {
                String text = row.get(c);
                /* Excel's per-cell limit; past it the file is corrupt. */
                if (text.codePointCount(0, text.length()) > 32767) {
                    text = clipCp(text, 32766) + "\u2026";
                }
                String ref = columnName(c) + (r + 1);
                if (r == 0) {
                    xml.append("<c r=\"").append(ref)
                            .append("\" s=\"").append(STYLE_HEADER)
                            .append("\" t=\"inlineStr\"><is><t")
                            .append(" xml:space=\"preserve\">")
                            .append(esc(text)).append("</t></is></c>");
                    continue;
                }
                CellValue value = cellValue(text);
                if (value.formula) {
                    xml.append("<c r=\"").append(ref)
                            .append("\" s=\"").append(value.style)
                            .append("\"><f>")
                            .append(esc(text.trim().substring(1)))
                            .append("</f></c>");
                } else if (value.numeric) {
                    xml.append("<c r=\"").append(ref)
                            .append("\" s=\"").append(value.style)
                            .append("\"><v>")
                            .append(numberText(value.value))
                            .append("</v></c>");
                } else if (text.length() > 0) {
                    xml.append("<c r=\"").append(ref)
                            .append("\" s=\"").append(STYLE_TEXT)
                            .append("\" t=\"inlineStr\"><is><t")
                            .append(" xml:space=\"preserve\">")
                            .append(esc(text)).append("</t></is></c>");
                }
            }
            xml.append("</row>");
        }
        xml.append("</sheetData>");
        if (sheet.rows.size() > 1) {
            xml.append("<autoFilter ref=\"A1:")
                    .append(columnName(cols - 1))
                    .append(sheet.rows.size()).append("\"/>");
        }
        xml.append("</worksheet>");
        return xml.toString();
    }

    private static String numberText(double value) {
        if (value == Math.rint(value) && Math.abs(value) < 1e15) {
            return String.valueOf((long) value);
        }
        return String.valueOf(value);
    }

    private static final String XLSX_STYLES =
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<styleSheet xmlns=\"http://schemas.openxmlformats.org/"
            + "spreadsheetml/2006/main\">"
            + "<numFmts count=\"6\"><numFmt numFmtId=\"164\""
            + " formatCode=\"&quot;$&quot;#,##0.00\"/>"
            + "<numFmt numFmtId=\"165\""
            + " formatCode=\"&quot;\u20AC&quot;#,##0.00\"/>"
            + "<numFmt numFmtId=\"166\""
            + " formatCode=\"&quot;\u00A3&quot;#,##0.00\"/>"
            + "<numFmt numFmtId=\"167\" formatCode=\"0.0%\"/>"
            + "<numFmt numFmtId=\"168\" formatCode=\"0.000%\"/>"
            + "<numFmt numFmtId=\"169\""
            + " formatCode=\"0.0000%\"/></numFmts>"
            + "<fonts count=\"2\">"
            + "<font><sz val=\"11\"/><name val=\"Calibri\"/></font>"
            + "<font><b/><sz val=\"11\"/><color rgb=\"FFFFFFFF\"/>"
            + "<name val=\"Calibri\"/></font></fonts>"
            + "<fills count=\"3\">"
            + "<fill><patternFill patternType=\"none\"/></fill>"
            + "<fill><patternFill patternType=\"gray125\"/></fill>"
            + "<fill><patternFill patternType=\"solid\">"
            + "<fgColor rgb=\"FF6D4CF5\"/><bgColor rgb=\"FF6D4CF5\"/>"
            + "</patternFill></fill></fills>"
            + "<borders count=\"2\"><border/>"
            + "<border><left style=\"thin\"><color rgb=\"FFDDDAE8\"/></left>"
            + "<right style=\"thin\"><color rgb=\"FFDDDAE8\"/></right>"
            + "<top style=\"thin\"><color rgb=\"FFDDDAE8\"/></top>"
            + "<bottom style=\"thin\"><color rgb=\"FFDDDAE8\"/></bottom>"
            + "</border></borders>"
            + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\""
            + " fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
            + "<cellXfs count=\"13\">"
            // 0 default
            + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\""
            + " xfId=\"0\"/>"
            // 1 header: bold white on prism violet, centred, wrapped
            + "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"1\""
            + " xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\""
            + " applyAlignment=\"1\"><alignment horizontal=\"center\""
            + " vertical=\"center\" wrapText=\"1\"/></xf>"
            // 2 text
            + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"1\""
            + " xfId=\"0\" applyBorder=\"1\" applyAlignment=\"1\">"
            + "<alignment vertical=\"top\" wrapText=\"1\"/></xf>"
            // 3 integer, 4 decimal, 5 money, 6 percent
            + "<xf numFmtId=\"3\" fontId=\"0\" fillId=\"0\" borderId=\"1\""
            + " xfId=\"0\" applyNumberFormat=\"1\" applyBorder=\"1\"/>"
            + "<xf numFmtId=\"4\" fontId=\"0\" fillId=\"0\" borderId=\"1\""
            + " xfId=\"0\" applyNumberFormat=\"1\" applyBorder=\"1\"/>"
            + "<xf numFmtId=\"164\" fontId=\"0\" fillId=\"0\" borderId=\"1\""
            + " xfId=\"0\" applyNumberFormat=\"1\" applyBorder=\"1\"/>"
            + "<xf numFmtId=\"10\" fontId=\"0\" fillId=\"0\" borderId=\"1\""
            + " xfId=\"0\" applyNumberFormat=\"1\" applyBorder=\"1\"/>"
            // 7 euro, 8 pound: never silently re-denominate money
            + "<xf numFmtId=\"165\" fontId=\"0\" fillId=\"0\" borderId=\"1\""
            + " xfId=\"0\" applyNumberFormat=\"1\" applyBorder=\"1\"/>"
            + "<xf numFmtId=\"166\" fontId=\"0\" fillId=\"0\" borderId=\"1\""
            + " xfId=\"0\" applyNumberFormat=\"1\" applyBorder=\"1\"/>"
            // 9-12 percent at 0/1/3/4 decimals, as written
            + "<xf numFmtId=\"9\" fontId=\"0\" fillId=\"0\" borderId=\"1\""
            + " xfId=\"0\" applyNumberFormat=\"1\" applyBorder=\"1\"/>"
            + "<xf numFmtId=\"167\" fontId=\"0\" fillId=\"0\" borderId=\"1\""
            + " xfId=\"0\" applyNumberFormat=\"1\" applyBorder=\"1\"/>"
            + "<xf numFmtId=\"168\" fontId=\"0\" fillId=\"0\" borderId=\"1\""
            + " xfId=\"0\" applyNumberFormat=\"1\" applyBorder=\"1\"/>"
            + "<xf numFmtId=\"169\" fontId=\"0\" fillId=\"0\" borderId=\"1\""
            + " xfId=\"0\" applyNumberFormat=\"1\" applyBorder=\"1\"/>"
            + "</cellXfs>"
            + "<cellStyles count=\"1\"><cellStyle name=\"Normal\""
            + " xfId=\"0\" builtinId=\"0\"/></cellStyles></styleSheet>";

    static byte[] xlsx(String markdown, String titleHint)
            throws IOException {
        List<PdfExportCore.Block> blocks = PdfExportCore.parse(markdown);
        String title = PdfExportCore.titleOf(blocks, titleHint);
        List<Sheet> sheets = sheetsOf(blocks, title);
        StringBuilder types = new StringBuilder(
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Types xmlns=\"http://schemas.openxmlformats.org/"
                + "package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/"
                + "vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Override PartName=\"/xl/workbook.xml\" ContentType=\""
                + "application/vnd.openxmlformats-officedocument."
                + "spreadsheetml.sheet.main+xml\"/>"
                + "<Override PartName=\"/xl/styles.xml\" ContentType=\""
                + "application/vnd.openxmlformats-officedocument."
                + "spreadsheetml.styles+xml\"/>"
                + "<Override PartName=\"/docProps/core.xml\" ContentType=\""
                + "application/vnd.openxmlformats-package.core-properties"
                + "+xml\"/>");
        StringBuilder workbook = new StringBuilder(
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<workbook xmlns=\"http://schemas.openxmlformats.org/"
                + "spreadsheetml/2006/main\" xmlns:r=\"http://schemas."
                + "openxmlformats.org/officeDocument/2006/relationships\">"
                + "<sheets>");
        StringBuilder rels = new StringBuilder(
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats"
                + ".org/package/2006/relationships\">");
        List<String[]> entries = new ArrayList<String[]>();
        for (int i = 0; i < sheets.size(); i++) {
            types.append("<Override PartName=\"/xl/worksheets/sheet")
                    .append(i + 1).append(".xml\" ContentType=\"application"
                    + "/vnd.openxmlformats-officedocument.spreadsheetml."
                    + "worksheet+xml\"/>");
            workbook.append("<sheet name=\"")
                    .append(esc(sheets.get(i).name))
                    .append("\" sheetId=\"").append(i + 1)
                    .append("\" r:id=\"rId").append(i + 1).append("\"/>");
            rels.append("<Relationship Id=\"rId").append(i + 1)
                    .append("\" Type=\"http://schemas.openxmlformats.org/"
                    + "officeDocument/2006/relationships/worksheet\""
                    + " Target=\"worksheets/sheet").append(i + 1)
                    .append(".xml\"/>");
        }
        types.append("</Types>");
        workbook.append("</sheets><calcPr fullCalcOnLoad=\"1\"/></workbook>");
        rels.append("<Relationship Id=\"rId").append(sheets.size() + 1)
                .append("\" Type=\"http://schemas.openxmlformats.org/"
                + "officeDocument/2006/relationships/styles\""
                + " Target=\"styles.xml\"/></Relationships>");
        entries.add(new String[]{"[Content_Types].xml", types.toString()});
        entries.add(new String[]{"_rels/.rels",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats"
                + ".org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas."
                + "openxmlformats.org/officeDocument/2006/relationships/"
                + "officeDocument\" Target=\"xl/workbook.xml\"/>"
                + "<Relationship Id=\"rId2\" Type=\"http://schemas."
                + "openxmlformats.org/package/2006/relationships/metadata/"
                + "core-properties\" Target=\"docProps/core.xml\"/>"
                + "</Relationships>"});
        entries.add(new String[]{"docProps/core.xml", coreProps(title)});
        entries.add(new String[]{"xl/workbook.xml", workbook.toString()});
        entries.add(new String[]{"xl/_rels/workbook.xml.rels",
                rels.toString()});
        entries.add(new String[]{"xl/styles.xml", XLSX_STYLES});
        for (int i = 0; i < sheets.size(); i++) {
            entries.add(new String[]{"xl/worksheets/sheet" + (i + 1)
                    + ".xml", sheetXml(sheets.get(i))});
        }
        return zip(entries.toArray(new String[0][]));
    }

    // ---- Word document -----------------------------------------------

    private static String runXml(PdfExportCore.Run run, boolean boldAll) {
        return runXml(run, boldAll, 0);
    }

    /** halfPt > 0 sets an explicit size (wide tables, M8). */
    private static String runXml(PdfExportCore.Run run, boolean boldAll,
                                 int halfPt) {
        StringBuilder xml = new StringBuilder("<w:r>");
        boolean styled = run.bold || boldAll || run.italic || run.code
                || majorityRtl(run.text) || halfPt > 0;
        if (styled) {
            xml.append("<w:rPr>");
            if (run.code) {
                xml.append("<w:rFonts w:ascii=\"Consolas\""
                        + " w:hAnsi=\"Consolas\"/>")
                        .append("<w:shd w:val=\"clear\" w:color=\"auto\""
                                + " w:fill=\"F2F0FA\"/>");
            }
            if (run.bold || boldAll) xml.append("<w:b/>");
            if (run.italic) xml.append("<w:i/>");
            if (majorityRtl(run.text)) xml.append("<w:rtl/>");
            if (halfPt > 0) {
                xml.append("<w:sz w:val=\"").append(halfPt).append("\"/>");
            }
            xml.append("</w:rPr>");
        }
        String[] parts = run.text.split("\t", -1);
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) xml.append("<w:tab/>");
            if (parts[i].length() > 0) {
                xml.append("<w:t xml:space=\"preserve\">")
                        .append(esc(parts[i])).append("</w:t>");
            }
        }
        xml.append("</w:r>");
        return xml.toString();
    }

    private static String runsXml(List<PdfExportCore.Run> runs,
                                  boolean boldAll) {
        return runsXml(runs, boldAll, 0);
    }

    private static String runsXml(List<PdfExportCore.Run> runs,
                                  boolean boldAll, int halfPt) {
        StringBuilder xml = new StringBuilder();
        for (PdfExportCore.Run run : runs) {
            xml.append(runXml(run, boldAll, halfPt));
        }
        return xml.toString();
    }

    private static boolean majorityRtl(String text) {
        if (text == null) return false;
        text = TAG_RE.matcher(text).replaceAll("");
        int rtl = 0;
        int ltr = 0;
        for (int i = 0; i < text.length();) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if ((cp >= 0x0590 && cp <= 0x08FF)
                    || (cp >= 0xFB1D && cp <= 0xFDFF)
                    || (cp >= 0xFE70 && cp <= 0xFEFF)) rtl++;
            else if (Character.isLetter(cp)) ltr++;
        }
        return rtl > 0 && rtl >= ltr;
    }

    private static String paragraph(String style, String inner,
                                    String extraProps) {
        StringBuilder xml = new StringBuilder("<w:p><w:pPr>");
        if (style != null) {
            xml.append("<w:pStyle w:val=\"").append(style).append("\"/>");
        }
        if (extraProps != null) xml.append(extraProps);
        if (majorityRtl(inner)) xml.append("<w:bidi/>");
        xml.append("</w:pPr>").append(inner).append("</w:p>");
        return xml.toString();
    }

    private static String tableXml(PdfExportCore.Block table) {
        int cols = Math.max(1, table.columns);
        int rows = table.rows.size() / cols;
        StringBuilder xml = new StringBuilder();
        /* Wide tables (M8): the grid must sum to the page width
           (9638 twips between the margins), not 360 twips a column
           however many columns there are, and the type shrinks so
           cells wrap instead of running off the page. */
        int halfPt = cols > 16 ? 14 : cols > 10 ? 16 : cols > 6 ? 18 : 0;
        xml.append("<w:tbl><w:tblPr><w:tblW w:w=\"9638\" w:type=\"dxa\"/>")
                .append("<w:tblBorders>");
        for (String edge : new String[]{"top", "left", "bottom", "right",
                "insideH", "insideV"}) {
            xml.append("<w:").append(edge)
                    .append(" w:val=\"single\" w:sz=\"4\" w:space=\"0\""
                            + " w:color=\"DDDAE8\"/>");
        }
        xml.append("</w:tblBorders><w:tblLayout w:type=\"fixed\"/>"
                + "</w:tblPr><w:tblGrid>");
        int colWidth = Math.max(1, 9638 / cols);
        for (int c = 0; c < cols; c++) {
            int width = c == cols - 1
                    ? 9638 - colWidth * (cols - 1) : colWidth;
            xml.append("<w:gridCol w:w=\"").append(width)
                    .append("\"/>");
        }
        xml.append("</w:tblGrid>");
        for (int r = 0; r < rows; r++) {
            xml.append("<w:tr>");
            if (r == 0) {
                xml.append("<w:trPr><w:tblHeader w:val=\"true\"/></w:trPr>");
            }
            for (int c = 0; c < cols; c++) {
                int width = c == cols - 1
                        ? 9638 - colWidth * (cols - 1) : colWidth;
                xml.append("<w:tc><w:tcPr><w:tcW w:w=\"").append(width)
                        .append("\" w:type=\"dxa\"/>");
                if (r == 0) {
                    xml.append("<w:shd w:val=\"clear\" w:color=\"auto\""
                            + " w:fill=\"E4DEFc\"/>");
                }
                xml.append("</w:tcPr>")
                        .append(paragraph(null,
                                runsXml(table.rows.get(r * cols + c),
                                        r == 0, halfPt), null))
                        .append("</w:tc>");
            }
            xml.append("</w:tr>");
        }
        xml.append("</w:tbl>");
        // A table must be followed by a paragraph in WordprocessingML.
        xml.append(paragraph(null, "", null));
        return xml.toString();
    }

    private static final String DOCX_STYLES =
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<w:styles xmlns:w=\"http://schemas.openxmlformats.org/"
            + "wordprocessingml/2006/main\">"
            + "<w:docDefaults><w:rPrDefault><w:rPr>"
            + "<w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\"/>"
            + "<w:sz w:val=\"22\"/></w:rPr></w:rPrDefault>"
            + "<w:pPrDefault><w:pPr><w:spacing w:after=\"120\""
            + " w:line=\"276\" w:lineRule=\"auto\"/></w:pPr>"
            + "</w:pPrDefault></w:docDefaults>"
            + "<w:style w:type=\"paragraph\" w:default=\"1\""
            + " w:styleId=\"Normal\"><w:name w:val=\"Normal\"/></w:style>"
            + "<w:style w:type=\"paragraph\" w:styleId=\"Title\">"
            + "<w:name w:val=\"Title\"/><w:basedOn w:val=\"Normal\"/>"
            + "<w:pPr><w:spacing w:after=\"60\"/></w:pPr><w:rPr><w:b/>"
            + "<w:sz w:val=\"44\"/><w:color w:val=\"1C1A26\"/></w:rPr>"
            + "</w:style>"
            + "<w:style w:type=\"paragraph\" w:styleId=\"Subtitle\">"
            + "<w:name w:val=\"Subtitle\"/><w:basedOn w:val=\"Normal\"/>"
            + "<w:rPr><w:sz w:val=\"19\"/><w:color w:val=\"5D596E\"/>"
            + "</w:rPr></w:style>"
            + headingStyle("Heading1", "heading 1", 36, "240")
            + headingStyle("Heading2", "heading 2", 31, "200")
            + headingStyle("Heading3", "heading 3", 26, "160")
            + headingStyle("Heading4", "heading 4", 23, "140")
            + headingStyle("Heading5", "heading 5", 21, "120")
            + headingStyle("Heading6", "heading 6", 19, "120")
            + "<w:style w:type=\"paragraph\" w:styleId=\"ListBullet\">"
            + "<w:name w:val=\"List Bullet\"/><w:basedOn w:val=\"Normal\"/>"
            + "<w:pPr><w:spacing w:after=\"40\"/></w:pPr></w:style>"
            + "<w:style w:type=\"paragraph\" w:styleId=\"ListNumber\">"
            + "<w:name w:val=\"List Number\"/><w:basedOn w:val=\"Normal\"/>"
            + "<w:pPr><w:spacing w:after=\"40\"/></w:pPr></w:style>"
            + "<w:style w:type=\"paragraph\" w:styleId=\"Quote\">"
            + "<w:name w:val=\"Quote\"/><w:basedOn w:val=\"Normal\"/>"
            + "<w:pPr><w:ind w:left=\"720\"/><w:pBdr><w:left"
            + " w:val=\"single\" w:sz=\"12\" w:space=\"8\""
            + " w:color=\"6D4CF5\"/></w:pBdr></w:pPr>"
            + "<w:rPr><w:i/></w:rPr></w:style>"
            + "<w:style w:type=\"paragraph\" w:styleId=\"Code\">"
            + "<w:name w:val=\"Code\"/><w:basedOn w:val=\"Normal\"/>"
            + "<w:pPr><w:spacing w:after=\"0\" w:line=\"240\""
            + " w:lineRule=\"auto\"/><w:shd w:val=\"clear\""
            + " w:color=\"auto\" w:fill=\"F2F0FA\"/></w:pPr>"
            + "<w:rPr><w:rFonts w:ascii=\"Consolas\" w:hAnsi=\"Consolas\"/>"
            + "<w:sz w:val=\"19\"/><w:color w:val=\"332A5E\"/></w:rPr>"
            + "</w:style></w:styles>";

    private static String headingStyle(String id, String name, int halfPt,
                                       String before) {
        return "<w:style w:type=\"paragraph\" w:styleId=\"" + id + "\">"
                + "<w:name w:val=\"" + name + "\"/>"
                + "<w:basedOn w:val=\"Normal\"/><w:next w:val=\"Normal\"/>"
                + "<w:pPr><w:keepNext/><w:spacing w:before=\"" + before
                + "\" w:after=\"80\"/></w:pPr>"
                + "<w:rPr><w:b/><w:sz w:val=\"" + halfPt + "\"/>"
                + "<w:color w:val=\"1C1A26\"/></w:rPr></w:style>";
    }

    /** Bullet + decimal abstract numbering; one num per list group. */
    private static String numberingXml(List<Integer> groupKinds,
            List<Integer> groupStarts) {
        StringBuilder xml = new StringBuilder(
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<w:numbering xmlns:w=\"http://schemas.openxmlformats"
                + ".org/wordprocessingml/2006/main\">");
        for (int kind = 0; kind < 2; kind++) {
            xml.append("<w:abstractNum w:abstractNumId=\"").append(kind)
                    .append("\">");
            for (int level = 0; level < 4; level++) {
                xml.append("<w:lvl w:ilvl=\"").append(level).append("\">")
                        .append("<w:start w:val=\"1\"/>")
                        .append("<w:numFmt w:val=\"")
                        .append(kind == 0 ? "bullet" : "decimal")
                        .append("\"/><w:lvlText w:val=\"")
                        .append(kind == 0 ? "\u2022" : "%" + (level + 1) + ".")
                        .append("\"/><w:pPr><w:ind w:left=\"")
                        .append(720 + level * 360)
                        .append("\" w:hanging=\"360\"/></w:pPr></w:lvl>");
            }
            xml.append("</w:abstractNum>");
        }
        for (int i = 0; i < groupKinds.size(); i++) {
            xml.append("<w:num w:numId=\"").append(i + 1)
                    .append("\"><w:abstractNumId w:val=\"")
                    .append(groupKinds.get(i)).append("\"/>");
            int start = i < groupStarts.size() ? groupStarts.get(i) : 1;
            if (start > 1) {
                xml.append("<w:lvlOverride w:ilvl=\"0\">")
                        .append("<w:startOverride w:val=\"")
                        .append(start).append("\"/></w:lvlOverride>");
            }
            xml.append("</w:num>");
        }
        xml.append("</w:numbering>");
        return xml.toString();
    }

    static byte[] docx(String markdown, String titleHint)
            throws IOException {
        List<PdfExportCore.Block> blocks = PdfExportCore.parse(markdown);
        String title = PdfExportCore.titleOf(blocks, titleHint);
        StringBuilder body = new StringBuilder();
        body.append(paragraph("Title",
                runXml(new PdfExportCore.Run(title, true, false, false),
                        true), null));
        String date = new SimpleDateFormat("d MMMM yyyy", Locale.US)
                .format(new Date());
        body.append(paragraph("Subtitle",
                runXml(new PdfExportCore.Run(date, false, false, false),
                        false), null));

        // Each run of same-kind list items is one numbering group, so
        // a second numbered list restarts at 1 like it should.
        List<Integer> groupKinds = new ArrayList<Integer>();
        List<Integer> groupStarts = new ArrayList<Integer>();
        int listNumId = 0;
        int listKind = -1;
        int listPrevNumber = 0;
        int titleIndex = PdfExportCore.titleBlockIndex(blocks);
        int blockIndex = -1;
        for (PdfExportCore.Block b : blocks) {
            blockIndex++;
            if (b.type != PdfExportCore.LIST_ITEM) {
                listKind = -1;
                listPrevNumber = 0;
            }
            switch (b.type) {
                case PdfExportCore.HEADING:
                    if (blockIndex == titleIndex) break;
                    body.append(paragraph(
                            "Heading" + Math.min(6, Math.max(1, b.level)),
                            runsXml(b.runs, true), null));
                    break;
                case PdfExportCore.LIST_ITEM: {
                    boolean numbered = NUMBERED_MARKER_RE.matcher(b.marker).matches();
                    int kind = numbered ? 1 : 0;
                    int number = numbered
                            ? Integer.parseInt(b.marker.replace(".", ""))
                            : 0;
                    // A numbered list that starts again at 1 (or
                    // goes backwards) is a new list, blank line or
                    // not -- the parser leaves no block for the gap.
                    if (kind != listKind
                            || (numbered && number <= listPrevNumber)) {
                        listKind = kind;
                        groupKinds.add(kind);
                        groupStarts.add(numbered ? Math.max(1, number) : 1);
                        listNumId = groupKinds.size();
                    }
                    listPrevNumber = number;
                    List<PdfExportCore.Run> runs = b.runs;
                    if (b.marker.startsWith("[")) {
                        runs = new ArrayList<PdfExportCore.Run>();
                        runs.add(new PdfExportCore.Run(
                                b.marker + " ", false, false, false));
                        runs.addAll(b.runs);
                    }
                    boolean task = b.marker.startsWith("[");
                    String props = task ? null
                            : "<w:numPr><w:ilvl w:val=\""
                            + Math.min(3, b.level)
                            + "\"/><w:numId w:val=\"" + listNumId
                            + "\"/></w:numPr>";
                    body.append(paragraph(
                            task ? null
                                    : numbered ? "ListNumber" : "ListBullet",
                            runsXml(runs, false), props));
                    break;
                }
                case PdfExportCore.CODE:
                    if (b.lang != null && b.lang.length() > 0) {
                        body.append(paragraph("Code",
                                runXml(new PdfExportCore.Run(
                                        b.lang.toUpperCase(Locale.US),
                                        true, false, false), true), null));
                    }
                    for (String line : b.code.split("\n", -1)) {
                        body.append(paragraph("Code",
                                runXml(new PdfExportCore.Run(
                                        line.length() == 0 ? " " : line,
                                        false, false, false), false),
                                null));
                    }
                    body.append(paragraph(null, "", null));
                    break;
                case PdfExportCore.TABLE:
                    body.append(tableXml(b));
                    break;
                case PdfExportCore.QUOTE:
                    body.append(paragraph("Quote",
                            runsXml(b.runs, false), null));
                    break;
                case PdfExportCore.RULE:
                    body.append(paragraph(null, "",
                            "<w:pBdr><w:bottom w:val=\"single\" w:sz=\"4\""
                            + " w:space=\"1\" w:color=\"DDDAE8\"/></w:pBdr>"));
                    break;
                default:
                    body.append(paragraph(null,
                            runsXml(b.runs, false), null));
            }
        }
        if (groupKinds.isEmpty()) groupKinds.add(0);
        String document = "<?xml version=\"1.0\" encoding=\"UTF-8\""
                + " standalone=\"yes\"?>"
                + "<w:document xmlns:w=\"http://schemas.openxmlformats"
                + ".org/wordprocessingml/2006/main\"><w:body>"
                + body
                + "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/>"
                + "<w:pgMar w:top=\"1134\" w:right=\"1134\""
                + " w:bottom=\"1134\" w:left=\"1134\"/></w:sectPr>"
                + "</w:body></w:document>";
        return zip(new String[][]{
                {"[Content_Types].xml",
                        "<?xml version=\"1.0\" encoding=\"UTF-8\""
                        + " standalone=\"yes\"?>"
                        + "<Types xmlns=\"http://schemas.openxmlformats"
                        + ".org/package/2006/content-types\">"
                        + "<Default Extension=\"rels\" ContentType=\""
                        + "application/vnd.openxmlformats-package."
                        + "relationships+xml\"/>"
                        + "<Default Extension=\"xml\" ContentType=\""
                        + "application/xml\"/>"
                        + "<Override PartName=\"/word/document.xml\""
                        + " ContentType=\"application/vnd.openxmlformats-"
                        + "officedocument.wordprocessingml.document"
                        + ".main+xml\"/>"
                        + "<Override PartName=\"/word/styles.xml\""
                        + " ContentType=\"application/vnd.openxmlformats-"
                        + "officedocument.wordprocessingml.styles+xml\"/>"
                        + "<Override PartName=\"/word/numbering.xml\""
                        + " ContentType=\"application/vnd.openxmlformats-"
                        + "officedocument.wordprocessingml.numbering+xml\"/>"
                        + "<Override PartName=\"/docProps/core.xml\""
                        + " ContentType=\"application/vnd.openxmlformats-"
                        + "package.core-properties+xml\"/></Types>"},
                {"_rels/.rels",
                        "<?xml version=\"1.0\" encoding=\"UTF-8\""
                        + " standalone=\"yes\"?>"
                        + "<Relationships xmlns=\"http://schemas."
                        + "openxmlformats.org/package/2006/relationships\">"
                        + "<Relationship Id=\"rId1\" Type=\"http://schemas."
                        + "openxmlformats.org/officeDocument/2006/"
                        + "relationships/officeDocument\""
                        + " Target=\"word/document.xml\"/>"
                        + "<Relationship Id=\"rId2\" Type=\"http://schemas."
                        + "openxmlformats.org/package/2006/relationships/"
                        + "metadata/core-properties\""
                        + " Target=\"docProps/core.xml\"/>"
                        + "</Relationships>"},
                {"docProps/core.xml", coreProps(title)},
                {"word/document.xml", document},
                {"word/styles.xml", DOCX_STYLES},
                {"word/numbering.xml", numberingXml(groupKinds, groupStarts)},
                {"word/_rels/document.xml.rels",
                        "<?xml version=\"1.0\" encoding=\"UTF-8\""
                        + " standalone=\"yes\"?>"
                        + "<Relationships xmlns=\"http://schemas."
                        + "openxmlformats.org/package/2006/relationships\">"
                        + "<Relationship Id=\"rId1\" Type=\"http://schemas."
                        + "openxmlformats.org/officeDocument/2006/"
                        + "relationships/styles\" Target=\"styles.xml\"/>"
                        + "<Relationship Id=\"rId2\" Type=\"http://schemas."
                        + "openxmlformats.org/officeDocument/2006/"
                        + "relationships/numbering\""
                        + " Target=\"numbering.xml\"/></Relationships>"},
        });
    }
}
