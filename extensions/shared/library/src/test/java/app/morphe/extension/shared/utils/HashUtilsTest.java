/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.utils;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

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
    public void textIsHashedAsUtf8() {
        assertEquals("a7bac2239fcdcb3a067903d8077c4a07", HashUtils.hashHex(HashUtils.MD5, "中文"));
    }
}
