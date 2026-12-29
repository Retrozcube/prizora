package com.retrozcube.prizora;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Turns one self-contained HTML page into a real, installable
 * .apk, entirely on the phone (0.99.76).
 *
 * How: Prizora carries a blank shell app (shell/ in the repo,
 * packed in as an asset at build time) -- one WebView activity,
 * no bridge, placeholder package and label. Making an app is
 * three honest steps, all here, no server and nothing leaving
 * the phone:
 *
 *   1. Inject the page (assets/app/index.html) and a small
 *      config (name, internet on/off) into the shell zip.
 *   2. Rewrite exactly three strings in the compiled manifest's
 *      string pool: the package (derived from the app name, so
 *      two made apps coexist and re-making the same name updates
 *      it in place), the label (the name on the home screen),
 *      and -- when internet is off -- the INTERNET permission,
 *      replaced with a made-up permission Android ignores. The
 *      shell also refuses http/https itself when internet is
 *      off, so the toggle is enforced twice.
 *   3. Sign with APK Signature Scheme v2, the scheme Android
 *      7+ verifies, using a key generated on this phone and
 *      kept in Prizora's private storage (MainActivity owns
 *      storing it). Same key every time, so an update installs
 *      over the old copy and keeps its saved data.
 *
 * No Android imports: the whole thing runs on a plain JVM in
 * the tests, where the produced .apk is verified with the real
 * apksigner and aapt2 from the toolchain -- the same checks
 * Android itself runs at install time.
 */
final class ApkMaker {

    static final int HTML_MAX_BYTES = 2 * 1024 * 1024;
    static final int NAME_MAX = 40;
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final String SHELL_PACKAGE = "app.prizora.made.shell";
    private static final String SHELL_LABEL = "Made app";
    private static final String INTERNET_PERMISSION =
            "android.permission.INTERNET";
    private static final String NO_INTERNET_PERMISSION =
            "app.prizora.made.nointernet";

    private ApkMaker() { }

    static final class Result {
        final byte[] apk;
        final String packageName;
        final String fileName;

        Result(byte[] apk, String packageName, String fileName) {
            this.apk = apk;
            this.packageName = packageName;
            this.fileName = fileName;
        }
    }

    /** A plain refusal the UI can show as-is. */
    static final class Refused extends Exception {
        Refused(String message) { super(message); }
    }

    /* ---------------- names ---------------- */

    /** The name as it will sit under the icon: trimmed, one line,
     *  capped. Empty becomes "My app" rather than a refusal --
     *  the dialog pre-fills it, so empty means the user cleared
     *  it and a plain default beats an error. */
    static String cleanName(String name) {
        String n = name == null ? "" : name.replaceAll("\\s+", " ").trim();
        if (n.length() > NAME_MAX) {
            n = n.substring(0, NAME_MAX).trim();
        }
        return n.isEmpty() ? "My app" : n;
    }

    /**
     * The package a name maps to. Same name, same package, every
     * time -- that is what makes re-making an app update it in
     * place and keep its data. The hash tail keeps two different
     * names that slug the same ("Snake!" / "Snake?") apart.
     */
    static String packageFor(String name) {
        String clean = cleanName(name);
        String slug = clean.toLowerCase(Locale.US)
                .replaceAll("[^a-z0-9]+", "_")
                .replaceAll("^_+|_+$", "");
        if (slug.isEmpty() || Character.isDigit(slug.charAt(0))) {
            slug = "app" + slug;
        }
        if (slug.length() > 24) {
            slug = slug.substring(0, 24).replaceAll("_+$", "");
        }
        return "app.prizora.made." + slug + "_" + hash6(clean);
    }

    private static String hash6(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(text.toLowerCase(Locale.US).getBytes(UTF8));
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < 3; i++) {
                out.append(String.format("%02x", digest[i] & 0xff));
            }
            return out.toString();
        } catch (Exception e) {
            return "000000"; // SHA-256 is not optional on any JVM
        }
    }

    /** "Snake Game.apk" -- a name, never a path. */
    static String fileNameFor(String name) {
        String base = cleanName(name)
                .replaceAll("[\\\\/:*?\"<>|]", " ")
                .replaceAll("\\s+", " ").trim();
        if (base.isEmpty()) {
            base = "My app";
        }
        return base + ".apk";
    }

    /* ---------------- the make itself ---------------- */

    static Result make(byte[] shellApk, String name, String html,
                       boolean internet, PrivateKey key, byte[] certDer)
            throws Refused {
        String clean = cleanName(name);
        byte[] page = validatePage(html);
        String packageName = packageFor(clean);
        try {
            List<Entry> entries = readZip(shellApk);
            Map<String, String> patch = new LinkedHashMap<String, String>();
            patch.put(SHELL_PACKAGE, packageName);
            patch.put(SHELL_LABEL, clean);
            if (!internet) {
                patch.put(INTERNET_PERMISSION, NO_INTERNET_PERMISSION);
            }
            boolean sawManifest = false;
            for (Entry e : entries) {
                if ("AndroidManifest.xml".equals(e.name)) {
                    e.data = patchManifest(e.data, patch);
                    sawManifest = true;
                }
            }
            if (!sawManifest) {
                throw new Refused("The blank app inside Prizora is "
                        + "damaged, so no .apk was made.");
            }
            String config = "{\"name\":" + jsonString(clean)
                    + ",\"internet\":" + internet + "}";
            putEntry(entries, "assets/app/index.html", page);
            putEntry(entries, "assets/app/config.json",
                    config.getBytes(UTF8));
            byte[] unsigned = writeZip(entries);
            byte[] signed = signV2(unsigned, key, certDer);
            return new Result(signed, packageName, fileNameFor(clean));
        } catch (Refused r) {
            throw r;
        } catch (Exception e) {
            throw new Refused("That app could not be packaged. "
                    + "Nothing was saved.");
        }
    }

    private static byte[] validatePage(String html) throws Refused {
        if (html == null || html.trim().isEmpty()) {
            throw new Refused("There is no app page to package yet. "
                    + "Ask for an app or game first.");
        }
        byte[] page = html.getBytes(UTF8);
        if (page.length > HTML_MAX_BYTES) {
            throw new Refused("That page is too big to package ("
                    + (page.length / 1024) + " KB, limit "
                    + (HTML_MAX_BYTES / 1024) + " KB). Ask the model "
                    + "for a smaller single-file version.");
        }
        String lower = html.toLowerCase(Locale.US);
        if (!lower.contains("<") || !lower.contains(">")) {
            throw new Refused("That does not look like an HTML app, "
                    + "so no .apk was made.");
        }
        return page;
    }

    private static String jsonString(String s) {
        StringBuilder out = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') {
                out.append('\\').append(c);
            } else if (c < 0x20) {
                out.append(String.format("\\u%04x", (int) c));
            } else {
                out.append(c);
            }
        }
        return out.append('"').toString();
    }

    /* ---------------- zip ---------------- */

    private static final class Entry {
        String name;
        byte[] data;
        boolean stored;

        Entry(String name, byte[] data, boolean stored) {
            this.name = name;
            this.data = data;
            this.stored = stored;
        }
    }

    private static List<Entry> readZip(byte[] zip) throws IOException {
        List<Entry> out = new ArrayList<Entry>();
        ZipInputStream in = new ZipInputStream(
                new ByteArrayInputStream(zip));
        try {
            ZipEntry e;
            byte[] buf = new byte[8192];
            while ((e = in.getNextEntry()) != null) {
                String name = e.getName();
                // A shell never carries signatures of its own, and
                // a made app must not inherit any.
                if (name.startsWith("META-INF/")
                        && (name.endsWith(".SF") || name.endsWith(".RSA")
                        || name.endsWith(".DSA") || name.endsWith(".EC")
                        || name.equals("META-INF/MANIFEST.MF"))) {
                    continue;
                }
                ByteArrayOutputStream data = new ByteArrayOutputStream();
                int read;
                while ((read = in.read(buf)) > 0) {
                    data.write(buf, 0, read);
                }
                // resources.arsc must stay stored (Android maps it);
                // anything the shell stored, keep stored.
                boolean stored = e.getMethod() == ZipEntry.STORED
                        || "resources.arsc".equals(name);
                out.add(new Entry(name, data.toByteArray(), stored));
            }
        } finally {
            in.close();
        }
        return out;
    }

    private static void putEntry(List<Entry> entries, String name,
                                 byte[] data) {
        for (Entry e : entries) {
            if (e.name.equals(name)) {
                e.data = data;
                e.stored = false;
                return;
            }
        }
        entries.add(new Entry(name, data, false));
    }

    /**
     * A deterministic zip: fixed 1980 timestamps, stored entries
     * 4-byte aligned the way zipalign leaves them (Android maps
     * resources.arsc straight out of the file). Written by hand
     * because the signing block has to land between the entries
     * and the central directory, which ZipOutputStream will not
     * let anyone do.
     */
    private static byte[] writeZip(List<Entry> entries) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        List<byte[]> central = new ArrayList<byte[]>();
        for (Entry e : entries) {
            byte[] name = e.name.getBytes(UTF8);
            CRC32 crc = new CRC32();
            crc.update(e.data);
            byte[] body = e.stored ? e.data : deflate(e.data);
            int method = e.stored ? 0 : 8;
            int offset = out.size();
            int headerSize = 30 + name.length;
            int pad = 0;
            if (e.stored) {
                int misalign = (offset + headerSize) % 4;
                if (misalign != 0) {
                    pad = 4 - misalign;
                    if (pad < 4) {
                        pad += 4; // the extra field header itself is 4
                    }
                }
            }
            writeInt(out, 0x04034b50);
            writeShort(out, method == 8 ? 20 : 10);
            writeShort(out, 0x800);          // UTF-8 names
            writeShort(out, method);
            writeShort(out, 0);              // time
            writeShort(out, 0x21);           // date: 1980-01-01
            writeInt(out, (int) crc.getValue());
            writeInt(out, body.length);
            writeInt(out, e.data.length);
            writeShort(out, name.length);
            writeShort(out, pad);
            out.write(name);
            if (pad > 0) {
                writeShort(out, 0xffff);     // alignment padding
                writeShort(out, pad - 4);
                out.write(new byte[pad - 4]);
            }
            out.write(body);

            ByteArrayOutputStream c = new ByteArrayOutputStream();
            writeInt(c, 0x02014b50);
            writeShort(c, 20);               // made by
            writeShort(c, method == 8 ? 20 : 10);
            writeShort(c, 0x800);
            writeShort(c, method);
            writeShort(c, 0);
            writeShort(c, 0x21);
            writeInt(c, (int) crc.getValue());
            writeInt(c, body.length);
            writeInt(c, e.data.length);
            writeShort(c, name.length);
            writeShort(c, 0);                // extra
            writeShort(c, 0);                // comment
            writeShort(c, 0);                // disk
            writeShort(c, 0);                // internal attrs
            writeInt(c, 0);                  // external attrs
            writeInt(c, offset);
            c.write(name);
            central.add(c.toByteArray());
        }
        int cdOffset = out.size();
        for (byte[] c : central) {
            out.write(c);
        }
        int cdSize = out.size() - cdOffset;
        writeInt(out, 0x06054b50);
        writeShort(out, 0);
        writeShort(out, 0);
        writeShort(out, entries.size());
        writeShort(out, entries.size());
        writeInt(out, cdSize);
        writeInt(out, cdOffset);
        writeShort(out, 0);
        return out.toByteArray();
    }

    private static byte[] deflate(byte[] data) {
        Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION, true);
        try {
            deflater.setInput(data);
            deflater.finish();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            while (!deflater.finished()) {
                int n = deflater.deflate(buf);
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } finally {
            deflater.end();
        }
    }

    /* ---------------- binary manifest patch ---------------- */

    /**
     * Rewrite whole strings in a compiled AndroidManifest.xml
     * string pool. Only the pool is rebuilt; every other chunk
     * (elements, attributes, resource map) is copied byte for
     * byte, and string indices never move, so nothing else in
     * the file can break. Both pool encodings aapt2 emits are
     * handled; styles, if any ever appear, ride along untouched.
     */
    static byte[] patchManifest(byte[] axml, Map<String, String> replace)
            throws IOException {
        if (axml.length < 8 || readInt(axml, 0) != 0x00080003) {
            throw new IOException("not a binary manifest");
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(axml, 0, 8); // header; size fixed at the end
        int pos = 8;
        boolean patched = false;
        while (pos + 8 <= axml.length) {
            int type = readShort(axml, pos);
            int size = readInt(axml, pos + 4);
            if (size < 8 || pos + size > axml.length) {
                throw new IOException("bad chunk");
            }
            if (type == 0x0001 && !patched) {
                out.write(patchStringPool(axml, pos, size, replace));
                patched = true;
            } else {
                out.write(axml, pos, size);
            }
            pos += size;
        }
        if (!patched || pos != axml.length) {
            throw new IOException("no string pool");
        }
        byte[] result = out.toByteArray();
        putInt(result, 4, result.length);
        return result;
    }

    private static byte[] patchStringPool(byte[] axml, int start, int size,
                                          Map<String, String> replace)
            throws IOException {
        int headerSize = readShort(axml, start + 2);
        int stringCount = readInt(axml, start + 8);
        int styleCount = readInt(axml, start + 12);
        int flags = readInt(axml, start + 16);
        int stringsStart = readInt(axml, start + 20);
        int stylesStart = readInt(axml, start + 24);
        boolean utf8 = (flags & 0x100) != 0;
        if (headerSize < 28 || stringCount < 0 || stringCount > 100000) {
            throw new IOException("bad string pool");
        }
        List<String> strings = new ArrayList<String>();
        for (int i = 0; i < stringCount; i++) {
            int offset = readInt(axml, start + headerSize + 4 * i);
            String s = utf8
                    ? readUtf8String(axml, start + stringsStart + offset)
                    : readUtf16String(axml, start + stringsStart + offset);
            String swapped = replace.get(s);
            strings.add(swapped != null ? swapped : s);
        }
        // Styles keep their bytes and their offsets (they are
        // relative to stylesStart, which we recompute below).
        byte[] styles = new byte[0];
        if (styleCount > 0 && stylesStart > 0) {
            styles = Arrays.copyOfRange(axml, start + stylesStart,
                    start + size);
        }
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        int[] offsets = new int[stringCount];
        for (int i = 0; i < stringCount; i++) {
            offsets[i] = body.size();
            body.write(utf8 ? encodeUtf8String(strings.get(i))
                    : encodeUtf16String(strings.get(i)));
        }
        while (body.size() % 4 != 0) {
            body.write(0);
        }
        int newStringsStart = headerSize + 4 * (stringCount + styleCount);
        int newStylesStart = styleCount > 0
                ? newStringsStart + body.size() : 0;
        int newSize = newStringsStart + body.size() + styles.length;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeShort(out, 0x0001);
        writeShort(out, headerSize);
        writeInt(out, newSize);
        writeInt(out, stringCount);
        writeInt(out, styleCount);
        writeInt(out, flags);
        writeInt(out, newStringsStart);
        writeInt(out, newStylesStart);
        for (int i = 28; i < headerSize; i++) {
            out.write(0);
        }
        for (int offset : offsets) {
            writeInt(out, offset);
        }
        if (styleCount > 0) {
            // Style offsets are relative to stylesStart: copy the
            // original table unchanged.
            out.write(axml, start + headerSize + 4 * stringCount,
                    4 * styleCount);
        }
        out.write(body.toByteArray());
        out.write(styles);
        return out.toByteArray();
    }

    private static String readUtf8String(byte[] data, int pos)
            throws IOException {
        int[] p = {pos};
        readUtf8Length(data, p); // character count, not needed
        int byteCount = readUtf8Length(data, p);
        if (p[0] + byteCount > data.length) {
            throw new IOException("string overruns pool");
        }
        return new String(data, p[0], byteCount, UTF8);
    }

    private static int readUtf8Length(byte[] data, int[] p)
            throws IOException {
        if (p[0] >= data.length) {
            throw new IOException("string overruns pool");
        }
        int first = data[p[0]++] & 0xff;
        if ((first & 0x80) == 0) {
            return first;
        }
        if (p[0] >= data.length) {
            throw new IOException("string overruns pool");
        }
        return ((first & 0x7f) << 8) | (data[p[0]++] & 0xff);
    }

    private static byte[] encodeUtf8String(String s) throws IOException {
        byte[] bytes = s.getBytes(UTF8);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeUtf8Length(out, s.length());
        writeUtf8Length(out, bytes.length);
        out.write(bytes);
        out.write(0);
        return out.toByteArray();
    }

    private static void writeUtf8Length(ByteArrayOutputStream out, int n) {
        if (n < 0x80) {
            out.write(n);
        } else {
            out.write(0x80 | (n >> 8));
            out.write(n & 0xff);
        }
    }

    private static String readUtf16String(byte[] data, int pos)
            throws IOException {
        int chars = readShort(data, pos);
        int p = pos + 2;
        if ((chars & 0x8000) != 0) {
            chars = ((chars & 0x7fff) << 16) | readShort(data, p);
            p += 2;
        }
        if (p + 2 * chars > data.length) {
            throw new IOException("string overruns pool");
        }
        char[] out = new char[chars];
        for (int i = 0; i < chars; i++) {
            out[i] = (char) readShort(data, p + 2 * i);
        }
        return new String(out);
    }

    private static byte[] encodeUtf16String(String s) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int chars = s.length();
        if (chars < 0x8000) {
            writeShort(out, chars);
        } else {
            writeShort(out, 0x8000 | (chars >> 16));
            writeShort(out, chars & 0xffff);
        }
        for (int i = 0; i < chars; i++) {
            writeShort(out, s.charAt(i));
        }
        writeShort(out, 0);
        return out.toByteArray();
    }

    /* ---------------- key + certificate ---------------- */

    static KeyPair generateKeyPair() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048, new SecureRandom());
        return gen.generateKeyPair();
    }

    /**
     * A minimal self-signed X.509 certificate for the made-app
     * key, DER-encoded by hand (Android has no public cert
     * builder, and a whole crypto library for one cert is how
     * apps double in size). Subject and issuer are the same
     * plain name; validity is thirty years so a made app never
     * expires under its owner.
     */
    static byte[] selfSignedCert(KeyPair pair) throws Exception {
        byte[] algId = der(0x30, concat(
                der(0x06, new byte[]{0x2a, (byte) 0x86, 0x48,
                        (byte) 0x86, (byte) 0xf7, 0x0d, 0x01, 0x01, 0x0b}),
                der(0x05, new byte[0])));
        byte[] name = der(0x30, der(0x31, der(0x30, concat(
                der(0x06, new byte[]{0x55, 0x04, 0x03}),
                der(0x0c, "Prizora made app".getBytes(UTF8))))));
        long now = System.currentTimeMillis();
        byte[] validity = der(0x30, concat(
                der(0x18, generalizedTime(now - 86400000L)),
                der(0x18, generalizedTime(
                        now + 30L * 365 * 86400000L))));
        byte[] serial = new byte[9];
        new SecureRandom().nextBytes(serial);
        serial[0] = 0; // positive, whatever the random bytes say
        byte[] tbs = der(0x30, concat(
                der(0xa0, der(0x02, new byte[]{2})),   // v3
                der(0x02, serial),
                algId,
                name,
                validity,
                name,
                pair.getPublic().getEncoded()));       // already SPKI
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(pair.getPrivate());
        signer.update(tbs);
        byte[] signature = signer.sign();
        byte[] sigBits = new byte[signature.length + 1];
        System.arraycopy(signature, 0, sigBits, 1, signature.length);
        return der(0x30, concat(tbs, algId, der(0x03, sigBits)));
    }

    private static byte[] generalizedTime(long millis) {
        SimpleDateFormat format =
                new SimpleDateFormat("yyyyMMddHHmmss'Z'", Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format.format(new Date(millis)).getBytes(UTF8);
    }

    private static byte[] der(int tag, byte[] content) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(tag);
        int len = content.length;
        if (len < 0x80) {
            out.write(len);
        } else if (len < 0x100) {
            out.write(0x81);
            out.write(len);
        } else if (len < 0x10000) {
            out.write(0x82);
            out.write(len >> 8);
            out.write(len & 0xff);
        } else {
            out.write(0x83);
            out.write(len >> 16);
            out.write((len >> 8) & 0xff);
            out.write(len & 0xff);
        }
        out.write(content, 0, content.length);
        return out.toByteArray();
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.write(part, 0, part.length);
        }
        return out.toByteArray();
    }

    /* ---------------- APK Signature Scheme v2 ---------------- */

    private static final int V2_BLOCK_ID = 0x7109871a;
    private static final int ALG_SHA256_RSA_PKCS1 = 0x0103;
    private static final byte[] SIG_BLOCK_MAGIC =
            "APK Sig Block 42".getBytes(UTF8);

    /**
     * Sign an unsigned zip as an .apk. The signing block lands
     * between the entries and the central directory; the digest
     * covers the entries, the directory, and the end record with
     * its directory offset pointing at the signing block, in
     * 1 MB chunks exactly as the scheme specifies. Verified in
     * the tests with the toolchain's apksigner -- if this drifted
     * from the spec, that check fails before any phone sees it.
     */
    static byte[] signV2(byte[] unsigned, PrivateKey key, byte[] certDer)
            throws Exception {
        int eocd = unsigned.length - 22;
        if (eocd < 0 || readInt(unsigned, eocd) != 0x06054b50) {
            throw new IOException("no end of central directory");
        }
        int cdOffset = readInt(unsigned, eocd + 16);
        int cdSize = readInt(unsigned, eocd + 12);
        if (cdOffset + cdSize != eocd) {
            throw new IOException("central directory is not last");
        }
        byte[] eocdForDigest = Arrays.copyOfRange(unsigned, eocd,
                unsigned.length);
        putInt(eocdForDigest, 16, cdOffset); // signing block starts here
        byte[] digest = contentDigest(unsigned, 0, cdOffset,
                unsigned, cdOffset, cdSize,
                eocdForDigest, 0, eocdForDigest.length);

        byte[] digests = lengthPrefixed(concat(
                intBytes(ALG_SHA256_RSA_PKCS1), lengthPrefixed(digest)));
        byte[] certs = lengthPrefixed(certDer);
        // The trailing empty field is part of the format as the
        // platform writes and verifies it (checked byte for byte
        // against the toolchain's signer); leaving it out makes
        // the signature record malformed to the verifier.
        byte[] signedData = concat(
                lengthPrefixed(digests),
                lengthPrefixed(certs),
                lengthPrefixed(new byte[0]), // no extra attributes
                lengthPrefixed(new byte[0]));
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(key);
        signer.update(signedData);
        byte[] signatures = lengthPrefixed(concat(
                intBytes(ALG_SHA256_RSA_PKCS1),
                lengthPrefixed(signer.sign())));
        // The public key rides in the certificate; the scheme
        // wants it again on its own. It is the SPKI inside the
        // cert, which the caller can hand us via the key pair --
        // but a PrivateKey alone does not carry it, so it is
        // lifted back out of the certificate DER.
        byte[] publicKey = publicKeyFromCert(certDer);
        // The signer rides double-wrapped in the block's signer
        // sequence, exactly as the platform signer writes it.
        byte[] signerBlock = lengthPrefixed(lengthPrefixed(concat(
                lengthPrefixed(signedData),
                lengthPrefixed(signatures),
                lengthPrefixed(publicKey))));
        byte[] pair = concat(intBytes(V2_BLOCK_ID), signerBlock);
        // Block: size, pairs, size again, magic. The size counts
        // everything after the first size field.
        int blockSize = 8 + pair.length + 8 + SIG_BLOCK_MAGIC.length;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(unsigned, 0, cdOffset);
        writeLong(out, blockSize);
        writeLong(out, pair.length);
        out.write(pair);
        writeLong(out, blockSize);
        out.write(SIG_BLOCK_MAGIC);
        out.write(unsigned, cdOffset, cdSize);
        byte[] newEocd = Arrays.copyOfRange(unsigned, eocd,
                unsigned.length);
        putInt(newEocd, 16, cdOffset + 8 + blockSize);
        out.write(newEocd);
        return out.toByteArray();
    }

    /** Chunked content digest: each of the three sections is
     *  split into 1 MB chunks of its own (a chunk never spans a
     *  section boundary), per the v2 scheme as the platform
     *  verifier computes it. */
    private static byte[] contentDigest(byte[] a, int aOff, int aLen,
                                        byte[] b, int bOff, int bLen,
                                        byte[] c, int cOff, int cLen)
            throws Exception {
        List<byte[]> chunkDigests = new ArrayList<byte[]>();
        byte[][] parts = {a, b, c};
        int[] offs = {aOff, bOff, cOff};
        int[] lens = {aLen, bLen, cLen};
        for (int part = 0; part < 3; part++) {
            int pos = offs[part];
            int remaining = lens[part];
            while (remaining > 0) {
                int take = Math.min(remaining, 1024 * 1024);
                byte[] chunk = Arrays.copyOfRange(parts[part], pos,
                        pos + take);
                chunkDigests.add(chunkDigest(chunk, take));
                pos += take;
                remaining -= take;
            }
        }
        if (chunkDigests.isEmpty()) {
            chunkDigests.add(chunkDigest(new byte[0], 0));
        }
        MessageDigest top = MessageDigest.getInstance("SHA-256");
        top.update((byte) 0x5a);
        top.update(intBytes(chunkDigests.size()));
        for (byte[] d : chunkDigests) {
            top.update(d);
        }
        return top.digest();
    }

    private static byte[] chunkDigest(byte[] chunk, int length)
            throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        md.update((byte) 0xa5);
        md.update(intBytes(length));
        md.update(chunk, 0, length);
        return md.digest();
    }

    /** SubjectPublicKeyInfo out of a DER certificate: walk
     *  Certificate -> TBSCertificate -> [version], serial,
     *  algorithm, issuer, validity, subject, then the key. */
    static byte[] publicKeyFromCert(byte[] certDer) throws IOException {
        int[] p = {0};
        int[] cert = readDer(certDer, p);       // SEQUENCE
        p[0] = cert[0];
        int[] tbs = readDer(certDer, p);        // SEQUENCE
        p[0] = tbs[0];
        int[] first = readDer(certDer, p);      // [0] version or serial
        if (first[2] != 0xa0) {
            // No explicit version: first was the serial itself.
        } else {
            readDer(certDer, p);                // serial
        }
        readDer(certDer, p);                    // algorithm
        readDer(certDer, p);                    // issuer
        readDer(certDer, p);                    // validity
        readDer(certDer, p);                    // subject
        int keyStart = p[0];
        int[] key = readDer(certDer, p);        // SPKI SEQUENCE
        return Arrays.copyOfRange(certDer, keyStart, key[1]);
    }

    /** -> {contentStart, endExclusive, tag}; advances p past it. */
    private static int[] readDer(byte[] data, int[] p) throws IOException {
        if (p[0] + 2 > data.length) {
            throw new IOException("truncated certificate");
        }
        int tag = data[p[0]++] & 0xff;
        int len = data[p[0]++] & 0xff;
        if ((len & 0x80) != 0) {
            int bytes = len & 0x7f;
            if (bytes == 0 || bytes > 3 || p[0] + bytes > data.length) {
                throw new IOException("bad certificate length");
            }
            len = 0;
            for (int i = 0; i < bytes; i++) {
                len = (len << 8) | (data[p[0]++] & 0xff);
            }
        }
        int contentStart = p[0];
        int end = contentStart + len;
        if (end > data.length) {
            throw new IOException("certificate overruns");
        }
        p[0] = end;
        return new int[]{contentStart, end, tag};
    }

    /* ---------------- little-endian helpers ---------------- */

    private static byte[] lengthPrefixed(byte[] data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeInt(out, data.length);
        out.write(data, 0, data.length);
        return out.toByteArray();
    }

    private static byte[] intBytes(int value) {
        return new byte[]{(byte) value, (byte) (value >> 8),
                (byte) (value >> 16), (byte) (value >> 24)};
    }

    private static void writeShort(ByteArrayOutputStream out, int value) {
        out.write(value & 0xff);
        out.write((value >> 8) & 0xff);
    }

    private static void writeInt(ByteArrayOutputStream out, int value) {
        out.write(intBytes(value), 0, 4);
    }

    private static void writeLong(ByteArrayOutputStream out, long value) {
        for (int i = 0; i < 8; i++) {
            out.write((int) (value >> (8 * i)) & 0xff);
        }
    }

    private static int readShort(byte[] data, int pos) throws IOException {
        if (pos < 0 || pos + 2 > data.length) {
            throw new IOException("read past end");
        }
        return (data[pos] & 0xff) | ((data[pos + 1] & 0xff) << 8);
    }

    private static int readInt(byte[] data, int pos) {
        return (data[pos] & 0xff) | ((data[pos + 1] & 0xff) << 8)
                | ((data[pos + 2] & 0xff) << 16)
                | ((data[pos + 3] & 0xff) << 24);
    }

    private static void putInt(byte[] data, int pos, int value) {
        System.arraycopy(intBytes(value), 0, data, pos, 4);
    }
}
