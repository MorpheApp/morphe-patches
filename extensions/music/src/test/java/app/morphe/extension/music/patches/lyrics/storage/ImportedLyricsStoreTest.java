/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.storage;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import app.morphe.extension.music.patches.lyrics.LyricsDirectories;
import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;

public class ImportedLyricsStoreTest {

    @BeforeClass
    public static void setUp() {
        LyricsTestEnv.bootstrap();
    }

    @Test
    public void deleteRemovesOnlyTheNamedSlot() throws Exception {
        File directory = LyricsDirectories.directory(LyricsDirectories.IMPORTED);
        assertNotNull(directory);
        File first = new File(directory, "vid1.ttml");
        File second = new File(directory, "vid2.ttml");
        Files.write(first.toPath(), "<tt/>".getBytes(StandardCharsets.UTF_8));
        Files.write(second.toPath(), "<tt/>".getBytes(StandardCharsets.UTF_8));

        assertTrue(ImportedLyricsStore.delete("vid1"));
        assertFalse(first.exists());
        assertTrue(second.exists());
        assertFalse(ImportedLyricsStore.delete("vid1"));
    }

    @Test
    public void deleteRejectsAnEmptyVideoId() {
        assertFalse(ImportedLyricsStore.delete(""));
        assertFalse(ImportedLyricsStore.delete(null));
    }

    @Test
    public void cacheClearLeavesImportedSlotUntouched() throws Exception {
        File directory = LyricsDirectories.directory(LyricsDirectories.IMPORTED);
        assertNotNull(directory);
        File slot = new File(directory, "vid3.ttml");
        Files.write(slot.toPath(), "<tt/>".getBytes(StandardCharsets.UTF_8));

        LyricsCache.clear();

        assertTrue(slot.exists());
    }
}
