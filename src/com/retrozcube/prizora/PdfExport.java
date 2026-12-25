package com.retrozcube.prizora;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Draws a markdown reply as a clean A4 PDF, on the phone (0.11.9).
 *
 * Android's PdfDocument does the file format; PdfExportCore decides
 * what the blocks are; this class is only layout: wrapping styled
 * runs, page breaks, tables, code blocks, a subtle prism spectrum
 * bar, and page numbers. No server, no key, nothing leaves the phone
 * until the user saves or shares the file.
 *
 * Rendered twice: once to count pages, once so the footer can say
 * "Page 2 of 5". Replies are small; the second pass is cheap.
 */
final class PdfExport {

    private static final int PAGE_W = 595;   // A4 at 72dpi
    private static final int PAGE_H = 842;
    private static final float MARGIN = 48f;
    private static final float CONTENT_W = PAGE_W - MARGIN * 2;
    private static final float TOP = 64f;
    private static final float BOTTOM = PAGE_H - 56f;

    private static final int INK = Color.rgb(0x1c, 0x1a, 0x26);
    private static final int MUTED = Color.rgb(0x5d, 0x59, 0x6e);
    private static final int FAINT = Color.rgb(0x8a, 0x86, 0x9c);
    private static final int CODE_BG = Color.rgb(0xf2, 0xf0, 0xfa);
    private static final int CODE_INK = Color.rgb(0x33, 0x2a, 0x5e);
    private static final int LINE = Color.rgb(0xdd, 0xda, 0xe8);
    private static final int[] SPECTRUM = {
            Color.rgb(0xf5, 0x43, 0x4c), Color.rgb(0xf5, 0x8a, 0x1d),
            Color.rgb(0xf7, 0xc9, 0x25), Color.rgb(0x2f, 0xc4, 0x6b),
            Color.rgb(0x2d, 0x9c, 0xdb), Color.rgb(0x6d, 0x4c, 0xf5)};

    private final List<PdfExportCore.Block> blocks;
    private final String title;
    private PdfDocument doc;
    private PdfDocument.Page page;
    private Canvas canvas;
    private float y;
    private int pageNo;
    private int totalPages;

    private PdfExport(List<PdfExportCore.Block> blocks, String title) {
        this.blocks = blocks;
        this.title = title;
    }

    /** The finished PDF bytes. Title hint is the chat title, if any. */
    static byte[] render(String markdown, String titleHint)
            throws IOException {
        List<PdfExportCore.Block> blocks = PdfExportCore.parse(markdown);
        String title = PdfExportCore.titleOf(blocks, titleHint);
        PdfExport first = new PdfExport(blocks, title);
        first.totalPages = 0;
        first.run();
        PdfExport second = new PdfExport(blocks, title);
        second.totalPages = first.pageNo;
        return second.run();
    }

    static String filename(String markdown, String titleHint) {
        return PdfExportCore.filenameFor(PdfExportCore.titleOf(
                PdfExportCore.parse(markdown), titleHint));
    }

    private byte[] run() throws IOException {
        doc = new PdfDocument();
        try {
            pageNo = 0;
            startPage(true);
            drawTitleBlock();
            int titleIndex = PdfExportCore.titleBlockIndex(blocks);
            for (int i = 0; i < blocks.size(); i++) {
                if (i == titleIndex) continue;
                drawBlock(blocks.get(i));
            }
            finishPage();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.writeTo(out);
            return out.toByteArray();
        } finally {
            // Closed on every path, including a throw mid-draw (M8):
            // an unclosed PdfDocument leaks its native pages.
            try { doc.close(); } catch (Exception ignored) { }
            doc = null;
        }
    }

    // ---- pages -------------------------------------------------------

    private void startPage(boolean first) {
        if (pageNo >= 500) {
            throw new IllegalStateException(
                    "That reply is too long to make a PDF from.");
        }
        pageNo++;
        PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(
                PAGE_W, PAGE_H, pageNo).create();
        page = doc.startPage(info);
        canvas = page.getCanvas();
        canvas.drawColor(Color.WHITE);
        spectrumBar(MARGIN, 36f, CONTENT_W, first ? 5f : 3f);
        y = TOP;
        if (!first) {
            Paint p = paint(8.5f, MUTED, false, false);
            canvas.drawText(clipToWidth(clean(title), p, CONTENT_W - 90f),
                    MARGIN, 54f, p);
            y = TOP + 6f;
        }
    }

    private void finishPage() {
        Paint p = paint(8.5f, FAINT, false, false);
        canvas.drawText("Made with Prizora", MARGIN, PAGE_H - 36f, p);
        String label = totalPages > 0
                ? "Page " + pageNo + " of " + totalPages
                : "Page " + pageNo;
        canvas.drawText(label, PAGE_W - MARGIN - p.measureText(label),
                PAGE_H - 36f, p);
        doc.finishPage(page);
    }

    private void newPage() {
        finishPage();
        startPage(false);
    }

    private void ensure(float height) {
        if (y + height > BOTTOM) newPage();
    }

    private void spectrumBar(float x, float top, float width, float height) {
        Paint p = new Paint();
        float seg = width / SPECTRUM.length;
        for (int i = 0; i < SPECTRUM.length; i++) {
            p.setColor(SPECTRUM[i]);
            canvas.drawRect(x + i * seg, top,
                    x + (i + 1) * seg + 0.5f, top + height, p);
        }
    }

    private void drawTitleBlock() {
        Paint titlePaint = paint(22f, INK, true, false);
        List<Line> lines = wrapRuns(singleRun(title, true), 22f,
                CONTENT_W, 0f, 0f);
        for (Line line : lines) {
            ensure(28f);
            drawLine(line, MARGIN, y + 22f);
            y += 28f;
        }
        String date = new SimpleDateFormat("d MMMM yyyy", Locale.US)
                .format(new Date());
        Paint sub = paint(9.5f, MUTED, false, false);
        canvas.drawText(date, MARGIN, y + 14f, sub);
        y += 30f;
    }

    // ---- blocks ------------------------------------------------------

    private void drawBlock(PdfExportCore.Block b) {
        switch (b.type) {
            case PdfExportCore.HEADING: drawHeading(b); break;
            case PdfExportCore.LIST_ITEM: drawListItem(b); break;
            case PdfExportCore.CODE: drawCode(b); break;
            case PdfExportCore.TABLE: drawTable(b); break;
            case PdfExportCore.QUOTE: drawQuote(b); break;
            case PdfExportCore.RULE:
                ensure(18f);
                Paint p = new Paint();
                p.setColor(LINE);
                p.setStrokeWidth(1f);
                canvas.drawLine(MARGIN, y + 8f, MARGIN + CONTENT_W, y + 8f, p);
                y += 18f;
                break;
            default:
                drawRuns(b.runs, 11f, INK, 15.5f, 0f, 0f);
                y += 7f;
        }
    }

    private void drawHeading(PdfExportCore.Block b) {
        float size = b.level <= 1 ? 18f : b.level == 2 ? 15.5f
                : b.level == 3 ? 13f : 11.5f;
        float leading = size * 1.3f;
        y += b.level <= 2 ? 12f : 8f;
        // Keep a heading with at least a line of what follows.
        ensure(leading + 18f);
        List<PdfExportCore.Run> runs = new ArrayList<PdfExportCore.Run>();
        for (PdfExportCore.Run r : b.runs) {
            runs.add(new PdfExportCore.Run(r.text, true, r.italic, r.code));
        }
        drawRuns(runs, size, INK, leading, 0f, 0f);
        y += 5f;
    }

    private void drawListItem(PdfExportCore.Block b) {
        float indent = 18f + b.level * 18f;
        float markerW = 20f;
        Paint marker = paint(11f, MUTED, false, false);
        List<Line> lines = wrapRuns(b.runs, 11f, CONTENT_W,
                indent + markerW, indent + markerW);
        for (int i = 0; i < lines.size(); i++) {
            ensure(15.5f);
            Line line = lines.get(i);
            if (i == 0) {
                String m = clean(b.marker);
                if (line.rtl) {
                    /* The marker belongs at the right, where an RTL
                       list starts, not stranded at the left. */
                    canvas.drawText(m, PAGE_W - MARGIN - indent
                            - markerW + 6f, y + 11f, marker);
                } else {
                    canvas.drawText(m, MARGIN + indent
                            + Math.max(0f, markerW - 6f
                                    - marker.measureText(m)),
                            y + 11f, marker);
                }
            }
            drawLine(line, line.rtl ? MARGIN - markerW : MARGIN,
                    y + 11f);
            y += 15.5f;
        }
        y += 2.5f;
    }

    private void drawQuote(PdfExportCore.Block b) {
        List<PdfExportCore.Run> runs = new ArrayList<PdfExportCore.Run>();
        for (PdfExportCore.Run r : b.runs) {
            runs.add(new PdfExportCore.Run(r.text, r.bold, true, r.code));
        }
        List<Line> lines = wrapRuns(runs, 11f, CONTENT_W, 16f, 16f);
        for (Line line : lines) {
            ensure(15.5f);
            Paint bar = new Paint();
            bar.setColor(SPECTRUM[5]);
            if (line.rtl) {
                canvas.drawRect(PAGE_W - MARGIN - 5f, y + 1f,
                        PAGE_W - MARGIN - 2f, y + 14f, bar);
            } else {
                canvas.drawRect(MARGIN + 2f, y + 1f, MARGIN + 5f,
                        y + 14f, bar);
            }
            drawLine(line, line.rtl ? MARGIN - 16f : MARGIN, y + 11f);
            y += 15.5f;
        }
        y += 7f;
    }

    private void drawCode(PdfExportCore.Block b) {
        Paint mono = monoPaint(9f, CODE_INK);
        float pad = 10f;
        float avail = CONTENT_W - pad * 2;
        List<String> lines = new ArrayList<String>();
        if (b.lang != null && b.lang.length() > 0) lines.add(null); // label
        for (String raw : clean(b.code).split("\n", -1)) {
            String expanded = raw.replace("\t", "    ");
            if (expanded.length() == 0) {
                lines.add("");
                continue;
            }
            int at = 0;
            while (at < expanded.length()) {
                int count = mono.breakText(expanded, at, expanded.length(),
                        true, avail, null);
                if (count <= 0) count = 1;
                if (at + count < expanded.length()
                        && Character.isHighSurrogate(
                                expanded.charAt(at + count - 1))) count++;
                // Prefer breaking at a space when the line overflows.
                if (at + count < expanded.length()) {
                    int space = expanded.lastIndexOf(' ', at + count);
                    if (space > at + count / 2) count = space - at + 1;
                }
                lines.add(expanded.substring(at, at + count));
                at += count;
            }
        }
        Paint bg = new Paint();
        bg.setColor(CODE_BG);
        Paint border = new Paint();
        border.setColor(LINE);
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeWidth(0.75f);
        for (String line : lines) {
            ensure(14f);
            RectF rect = new RectF(MARGIN, y, MARGIN + CONTENT_W, y + 14f);
            canvas.drawRect(rect, bg);
            if (line == null) {
                Paint label = paint(7.5f, FAINT, true, false);
                canvas.drawText(clean(b.lang).toUpperCase(Locale.US),
                        MARGIN + pad, y + 10.5f, label);
            } else if (line.length() > 0) {
                canvas.drawText(line, MARGIN + pad, y + 10.5f, mono);
            }
            y += 14f;
        }
        y += 9f;
    }

    private void drawTable(PdfExportCore.Block b) {
        int cols = Math.max(1, b.columns);
        int rows = b.rows.size() / cols;
        if (rows == 0) return;
        // Wide tables (M8): shrink the type and padding with the
        // column count so cells wrap inside their own column
        // instead of overlapping the next one.
        tableFontSize = cols > 16 ? 6f : cols > 10 ? 7f
                : cols > 6 ? 8f : 9.5f;
        float[] widths = columnWidths(b, cols);
        for (int r = 0; r < rows; r++) {
            float before = y;
            drawTableRow(b, r, widths, r == 0);
            if (r == 0) {
                // Header repeats if the table runs over a page; handled
                // inside drawTableRow's page break via this flag.
                headerRow = b;
                headerWidths = widths;
                headerHeight = y - before;
            }
        }
        headerRow = null;
        headerWidths = null;
        headerHeight = 0f;
        tableFontSize = 9.5f;
        y += 9f;
    }

    private PdfExportCore.Block headerRow;
    private float[] headerWidths;
    private float headerHeight;
    private boolean drawingHeaderRepeat;
    private float tableFontSize = 9.5f;

    /**
     * Repeat the header at a page break -- but only when it fits
     * comfortably on a page. A header taller than half the page
     * would fill every fresh page and the row that triggered the
     * break would never advance: an endless header loop until the
     * page cap threw (M8).
     */
    private void repeatHeader() {
        if (headerRow == null || headerWidths == null
                || drawingHeaderRepeat
                || headerHeight > (BOTTOM - TOP) / 2f) {
            return;
        }
        drawingHeaderRepeat = true;
        try {
            drawTableRow(headerRow, 0, headerWidths, true);
        } finally {
            drawingHeaderRepeat = false;
        }
    }

    private float[] columnWidths(PdfExportCore.Block b, int cols) {
        float[] want = new float[cols];
        Paint measure = paint(tableFontSize, INK, false, false);
        float minWant = cols > 16 ? 14f : cols > 10 ? 20f : 30f;
        for (int i = 0; i < b.rows.size(); i++) {
            // Only the first stretch of a cell can affect its width
            // (capped below); measuring a huge cell whole is waste.
            StringBuilder text = new StringBuilder();
            for (PdfExportCore.Run run : b.rows.get(i)) {
                if (text.length() >= 200) break;
                text.append(run.text);
            }
            float w = measure.measureText(clean(
                    text.length() > 200
                            ? text.substring(0, 200) : text.toString()))
                    + 14f;
            int col = i % cols;
            want[col] = Math.max(want[col], Math.min(w, 230f));
        }
        float total = 0f;
        for (int i = 0; i < cols; i++) {
            want[i] = Math.max(want[i], minWant);
            total += want[i];
        }
        float scale = CONTENT_W / total;
        for (int i = 0; i < cols; i++) want[i] *= scale;
        return want;
    }

    private void drawTableRow(PdfExportCore.Block b, int row,
                              float[] widths, boolean header) {
        int cols = widths.length;
        float pad = cols > 16 ? 2f : cols > 10 ? 3f : 6f;
        float lineHeight = tableFontSize * 1.37f;
        List<List<Line>> cells = new ArrayList<List<Line>>();
        int maxLines = 1;
        for (int c = 0; c < cols; c++) {
            List<PdfExportCore.Run> runs = b.rows.get(row * cols + c);
            if (header) {
                List<PdfExportCore.Run> bold =
                        new ArrayList<PdfExportCore.Run>();
                for (PdfExportCore.Run r : runs) {
                    bold.add(new PdfExportCore.Run(
                            r.text, true, r.italic, r.code));
                }
                runs = bold;
            }
            List<Line> lines = wrapRuns(runs, tableFontSize,
                    Math.max(4f, widths[c] - pad * 2f), 0f, 0f);
            cells.add(lines);
            maxLines = Math.max(maxLines, lines.size());
        }
        /* A row taller than the space left -- or taller than a
           whole page -- is split across pages line by line
           (audit 0.99.4). Drawing it whole clipped the excess
           text off the page with no sign anything was lost. */
        int offset = 0;
        while (offset < maxLines) {
            float height = (maxLines - offset) * lineHeight + 8f;
            if (y + height > BOTTOM) {
                int fit = (int) ((BOTTOM - y - 8f) / lineHeight);
                if (fit < 1) {
                    newPage();
                    if (!header) repeatHeader();
                    continue;
                }
                height = fit * lineHeight + 8f;
            }
            int take = Math.min(maxLines - offset,
                    Math.max(1, (int) ((height - 8f) / lineHeight)));
            float x = MARGIN;
            Paint bg = new Paint();
            bg.setColor(header ? CODE_BG : Color.WHITE);
            canvas.drawRect(MARGIN, y, MARGIN + CONTENT_W, y + height, bg);
            Paint border = new Paint();
            border.setColor(LINE);
            border.setStrokeWidth(0.75f);
            for (int c = 0; c < cols; c++) {
                canvas.drawLine(x, y, x, y + height, border);
                float lineY = y + 4f;
                List<Line> lines = cells.get(c);
                for (int li = offset;
                        li < Math.min(lines.size(), offset + take); li++) {
                    drawLine(lines.get(li), x + pad, lineY + tableFontSize);
                    lineY += lineHeight;
                }
                x += widths[c];
            }
            canvas.drawLine(x, y, x, y + height, border);
            canvas.drawLine(MARGIN, y, MARGIN + CONTENT_W, y, border);
            canvas.drawLine(MARGIN, y + height, MARGIN + CONTENT_W,
                    y + height, border);
            y += height;
            offset += take;
            if (offset < maxLines) {
                newPage();
                if (!header) repeatHeader();
            }
        }
    }

    // ---- styled text wrapping ----------------------------------------

    private static final class Piece {
        final String text;
        final Paint paint;
        final float width;
        /* A chunk of a word too long for the line, continuing the
           piece before it: RTL reversal moves whole words, never
           the chunks of one word past each other (batch 7). */
        boolean continuation;
        boolean continuationPending;
        Piece(String text, Paint paint, float width) {
            this.text = text;
            this.paint = paint;
            this.width = width;
        }
    }

    private static final class Line {
        final List<Piece> pieces = new ArrayList<Piece>();
        float indent;
        float width;
        float avail;
        boolean rtl;
    }

    private List<PdfExportCore.Run> singleRun(String text, boolean bold) {
        List<PdfExportCore.Run> runs = new ArrayList<PdfExportCore.Run>();
        runs.add(new PdfExportCore.Run(text, bold, false, false));
        return runs;
    }

    private void drawRuns(List<PdfExportCore.Run> runs, float size,
                          int color, float leading,
                          float firstIndent, float restIndent) {
        for (Line line : wrapRuns(runs, size, CONTENT_W,
                firstIndent, restIndent, color)) {
            ensure(leading);
            drawLine(line, MARGIN, y + size);
            y += leading;
        }
    }

    private List<Line> wrapRuns(List<PdfExportCore.Run> runs, float size,
                                float width, float firstIndent,
                                float restIndent) {
        return wrapRuns(runs, size, width, firstIndent, restIndent, INK);
    }

    /**
     * Word-wrap styled runs. Words keep their style; a word longer
     * than a whole line (a URL, a path) is broken by character so it
     * can never run off the page.
     */
    private List<Line> wrapRuns(List<PdfExportCore.Run> runs, float size,
                                float width, float firstIndent,
                                float restIndent, int color) {
        List<Line> lines = new ArrayList<Line>();
        Line line = new Line();
        line.indent = firstIndent;
        float avail = width - firstIndent;
        for (PdfExportCore.Run run : runs) {
            Paint paint = runPaint(run, size, color);
            /* Tabs and newlines inside a run are spaces here: the
               wrapper breaks on spaces, and a raw tab measures and
               prints as a box. A zero-width space is a break
               opportunity, which a space also is. */
            String text = clean(run.text)
                    .replace('\t', ' ').replace('\n', ' ')
                    .replace('\r', ' ').replace('\u200B', ' ');
            int at = 0;
            while (at < text.length()) {
                // Next word plus its trailing spaces.
                int end = at;
                while (end < text.length() && text.charAt(end) != ' ') end++;
                while (end < text.length() && text.charAt(end) == ' ') end++;
                String word = text.substring(at, end);
                at = end;
                float wordW = paint.measureText(word);
                if (line.width + wordW > avail && line.width > 0) {
                    lines.add(line);
                    line = new Line();
                    line.indent = restIndent;
                    avail = width - restIndent;
                    word = word.replaceFirst("^ +", "");
                    wordW = paint.measureText(word);
                }
                while (wordW > avail && word.length() > 1) {
                    int count = paint.breakText(word, true, avail, null);
                    if (count <= 0) count = 1;
                    if (count < word.length()
                            && Character.isHighSurrogate(
                                    word.charAt(count - 1))) count++;
                    String part = word.substring(0, count);
                    Piece chunk = new Piece(part, paint,
                            paint.measureText(part));
                    chunk.continuation = !line.pieces.isEmpty()
                            && line.pieces.get(line.pieces.size() - 1)
                                    .continuationPending;
                    chunk.continuationPending = true;
                    line.pieces.add(chunk);
                    lines.add(line);
                    line = new Line();
                    line.indent = restIndent;
                    avail = width - restIndent;
                    word = word.substring(count);
                    wordW = paint.measureText(word);
                }
                if (word.length() > 0) {
                    Piece piece = new Piece(word, paint, wordW);
                    piece.continuation = !line.pieces.isEmpty()
                            && line.pieces.get(line.pieces.size() - 1)
                                    .continuationPending;
                    line.pieces.add(piece);
                    line.width += wordW;
                }
            }
        }
        if (!line.pieces.isEmpty() || lines.isEmpty()) lines.add(line);
        for (Line l : lines) {
            l.avail = width - l.indent;
            StringBuilder all = new StringBuilder();
            for (Piece piece : l.pieces) all.append(piece.text);
            l.rtl = majorityRtl(all.toString());
        }
        return lines;
    }

    private void drawLine(Line line, float x, float baseline) {
        if (line.rtl) {
            /* Logical order in, visual order out: first word at the
               right. Canvas shapes each piece; reversing word
               groups fixes the word order Hebrew/Arabic lines had,
               without reversing the chunks of one long word. */
            float at = x + line.indent
                    + Math.max(0f, line.avail - line.width);
            int i = line.pieces.size() - 1;
            while (i >= 0) {
                int groupStart = i;
                while (groupStart > 0
                        && line.pieces.get(groupStart).continuation) {
                    groupStart--;
                }
                for (int k = groupStart; k <= i; k++) {
                    Piece piece = line.pieces.get(k);
                    canvas.drawText(piece.text.trim(), at, baseline,
                            piece.paint);
                    at += piece.width;
                }
                i = groupStart - 1;
            }
            return;
        }
        float at = x + line.indent;
        for (Piece piece : line.pieces) {
            canvas.drawText(piece.text, at, baseline, piece.paint);
            at += piece.width;
        }
    }

    private static boolean majorityRtl(String text) {
        int rtl = 0;
        int ltr = 0;
        for (int i = 0; i < text.length();) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if ((cp >= 0x0590 && cp <= 0x08FF)
                    || (cp >= 0xFB1D && cp <= 0xFDFF)
                    || (cp >= 0xFE70 && cp <= 0xFEFC)) rtl++;
            else if (Character.isLetter(cp)) ltr++;
        }
        return rtl > 0 && rtl >= ltr;
    }

    // ---- paints & text hygiene ---------------------------------------

    private Paint paint(float size, int color, boolean bold, boolean italic) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(size);
        p.setColor(color);
        int style = bold && italic ? Typeface.BOLD_ITALIC
                : bold ? Typeface.BOLD
                : italic ? Typeface.ITALIC : Typeface.NORMAL;
        p.setTypeface(Typeface.create(Typeface.SANS_SERIF, style));
        return p;
    }

    private Paint monoPaint(float size, int color) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(size);
        p.setColor(color);
        p.setTypeface(Typeface.MONOSPACE);
        return p;
    }

    private Paint runPaint(PdfExportCore.Run run, float size, int color) {
        if (run.code) return monoPaint(size * 0.92f, CODE_INK);
        return paint(size, color, run.bold, run.italic);
    }

    /**
     * Emoji and pictographs have no glyph in the PDF's fonts and would
     * print as boxes; the words around them carry the meaning.
     */
    private static String clean(String text) {
        if (text == null) return "";
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length();) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            /* Only pictographs/emoji lack glyphs. Astral letters
               (CJK ext, math alphanumerics, historic scripts) and
               ZWJ (Indic shaping) are real text and stay. Control
               characters and bidi overrides are not text at all:
               they print as boxes or reorder the line around
               them, so they go too (batch 7). Tab and newline
               stay -- code blocks are laid out by them. */
            if ((cp >= 0x1F000 && cp <= 0x1FAFF)
                    || (cp >= 0x2600 && cp <= 0x27BF)
                    || cp == 0xFE0F || cp == 0xFFFE || cp == 0xFFFF
                    || cp == 0xFEFF || cp == 0x061C
                    || (cp >= 0x202A && cp <= 0x202E)
                    || (cp >= 0x2066 && cp <= 0x2069)
                    || (cp < 0x20 && cp != '\t' && cp != '\n')
                    || (cp >= 0x7F && cp <= 0x9F)
                    || (cp >= 0xD800 && cp <= 0xDFFF)) {
                continue;
            }
            out.appendCodePoint(cp);
        }
        return out.toString();
    }

    private String clipToWidth(String text, Paint paint, float width) {
        if (paint.measureText(text) <= width) return text;
        int count = paint.breakText(text, true, width, null);
        int end = Math.max(0, count - 1);
        if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, end).trim() + "\u2026";
    }
}
