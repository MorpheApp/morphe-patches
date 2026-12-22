/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4709
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import app.morphe.extension.shared.Utils;

public class LyricsDirectoriesTest {

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
    }

    @Test
    public void directoryCreatesAndReturnsRomanceDir() {
        File dir = LyricsDirectories.directory(LyricsDirectories.ROMAN_DICT);
        assertNotNull(dir);
        assertTrue(dir.exists());
        assertTrue(dir.isDirectory());
    }

    @Test
    public void directoryCreatesAndReturnsOfflineDir() {
        File dir = LyricsDirectories.directory(LyricsDirectories.OFFLINE);
        assertNotNull(dir);
        assertTrue(dir.exists());
        assertTrue(dir.isDirectory());
    }

    @Test
    public void directoryReturnsExistingDir() {
        File first = LyricsDirectories.directory("test_dir");
        assertNotNull(first);
        File second = LyricsDirectories.directory("test_dir");
        assertNotNull(second);
        assertEquals(first, second);
    }

    @Test
    public void dictionaryDirsUseNoBackupFilesDir() {
        File noBackup = Utils.getContext().getNoBackupFilesDir();
        assertNotNull(noBackup);

        File roman = LyricsDirectories.directory(LyricsDirectories.ROMAN_DICT);
        assertNotNull(roman);
        assertEquals(new File(new File(noBackup, "morphe_lyrics"), LyricsDirectories.ROMAN_DICT),
                roman);

        File words = LyricsDirectories.directory(LyricsDirectories.WORD_DICT);
        assertNotNull(words);
        assertEquals(new File(new File(noBackup, "morphe_lyrics"), LyricsDirectories.WORD_DICT),
                words);

        File offline = LyricsDirectories.directory(LyricsDirectories.OFFLINE);
        assertNotNull(offline);
        assertEquals(new File(new File(Utils.getContext().getFilesDir(), "morphe_lyrics"),
                LyricsDirectories.OFFLINE), offline);
    }

    @Test
    public void legacyDictionaryFilesAreMovedOnUpgrade() throws Exception {
        File oldDir = new File(new File(Utils.getContext().getFilesDir(), "morphe_lyrics"),
                LyricsDirectories.ROMAN_DICT);
        assertTrue(oldDir.isDirectory() || oldDir.mkdirs());
        File legacyFile = new File(oldDir, "legacy.txt");
        Files.write(legacyFile.toPath(), "keep-me".getBytes(StandardCharsets.UTF_8));

        File newDir = LyricsDirectories.directory(LyricsDirectories.ROMAN_DICT);
        assertNotNull(newDir);
        File moved = new File(newDir, "legacy.txt");
        assertTrue(moved.exists());
        assertEquals("keep-me", new String(Files.readAllBytes(moved.toPath()),
                StandardCharsets.UTF_8));
        assertFalse(legacyFile.exists());
        assertFalse(oldDir.exists());
    }

    @Test
    public void newDictionaryFileWinsOverLegacyCopy() throws Exception {
        File newDir = LyricsDirectories.directory(LyricsDirectories.WORD_DICT);
        assertNotNull(newDir);
        File current = new File(newDir, "legacy.txt");
        Files.write(current.toPath(), "new".getBytes(StandardCharsets.UTF_8));

        File oldDir = new File(new File(Utils.getContext().getFilesDir(), "morphe_lyrics"),
                LyricsDirectories.WORD_DICT);
        assertTrue(oldDir.isDirectory() || oldDir.mkdirs());
        File legacyFile = new File(oldDir, "legacy.txt");
        Files.write(legacyFile.toPath(), "old".getBytes(StandardCharsets.UTF_8));

        LyricsDirectories.directory(LyricsDirectories.WORD_DICT);

        assertEquals("new", new String(Files.readAllBytes(current.toPath()),
                StandardCharsets.UTF_8));
        assertTrue(legacyFile.exists());
    }

    @Test
    public void directoryCreatesNestedPath() {
        File dir = LyricsDirectories.directory("nested/path");
        assertNotNull(dir);
        assertTrue(dir.exists());
    }
}
