package com.retrozcube.prizora;

import java.util.List;

/**
 * PDF export parsing (0.11.9): a markdown reply becomes document
 * blocks. Driven on the JVM by tests/prizora.test.js; the Android
 * drawing half (PdfExport) only lays these blocks out.
 */
public class PdfExportTest {

    private static int checks = 0;

    private static void ok(boolean condition, String name) {
        if (!condition) {
            System.out.println("FAILED - " + name);
            System.exit(1);
        }
        checks++;
        System.out.println("  ok - " + name);
    }

    private static PdfExportCore.Block find(List<PdfExportCore.Block> blocks,
                                            int type) {
        for (PdfExportCore.Block b : blocks) if (b.type == type) return b;
        return null;
    }

    private static int count(List<PdfExportCore.Block> blocks, int type) {
        int n = 0;
        for (PdfExportCore.Block b : blocks) if (b.type == type) n++;
        return n;
    }

    public static void main(String[] args) {
        String linux = "# Common Linux Commands\n\n"
                + "The ones you will actually use.\n\n"
                + "## Files\n\n"
                + "- `ls -la` - list **all** files\n"
                + "- `cd /path` - change directory\n"
                + "1. First step\n"
                + "2. Second step\n\n"
                + "```bash\ntar -czvf file.tar.gz\nsudo command\n```\n\n"
                + "| Command | Does |\n|---|---|\n"
                + "| grep | search text |\n| rm | remove |\n\n"
                + "> Careful with rm.\n\n---\n\nDone.";
        List<PdfExportCore.Block> blocks = PdfExportCore.parse(linux);

        ok(PdfExportCore.titleOf(blocks, "chat title")
                .equals("Common Linux Commands"),
                "first heading is the title");
        ok(PdfExportCore.filenameFor("Common Linux Commands")
                .equals("Common Linux Commands.pdf"),
                "filename from title");
        ok(count(blocks, PdfExportCore.HEADING) == 2, "two headings");
        ok(count(blocks, PdfExportCore.LIST_ITEM) == 4,
                "bullets and numbered items");
        PdfExportCore.Block code = find(blocks, PdfExportCore.CODE);
        ok(code != null && code.lang.equals("bash")
                && code.code.contains("tar -czvf file.tar.gz")
                && code.code.contains("sudo command"),
                "code block kept verbatim with its language");
        PdfExportCore.Block table = find(blocks, PdfExportCore.TABLE);
        ok(table != null && table.columns == 2 && table.rows.size() == 6,
                "table header plus two rows");
        ok(find(blocks, PdfExportCore.QUOTE) != null, "quote block");
        ok(find(blocks, PdfExportCore.RULE) != null, "rule block");

        // Inline styling: bold, code, links, snake_case survival.
        List<PdfExportCore.Run> runs = PdfExportCore.parseInline(
                "Use `free -h` for **RAM** and *swap*, see "
                + "[docs](https://example.com) and my_file_name here.");
        boolean sawCode = false, sawBold = false, sawItalic = false;
        StringBuilder plain = new StringBuilder();
        for (PdfExportCore.Run r : runs) {
            plain.append(r.text);
            if (r.code && r.text.equals("free -h")) sawCode = true;
            if (r.bold && r.text.equals("RAM")) sawBold = true;
            if (r.italic && r.text.equals("swap")) sawItalic = true;
        }
        ok(sawCode && sawBold && sawItalic, "inline code/bold/italic");
        ok(plain.toString().contains("docs (https://example.com)"),
                "link label plus URL in print");
        ok(plain.toString().contains("my_file_name"),
                "snake_case is not italicised away");

        // The refusal a user saw must never become the title, and a
        // preamble must not either.
        List<PdfExportCore.Block> preamble = PdfExportCore.parse(
                "Here is your PDF:\n\n# Linux Commands\n\n- ls");
        ok(PdfExportCore.titleOf(preamble, "").equals("Linux Commands"),
                "preamble never becomes the title");
        List<PdfExportCore.Block> noHeading =
                PdfExportCore.parse("Just some prose about servers.");
        ok(PdfExportCore.titleOf(noHeading, "Server notes")
                .equals("Server notes"),
                "chat title beats first prose line");

        // Filename hygiene.
        ok(PdfExportCore.filenameFor("a/b: c?").equals("a b c.pdf"),
                "filename strips path characters");
        ok(PdfExportCore.filenameFor("").equals("Prizora document.pdf"),
                "empty title still names a file");
        ok(PdfExportCore.filenameFor("Already.pdf").equals("Already.pdf"),
                "no double .pdf");

        // Loose model markdown: unclosed fence, ragged table, tasks.
        List<PdfExportCore.Block> loose = PdfExportCore.parse(
                "- [ ] todo\n- [x] done\n\n```\nnever closed");
        ok(count(loose, PdfExportCore.LIST_ITEM) == 2
                && find(loose, PdfExportCore.CODE) != null,
                "task list and unclosed fence survive");
        ok(PdfExportCore.parse("").isEmpty()
                && PdfExportCore.parse(null).isEmpty(),
                "empty reply parses to no blocks");
        List<PdfExportCore.Block> ragged = PdfExportCore.parse(
                "| A | B |\n|-|-|\n| only |\n| x | y | z |");
        PdfExportCore.Block rt = find(ragged, PdfExportCore.TABLE);
        ok(rt != null && rt.columns == 3 && rt.rows.size() == 9,
                "ragged table widest row wins, nothing clipped");

        // Audit 0.99.4: autolinks and entities keep their text.
        List<PdfExportCore.Block> links = PdfExportCore.parse(
                "See <https://example.com/a> and <user@example.com> "
                + "and &amp;lt;tag&amp;gt; end");
        String linkText = links.get(0).plainText();
        ok(linkText.contains("https://example.com/a")
                && linkText.contains("user@example.com"),
                "autolinks survive into the document");
        ok(linkText.contains("&lt;tag&gt;"),
                "entities decode once, never twice");

        // Round-2: hostile inline markdown cannot crash or hang.
        StringBuilder stars = new StringBuilder();
        for (int i = 0; i < 20000; i++) stars.append('*');
        ok(PdfExportCore.parse(stars.toString()) != null,
                "20000 asterisks parse without stack overflow");
        StringBuilder under = new StringBuilder();
        for (int i = 0; i < 50000; i++) under.append("_a ");
        long t0 = System.nanoTime();
        PdfExportCore.parse(under.toString());
        ok((System.nanoTime() - t0) / 1000000 < 5000,
                "underscore flood parses in bounded time");
        ok(PdfExportCore.parse("Text &#8212; dash &#x2019; quote")
                .get(0).plainText().contains("\u2014"),
                "numeric entities decode");
        ok(PdfExportCore.filenameFor("..\\u202Eevil", ".pdf")
                .indexOf('\u202E') < 0
                && !PdfExportCore.filenameFor("..evil", ".pdf")
                        .startsWith("."),
                "filename strips bidi controls and leading dots");
        List<PdfExportCore.Block> h2 = PdfExportCore.parse(
                "Intro.\n\n## Real Title\n\nBody.");
        ok(PdfExportCore.titleBlockIndex(h2) == 1,
                "title block index finds the H2");


        // Batch 2 H4: quadratic inline floods stay linear.
        StringBuilder linkFlood = new StringBuilder();
        for (int i = 0; i < 50000; i++) linkFlood.append("[a](");
        t0 = System.nanoTime();
        PdfExportCore.parse(linkFlood.toString());
        ok((System.nanoTime() - t0) / 1000000 < 5000,
                "H4: [a]( flood parses in bounded time");
        StringBuilder tagFlood = new StringBuilder();
        for (int i = 0; i < 50000; i++) tagFlood.append("<a ");
        t0 = System.nanoTime();
        PdfExportCore.parse(tagFlood.toString());
        ok((System.nanoTime() - t0) / 1000000 < 5000,
                "H4: <a flood parses in bounded time");
        // Deeply nested links: recursion is depth-capped, not a crash.
        StringBuilder nested = new StringBuilder();
        for (int i = 0; i < 5000; i++) nested.append('[');
        nested.append("label");
        for (int i = 0; i < 5000; i++) nested.append("](https://example.com)");
        ok(PdfExportCore.parse(nested.toString()) != null,
                "H4: nested links do not overflow the stack");
        // A real link still links after the bounds.
        ok(PdfExportCore.parse("See [docs](https://example.com/x).")
                        .get(0).plainText()
                        .contains("docs (https://example.com/x)"),
                "H4: ordinary links still render label and URL");
        // Markdown size cap, said in the document.
        StringBuilder huge = new StringBuilder();
        for (int i = 0; i < PdfExportCore.MAX_MARKDOWN_CHARS + 5000; i++) {
            huge.append('x');
        }
        List<PdfExportCore.Block> capped =
                PdfExportCore.parse(huge.toString());
        String lastText = capped.get(capped.size() - 1).plainText();
        ok(lastText.contains("Export truncated"),
                "H4: markdown past the export cap is cut and labelled");

        // -- batch 7: headings, escapes, entities, filenames -------
        ok(PdfExportCore.parse("# C#\n").get(0).plainText().equals("C#"),
                "B7: a heading ending in a hash keeps it");
        ok(PdfExportCore.parse("## Title ##\n").get(0).plainText()
                        .equals("Title"),
                "B7: closing hashes after a space still close");
        List<PdfExportCore.Block> setext =
                PdfExportCore.parse("Big Title\n===\n\nSmall\n---\n");
        ok(setext.size() == 2 && setext.get(0).type == PdfExportCore.HEADING
                        && setext.get(0).level == 1
                        && setext.get(1).level == 2,
                "B7: setext headings read as headings");
        ok(PdfExportCore.parse("\\*not italic\\* and \\# not heading")
                        .get(0).plainText()
                        .equals("*not italic* and # not heading"),
                "B7: backslash-escaped punctuation stays literal");
        ok(PdfExportCore.parse("Fish &copy; &mdash; &#X41; &#0; &amp;lt;")
                        .get(0).plainText()
                        .equals("Fish \u00A9 \u2014 A \uFFFD &lt;"),
                "B7: named, hex and invalid entities decode once");
        ok(PdfExportCore.parse("Use `&lt;tag&gt;` here").get(0)
                        .plainText().equals("Use &lt;tag&gt; here"),
                "B7: entities inside a code span stay verbatim");
        ok(PdfExportCore.parse("See [docs](https://example.com/a_(b) \"T\").")
                        .get(0).plainText()
                        .contains("docs (https://example.com/a_(b))"),
                "B7: link title dropped, balanced parens kept");
        String html = PdfExportCore.parse(
                "Hi <username> <b>bold</b> <!-- <i>gone</i> --> end")
                .get(0).plainText();
        ok(html.contains("<username>") && html.contains("bold")
                        && !html.contains("gone"),
                "B7: placeholders kept, tags and comments dropped");
        ok(PdfExportCore.filenameFor("CON").equals("CON document.pdf")
                        && PdfExportCore.filenameFor("aux", ".txt")
                                .equals("aux document.txt")
                        && PdfExportCore.filenameFor("COM1").startsWith("COM1 "),
                "B7: Windows device names are not filenames");
        String bidiName = PdfExportCore.filenameFor(
                "a\u202Eb\uD800c\u200Dd");
        ok(bidiName.indexOf('\u202E') < 0
                        && bidiName.indexOf('\uD800') < 0
                        && bidiName.indexOf('\u200D') >= 0,
                "B7: bidi overrides and lone surrogates leave, ZWJ stays");

        System.out.println("PdfExport: " + checks + " checks");
    }
}
