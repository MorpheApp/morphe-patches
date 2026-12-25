/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches.components;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;

public class BufferPhraseFilterTest {

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    public void languagesWithoutSpaces() {
        for (String text : new String[]{"日本", "ひらがな", "カタカナ", "ไทย", "ລາວ", "abc 中"}) {
            assertTrue(text, BufferPhraseFilter.isLanguageWithNoSpaces(text));
        }
        for (String text : new String[]{"", "English", "Ελληνικά", "한국어", "😀"}) {
            assertFalse(text, BufferPhraseFilter.isLanguageWithNoSpaces(text));
        }
    }

    @Test
    public void codePointsOfEverySize() {
        for (String text : new String[]{"a", "é", "日", "😀"}) {
            assertEquals(text, (Integer) text.codePointAt(0), BufferPhraseFilter.getUtf8CodePointAt(utf8(text), 0));
            assertEquals(text, (Integer) text.codePointAt(0), BufferPhraseFilter.getUtf8CodePointAt(utf8("a" + text), 1));
        }
    }

    @Test
    public void invalidUtf8HasNoCodePoint() {
        assertNull("Middle of a character", BufferPhraseFilter.getUtf8CodePointAt(utf8("日"), 1));
        assertNull("Cut off", BufferPhraseFilter.getUtf8CodePointAt(new byte[]{(byte) 0xE6, (byte) 0x97}, 0));
        assertNull("After the end", BufferPhraseFilter.getUtf8CodePointAt(utf8("a"), 1));
    }

    @Test
    public void videoIdIsReadFromTheThumbnailUrl() {
        assertEquals("aqz-KE-bpKQ", BufferPhraseFilter.extractVideoIdFromBuffer(
                utf8("\1日 https://i.ytimg.com/vi/aqz-KE-bpKQ/hqdefault.jpg")));
        assertEquals("Id at the end", "aqz-KE-bpKQ", BufferPhraseFilter.extractVideoIdFromBuffer(
                utf8("https://i.ytimg.com/vi/aqz-KE-bpKQ")));
        assertEquals("Second url", "aqz-KE-bpKQ", BufferPhraseFilter.extractVideoIdFromBuffer(
                utf8("https://i.ytimg.com/vi/not an id! https://i.ytimg.com/vi/aqz-KE-bpKQ/a.jpg")));
        assertEquals("Localized thumbnail", "aqz-KE-bpKQ", BufferPhraseFilter.extractVideoIdFromBuffer(
                utf8("https://i.ytimg.com/vi_lc/aqz-KE-bpKQ/sddefault_it.jpg https://i.ytimg.com/vi/dQw4w9WgXcQ/a.jpg")));
        assertEquals("Webp thumbnail", "aqz-KE-bpKQ", BufferPhraseFilter.extractVideoIdFromBuffer(
                utf8("https://i.ytimg.com/vi_webp/aqz-KE-bpKQ")));
        assertNull(BufferPhraseFilter.extractVideoIdFromBuffer(utf8("https://i.ytimg.com/vi/short")));
        assertNull(BufferPhraseFilter.extractVideoIdFromBuffer(utf8("https://i.ytimg.com/vi_lc/short")));
        assertNull(BufferPhraseFilter.extractVideoIdFromBuffer(new byte[0]));
    }
}
