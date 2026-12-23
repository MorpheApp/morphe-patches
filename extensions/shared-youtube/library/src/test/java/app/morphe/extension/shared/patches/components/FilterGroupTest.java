/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches.components;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;

import java.nio.charset.StandardCharsets;

import app.morphe.extension.shared.TestEnvironment;
import app.morphe.extension.shared.settings.BooleanSetting;

public class FilterGroupTest {

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    public void bytesAreFoundAnywhere() {
        ByteArrayFilterGroup group = new ByteArrayFilterGroup(null, "shelf", "video");
        byte[] buffer = bytes("a video on a shelf");
        assertEquals("The first filter that is found", 13, group.check(buffer).getMatchedIndex());
        assertEquals(5, group.check(buffer).getMatchedLength());
        assertEquals(0, group.check(bytes("video")).getMatchedIndex());
        assertFalse(group.check(bytes("vide")).isFiltered());
        assertFalse(group.check(bytes("vidvide shel")).isFiltered());
        assertFalse(group.check(new byte[0]).isFiltered());
    }

    @Test
    public void searchStartsAtTheIndex() {
        ByteArrayFilterGroup group = new ByteArrayFilterGroup(null, "aba");
        byte[] buffer = bytes("ababa");
        assertEquals(0, group.check(buffer, 0).getMatchedIndex());
        assertEquals(2, group.check(buffer, 1).getMatchedIndex());
        assertFalse(group.check(buffer, 3).isFiltered());
    }

    @Test
    public void bytesThatAreNotTextAreFound() {
        ByteArrayFilterGroup group = new ByteArrayFilterGroup(null, new String[]{"text"},
                new byte[]{(byte) 0x80, (byte) 0xFF});
        assertEquals(1, group.check(new byte[]{(byte) 0xFF, (byte) 0x80, (byte) 0xFF}).getMatchedIndex());
    }

    @Test
    public void disabledSettingFiltersNothing() {
        BooleanSetting setting = new BooleanSetting("test_filter_group", true);
        ByteArrayFilterGroup bufferGroup = new ByteArrayFilterGroup(setting, "video");
        StringFilterGroup pathGroup = new StringFilterGroup(setting, "video");
        assertSame(setting, bufferGroup.check(bytes("video")).getSetting());
        assertTrue(pathGroup.check("a video").isFiltered());

        setting.save(false);
        assertFalse(bufferGroup.check(bytes("video")).isFiltered());
        assertFalse(pathGroup.check("a video").isFiltered());
    }
}
