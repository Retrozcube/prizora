package com.retrozcube.prizora;

import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyInfo;
import android.security.keystore.KeyProperties;

import java.security.KeyStore;

import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;

/**
 * The one key that locks every saved secret (0.11.0), and the rules
 * around never losing it.
 *
 * AES-256, GCM only, encrypt and decrypt only, generated inside
 * Android's keystore and non-exportable by construction: Prizora
 * itself can never read the key out, only ask the keystore to use
 * it. StrongBox -- the phone's separate secure chip -- is tried
 * first where the phone has one, and a phone without it, or one
 * whose StrongBox will not actually do the work, quietly gets the
 * ordinary hardware-backed keystore instead. Which one a phone got
 * is asked of the key itself, so Settings can say it plainly.
 *
 * Deliberately no fingerprint or PIN gate on the key: the assistant
 * has to answer when it is summoned, including after a reboot once
 * the phone has been unlocked normally, and a key that demands a
 * fingerprint per reply -- or dies when a fingerprint is re-enrolled
 * -- would trade the user's keys for theatre. What this protects is
 * the files: copied off the phone, on a locked stolen phone, or in
 * front of another app, the keys in them are useless without the
 * keystore. An unlocked phone in someone's hand is that person's
 * phone, and Settings says so.
 *
 * The safety rules, because the only copy of a user's setup is on
 * their phone: an existing key is never deleted or regenerated,
 * however badly it behaves -- ciphertexts may depend on it, and a
 * fresh key would orphan every one. A brand-new key must prove a
 * round trip, a small secret and a big one, before anything is
 * trusted to it; one that cannot is removed while nothing depends
 * on it yet, and the plainer keystore is tried. No key at all is
 * null, and every caller keeps working with what it already had.
 *
 * One process, two windows: the bridge thread and the assistant
 * share this class, and the key is fetched under a lock so a cold
 * assistant and a cold app can never race two keys into being.
 */
final class SecretKeyStore {

    private static final String ALIAS = "prizora.secrets.v1";
    private static SecretKey cached;

    private SecretKeyStore() { }

    static String encrypt(String plain) {
        return SecretBox.encrypt(key(), plain);
    }

    static String decrypt(String stored) {
        return SecretBox.decrypt(key(), stored);
    }

    static SecretBox.Opener opener() {
        return new SecretBox.Opener() {
            @Override public String decrypt(String stored) {
                return SecretKeyStore.decrypt(stored);
            }
        };
    }

    /**
     * "strongbox", "hardware", "keystore", or "" when this phone's
     * keystore would not give Prizora a working key. Asked once at
     * startup; getting the key here is also what creates it on a
     * first run, proved before any secret meets it.
     */
    static String status() {
        SecretKey key = key();
        if (key == null) {
            return "";
        }
        /* An existing key object is not a working key (batch 7): if
           it cannot actually encrypt and decrypt right now, say so,
           so the app marks secrets unavailable and retries when the
           user returns, instead of trusting a broken key all
           session. The key itself is never deleted or replaced. */
        String proof = SecretBox.encrypt(key, "prizora");
        if (proof == null || !"prizora".equals(SecretBox.decrypt(key, proof))) {
            return "";
        }
        try {
            SecretKeyFactory factory = SecretKeyFactory.getInstance(
                    key.getAlgorithm(), "AndroidKeyStore");
            KeyInfo info = (KeyInfo) factory.getKeySpec(key, KeyInfo.class);
            if (Build.VERSION.SDK_INT >= 31) {
                int level = info.getSecurityLevel();
                if (level == KeyProperties.SECURITY_LEVEL_STRONGBOX) {
                    return "strongbox";
                }
                if (level == KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT) {
                    return "hardware";
                }
                return "keystore";
            }
            @SuppressWarnings("deprecation")
            boolean hardware = info.isInsideSecureHardware();
            return hardware ? "hardware" : "keystore";
        } catch (Exception e) {
            return "keystore"; // it works; where it lives is the phone's business
        }
    }

    private static synchronized SecretKey key() {
        if (cached != null) {
            return cached;
        }
        try {
            KeyStore store = KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            if (store.containsAlias(ALIAS)) {
                // Whatever state it is in, it is THE key. A failure
                // here means secrets stay as they are this launch,
                // never that a new key quietly takes its place.
                KeyStore.Entry entry = store.getEntry(ALIAS, null);
                if (entry instanceof KeyStore.SecretKeyEntry) {
                    cached = ((KeyStore.SecretKeyEntry) entry).getSecretKey();
                }
                return cached;
            }
            cached = create(store, Build.VERSION.SDK_INT >= 28);
            if (cached == null) {
                cached = create(store, false);
            }
            return cached;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * One attempt at a new key, proved or removed. The big round
     * trip matters: extra MCP headers can be thousands of
     * characters, and a secure chip that only likes small secrets
     * must be found out now, while falling back costs nothing.
     */
    private static SecretKey create(KeyStore store, boolean strongBox) {
        try {
            KeyGenParameterSpec.Builder spec = new KeyGenParameterSpec.Builder(
                    ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setKeySize(256)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(true)
                    .setUserAuthenticationRequired(false)
                    .setInvalidatedByBiometricEnrollment(false);
            if (strongBox) {
                spec.setIsStrongBoxBacked(true);
            }
            KeyGenerator generator = KeyGenerator.getInstance(
                    KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            generator.init(spec.build());
            SecretKey key = generator.generateKey();
            StringBuilder big = new StringBuilder();
            while (big.length() < 8192) {
                big.append("prizora keystore check 0123456789 ");
            }
            String small = key == null ? null
                    : SecretBox.encrypt(key, "prizora");
            String large = key == null ? null
                    : SecretBox.encrypt(key, big.toString());
            if (small != null && large != null
                    && "prizora".equals(SecretBox.decrypt(key, small))
                    && big.toString().equals(SecretBox.decrypt(key, large))) {
                return key;
            }
        } catch (Exception e) {
            // No StrongBox, a chip that said no, a keystore having a
            // bad day: the caller tries plainer, or does without.
        }
        try {
            if (store.containsAlias(ALIAS)) {
                store.deleteEntry(ALIAS); // brand new and unproved: nothing uses it
            }
        } catch (Exception ignored) { }
        return null;
    }
}
