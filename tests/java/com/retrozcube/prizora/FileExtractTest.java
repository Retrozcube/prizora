package com.retrozcube.prizora;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Attachments, against files built byte by byte: PDFs the way real
 * generators make them (subset CID fonts with ToUnicode maps, object
 * streams, form XObjects, incremental updates, scans with no text at
 * all), and the zip/XML documents, RTF and plain text beside them.
 * No fixtures to go stale and nothing personal in the repo. Run by
 * tests/prizora.test.js when a JDK is around.
 */
public class FileExtractTest {

    private static final Charset LATIN1 = Charset.forName("ISO-8859-1");
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static int checks = 0;

    private static void ok(boolean condition, String name) {
        if (!condition) {
            System.out.println("FAILED - " + name);
            System.exit(1);
        }
        checks++;
        System.out.println("  ok - " + name);
    }

    private static void has(String text, String wanted, String name) {
        ok(text != null && text.contains(wanted),
                name + " (wanted \"" + wanted + "\" in: "
                        + String.valueOf(text).replace("\n", " | ") + ")");
    }

    // ---- a tiny PDF writer -------------------------------------------

    private static byte[] bytes(String s) {
        return s.getBytes(LATIN1);
    }

    private static byte[] flate(byte[] data) throws Exception {
        Deflater deflater = new Deflater();
        deflater.setInput(data);
        deflater.finish();
        byte[] buffer = new byte[data.length + 256];
        int n = deflater.deflate(buffer);
        deflater.end();
        byte[] out = new byte[n];
        System.arraycopy(buffer, 0, out, 0, n);
        return out;
    }

    /** One object; stream may be null. */
    private static class O {
        final int num;
        final String body;
        final byte[] stream;

        O(int num, String body) {
            this(num, body, null);
        }

        O(int num, String body, byte[] stream) {
            this.num = num;
            this.body = body;
            this.stream = stream;
        }
    }

    private static O streamObject(int num, String dict, byte[] data, boolean compress)
            throws Exception {
        byte[] stored = compress ? flate(data) : data;
        return new O(num, "<< " + dict + " /Length " + stored.length
                + (compress ? " /Filter /FlateDecode" : "") + " >>", stored);
    }

    private static byte[] pdf(String trailerExtra, O... objects) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(bytes("%PDF-1.7\n%\u00E2\u00E3\u00CF\u00D3\n"));
        Map<Integer, Integer> offsets = new LinkedHashMap<Integer, Integer>();
        int biggest = 0;
        for (O o : objects) {
            offsets.put(o.num, out.size());
            biggest = Math.max(biggest, o.num);
            out.write(bytes(o.num + " 0 obj\n" + o.body + "\n"));
            if (o.stream != null) {
                out.write(bytes("stream\n"));
                out.write(o.stream);
                out.write(bytes("\nendstream\n"));
            }
            out.write(bytes("endobj\n"));
        }
        int xref = out.size();
        out.write(bytes("xref\n0 " + (biggest + 1) + "\n0000000000 65535 f \n"));
        for (int i = 1; i <= biggest; i++) {
            Integer at = offsets.get(i);
            out.write(bytes(String.format("%010d 00000 n \n", at == null ? 0 : at)));
        }
        out.write(bytes("trailer\n<< /Size " + (biggest + 1) + " /Root 1 0 R "
                + trailerExtra + " >>\nstartxref\n" + xref + "\n%%EOF\n"));
        return out.toByteArray();
    }

    private static byte[] simplePdf(String content, boolean compress) throws Exception {
        return pdf("",
                new O(1, "<< /Type /Catalog /Pages 2 0 R >>"),
                new O(2, "<< /Type /Pages /Kids [3 0 R] /Count 1 >>"),
                new O(3, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] "
                        + "/Resources << /Font << /F1 5 0 R >> >> /Contents 4 0 R >>"),
                streamObject(4, "", bytes(content), compress),
                new O(5, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica "
                        + "/Encoding /WinAnsiEncoding >>"));
    }

    private static byte[] zip(String... nameThenText) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ZipOutputStream zip = new ZipOutputStream(out);
        for (int i = 0; i + 1 < nameThenText.length; i += 2) {
            zip.putNextEntry(new ZipEntry(nameThenText[i]));
            zip.write(nameThenText[i + 1].getBytes(UTF8));
            zip.closeEntry();
        }
        zip.close();
        return out.toByteArray();
    }

    private static byte[] zipBytes(Object... nameThenBytes) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ZipOutputStream zip = new ZipOutputStream(out);
        for (int i = 0; i + 1 < nameThenBytes.length; i += 2) {
            zip.putNextEntry(new ZipEntry((String) nameThenBytes[i]));
            zip.write((byte[]) nameThenBytes[i + 1]);
            zip.closeEntry();
        }
        zip.close();
        return out.toByteArray();
    }

    public static void main(String[] args) throws Exception {
        // -- a plain text PDF: lines, escapes, WinAnsi ----------------
        PdfText.Result r = PdfText.extract(simplePdf(
                "BT /F1 18 Tf 72 720 Td (Trail Report) Tj ET\n"
                        + "BT /F1 12 Tf 72 690 Td (The caf\\351 cost \\2004,250 \\(about\\).) Tj "
                        + "0 -16 Td (Second line, with a number 1,234.56.) Tj ET\n",
                false), 100000);
        ok(r.pages == 1 && "good".equals(r.quality), "a plain PDF reads as good text");
        has(r.text, "Trail Report\n", "heading on its own line");
        has(r.text, "The caf\u00E9 cost \u20AC4,250 (about).",
                "octal escapes and WinAnsi euro");
        has(r.text, "\nSecond line, with a number 1,234.56.", "Td line break");

        // -- compressed, kerned words, positioned runs ----------------
        r = PdfText.extract(simplePdf(
                "BT /F1 12 Tf 1 0 0 1 72 720 Tm [(W) 20 (ords) -260 (spaced) -260 (by) "
                        + "-260 (kerning)] TJ ET\n"
                        + "BT /F1 12 Tf 1 0 0 1 72 700 Tm (Left) Tj ET "
                        + "BT /F1 12 Tf 1 0 0 1 200 700 Tm (right) Tj ET\n",
                true), 100000);
        has(r.text, "Words spaced by kerning",
                "Flate content and TJ kerning become spaces, not glue");
        has(r.text, "Left right", "separately positioned runs keep a space");

        // -- subset CID font with a ToUnicode map ---------------------
        // Codes mean nothing on their own: 1=H, 2=i, 3=space, and a
        // bfrange for a..e. This is what Word, Chrome and LibreOffice
        // actually produce, and the reason naive extractors fail.
        String cmap = "/CIDInit /ProcSet findresource begin\n"
                + "1 begincodespacerange <0000> <FFFF> endcodespacerange\n"
                + "3 beginbfchar <0001> <0048> <0002> <0069> <0003> <0020> endbfchar\n"
                + "1 beginbfrange <0010> <0014> <0061> endbfrange\n"
                + "2 beginbfchar <0020> <0070> <0021> <0072> endbfchar\nend\n";
        byte[] cid = pdf("",
                new O(1, "<< /Type /Catalog /Pages 2 0 R >>"),
                new O(2, "<< /Type /Pages /Kids [3 0 R] /Count 1 >>"),
                new O(3, "<< /Type /Page /Parent 2 0 R /Resources "
                        + "<< /Font << /F1 5 0 R >> >> /Contents 4 0 R >>"),
                streamObject(4, "", bytes(
                        "BT /F1 12 Tf 72 720 Td <00010002000300200021000300100011001200130014> Tj ET\n"
                                + "BT /F1 12 Tf 72 700 Td <00010002000300100011001200130014000300200021000300100011> Tj ET"),
                        true),
                new O(5, "<< /Type /Font /Subtype /Type0 /BaseFont /ABCDEF+Calibri "
                        + "/Encoding /Identity-H /DescendantFonts [6 0 R] /ToUnicode 7 0 R >>"),
                new O(6, "<< /Type /Font /Subtype /CIDFontType2 /BaseFont /ABCDEF+Calibri >>"),
                streamObject(7, "", bytes(cmap), true));
        r = PdfText.extract(cid, 100000);
        has(r.text, "Hi pr abcde", "subset CID glyphs named by their ToUnicode map");
        ok("good".equals(r.quality), "and judged readable");

        // The same file with the map taken away is glyph numbers.
        byte[] unmapped = pdf("",
                new O(1, "<< /Type /Catalog /Pages 2 0 R >>"),
                new O(2, "<< /Type /Pages /Kids [3 0 R] /Count 1 >>"),
                new O(3, "<< /Type /Page /Parent 2 0 R /Resources "
                        + "<< /Font << /F1 5 0 R >> >> /Contents 4 0 R >>"),
                streamObject(4, "", bytes(
                        "BT /F1 12 Tf 72 720 Td <010202030404050506060707080809090A0A0B0B0C0C"
                                + "010202030404050506060707080809090A0A0B0B0C0C010202030404> Tj ET"),
                        true),
                new O(5, "<< /Type /Font /Subtype /Type0 /BaseFont /ABCDEF+Calibri "
                        + "/Encoding /Identity-H /DescendantFonts [6 0 R] >>"),
                new O(6, "<< /Type /Font /Subtype /CIDFontType2 /BaseFont /ABCDEF+Calibri >>"));
        r = PdfText.extract(unmapped, 100000);
        ok(!"good".equals(r.quality),
                "glyph numbers with no map are never called good text");
        ok(r.text.trim().length() < 20,
                "and no invented letters are shipped in their place");

        // -- Differences, the older way of naming glyphs --------------
        byte[] differences = pdf("",
                new O(1, "<< /Type /Catalog /Pages 2 0 R >>"),
                new O(2, "<< /Type /Pages /Kids [3 0 R] /Count 1 >>"),
                new O(3, "<< /Type /Page /Parent 2 0 R /Resources "
                        + "<< /Font << /F1 5 0 R >> >> /Contents 4 0 R >>"),
                streamObject(4, "", bytes(
                        "BT /F1 12 Tf 72 720 Td (\\001\\002\\003\\004\\005\\006\\007\\010) Tj ET"),
                        false),
                new O(5, "<< /Type /Font /Subtype /Type1 /BaseFont /Custom /Encoding "
                        + "<< /Type /Encoding /Differences [1 /P /r /i /z /o /r /a /exclam] >> >>"));
        has(PdfText.extract(differences, 100000).text, "Prizora!",
                "Differences glyph names");

        // -- object streams, page order, inherited resources ----------
        String packedPage = "<< /Type /Page /Parent 2 0 R /Contents 4 0 R >>";
        String packedFont = "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica "
                + "/Encoding /WinAnsiEncoding >>";
        String header = "3 0 5 " + (packedPage.length() + 1) + " ";
        byte[] objStm = pdf("",
                new O(1, "<< /Type /Catalog /Pages 2 0 R >>"),
                new O(2, "<< /Type /Pages /Kids [3 0 R] /Count 1 "
                        + "/Resources << /Font << /F1 5 0 R >> >> >>"),
                streamObject(4, "", bytes(
                        "BT /F1 12 Tf 72 720 Td (Packed into an object stream, resources inherited.) Tj ET"),
                        true),
                streamObject(9, "/Type /ObjStm /N 2 /First " + header.length(),
                        bytes(header + packedPage + "\n" + packedFont), true));
        r = PdfText.extract(objStm, 100000);
        has(r.text, "Packed into an object stream",
                "object streams and inherited resources");

        byte[] twoPages = pdf("",
                new O(1, "<< /Type /Catalog /Pages 2 0 R >>"),
                new O(2, "<< /Type /Pages /Kids [8 0 R 3 0 R] /Count 2 "
                        + "/Resources << /Font << /F1 5 0 R >> >> >>"),
                new O(3, "<< /Type /Page /Parent 2 0 R /Contents 6 0 R >>"),
                streamObject(4, "", bytes(
                        "BT /F1 12 Tf 72 720 Td (Document first, object last, plenty of words here.) Tj ET"),
                        true),
                new O(5, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>"),
                streamObject(6, "", bytes(
                        "BT /F1 12 Tf 72 720 Td (The second page in the document, also wordy.) Tj ET"),
                        true),
                new O(8, "<< /Type /Page /Parent 2 0 R /Contents 4 0 R >>"));
        r = PdfText.extract(twoPages, 100000);
        ok(r.pages == 2 && r.text.indexOf("[Page 1]") < r.text.indexOf("Document first")
                && r.text.indexOf("Document first") < r.text.indexOf("[Page 2]")
                && r.text.indexOf("[Page 2]") < r.text.indexOf("second page"),
                "pages in document order, marked, not object order");

        // -- form XObjects, scans, encryption, damage -----------------
        byte[] form = pdf("",
                new O(1, "<< /Type /Catalog /Pages 2 0 R >>"),
                new O(2, "<< /Type /Pages /Kids [3 0 R] /Count 1 >>"),
                new O(3, "<< /Type /Page /Parent 2 0 R /Resources << /Font << /F1 5 0 R >> "
                        + "/XObject << /Fm1 7 0 R >> >> /Contents 4 0 R >>"),
                streamObject(4, "", bytes("q /Fm1 Do Q"), false),
                new O(5, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>"),
                streamObject(7, "/Type /XObject /Subtype /Form /BBox [0 0 612 792] "
                        + "/Resources << /Font << /F1 5 0 R >> >>",
                        bytes("BT /F1 12 Tf 72 720 Td (The whole page was a form XObject.) Tj ET"),
                        true));
        has(PdfText.extract(form, 100000).text, "whole page was a form",
                "form XObject text is not lost");

        byte[] scan = pdf("",
                new O(1, "<< /Type /Catalog /Pages 2 0 R >>"),
                new O(2, "<< /Type /Pages /Kids [3 0 R] /Count 1 >>"),
                new O(3, "<< /Type /Page /Parent 2 0 R /Resources "
                        + "<< /XObject << /Im1 7 0 R >> >> /Contents 4 0 R >>"),
                streamObject(4, "", bytes("q 612 0 0 792 0 0 cm /Im1 Do Q"), false),
                streamObject(7, "/Type /XObject /Subtype /Image /Width 2 /Height 2 "
                        + "/ColorSpace /DeviceRGB /BitsPerComponent 8",
                        new byte[12], true));
        r = PdfText.extract(scan, 100000);
        ok("none".equals(r.quality) && r.pages == 1 && r.error == null,
                "a scan says none, so the UI can offer page photos");

        byte[] locked = pdf("/Encrypt 9 0 R",
                new O(1, "<< /Type /Catalog /Pages 2 0 R >>"),
                new O(2, "<< /Type /Pages /Kids [3 0 R] /Count 1 >>"),
                new O(3, "<< /Type /Page /Parent 2 0 R >>"),
                new O(9, "<< /Filter /Standard /V 2 /R 3 >>"));
        r = PdfText.extract(locked, 100000);
        ok(r.encrypted && r.error != null && r.error.contains("password-protected"),
                "a locked PDF is refused by name, with a way out");
        ok(PdfText.extract(bytes("%PDF-1.7\nnothing else at all"), 1000).error != null,
                "a damaged PDF is an error, not a crash");
        ok(PdfText.extract(bytes("not a pdf in any way"), 1000).error != null,
                "and so is a file that only says PDF");

        // An incremental update replaces the page content.
        byte[] first = simplePdf(
                "BT /F1 12 Tf 72 720 Td (The old wording of this document, at length.) Tj ET",
                false);
        O replacement = streamObject(4, "", bytes(
                "BT /F1 12 Tf 72 720 Td (The new wording after an edit, at length.) Tj ET"),
                false);
        ByteArrayOutputStream updated = new ByteArrayOutputStream();
        updated.write(first);
        updated.write(bytes("4 0 obj\n" + replacement.body + "\nstream\n"));
        updated.write(replacement.stream);
        updated.write(bytes("\nendstream\nendobj\n%%EOF\n"));
        r = PdfText.extract(updated.toByteArray(), 100000);
        ok(r.text.contains("new wording") && !r.text.contains("old wording"),
                "an incremental update wins over the copy it replaced");

        // A long document hits the cap and says so.
        StringBuilder many = new StringBuilder("BT /F1 12 Tf 72 720 Td ");
        for (int i = 0; i < 400; i++) {
            many.append("(A sentence with several ordinary words in it. ) Tj 0 -14 Td ");
        }
        many.append("ET");
        r = PdfText.extract(simplePdf(many.toString(), true), 2000);
        ok(r.truncated && r.text.length() <= 2000, "the stored-text cap is honest");

        // -- Word ------------------------------------------------------
        byte[] docx = zip("word/document.xml",
                "<?xml version=\"1.0\"?><w:document><w:body>"
                        + "<w:p><w:r><w:t>Quarterly &amp; annual</w:t></w:r></w:p>"
                        + "<w:p><w:r><w:t xml:space=\"preserve\">Caf\u00E9 prices </w:t></w:r>"
                        + "<w:del><w:r><w:delText>deleted words</w:delText></w:r></w:del>"
                        + "<w:r><w:t>rose 12%.</w:t></w:r></w:p>"
                        + "<w:tbl><w:tr><w:tc><w:p><w:r><w:t>Month</w:t></w:r></w:p></w:tc>"
                        + "<w:tc><w:p><w:r><w:t>Miles</w:t></w:r></w:p></w:tc></w:tr>"
                        + "<w:tr><w:tc><w:p><w:r><w:t>October</w:t></w:r></w:p></w:tc>"
                        + "<w:tc><w:p><w:r><w:t>62.5</w:t></w:r></w:p></w:tc></w:tr></w:tbl>"
                        + "</w:body></w:document>",
                "word/footnotes.xml",
                "<w:footnotes><w:footnote><w:p><w:r><w:t>A footnote worth keeping.</w:t>"
                        + "</w:r></w:p></w:footnote></w:footnotes>");
        FileExtract.Result f = FileExtract.extract("report.docx", "", docx);
        ok("docx".equals(f.kind) && f.error == null, "a Word document reads");
        has(f.text, "Quarterly & annual", "XML entities are words again");
        has(f.text, "Caf\u00E9 prices rose 12%.", "runs join, accents survive");
        ok(!f.text.contains("deleted words"), "tracked deletions stay deleted");
        has(f.text, "Month\tMiles", "table cells keep their columns");
        has(f.text, "October\t62.5", "and their rows");
        has(f.text, "A footnote worth keeping.", "footnotes come along");

        // -- Excel -----------------------------------------------------
        byte[] xlsx = zip(
                "xl/workbook.xml",
                "<workbook><sheets><sheet name=\"Walks\" sheetId=\"1\"/></sheets></workbook>",
                "xl/sharedStrings.xml",
                "<sst><si><t>Month</t></si><si><t>Miles</t></si><si><t>October</t></si></sst>",
                "xl/worksheets/sheet1.xml",
                "<worksheet><sheetData>"
                        + "<row r=\"1\"><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"C1\" t=\"s\"><v>1</v></c></row>"
                        + "<row r=\"2\"><c r=\"A2\" t=\"s\"><v>2</v></c>"
                        + "<c r=\"C2\"><f>30+32.5</f><v>62.5</v></c>"
                        + "<c r=\"D2\" t=\"b\"><v>1</v></c></row>"
                        + "</sheetData></worksheet>");
        f = FileExtract.extract("walks.xlsx", "", xlsx);
        has(f.text, "[Sheet: Walks]", "a sheet keeps its name");
        has(f.text, "Month\t\tMiles", "an empty column stays a column");
        has(f.text, "October\t\t62.5\tTRUE",
                "shared strings, a formula's last value, a boolean");

        // -- PowerPoint, in slide order and not string order -----------
        ByteArrayOutputStream deck = new ByteArrayOutputStream();
        ZipOutputStream z = new ZipOutputStream(deck);
        for (int i : new int[]{10, 2, 1}) {
            z.putNextEntry(new ZipEntry("ppt/slides/slide" + i + ".xml"));
            z.write(("<p:sld><a:p><a:r><a:t>Slide body " + i + "</a:t></a:r></a:p></p:sld>")
                    .getBytes(UTF8));
            z.closeEntry();
        }
        z.close();
        f = FileExtract.extract("deck.pptx", "", deck.toByteArray());
        ok(f.pages == 3 && f.text.indexOf("Slide body 1") < f.text.indexOf("Slide body 2")
                && f.text.indexOf("Slide body 2") < f.text.indexOf("Slide body 10"),
                "slides in order, 10 after 2");

        // -- OpenDocument and RTF --------------------------------------
        f = FileExtract.extract("notes.odt", "", zip("content.xml",
                "<office:document-content><office:automatic-styles>"
                        + "<style:style><style:text-properties/></style:style>"
                        + "</office:automatic-styles><office:body><office:text>"
                        + "<text:h>Heading here</text:h>"
                        + "<text:p>Words<text:s/>with a space and &lt;tags&gt;.</text:p>"
                        + "<table:table><table:table-row>"
                        + "<table:table-cell><text:p>A</text:p></table:table-cell>"
                        + "<table:table-cell><text:p>B</text:p></table:table-cell>"
                        + "</table:table-row></table:table>"
                        + "</office:text></office:body></office:document-content>"));
        has(f.text, "Heading here", "OpenDocument headings");
        has(f.text, "Words with a space and <tags>.", "spaces and entities");
        has(f.text, "A\tB", "and table cells");

        f = FileExtract.extract("notes.rtf", "", bytes(
                "{\\rtf1\\ansi{\\fonttbl{\\f0 Calibri;}}{\\colortbl;\\red0\\green0\\blue0;}"
                        + "{\\*\\generator SomeApp 1.0;}\\f0\\fs24 Caf\\u233? notes \\b bold\\b0  and a list:"
                        + "\\par First\\tab 10\\par Second\\tab 20\\par}"));
        has(f.text, "Caf\u00E9 notes bold and a list:",
                "RTF unicode without its fallback, formatting dropped");
        ok(!f.text.contains("Calibri") && !f.text.contains("SomeApp"),
                "font tables and generators are not the document");
        has(f.text, "First\t10", "RTF tabs and paragraphs");

        // -- plain text of every flavour -------------------------------
        f = FileExtract.extract("data.csv", "text/csv",
                "name,score\nAda,10\nBo,7\n".getBytes(UTF8));
        ok("text".equals(f.kind) && f.text.contains("Ada,10"), "CSV as itself");
        f = FileExtract.extract("code.py", "application/octet-stream",
                "def score():\n    return 42  # caf\u00E9\n".getBytes(UTF8));
        has(f.text, "    return 42", "code keeps its indentation");
        byte[] utf16 = "Windows notes, saved the old way.".getBytes("UTF-16LE");
        ByteArrayOutputStream marked = new ByteArrayOutputStream();
        marked.write(0xFF);
        marked.write(0xFE);
        marked.write(utf16);
        has(FileExtract.extract("notes.txt", "", marked.toByteArray()).text,
                "Windows notes", "UTF-16 with a mark");
        has(FileExtract.extract("notes.txt", "", utf16).text,
                "Windows notes", "and without one");
        has(FileExtract.extract("old.txt", "",
                "Caf\u00E9 \u201Cquoted\u201D".getBytes(Charset.forName("windows-1252"))).text,
                "Caf\u00E9 \u201Cquoted\u201D", "older Windows text");

        // -- refusals, by name -----------------------------------------
        ok(FileExtract.extract("program.exe", "",
                new byte[]{'M', 'Z', 0, 0, 3, 0, 0, 0, 4, 0}).error != null,
                "a program is refused, not sent as soup");
        ok(FileExtract.extract("old.doc", "",
                new byte[]{(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, 0, 0, 0, 0})
                .error.contains(".docx"),
                "an old .doc says what to save it as");
        ok(FileExtract.extract("things.zip", "", zip("a.txt", "hello"))
                .error.contains("archive"),
                "an archive says to unzip it first");
        ok(FileExtract.extract("song.mp3", "audio/mpeg",
                bytes("ID3 not really audio but named so")).error.contains("listen"),
                "audio is refused plainly");
        ok("image".equals(FileExtract.extract("photo", "",
                new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0,
                        0, 0, 0, 0, 0, 0}).kind),
                "a photo is a photo by its magic, whatever it is called");
        ok(FileExtract.extract("empty.txt", "", new byte[0]).error != null,
                "an empty file says so");
        ok(FileExtract.estimateTokens("The quick brown fox jumps over the lazy dog.") > 8
                && FileExtract.estimateTokens("") == 0,
                "the token estimate matches the web app's shape");


        // -- hostile files (audit round 2) ----------------------------
        // One shared string repeated by thousands of cells must stop
        // at the stored-text cap, not expand in memory first.
        StringBuilder bigShared = new StringBuilder("<sst><si><t>");
        for (int i = 0; i < 50000; i++) bigShared.append('x');
        bigShared.append("</t></si></sst>");
        StringBuilder manyRows = new StringBuilder("<worksheet><sheetData>");
        for (int i = 1; i <= 5000; i++) {
            manyRows.append("<row r=\"").append(i)
                    .append("\"><c r=\"A").append(i)
                    .append("\" t=\"s\"><v>0</v></c></row>");
        }
        manyRows.append("</sheetData></worksheet>");
        f = FileExtract.extract("repeat.xlsx", "", zip(
                "xl/workbook.xml", "<workbook><sheets><sheet name=\"Data\" sheetId=\"1\"/></sheets></workbook>",
                "xl/sharedStrings.xml", bigShared.toString(),
                "xl/worksheets/sheet1.xml", manyRows.toString()));
        ok(f.error == null && f.text.length() <= FileExtract.MAX_TEXT_CHARS && f.truncated,
                "repeated shared strings stop at the text cap and say so");

        // Repeated unclosed tags: linear scan, no quadratic hang.
        StringBuilder unclosed = new StringBuilder("<w:document><w:body>");
        for (int i = 0; i < 100000; i++) unclosed.append("<w:t ");
        unclosed.append("</w:body></w:document>");
        long started = System.currentTimeMillis();
        f = FileExtract.extract("broken.docx", "", zip("word/document.xml", unclosed.toString()));
        ok(System.currentTimeMillis() - started < 5000,
                "malformed Office XML finishes instead of hanging");

        // Hidden sheet/row/column content is not what the user sees.
        f = FileExtract.extract("hidden.xlsx", "", zip(
                "xl/workbook.xml", "<workbook xmlns:r=\"urn:r\"><sheets>"
                        + "<sheet name=\"Shown\" sheetId=\"2\" r:id=\"rId2\"/>"
                        + "<sheet name=\"Secret\" sheetId=\"1\" state=\"veryHidden\" r:id=\"rId1\"/>"
                        + "</sheets></workbook>",
                "xl/_rels/workbook.xml.rels", "<Relationships>"
                        + "<Relationship Id=\"rId1\" Target=\"worksheets/sheet1.xml\"/>"
                        + "<Relationship Id=\"rId2\" Target=\"worksheets/sheet2.xml\"/>"
                        + "</Relationships>",
                "xl/worksheets/sheet1.xml", "<worksheet><sheetData><row><c t=\"inlineStr\"><is><t>secret words</t></is></c></row></sheetData></worksheet>",
                "xl/worksheets/sheet2.xml", "<worksheet><cols><col min=\"2\" max=\"2\" hidden=\"1\"/></cols><sheetData>"
                        + "<row><c r=\"A1\" t=\"inlineStr\"><is><t>shown</t></is></c>"
                        + "<c r=\"B1\" t=\"inlineStr\"><is><t>hidden column</t></is></c></row>"
                        + "<row hidden=\"1\"><c r=\"A2\" t=\"inlineStr\"><is><t>hidden row</t></is></c></row>"
                        + "</sheetData></worksheet>"));
        ok(f.text.contains("[Sheet: Shown]") && f.text.contains("shown")
                && !f.text.contains("secret words")
                && !f.text.contains("hidden column")
                && !f.text.contains("hidden row"),
                "hidden sheets, rows and columns stay out; names follow relationships");

        // A mislabelled document is a document, not a photo.
        ok("docx".equals(FileExtract.extract("photo.jpg", "image/jpeg", docx).kind),
                "image MIME cannot disguise a Word document");
        ok(!"image".equals(FileExtract.extract("notes.txt", "image/png",
                bytes("BM this is plain text, not a bitmap at all.")).kind),
                "text starting BM is not a photo");

        // PDF form XObject repeated: output budget stops expansion.
        StringBuilder formUse = new StringBuilder("BT /F1 12 Tf 72 720 Td (Start) Tj ET ");
        for (int i = 0; i < 20000; i++) formUse.append("/Fm1 Do ");
        StringBuilder formText = new StringBuilder("BT /F1 12 Tf 72 700 Td (");
        for (int i = 0; i < 1000; i++) formText.append('y');
        formText.append(") Tj ET");
        byte[] formPdf = pdf("",
                new O(1, "<< /Type /Catalog /Pages 2 0 R >>"),
                new O(2, "<< /Type /Pages /Kids [3 0 R] /Count 1 >>"),
                new O(3, "<< /Type /Page /Parent 2 0 R /Resources "
                        + "<< /Font << /F1 5 0 R >> /XObject << /Fm1 6 0 R >> >> /Contents 4 0 R >>"),
                streamObject(4, "", bytes(formUse.toString()), true),
                new O(5, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>"),
                streamObject(6, "/Type /XObject /Subtype /Form /BBox [0 0 612 792] "
                        + "/Resources << /Font << /F1 5 0 R >> >>",
                        bytes(formText.toString()), true));
        started = System.currentTimeMillis();
        r = PdfText.extract(formPdf, 100000);
        ok(r.text.length() <= 100000 && r.truncated
                && System.currentTimeMillis() - started < 5000,
                "repeated PDF forms stop at the text cap");


        // -- batch 2: H1 single budget spend ---------------------------
        // 1.5M chars of Word text fits the 2M cap whole; double
        // spending used to cut it near 1M and call it truncated.
        StringBuilder longRun = new StringBuilder(
                "<w:document><w:body><w:p><w:r><w:t>");
        for (int i = 0; i < 1500000; i++) longRun.append('a');
        longRun.append("</w:t></w:r></w:p></w:body></w:document>");
        f = FileExtract.extract("long.docx", "",
                zip("word/document.xml", longRun.toString()));
        ok(f.error == null && f.text.length() == 1500000 && !f.truncated,
                "H1: docx text spends the budget once, not twice");
        StringBuilder longSheet = new StringBuilder("<worksheet><sheetData>");
        for (int row = 1; row <= 30; row++) {
            longSheet.append("<row><c r=\"A").append(row)
                    .append("\" t=\"inlineStr\"><is><t>");
            for (int i = 0; i < 50000; i++) longSheet.append('b');
            longSheet.append("</t></is></c></row>");
        }
        longSheet.append("</sheetData></worksheet>");
        f = FileExtract.extract("long.xlsx", "", zip(
                "xl/worksheets/sheet1.xml", longSheet.toString()));
        ok(f.error == null && f.text.contains("bbbb") && !f.truncated
                && f.text.length() > 1500000,
                "H1: xlsx sheet text spends the budget once");
        StringBuilder longSlide = new StringBuilder(
                "<p:sld><a:p><a:r><a:t>");
        for (int i = 0; i < 1500000; i++) longSlide.append('c');
        longSlide.append("</a:t></a:r></a:p></p:sld>");
        f = FileExtract.extract("long.pptx", "",
                zip("ppt/slides/slide1.xml", longSlide.toString()));
        ok(f.error == null && !f.truncated && f.text.length() > 1500000,
                "H1: pptx slide text spends the budget once");

        // -- batch 2: H2 oversize XML part says truncated --------------
        StringBuilder padded = new StringBuilder(
                "<w:document><w:body><w:p><w:r><w:t>Start here.</w:t>"
                        + "</w:r></w:p><!--");
        for (int i = 0; i < 5 * 1024 * 1024; i++) padded.append('x');
        padded.append("--><w:p><w:r><w:t>After the cut.</w:t></w:r></w:p>"
                + "</w:body></w:document>");
        f = FileExtract.extract("padded.docx", "",
                zip("word/document.xml", padded.toString()));
        ok(f.error == null && f.text.contains("Start here.")
                && !f.text.contains("After the cut.") && f.truncated,
                "H2: XML part over 4MiB is cut and reported truncated");
        // Same part in UTF-16: the clipped bytes decode the same way.
        String utf16Xml = "<w:document><w:body><w:p><w:r><w:t>"
                + "Caf\u00E9 start.</w:t></w:r></w:p><!--"
                + padded.substring(padded.indexOf("<!--") + 4,
                        padded.indexOf("<!--") + 4 + 3 * 1024 * 1024)
                + "--></w:body></w:document>";
        ByteArrayOutputStream marked16 = new ByteArrayOutputStream();
        marked16.write(0xFF); marked16.write(0xFE);
        marked16.write(utf16Xml.getBytes("UTF-16LE"));
        f = FileExtract.extract("padded16.docx", "",
                zipBytes("word/document.xml", marked16.toByteArray()));
        ok(f.error == null && f.text.contains("Caf\u00E9 start.")
                && f.truncated,
                "H2: oversize UTF-16 part decodes consistently, truncated");

        // -- batch 2: M1 invisible text stays out ----------------------
        r = PdfText.extract(simplePdf(
                "BT /F1 12 Tf 72 720 Td (Visible words here.) Tj ET\n"
                        + "BT /F1 12 Tf 3 Tr 72 700 Td (secret layer words) Tj ET\n"
                        + "BT /F1 12 Tf 0 Tr 72 680 Td (Back to visible.) Tj ET\n"
                        + "q 3 Tr BT /F1 12 Tf 72 660 Td (clipped secret) Tj ET Q\n"
                        + "BT /F1 12 Tf 72 640 Td (After restore.) Tj ET\n",
                false), 100000);
        ok(r.text.contains("Visible words")
                && r.text.contains("Back to visible")
                && r.text.contains("After restore")
                && !r.text.contains("secret"),
                "M1: PDF Tr 3 invisible text is not extracted");
        f = FileExtract.extract("vanish.docx", "", zip("word/document.xml",
                "<w:document><w:body><w:p>"
                        + "<w:r><w:t>Shown </w:t></w:r>"
                        + "<w:r><w:rPr><w:vanish/></w:rPr>"
                        + "<w:t>hidden words </w:t></w:r>"
                        + "<w:r><w:rPr><w:vanish w:val=\"false\"/></w:rPr>"
                        + "<w:t>unhidden.</w:t></w:r>"
                        + "</w:p></w:body></w:document>"));
        ok(f.text.contains("Shown unhidden.")
                && !f.text.contains("hidden words"),
                "M1: docx w:vanish runs excluded, val=false kept");

        // -- batch 2: M2 xlsx number formats ---------------------------
        f = FileExtract.extract("formats.xlsx", "", zip(
                "xl/workbook.xml",
                "<workbook><workbookPr/><sheets>"
                        + "<sheet name=\"Data\" sheetId=\"1\" r:id=\"rId1\"/>"
                        + "</sheets></workbook>",
                "xl/_rels/workbook.xml.rels",
                "<Relationships><Relationship Id=\"rId1\" "
                        + "Target=\"worksheets/sheet1.xml\"/></Relationships>",
                "xl/styles.xml",
                "<styleSheet><numFmts count=\"2\">"
                        + "<numFmt numFmtId=\"164\" formatCode=\"&quot;$&quot;#,##0.00\"/>"
                        + "<numFmt numFmtId=\"165\" formatCode=\"yyyy-mm-dd\"/>"
                        + "</numFmts><cellStyleXfs count=\"1\">"
                        + "<xf numFmtId=\"0\"/></cellStyleXfs>"
                        + "<cellXfs count=\"5\">"
                        + "<xf numFmtId=\"0\"/><xf numFmtId=\"165\"/>"
                        + "<xf numFmtId=\"10\"/><xf numFmtId=\"164\"/>"
                        + "<xf numFmtId=\"20\"/>"
                        + "</cellXfs></styleSheet>",
                "xl/worksheets/sheet1.xml",
                "<worksheet><sheetData><row>"
                        + "<c r=\"A1\" s=\"1\"><v>44927</v></c>"
                        + "<c r=\"B1\" s=\"2\"><v>0.15</v></c>"
                        + "<c r=\"C1\" s=\"3\"><v>1234.5</v></c>"
                        + "<c r=\"D1\" s=\"3\"><v>-50</v></c>"
                        + "<c r=\"E1\" s=\"4\"><v>0.5</v></c>"
                        + "<c r=\"F1\"><v>42</v></c>"
                        + "</row></sheetData></worksheet>"));
        ok(f.text.contains("2023-01-01"),
                "M2: date serial reads as a date (" + f.text + ")");
        ok(f.text.contains("15.00%"), "M2: percent serial reads as percent");
        ok(f.text.contains("$1,234.50") && f.text.contains("-$50.00"),
                "M2: currency keeps symbol, grouping and sign");
        ok(f.text.contains("12:00") && f.text.contains("42"),
                "M2: time serial reads as a time, plain stays plain");
        ok("2023-01-01".equals(FileExtract.formatCellNumber(
                        "44927", "m/d/yyyy", false))
                && "1900-03-01".equals(FileExtract.formatCellNumber(
                        "61", "yyyy-mm-dd", false))
                && "1904-01-01".equals(FileExtract.formatCellNumber(
                        "0", "yyyy-mm-dd", true))
                && "($1,234.50)".equals(FileExtract.formatCellNumber(
                        "-1234.5", "_(\"$\"* #,##0.00_);_(\"$\"* (#,##0.00)",
                        false)),
                "M2: Lotus-bug serial, 1904 epoch, accounting parens");

        // -- batch 2: M3 zip paths, rel targets, all-hidden ------------
        f = FileExtract.extract("case.docx", "", zip(
                "./Word\\Document.XML",
                "<w:document><w:body><w:p><w:r><w:t>Case and slashes.</w:t>"
                        + "</w:r></w:p></w:body></w:document>"));
        ok("docx".equals(f.kind) && f.text.contains("Case and slashes."),
                "M3: zip entry case/backslash/dot segments normalised");
        f = FileExtract.extract("rel.xlsx", "", zip(
                "xl/workbook.xml",
                "<workbook><sheets><sheet name=\"Data\" sheetId=\"1\" "
                        + "r:id=\"rId1\"/></sheets></workbook>",
                "xl/_rels/workbook.xml.rels",
                "<Relationships><Relationship Id=\"rId1\" "
                        + "Target=\"/XL/Worksheets/../Worksheets/Sheet1.XML\"/>"
                        + "</Relationships>",
                "xl/worksheets/sheet1.xml",
                "<worksheet><sheetData><row><c r=\"A1\" t=\"inlineStr\">"
                        + "<is><t>rel target</t></is></c></row>"
                        + "</sheetData></worksheet>"));
        ok(f.text.contains("rel target"),
                "M3: sheet rel target normalised to the part");
        f = FileExtract.extract("missing.xlsx", "", zip(
                "xl/workbook.xml",
                "<workbook><sheets><sheet name=\"Data\" sheetId=\"1\" "
                        + "r:id=\"rId9\"/></sheets></workbook>",
                "xl/_rels/workbook.xml.rels",
                "<Relationships><Relationship Id=\"rId9\" "
                        + "Target=\"worksheets/gone.xml\"/></Relationships>",
                "xl/worksheets/sheet1.xml",
                "<worksheet><sheetData><row><c r=\"A1\" t=\"inlineStr\">"
                        + "<is><t>fallback sheet</t></is></c></row>"
                        + "</sheetData></worksheet>"));
        ok(f.text.contains("fallback sheet"),
                "M3: missing rel target falls back to workbook order");
        f = FileExtract.extract("hidden.pptx", "", zip(
                "ppt/slides/slide1.xml",
                "<p:sld show=\"0\"><a:p><a:r><a:t>hidden one</a:t>"
                        + "</a:r></a:p></p:sld>",
                "ppt/slides/slide2.xml",
                "<p:sld show=\"0\"><a:p><a:r><a:t>hidden two</a:t>"
                        + "</a:r></a:p></p:sld>"));
        ok(f.error != null && f.error.contains("hidden"),
                "M3: all-hidden presentation is an honest error");

        // -- batch 7: BOM, XML hygiene, RTF codepages, ToUnicode ----
        FileExtract.Result f7 = FileExtract.extract("x.txt", "",
                new byte[]{(byte) 0xFF, (byte) 0xFE, 0, 0,
                        'H', 0, 0, 0, 'i', 0, 0, 0});
        ok(f7.text.equals("Hi"), "B7: UTF-32 BOM is not read as UTF-16");
        f7 = FileExtract.extract("x.docx", "", zip(
                "word/document.xml",
                "<w:document><w:body>"
                        + "<!-- <w:p><w:r><w:t>FAKE</w:t></w:r></w:p> -->"
                        + "<w:p><w:r><w:t><![CDATA[real <words> & stuff]]>"
                        + "</w:t></w:r></w:p>"
                        + "<w:p><w:r><w:t xml:space=\"a>b\">second</w:t>"
                        + "</w:r></w:p>"
                        + "</w:body></w:document>"));
        ok(f7.text.contains("real <words> & stuff")
                        && f7.text.contains("second")
                        && !f7.text.contains("FAKE"),
                "B7: CDATA kept, comment markup and quoted > handled");
        f7 = FileExtract.extract("x.rtf", "", bytes(
                "{\\rtf1\\ansi\\ansicpg1251 "
                        + "\\'cf\\'f0\\'e8\\'e2\\'e5\\'f2\\par}"));
        ok(f7.text.contains("\u041F\u0440\u0438\u0432\u0435\u0442"),
                "B7: RTF ansicpg1251 decodes Cyrillic");
        f7 = FileExtract.extract("x.rtf", "", bytes(
                "{\\rtf1\\ansi\\ansicpg932 \\'82\\'a0\\'82\\'a2\\par}"));
        ok(f7.text.contains("\u3042\u3044"),
                "B7: RTF ansicpg932 decodes double-byte Japanese");
        f7 = FileExtract.extract("x.rtf", "", bytes(
                "{\\rtf1\\ansi before {\\object{\\objdata 0102ff}"
                        + "{\\result shown}} after \\bin4 a}b\\c end}"));
        ok(f7.text.contains("shown") && f7.text.contains("c end")
                        && !f7.text.contains("0102ff"),
                "B7: object result kept, objdata and binary skipped");
        // Hostile ToUnicode: thousands of unclosed sections must not
        // rescan quadratically.
        StringBuilder hostile = new StringBuilder(
                "1 begincodespacerange <0000> <FFFF> endcodespacerange\n"
                        + "1 beginbfchar <0001> <0048> endbfchar\n");
        for (int i = 0; i < 4000; i++) hostile.append("beginbfchar ");
        byte[] hostilePdf = pdf("",
                new O(1, "<< /Type /Catalog /Pages 2 0 R >>"),
                new O(2, "<< /Type /Pages /Kids [3 0 R] /Count 1 >>"),
                new O(3, "<< /Type /Page /Parent 2 0 R /Resources "
                        + "<< /Font << /F1 5 0 R >> >> /Contents 4 0 R >>"),
                streamObject(4, "", bytes(
                        "BT /F1 12 Tf 72 720 Td <000100010001> Tj ET"), true),
                new O(5, "<< /Type /Font /Subtype /Type0 /BaseFont /ABCDEF+X "
                        + "/Encoding /Identity-H /DescendantFonts [6 0 R] "
                        + "/ToUnicode 7 0 R >>"),
                new O(6, "<< /Type /Font /Subtype /CIDFontType2 "
                        + "/BaseFont /ABCDEF+X >>"),
                streamObject(7, "", bytes(hostile.toString()), true));
        long t7 = System.nanoTime();
        PdfText.Result hr = PdfText.extract(hostilePdf, 100000);
        ok(hr.text.contains("HHH")
                        && (System.nanoTime() - t7) / 1000000 < 5000,
                "B7: unclosed ToUnicode sections scan linearly");

        System.out.println("FileExtract: " + checks + " checks");
    }
}
