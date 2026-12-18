package com.retrozcube.prizora;

import java.io.File;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.util.Base64;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

/**
 * Secrets at rest off a phone (0.11.0): the real AES-GCM format
 * with an ordinary key where the keystore would stand, tampering,
 * wrong keys, keys that merely look like ciphertext, and the
 * assistant reading a core.json in every state it can be in --
 * encrypted, still plain because the app has not been opened since
 * the update, and locked. The keystore itself, StrongBox included,
 * needs a phone; everything that could lose or leak a key is here.
 */
public class SecretBoxTest {

    private static int checks = 0;
    private static final Charset UTF8 = Charset.forName("UTF-8");

    private static void ok(boolean condition, String name) {
        if (!condition) {
            throw new AssertionError(name);
        }
        checks++;
        System.out.println("  ok - " + name);
    }

    private static SecretKey key() throws Exception {
        KeyGenerator g = KeyGenerator.getInstance("AES");
        g.init(256);
        return g.generateKey();
    }

    private static SecretBox.Opener opener(final SecretKey key) {
        return new SecretBox.Opener() {
            @Override public String decrypt(String stored) {
                return SecretBox.decrypt(key, stored);
            }
        };
    }

    private static Map<String, Object> json(String s) {
        return AssistantJson.object(AssistantJson.parse(s));
    }

    public static void main(String[] args) throws Exception {
        SecretKey key = key();
        SecretKey other = key();

        String enc = SecretBox.encrypt(key, "sk-example-secret");
        ok(enc != null && enc.startsWith("prizora-enc:v1:")
                && SecretBox.isEncrypted(enc),
                "a secret encrypts into the versioned format");
        ok(!enc.contains("sk-example"), "with nothing of the key showing");
        ok("sk-example-secret".equals(SecretBox.decrypt(key, enc)),
                "and opens exactly");
        String[] halves = enc.substring(SecretBox.PREFIX.length()).split("\\.");
        ok(Base64.getDecoder().decode(halves[0]).length == 12
                && Base64.getDecoder().decode(halves[1]).length
                        == "sk-example-secret".getBytes(UTF8).length + 16,
                "a 12-byte IV and a full 128-bit tag, measured");

        Set<String> seen = new HashSet<String>();
        Set<String> ivs = new HashSet<String>();
        for (int i = 0; i < 64; i++) {
            String one = SecretBox.encrypt(key, "the same key every time");
            seen.add(one);
            ivs.add(one.substring(SecretBox.PREFIX.length()).split("\\.")[0]);
        }
        ok(seen.size() == 64 && ivs.size() == 64,
                "64 encryptions of one key, 64 IVs, no two blobs alike");

        String unicode = "sk-\u00fc\u00f1\u00ef\u00e7\u00f8d\u00e9-\uD83D\uDD10";
        StringBuilder big = new StringBuilder();
        while (big.length() < 8192) {
            big.append("X-Long: header value 0123456789\n");
        }
        ok(unicode.equals(SecretBox.decrypt(key, SecretBox.encrypt(key, unicode)))
                && big.toString().equals(SecretBox.decrypt(key,
                        SecretBox.encrypt(key, big.toString()))),
                "unicode and 8k of headers round-trip exactly");
        ok(SecretBox.encrypt(key, "") == null
                && SecretBox.encrypt(key, null) == null
                && SecretBox.encrypt(null, "sk-x") == null,
                "empty is a refusal, never a blob that looks like a key");

        ok(SecretBox.decrypt(other, enc) == null,
                "another phone's key opens nothing");
        String tampered = enc.substring(0, enc.length() - 4)
                + (enc.endsWith("AAAA") ? "BBBB" : "AAAA");
        ok(SecretBox.isEncrypted(tampered)
                && SecretBox.decrypt(key, tampered) == null,
                "tampered bytes fail the tag, never half-decrypt");
        int dot = enc.indexOf('.');
        String swappedIv = SecretBox.PREFIX
                + Base64.getEncoder().encodeToString(new byte[12])
                + enc.substring(dot);
        ok(SecretBox.decrypt(key, swappedIv) == null,
                "and a swapped IV is just as dead");

        ok(!SecretBox.isEncrypted("sk-example")
                && !SecretBox.isEncrypted("prizora-enc:v1:")
                && !SecretBox.isEncrypted("prizora-enc:v1:hello")
                && !SecretBox.isEncrypted("prizora-enc:v1:this-is-really-my-key")
                && !SecretBox.isEncrypted(SecretBox.PREFIX
                        + Base64.getEncoder().encodeToString(new byte[12]) + "."
                        + Base64.getEncoder().encodeToString(new byte[16]))
                && !SecretBox.isEncrypted(enc + ".extra")
                && !SecretBox.isEncrypted(null),
                "the prefix alone proves nothing, in Java exactly as in JS");
        ok(SecretBox.decrypt(key, "sk-plain") == null
                && SecretBox.decrypt(null, enc) == null,
                "plain text and no key are null, not exceptions");

        // The assistant, reading core.json as the app leaves it.
        String home = SecretBox.encrypt(key, "sk-home-secret");
        String search = SecretBox.encrypt(key, "tvly-secret");
        String core = "{\"connections\":["
                + "{\"id\":\"c1\",\"provider\":\"custom\",\"name\":\"Home PC\","
                + "\"baseUrl\":\"https://model.example/v1\",\"apiKey\":\"" + home + "\"},"
                + "{\"id\":\"c2\",\"provider\":\"custom\",\"name\":\"Local\","
                + "\"baseUrl\":\"https://local.example/v1\",\"apiKey\":\"\"}],"
                + "\"settings\":{\"searchService\":{\"kind\":\"tavily\","
                + "\"apiKey\":\"" + search + "\",\"keys\":{\"tavily\":\"" + search + "\"}}}}";
        AssistantCore.Config config =
                AssistantCore.configFrom(json(core), null, opener(key));
        ok("sk-home-secret".equals(config.connection("c1").apiKey)
                && !config.connection("c1").keyLocked,
                "the dialog decrypts the connection it is about to use");
        ok("".equals(config.connection("c2").apiKey)
                && !config.connection("c2").keyLocked,
                "a keyless local connection is keyless, not locked");
        ok("tvly-secret".equals(config.searchKey) && !config.searchKeyLocked,
                "and the search key opens too");

        AssistantCore.Config locked =
                AssistantCore.configFrom(json(core), null, opener(other));
        ok("".equals(locked.connection("c1").apiKey)
                && locked.connection("c1").keyLocked
                && "".equals(locked.searchKey) && locked.searchKeyLocked,
                "a key that will not open is blank and locked, never ciphertext");
        AssistantCore.Config noOpener = AssistantCore.configFrom(json(core), null);
        ok(noOpener.connection("c1").keyLocked
                && "".equals(noOpener.connection("c1").apiKey),
                "and with no keystore at all the same, rather than a blob sent");

        String plainCore = core.replace(home, "sk-still-plain")
                .replace(search, "tvly-plain");
        AssistantCore.Config plain =
                AssistantCore.configFrom(json(plainCore), null, opener(key));
        ok("sk-still-plain".equals(plain.connection("c1").apiKey)
                && "tvly-plain".equals(plain.searchKey),
                "before the app's first open the dialog works exactly as before");

        // Through the store, on disk, as a cold assistant meets it.
        File dir = Files.createTempDirectory("prizora-secrets-").toFile();
        File data = new File(dir, "prizora-data");
        ok(data.mkdirs(), "a phone's files, in miniature");
        Files.write(new File(data, "core.json").toPath(), core.getBytes(UTF8));
        AssistantCore.Config cold = new AssistantStore(dir, opener(key)).load();
        ok("sk-home-secret".equals(cold.connection("c1").apiKey),
                "a cold assistant reads encrypted storage and answers");
        ok(new String(Files.readAllBytes(new File(data, "core.json").toPath()), UTF8)
                        .equals(core),
                "and writes nothing back: core.json is the app's, untouched");

        System.out.println("SecretBox: " + checks + " checks");
    }
}
