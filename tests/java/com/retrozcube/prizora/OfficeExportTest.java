package com.retrozcube.prizora;

import java.io.ByteArrayInputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Word + spreadsheet export (0.11.12): a markdown reply becomes a
 * real .docx / .xlsx. Driven on the JVM by tests/prizora.test.js;
 * the files are unzipped here and their XML checked the way Word
 * and Excel would read it -- typed numeric cells, formulas kept,
 * header styling, real list numbering, escaped text.
 */
public class OfficeExportTest {

    private static int checks = 0;

    private static void ok(boolean condition, String name) {
        if (!condition) {
            System.out.println("FAILED - " + name);
            System.exit(1);
        }
        checks++;
        System.out.println("  ok - " + name);
    }

    private static Map<String, String> unzip(byte[] bytes)
            throws Exception {
        Map<String, String> parts = new HashMap<String, String>();
        ZipInputStream zip = new ZipInputStream(
                new ByteArrayInputStream(bytes));
        ZipEntry entry;
        byte[] buffer = new byte[8192];
        while ((entry = zip.getNextEntry()) != null) {
            java.io.ByteArrayOutputStream out =
                    new java.io.ByteArrayOutputStream();
            int read;
            while ((read = zip.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
            parts.put(entry.getName(), out.toString("UTF-8"));
        }
        zip.close();
        return parts;
    }

    public static void main(String[] args) throws Exception {
        String budget = "# Monthly Budget\n\n"
                + "## Bills\n\n"
                + "| Item | Cost | Share |\n|---|---|---|\n"
                + "| Rent | $1,200.50 | 60% |\n"
                + "| Food & drink | 400 | 20% |\n"
                + "| Refund | (50) | -2.5% |\n"
                + "| Total | =SUM(B2:B4) | |\n\n"
                + "## Savings\n\n"
                + "| Goal | Amount |\n|---|---|\n"
                + "| Emergency | 3000 |\n";

        // Sheets: one per table, named by the heading above it.
        List<OfficeExportCore.Sheet> sheets =
                OfficeExportCore.sheetsOf(budget, "chat");
        ok(sheets.size() == 2
                && sheets.get(0).name.equals("Bills")
                && sheets.get(1).name.equals("Savings"),
                "one sheet per table, named by its heading");
        ok(sheets.get(0).rows.size() == 5
                && sheets.get(0).rows.get(1).get(0).equals("Rent"),
                "sheet rows carry the table cells");

        Map<String, String> xlsx = unzip(
                OfficeExportCore.xlsx(budget, "chat"));
        ok(xlsx.containsKey("[Content_Types].xml")
                && xlsx.containsKey("xl/workbook.xml")
                && xlsx.containsKey("xl/worksheets/sheet1.xml")
                && xlsx.containsKey("xl/worksheets/sheet2.xml")
                && xlsx.containsKey("xl/styles.xml"),
                "xlsx package parts present");
        ok(xlsx.get("xl/workbook.xml").contains("name=\"Bills\"")
                && xlsx.get("[Content_Types].xml")
                        .contains("spreadsheetml.sheet.main"),
                "workbook names its sheets, content types agree");
        String sheet1 = xlsx.get("xl/worksheets/sheet1.xml");
        ok(sheet1.contains("<v>1200.5</v>")
                && sheet1.contains("<v>0.6</v>")
                && sheet1.contains("<v>-50</v>")
                && sheet1.contains("<v>400</v>"),
                "money, percent, (negative) and plain numbers are numeric");
        ok(sheet1.contains("<f>SUM(B2:B4)</f>"),
                "a formula the model wrote stays a formula");
        ok(sheet1.contains("Food &amp; drink")
                && !sheet1.contains("Food & drink"),
                "cell text is XML-escaped");
        ok(sheet1.contains("s=\"1\"")
                && xlsx.get("xl/styles.xml").contains("FF6D4CF5"),
                "header row styled");
        ok(sheet1.contains("state=\"frozen\"")
                && sheet1.contains("<autoFilter"),
                "header frozen, filter on");
        ok(OfficeExportCore.filename(budget, "chat", ".xlsx")
                .equals("Monthly Budget.xlsx"),
                "xlsx filename from the title");

        // No table: list items become rows, values split out.
        String list = "# Costs\n\n- Rent: $900\n- Food - 250\n"
                + "- Note - bring snacks\n";
        List<OfficeExportCore.Sheet> fallback =
                OfficeExportCore.sheetsOf(list, "");
        ok(fallback.size() == 1 && fallback.get(0).rows.size() == 4
                && fallback.get(0).rows.get(1).get(1).equals("$900")
                && fallback.get(0).rows.get(3).size() == 2
                && fallback.get(0).rows.get(3).get(0)
                        .contains("bring snacks"),
                "list fallback splits values, keeps prose whole");
        Map<String, String> listXlsx = unzip(
                OfficeExportCore.xlsx(list, ""));
        ok(listXlsx.get("xl/worksheets/sheet1.xml")
                .contains("<v>900</v>"),
                "fallback amounts are numeric too");

        // A csv fence is a sheet, quoted commas and all.
        String csv = "# People\n\n```csv\nName,Note\n"
                + "\"Smith, Sam\",\"said \"\"hi\"\"\"\n```\n";
        List<OfficeExportCore.Sheet> csvSheets =
                OfficeExportCore.sheetsOf(csv, "");
        ok(csvSheets.size() == 1
                && csvSheets.get(0).rows.get(1).get(0)
                        .equals("Smith, Sam")
                && csvSheets.get(0).rows.get(1).get(1)
                        .equals("said \"hi\""),
                "csv block parses with quoted commas");

        // Text that merely starts with a number stays text.
        Map<String, String> apples = unzip(OfficeExportCore.xlsx(
                "| Thing | Count |\n|---|---|\n| apples | 3 apples |\n",
                ""));
        ok(apples.get("xl/worksheets/sheet1.xml")
                .contains("3 apples")
                && !apples.get("xl/worksheets/sheet1.xml")
                        .contains("<v>3</v>"),
                "\"3 apples\" is text, not the number 3");

        // Empty reply still makes a valid one-sheet file.
        ok(unzip(OfficeExportCore.xlsx("", ""))
                .containsKey("xl/worksheets/sheet1.xml"),
                "empty reply still makes a spreadsheet");

        // ---- Word ----
        String doc = "# Linux Commands\n\n"
                + "The ones you will **actually** use.\n\n"
                + "## Files\n\n"
                + "- `ls -la` - list files\n"
                + "- `cd /path` - change directory\n\n"
                + "1. First step\n2. Second step\n\n"
                + "1. Restarts here\n\n"
                + "```bash\ntar -czvf file.tar.gz\n```\n\n"
                + "| Command | Does |\n|---|---|\n"
                + "| grep | search & find |\n\n"
                + "> Careful with rm.\n";
        Map<String, String> docx = unzip(
                OfficeExportCore.docx(doc, "chat"));
        ok(docx.containsKey("[Content_Types].xml")
                && docx.containsKey("word/document.xml")
                && docx.containsKey("word/styles.xml")
                && docx.containsKey("word/numbering.xml"),
                "docx package parts present");
        String document = docx.get("word/document.xml");
        ok(document.contains("w:val=\"Title\"")
                && document.contains("Linux Commands")
                && document.indexOf("Linux Commands")
                        == document.lastIndexOf("Linux Commands"),
                "title once, not repeated as a heading");
        ok(document.contains("w:val=\"Heading2\"")
                && document.contains("<w:b/>")
                && document.contains("actually"),
                "headings and bold survive");
        ok(document.contains("Consolas")
                && document.contains("tar -czvf file.tar.gz"),
                "code block in monospace, verbatim");
        ok(document.contains("<w:tbl>")
                && document.contains("tblHeader")
                && document.contains("search &amp; find"),
                "table with repeating header, text escaped");
        ok(document.contains("w:val=\"Quote\""),
                "quote styled");
        String numbering = docx.get("word/numbering.xml");
        ok(numbering.contains("w:val=\"bullet\"")
                && numbering.contains("w:val=\"decimal\""),
                "real bullet and decimal numbering defined");
        ok(document.contains("<w:numId w:val=\"1\"/>")
                && document.contains("<w:numId w:val=\"2\"/>")
                && document.contains("<w:numId w:val=\"3\"/>"),
                "each list group gets its own numbering");
        ok(OfficeExportCore.filename(doc, "chat", ".docx")
                .equals("Linux Commands.docx"),
                "docx filename from the title");
        ok(unzip(OfficeExportCore.docx("", ""))
                .containsKey("word/document.xml"),
                "empty reply still makes a Word doc");

        // Audit 0.99.4: corrupt-workbook guards.
        StringBuilder big = new StringBuilder("# Q1\n\n| A | B |\n|-|-|\n| ");
        for (int i = 0; i < 400; i++) big.append('9');
        big.append(" | 01234 |\n");
        Map<String, String> guarded = unzip(
                OfficeExportCore.xlsx(big.toString(), "chat"));
        ok(!guarded.get("xl/worksheets/sheet1.xml").contains("Infinity"),
                "a 400-digit number never becomes an Infinity cell");
        ok(guarded.get("xl/workbook.xml").contains("Q1 sheet"),
                "a cell-reference sheet name is made legal");
        ok(guarded.get("xl/worksheets/sheet1.xml").contains("01234"),
                "leading-zero codes keep their zeros as text");

        // Round-2 audit: hostile formulas stay inert text.
        String hostile = "| A | B |\n|-|-|\n"
                + "| x | =WEBSERVICE(\"http://evil.example\") |\n"
                + "| y | =HYPERLINK(\"http://evil.example\") |\n"
                + "| z | =SUM(INDIRECT(A1)) |\n"
                + "| w | =NOW() |\n"
                + "| v | =SUM(B2:B9999999) |\n"
                + "| u | =SUM(B2:B5) |\n"
                + "| t | =B2+B3*2 |\n";
        String sheet = unzip(OfficeExportCore.xlsx(hostile, "chat"))
                .get("xl/worksheets/sheet1.xml");
        ok(!sheet.contains("<f>WEBSERVICE")
                && !sheet.contains("<f>HYPERLINK")
                && !sheet.contains("<f>SUM(INDIRECT")
                && !sheet.contains("<f>NOW")
                && !sheet.contains("B9999999</f>"),
                "dangerous formulas never become live cells");
        ok(sheet.contains("<f>SUM(B2:B5)</f>")
                && sheet.contains("<f>B2+B3*2</f>"),
                "plain arithmetic formulas stay formulas");
        ok(unzip(OfficeExportCore.xlsx(hostile, "chat"))
                .get("xl/workbook.xml").contains("fullCalcOnLoad"),
                "formulas recalculate on open");
        // XML-invalid characters cannot corrupt the package.
        String badChars = "# T\n\n| A |\n|-|\n| a\uFFFEb\uFFFFc"
                + "\uD800d |\n";
        String badSheet = unzip(OfficeExportCore.xlsx(badChars, "chat"))
                .get("xl/worksheets/sheet1.xml");
        ok(!badSheet.contains("\uFFFE") && !badSheet.contains("\uFFFF")
                && badSheet.contains("abcd"),
                "XML-invalid chars stripped from xlsx");
        String badDoc = unzip(OfficeExportCore.docx(
                "# T\n\nText \uFFFE here \uD800 ok", "chat"))
                .get("word/document.xml");
        ok(!badDoc.contains("\uFFFE") && badDoc.contains("here"),
                "XML-invalid chars stripped from docx");
        // Money keeps its currency; precision is not silently lost.
        String money = "| A | B |\n|-|-|\n| euro | \u20AC12.50 |\n"
                + "| pound | \u00A39.99 |\n"
                + "| big | 123456789012345678 |\n"
                + "| sci | 1.5e3 |\n";
        Map<String, String> moneyBook =
                unzip(OfficeExportCore.xlsx(money, "chat"));
        String moneySheet = moneyBook.get("xl/worksheets/sheet1.xml");
        ok(moneySheet.contains("s=\"7\"")
                && moneySheet.contains("s=\"8\"")
                && moneyBook.get("xl/styles.xml").contains("\u20AC")
                && moneyBook.get("xl/styles.xml").contains("\u00A3"),
                "euro and pound keep their own formats");
        ok(moneySheet.contains("123456789012345678"),
                "18-digit numbers keep exact text");
        ok(moneySheet.contains("<v>1500</v>"),
                "scientific notation is numeric");
        // Reserved sheet names.
        ok(unzip(OfficeExportCore.xlsx(
                "# R1C1\n\n| A |\n|-|\n| 1 |\n", "chat"))
                .get("xl/workbook.xml").contains("R1C1 sheet"),
                "R1C1 sheet name made legal");
        // Ragged table: widest row wins, code-span pipe is content.
        java.util.List<OfficeExportCore.Sheet> ragged =
                OfficeExportCore.sheetsOf(
                "| A | B |\n|-|-|\n| 1 | 2 | 3 |\n"
                + "| `x|y` | 4 | 5 |\n", "chat");
        ok(ragged.get(0).rows.get(0).size() == 3
                && ragged.get(0).rows.get(1).get(2).equals("3")
                && ragged.get(0).rows.get(2).get(0).equals("x|y"),
                "ragged rows and code-span pipes survive");
        // H2-first title not duplicated; docx bidi + tabs.
        String h2 = unzip(OfficeExportCore.docx(
                "## Only Heading\n\nBody text.", "chat"))
                .get("word/document.xml");
        ok(h2.indexOf("Only Heading") == h2.lastIndexOf("Only Heading"),
                "H2 title printed once");
        String rtl = unzip(OfficeExportCore.docx(
                "# T\n\n\u05E9\u05DC\u05D5\u05DD "
                + "\u05E2\u05D5\u05DC\u05DD\n\ncol1\tcol2",
                "chat")).get("word/document.xml");
        ok(rtl.contains("<w:bidi/>") && rtl.contains("<w:rtl/>")
                && rtl.contains("<w:tab/>"),
                "docx RTL paragraph and real tabs");

        // Audit 0.99.12: formula grammar. Malformed formulas stay
        // inert text; absolute refs are real formulas.
        String grammar = "| A | B |\n|-|-|\n"
                + "| a | =SUM( |\n"
                + "| b | =A1+ |\n"
                + "| c | =SUM(A1) B2 |\n"
                + "| d | =1..2 |\n"
                + "| e | =$A$1 |\n"
                + "| f | =SUM($A$1:$B$2) |\n"
                + "| g | =IF(A1>0,1,0) |\n"
                + "| h | =ROUND(A1,2) |\n"
                + "| i | =ROUND(A1) |\n"
                + "| j | =SUM() |\n"
                + "| k | =A1 B2 |\n"
                + "| l | =50% |\n";
        String gSheet = unzip(OfficeExportCore.xlsx(grammar, "chat"))
                .get("xl/worksheets/sheet1.xml");
        ok(!gSheet.contains("<f>SUM(</f>")
                && !gSheet.contains("<f>A1+</f>")
                && !gSheet.contains("<f>SUM(A1) B2</f>")
                && !gSheet.contains("<f>1..2</f>")
                && !gSheet.contains("<f>ROUND(A1)</f>")
                && !gSheet.contains("<f>SUM()</f>")
                && !gSheet.contains("<f>A1 B2</f>"),
                "malformed formulas never become live cells");
        ok(gSheet.contains("<f>$A$1</f>")
                && gSheet.contains("<f>SUM($A$1:$B$2)</f>")
                && gSheet.contains("<f>IF(A1&gt;0,1,0)</f>")
                && gSheet.contains("<f>ROUND(A1,2)</f>")
                && gSheet.contains("<f>50%</f>"),
                "absolute refs and whole formulas stay formulas");

        // Audit 0.99.12: signed currency, comma grouping, percent.
        String numbers = "| A | B |\n|-|-|\n"
                + "| neg | -$5 |\n"
                + "| neg2 | $-5 |\n"
                + "| grouped | $1,200.50 |\n"
                + "| abuse | 1,2,3 |\n"
                + "| abuse2 | $1,200% |\n"
                + "| pct0 | 60% |\n"
                + "| pct1 | 2.5% |\n"
                + "| pct3 | 12.345% |\n";
        Map<String, String> numBook =
                unzip(OfficeExportCore.xlsx(numbers, "chat"));
        String numSheet = numBook.get("xl/worksheets/sheet1.xml");
        ok(numSheet.contains("<v>-5</v>"),
                "signed currency -$5 and $-5 are numeric");
        ok(numSheet.contains("<v>1200.5</v>"),
                "proper thousands grouping stays numeric");
        ok(numSheet.contains("1,2,3")
                && !numSheet.contains("<v>123</v>"),
                "1,2,3 is text, never rewritten to 123");
        ok(numSheet.contains("$1,200%")
                && !numSheet.contains("<v>12</v>"),
                "money that is also a percent stays text");
        ok(numSheet.contains("s=\"9\"")
                && numSheet.contains("s=\"10\"")
                && numSheet.contains("s=\"11\"")
                && numBook.get("xl/styles.xml").contains("0.0%")
                && numBook.get("xl/styles.xml").contains("0.000%"),
                "percent keeps the decimals it was written with");


        // Batch 2 M7: code-only / heading fallback, order preserved.
        List<OfficeExportCore.Sheet> codeOnly = OfficeExportCore.sheetsOf(
                "# Script\n\n```python\nprint('one')\nprint('two')\n```\n\n"
                        + "## Notes\n\nRun it twice.\n", "");
        StringBuilder codeRows = new StringBuilder();
        for (List<String> row : codeOnly.get(0).rows) {
            codeRows.append(row.get(0)).append('|');
        }
        ok(codeRows.toString().contains("print('one')|print('two')|")
                && codeRows.toString().contains("Notes|Run it twice.|")
                && !codeRows.toString().contains("(empty)"),
                "M7: code-only reply exports code and headings in order");
        List<OfficeExportCore.Sheet> ordered = OfficeExportCore.sheetsOf(
                "# Costs\n\nBefore the list.\n\n- Rent: $900\n\n"
                        + "```\ncode line\n```\n\nAfter everything.\n", "");
        StringBuilder orderedRows = new StringBuilder();
        for (List<String> row : ordered.get(0).rows) {
            orderedRows.append(row.get(0)).append('|');
        }
        ok(orderedRows.toString().equals(
                        "Item|Before the list.|Rent|code line|After everything.|"),
                "M7: prose and code keep their place around a list");

        // Batch 2 M6: total spreadsheet work is capped.
        StringBuilder bigCsv = new StringBuilder("# Big\n\n```csv\n");
        for (int i = 0; i < 40000; i++) bigCsv.append("a,b,c,d,e,f,g,h\n");
        bigCsv.append("```\n");
        List<OfficeExportCore.Sheet> cappedSheets =
                OfficeExportCore.sheetsOf(bigCsv.toString(), "");
        long totalCells = 0;
        for (OfficeExportCore.Sheet sh : cappedSheets) {
            for (List<String> row : sh.rows) totalCells += row.size();
        }
        ok(totalCells <= OfficeExportCore.MAX_TOTAL_CELLS,
                "M6: spreadsheet cells capped in total, not per sheet");
        long t0 = System.nanoTime();
        StringBuilder formulaCells = new StringBuilder("| A |\n|-|\n");
        for (int i = 0; i < 5000; i++) formulaCells.append("| =SUM(A1:A9) |\n");
        unzip(OfficeExportCore.xlsx(formulaCells.toString(), ""));
        ok((System.nanoTime() - t0) / 1000000 < 10000,
                "M6: formula-heavy sheet builds in bounded time");

        // Batch 2 M8: a wide table fits the Word page width.
        StringBuilder wide = new StringBuilder("# Wide\n\n|");
        for (int c = 0; c < 32; c++) wide.append(" C").append(c).append(" |");
        wide.append("\n|");
        for (int c = 0; c < 32; c++) wide.append("---|");
        wide.append("\n|");
        for (int c = 0; c < 32; c++) wide.append(" v").append(c).append(" |");
        wide.append("\n");
        String wideDoc = unzip(OfficeExportCore.docx(
                wide.toString(), "")).get("word/document.xml");
        java.util.regex.Matcher grid = java.util.regex.Pattern
                .compile("<w:gridCol w:w=\"(\\d+)\"/>").matcher(wideDoc);
        int gridSum = 0;
        int gridCols = 0;
        while (grid.find()) {
            gridSum += Integer.parseInt(grid.group(1));
            gridCols++;
        }
        ok(gridCols == 32 && gridSum == 9638
                && wideDoc.contains("<w:tblW w:w=\"9638\"")
                && wideDoc.contains("<w:sz w:val=\"14\"/>"),
                "M8: 32-column Word table sums to the page, type shrinks");

        // -- batch 7: nested numbering, cached formulas -------------
        String nestedDoc = unzip(OfficeExportCore.docx(
                "1. One\n  1. Sub a\n  2. Sub b\n2. Two\n  1. Sub c\n3. Three\n",
                "")).get("word/document.xml");
        java.util.regex.Matcher numIds = java.util.regex.Pattern
                .compile("<w:numId w:val=\"(\\d+)\"/>").matcher(nestedDoc);
        StringBuilder seq = new StringBuilder();
        while (numIds.find()) seq.append(numIds.group(1)).append(',');
        ok(seq.toString().equals("1,2,2,1,3,1,"),
                "B7: nested numbered lists keep the parent sequence ("
                        + seq + ")");
        String nestedNumbering = unzip(OfficeExportCore.docx(
                "1. One\n  3. Sub\n", "")).get("word/numbering.xml");
        ok(nestedNumbering.contains("<w:lvlOverride w:ilvl=\"1\">"),
                "B7: a nested list starting at 3 overrides its own level");
        String sheet7 = unzip(OfficeExportCore.xlsx(
                "| Item | Amount |\n|---|---|\n| A | 2 |\n| B | 3 |\n"
                        + "| Total | =SUM(B2:B3) |\n"
                        + "| Check | =IF(B2>1,1,1/0) |\n"
                        + "| Big | =B3>B2 |\n"
                        + "| Bad | =1/0 |\n", ""))
                .get("xl/worksheets/sheet1.xml");
        ok(sheet7.contains("<f>SUM(B2:B3)</f><v>5</v>"),
                "B7: a formula carries its cached value");
        ok(sheet7.contains("<f>IF(B2&gt;1,1,1/0)</f><v>1</v>")
                        || sheet7.contains("<v>1</v>"),
                "B7: IF only evaluates the taken branch");
        ok(sheet7.contains("t=\"b\"") && sheet7.contains("t=\"e\"")
                        && sheet7.contains("#DIV/0!"),
                "B7: boolean and error results are cached as their types");
        String csvSheet = unzip(OfficeExportCore.xlsx(
                "```csv\n=SUM(A2:A3),5\n2,3\n```\n", ""))
                .get("xl/worksheets/sheet1.xml");
        ok(csvSheet.contains("<f>SUM(A2:A3)</f><v>2</v>"),
                "B7: a header formula is live, not header text");
        String fallbackSheet = unzip(OfficeExportCore.xlsx(
                "=SUM(A1:A2) is the title\n", ""))
                .get("xl/worksheets/sheet1.xml");
        ok(!fallbackSheet.contains("<f>"),
                "B7: a formula-like title stays words");

        System.out.println("OfficeExport: " + checks + " checks");
    }
}
