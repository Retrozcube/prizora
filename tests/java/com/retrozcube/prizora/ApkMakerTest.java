package com.retrozcube.prizora;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.security.KeyPair;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Make APK off a phone (0.99.76): the real shell built from
 * shell/ by tools/build-shell.sh, filled, patched and signed by
 * the same ApkMaker the phone runs. The node suite then puts
 * the two .apks written here through the toolchain's apksigner,
 * aapt2 and zipalign -- the checks Android runs at install.
 * Args: <shell.apk> <output dir>.
 */
public class ApkMakerTest {

    private static int checks = 0;
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final String PAGE =
            "<!DOCTYPE html><html><head><title>Snake Game</title>"
            + "<meta name=\"viewport\" content=\"width=device-width\">"
            + "</head><body><canvas id=\"c\"></canvas>"
            + "<script>localStorage.best=1;</script></body></html>";

    private static void ok(boolean condition, String name) {
        if (!condition) {
            throw new AssertionError(name);
        }
        checks++;
        System.out.println("  ok - " + name);
    }

    private static Map<String, byte[]> entries(byte[] apk)
            throws Exception {
        Map<String, byte[]> out = new HashMap<String, byte[]>();
        ZipInputStream in = new ZipInputStream(
                new ByteArrayInputStream(apk));
        ZipEntry e;
        byte[] buf = new byte[8192];
        while ((e = in.getNextEntry()) != null) {
            java.io.ByteArrayOutputStream data =
                    new java.io.ByteArrayOutputStream();
            int read;
            while ((read = in.read(buf)) > 0) {
                data.write(buf, 0, read);
            }
            out.put(e.getName(), data.toByteArray());
        }
        in.close();
        return out;
    }

    private static boolean contains(byte[] haystack, String needle) {
        return new String(haystack, UTF8).contains(needle);
    }

    public static void main(String[] args) throws Exception {
        byte[] shell = Files.readAllBytes(new File(args[0]).toPath());
        File outDir = new File(args[1]);

        // Names and packages: same name, same package (updates in
        // place); different names coexist, even slug-twins.
        ok(ApkMaker.packageFor("Snake Game")
                .equals(ApkMaker.packageFor("Snake Game")),
                "same name maps to same package");
        ok(!ApkMaker.packageFor("Snake Game")
                .equals(ApkMaker.packageFor("Todo List")),
                "different names get different packages");
        ok(!ApkMaker.packageFor("Snake!")
                .equals(ApkMaker.packageFor("Snake?")),
                "slug-twin names still get different packages");
        ok(ApkMaker.packageFor("  ").startsWith("app.prizora.made."),
                "blank name still makes a package");
        ok(ApkMaker.packageFor("2048").matches(
                "app\\.prizora\\.made\\.[a-z][a-z0-9_]*"),
                "package segments never start with a digit");
        ok("Snake Game.apk".equals(ApkMaker.fileNameFor("Snake Game")),
                "file name is the app name");
        ok(ApkMaker.fileNameFor("../../etc/passwd")
                .indexOf('/') < 0,
                "file name is never a path");
        ok(ApkMaker.cleanName("  My   Game  ").equals("My Game"),
                "name trimmed to one line");

        // The key and its certificate.
        KeyPair pair = ApkMaker.generateKeyPair();
        byte[] cert = ApkMaker.selfSignedCert(pair);
        X509Certificate parsed = (X509Certificate) CertificateFactory
                .getInstance("X.509").generateCertificate(
                        new ByteArrayInputStream(cert));
        parsed.verify(parsed.getPublicKey());
        ok(true, "self-signed certificate parses and verifies");
        ok(java.util.Arrays.equals(ApkMaker.publicKeyFromCert(cert),
                pair.getPublic().getEncoded()),
                "public key lifted back out of the certificate");

        // Two made apps from the one shell.
        ApkMaker.Result snake = ApkMaker.make(shell, "Snake Game",
                PAGE, false, pair.getPrivate(), cert);
        ApkMaker.Result todo = ApkMaker.make(shell, "Todo List",
                PAGE, true, pair.getPrivate(), cert);
        ok(!snake.packageName.equals(todo.packageName),
                "two made apps coexist");
        Map<String, byte[]> snakeEntries = entries(snake.apk);
        ok(PAGE.equals(new String(
                snakeEntries.get("assets/app/index.html"), UTF8)),
                "the page is packed in whole");
        ok(contains(snakeEntries.get("assets/app/config.json"),
                "\"internet\":false"),
                "internet-off config packed");
        ok(contains(entries(todo.apk).get("assets/app/config.json"),
                "\"internet\":true"),
                "internet-on config packed");
        ok(snakeEntries.containsKey("classes.dex")
                && snakeEntries.containsKey("resources.arsc"),
                "shell runtime rides along");
        // The compiled manifest carries the new strings in its
        // UTF-16 pool; aapt2 in the node suite reads them back
        // properly, this just proves the patch landed.
        String manifest = new String(
                snakeEntries.get("AndroidManifest.xml"),
                Charset.forName("UTF-16LE"));
        ok(manifest.contains(snake.packageName),
                "manifest package rewritten");
        ok(manifest.contains("Snake Game"),
                "manifest label rewritten");
        ok(!manifest.contains("android.permission.INTERNET"),
                "internet permission rewritten away when off");
        String todoManifest = new String(
                entries(todo.apk).get("AndroidManifest.xml"),
                Charset.forName("UTF-16LE"));
        ok(todoManifest.contains("android.permission.INTERNET"),
                "internet permission kept when on");
        ok(new String(snake.apk, UTF8).contains("APK Sig Block 42"),
                "v2 signing block present");

        // Re-making with the same name and key: same package, so
        // Android installs it over the old copy.
        ApkMaker.Result again = ApkMaker.make(shell, "Snake Game",
                PAGE + "<!-- v2 -->", false, pair.getPrivate(), cert);
        ok(again.packageName.equals(snake.packageName),
                "re-make with same name updates in place");

        // Refusals are plain and make nothing.
        try {
            ApkMaker.make(shell, "X", "  ", false,
                    pair.getPrivate(), cert);
            ok(false, "empty page refused");
        } catch (ApkMaker.Refused r) {
            ok(r.getMessage().contains("no app page"),
                    "empty page refused plainly");
        }
        try {
            ApkMaker.make(shell, "X", "just some words", false,
                    pair.getPrivate(), cert);
            ok(false, "non-HTML refused");
        } catch (ApkMaker.Refused r) {
            ok(r.getMessage().contains("does not look like"),
                    "non-HTML refused plainly");
        }
        StringBuilder big = new StringBuilder("<html>");
        while (big.length() <= ApkMaker.HTML_MAX_BYTES) {
            big.append("0123456789");
        }
        try {
            ApkMaker.make(shell, "X", big.toString(), false,
                    pair.getPrivate(), cert);
            ok(false, "oversized page refused");
        } catch (ApkMaker.Refused r) {
            ok(r.getMessage().contains("too big"),
                    "oversized page refused plainly");
        }

        Files.write(new File(outDir, "snake.apk").toPath(), snake.apk);
        Files.write(new File(outDir, "todo.apk").toPath(), todo.apk);
        System.out.println("ApkMaker: " + checks + " checks");
    }
}
