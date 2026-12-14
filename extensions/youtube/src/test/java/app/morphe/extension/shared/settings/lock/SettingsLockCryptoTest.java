/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.settings.lock;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.regex.Pattern;

public class SettingsLockCryptoTest {

    private static final Pattern STORED_HASH_PATTERN =
            Pattern.compile("^[0-9a-f]{32}:[0-9a-f]{64}$");

    @Test
    public void isValidPinFormatRequires4To16AsciiDigits() {
        assertFalse(SettingsLockCrypto.isValidPinFormat(null));
        assertFalse(SettingsLockCrypto.isValidPinFormat(""));
        assertFalse(SettingsLockCrypto.isValidPinFormat("123"));
        assertTrue(SettingsLockCrypto.isValidPinFormat("0000"));
        assertTrue(SettingsLockCrypto.isValidPinFormat("1234"));
        assertTrue(SettingsLockCrypto.isValidPinFormat("1234567890123456"));
        assertFalse(SettingsLockCrypto.isValidPinFormat("12345678901234567"));

        // Non-digit and non-ASCII-digit characters must be rejected.
        assertFalse(SettingsLockCrypto.isValidPinFormat("123a"));
        assertFalse(SettingsLockCrypto.isValidPinFormat("abcd"));
        assertFalse(SettingsLockCrypto.isValidPinFormat("12 4"));
        assertFalse(SettingsLockCrypto.isValidPinFormat("12-4"));
        assertFalse(SettingsLockCrypto.isValidPinFormat("\u0661\u0662\u0663\u0664"));
    }

    @Test
    public void hashPinRejectsInvalidPins() {
        assertThrows(IllegalArgumentException.class, () -> SettingsLockCrypto.hashPin(null));
        assertThrows(IllegalArgumentException.class, () -> SettingsLockCrypto.hashPin(""));
        assertThrows(IllegalArgumentException.class, () -> SettingsLockCrypto.hashPin("123"));
        assertThrows(IllegalArgumentException.class, () -> SettingsLockCrypto.hashPin("12345678901234567"));
        assertThrows(IllegalArgumentException.class, () -> SettingsLockCrypto.hashPin("12a4"));
    }

    @Test
    public void hashPinProducesSaltedSha256Format() throws Exception {
        String pin = "4242";
        String hash1 = SettingsLockCrypto.hashPin(pin);
        String hash2 = SettingsLockCrypto.hashPin(pin);

        assertTrue(STORED_HASH_PATTERN.matcher(hash1).matches());
        assertTrue(STORED_HASH_PATTERN.matcher(hash2).matches());
        assertNotEquals(hash1, hash2);

        String[] parts = hash1.split(":");
        assertEquals(2, parts.length);
        byte[] salt = hexToBytes(parts[0]);
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        digest.update(salt);
        digest.update(pin.getBytes(StandardCharsets.UTF_8));
        assertEquals(bytesToHex(digest.digest()), parts[1]);
    }

    @Test
    public void verifyPinValidatesCorrectAndIncorrectPins() {
        String minPin = "0000";
        String maxPin = "0123456789654321";

        String minHash = SettingsLockCrypto.hashPin(minPin);
        String maxHash = SettingsLockCrypto.hashPin(maxPin);

        assertTrue(SettingsLockCrypto.verifyPin(minPin, minHash));
        assertTrue(SettingsLockCrypto.verifyPin(maxPin, maxHash));

        assertFalse(SettingsLockCrypto.verifyPin("0001", minHash));
        assertFalse(SettingsLockCrypto.verifyPin("000", minHash));
        assertFalse(SettingsLockCrypto.verifyPin("0000 ", minHash));
        assertFalse(SettingsLockCrypto.verifyPin("0123456789654320", maxHash));
    }

    @Test
    public void verifyPinHandlesNullEmptyAndMalformedStoredHashes() {
        String validHash = SettingsLockCrypto.hashPin("1234");
        String[] parts = validHash.split(":");
        String validSalt = parts[0];
        String validDigest = parts[1];

        assertFalse(SettingsLockCrypto.verifyPin(null, validHash));
        assertFalse(SettingsLockCrypto.verifyPin("", validHash));
        assertFalse(SettingsLockCrypto.verifyPin("1234", null));
        assertFalse(SettingsLockCrypto.verifyPin("1234", ""));
        assertFalse(SettingsLockCrypto.verifyPin("1234", "no-separator"));
        assertFalse(SettingsLockCrypto.verifyPin("1234", ":" + validDigest));
        assertFalse(SettingsLockCrypto.verifyPin("1234", validSalt + ":"));
        assertFalse(SettingsLockCrypto.verifyPin("1234", validSalt + ":" + validDigest + ":extra"));
        // Short salt (15 bytes instead of 16).
        assertFalse(SettingsLockCrypto.verifyPin("1234", validSalt.substring(2) + ":" + validDigest));
        // Short digest (31 bytes instead of 32).
        assertFalse(SettingsLockCrypto.verifyPin("1234", validSalt + ":" + validDigest.substring(2)));
        // Odd-length hex.
        assertFalse(SettingsLockCrypto.verifyPin("1234", validSalt.substring(1) + ":" + validDigest));
        // Non-hex characters.
        assertFalse(SettingsLockCrypto.verifyPin("1234", "zz" + validSalt.substring(2) + ":" + validDigest));
        assertFalse(SettingsLockCrypto.verifyPin("1234", validSalt + ":gg" + validDigest.substring(2)));
    }

    private static byte[] hexToBytes(String hex) {
        byte[] result = new byte[hex.length() / 2];
        for (int i = 0; i < result.length; i++) {
            result[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return result;
    }

    private static String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b & 0xFF));
        }
        return sb.toString();
    }
}
