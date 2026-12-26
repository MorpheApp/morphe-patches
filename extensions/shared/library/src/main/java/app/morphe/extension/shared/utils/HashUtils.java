/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.utils;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class HashUtils {

    public static final String MD5 = "MD5";
    public static final String SHA_1 = "SHA-1";
    public static final String SHA_256 = "SHA-256";
    public static final String HMAC_SHA_1 = "HmacSHA1";
    public static final String HMAC_SHA_256 = "HmacSHA256";

    private HashUtils() {
    }

    /**
     * @param algorithm An algorithm every Android version has, such as {@link #SHA_256}.
     */
    public static MessageDigest getDigest(String algorithm) {
        try {
            return MessageDigest.getInstance(algorithm);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    public static byte[] hash(String algorithm, byte[] data) {
        return getDigest(algorithm).digest(data);
    }

    /**
     * @return The hash of the UTF-8 bytes of the text.
     */
    public static byte[] hash(String algorithm, String text) {
        return hash(algorithm, text.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * @return The hash of the UTF-8 bytes of the text, as lower case hex.
     */
    public static String hashHex(String algorithm, String text) {
        return toHex(hash(algorithm, text));
    }

    /**
     * @param algorithm An algorithm every Android version has, such as {@link #HMAC_SHA_256}.
     * @param key       The UTF-8 bytes of the text are the key.
     */
    public static byte[] hmac(String algorithm, String key, byte[] data) {
        try {
            Mac mac = Mac.getInstance(algorithm);
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), algorithm));
            return mac.doFinal(data);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /**
     * @return The bytes as lower case hex, with two digits for each byte.
     */
    public static String toHex(byte[] bytes) {
        return toHex(bytes, 0, bytes.length);
    }

    /**
     * @param end Index after the last byte.
     * @return The bytes as lower case hex, with two digits for each byte.
     */
    public static String toHex(byte[] bytes, int start, int end) {
        StringBuilder builder = new StringBuilder(2 * (end - start));
        for (int i = start; i < end; i++) {
            builder.append(Character.forDigit((bytes[i] >> 4) & 0xF, 16));
            builder.append(Character.forDigit(bytes[i] & 0xF, 16));
        }
        return builder.toString();
    }
}
