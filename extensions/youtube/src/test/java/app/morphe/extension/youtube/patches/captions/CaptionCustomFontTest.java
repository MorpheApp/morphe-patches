/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6054
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.List;

public class CaptionCustomFontTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    @Test public void stableFileIdsSurviveRescanAndDeletion() throws IOException {
        var directory = folder.newFolder();
        var first = new java.io.File(directory, "1024_Pacifico");
        var second = new java.io.File(directory, "2048_Roboto");
        assertTrue(first.createNewFile());
        assertTrue(second.createNewFile());
        assertTrue(first.setLastModified(10000));
        assertTrue(second.setLastModified(20000));
        assertTrue(new java.io.File(directory, "caption_font_pending.tmp").createNewFile());
        assertTrue(new java.io.File(directory, "5_Invalid").createNewFile());
        assertTrue(new java.io.File(directory, "3072_").createNewFile());
        var before = CaptionCustomFont.readEntries(directory);
        assertEquals(List.of(1024, 2048), List.copyOf(before.keySet()));
        assertEquals("Pacifico", before.get(1024).label());
        assertEquals(second, before.get(2048).file());
        assertTrue(first.delete());
        var after = CaptionCustomFont.readEntries(directory);
        assertEquals(List.of(2048), List.copyOf(after.keySet()));
        assertEquals("Roboto", after.get(2048).label());
    }

    @Test public void labelsCannotIntroducePathSeparatorsOrControlCharacters() {
        assertEquals("Pacifico-Regular", CaptionCustomFont.label("Pacifico-Regular.TTF"));
        assertEquals("a b c d", CaptionCustomFont.label("a/b\\c\nd.otf"));
        assertEquals("Font", CaptionCustomFont.label(".ttf"));
        assertEquals(55, CaptionCustomFont.label("x".repeat(100) + ".ttf").length());
    }

    @Test public void rescanAcceptsOlderIdsAndUnicodeLabelsButRejectsOverflow() throws IOException {
        var directory = folder.newFolder();
        for (String name : List.of("1023_Invalid", "1024_Pacifico", "999999999_Current",
                "1000000000_Older", "2147483647_Maximum", "2147483648_Overflow",
                "9999999999_Overflow", "12345678901_Overflow", "2048_", "caption_font_pending.tmp",
                "3072_Line\u2028Separator", "4096_Paragraph\u2029Separator")) {
            assertTrue(new java.io.File(directory, name).createNewFile());
        }
        var entries = CaptionCustomFont.readEntries(directory);
        assertEquals(java.util.Set.of(1024, 999999999, 1000000000, Integer.MAX_VALUE, 3072, 4096),
                entries.keySet());
        assertEquals("Line\u2028Separator", entries.get(3072).label());
        assertEquals("Paragraph\u2029Separator", entries.get(4096).label());
    }
    @Test public void copiesSupportedHeadersWithoutChangingBytes() throws IOException {
        for (int magic : new int[]{0x00010000, 0x4F54544F, 0x74727565}) {
            byte[] data = ByteBuffer.allocate(16).putInt(magic).array();
            var out = new ByteArrayOutputStream();
            CaptionCustomFont.copyFont(new ByteArrayInputStream(data), out, data.length);
            assertArrayEquals(data, out.toByteArray());
        }
    }

    @Test public void rejectsWrongHeaderTruncatedAndOversizedInput() {
        for (byte[] data : new byte[][] {
                new byte[16], new byte[3], ByteBuffer.allocate(8).putInt(0x00010000).array(),
                ByteBuffer.allocate(17).putInt(0x4F54544F).array()
        }) {
            assertThrows(IOException.class, () -> CaptionCustomFont.copyFont(
                    new ByteArrayInputStream(data), new ByteArrayOutputStream(), 16));
        }
    }
}
