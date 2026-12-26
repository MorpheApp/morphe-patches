/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.utils;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.nio.charset.StandardCharsets;

public class HashUtilsTest {

    @Test
    public void hashesOfKnownText() {
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", HashUtils.hashHex(HashUtils.MD5, ""));
        assertEquals("900150983cd24fb0d6963f7d28e17f72", HashUtils.hashHex(HashUtils.MD5, "abc"));
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", HashUtils.hashHex(HashUtils.SHA_1, "abc"));
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                HashUtils.hashHex(HashUtils.SHA_256, "abc"));
    }

    @Test
    public void hmacOfKnownText() {
        byte[] data = "The quick brown fox jumps over the lazy dog".getBytes(StandardCharsets.UTF_8);
        assertEquals("de7c9b85b8b78aa6bc8a7a36f70a90701c9db4d9",
                HashUtils.toHex(HashUtils.hmac(HashUtils.HMAC_SHA_1, "key", data)));
        assertEquals("f7bc83f430538424b13298e6aa6fb143ef4d59a14946175997479dbc2d1a3cd8",
                HashUtils.toHex(HashUtils.hmac(HashUtils.HMAC_SHA_256, "key", data)));
    }

    @Test
    public void textIsHashedAsUtf8() {
        assertEquals("a7bac2239fcdcb3a067903d8077c4a07", HashUtils.hashHex(HashUtils.MD5, "中文"));
    }
}
