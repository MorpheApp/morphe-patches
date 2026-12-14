/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.settings.lock;

import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;

/**
 * Salted SHA-256 hashing and constant-time verification for Settings Lock PINs.
 */
public final class SettingsLockCrypto {

    public static final int MIN_PIN_LENGTH = 4;
    public static final int MAX_PIN_LENGTH = 16;

    private static final int SALT_BYTES = 16;
    private static final int SHA256_BYTES = 32;
    private static final String HASH_ALGORITHM = "SHA-256";
    private static final char SEPARATOR = ':';
    private static final char[] HEX_DIGITS = "0123456789abcdef".toCharArray();

    private SettingsLockCrypto() {
    }

    /**
     * Validates that a PIN consists of 4 to 16 ASCII digits (0-9).
     */
    public static boolean isValidPinFormat(@Nullable String pin) {
        if (pin == null) {
            return false;
        }
        final int length = pin.length();
        if (length < MIN_PIN_LENGTH || length > MAX_PIN_LENGTH) {
            return false;
        }
        for (int i = 0; i < length; i++) {
            final char ch = pin.charAt(i);
            if (ch < '0' || ch > '9') {
                return false;
            }
        }
        return true;
    }

    /**
     * Generates a random 16-byte salt and returns {@code <hex_salt>:<hex_sha256>}.
     */
    public static String hashPin(String pin) {
        if (!isValidPinFormat(pin)) {
            throw new IllegalArgumentException("PIN must be " + MIN_PIN_LENGTH + " to " + MAX_PIN_LENGTH + " digits");
        }

        byte[] salt = new byte[SALT_BYTES];
        new SecureRandom().nextBytes(salt);
        byte[] digest = computeHash(salt, pin);

        return toHex(salt) + SEPARATOR + toHex(digest);
    }

    /**
     * Verifies an input PIN against a stored {@code <hex_salt>:<hex_sha256>} hash
     * using constant-time comparison. Returns false safely for empty or malformed inputs.
     */
    public static boolean verifyPin(@Nullable String inputPin, @Nullable String storedHash) {
        if (inputPin == null || inputPin.isEmpty() || storedHash == null || storedHash.isEmpty()) {
            return false;
        }

        final int separatorIndex = storedHash.indexOf(SEPARATOR);
        if (separatorIndex <= 0 || separatorIndex >= storedHash.length() - 1) {
            return false;
        }
        if (storedHash.indexOf(SEPARATOR, separatorIndex + 1) != -1) {
            return false;
        }

        byte[] salt = fromHex(storedHash.substring(0, separatorIndex));
        byte[] expectedHash = fromHex(storedHash.substring(separatorIndex + 1));
        if (salt == null || salt.length != SALT_BYTES
                || expectedHash == null || expectedHash.length != SHA256_BYTES) {
            return false;
        }

        byte[] actualHash = computeHash(salt, inputPin);
        return MessageDigest.isEqual(expectedHash, actualHash);
    }

    private static byte[] computeHash(byte[] salt, String pin) {
        try {
            MessageDigest digest = MessageDigest.getInstance(HASH_ALGORITHM);
            digest.update(salt);
            digest.update(pin.getBytes(StandardCharsets.UTF_8));
            return digest.digest();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("Hash algorithm unavailable: " + HASH_ALGORITHM, ex);
        }
    }

    private static String toHex(byte[] bytes) {
        char[] hexChars = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            final int value = bytes[i] & 0xFF;
            hexChars[i * 2] = HEX_DIGITS[value >>> 4];
            hexChars[i * 2 + 1] = HEX_DIGITS[value & 0x0F];
        }
        return new String(hexChars);
    }

    @Nullable
    private static byte[] fromHex(String hex) {
        final int length = hex.length();
        if (length == 0 || (length & 1) != 0) {
            return null;
        }

        byte[] result = new byte[length / 2];
        for (int i = 0; i < length; i += 2) {
            final int high = Character.digit(hex.charAt(i), 16);
            final int low = Character.digit(hex.charAt(i + 1), 16);
            if (high == -1 || low == -1) {
                return null;
            }
            result[i / 2] = (byte) ((high << 4) | low);
        }
        return result;
    }
}
