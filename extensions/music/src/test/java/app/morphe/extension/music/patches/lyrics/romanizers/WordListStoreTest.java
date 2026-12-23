/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;

public class WordListStoreTest {

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final RomanizationDictionary.Listener listener = new RomanizationDictionary.Listener() {
        @Override
        public void onDownload(String fileName, int percent) {
        }

        @Override
        public void onBuilding(int percent) {
        }

        @Override
        public void onReady(int entries) {
        }

        @Override
        public void onFailed() {
        }
    };

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
    }

    private WordReadingTable build(WordListStore store, String source) throws IOException {
        File archive = folder.newFile();
        Files.write(archive.toPath(), source.getBytes(StandardCharsets.UTF_8));
        File table = folder.newFile();
        WordReadingTable.Builder builder = new WordReadingTable.Builder(table.toPath(), store.magic, 1 << 17);
        store.addWords(archive, builder, listener);
        builder.finish(0);
        WordReadingTable built = WordReadingTable.open(table.toPath(), store.magic);
        assertNotNull(built);
        return built;
    }

    @Test
    public void jiebaKeepsTheFrequency() throws IOException {
        WordReadingTable table = build(WordListStore.JIEBA, "中国 7000 ns\n没有频率\n\n世界\t345 n\n");
        assertEquals(2, table.size());
        assertEquals("7000", table.reading("中国"));
        assertEquals("345", table.reading("世界"));
        assertNull(table.reading("没有频率"));
    }

    @Test
    public void thaiWordsMayShareALine() throws IOException {
        WordReadingTable table = build(WordListStore.THAI_WORDS, "กา ขา\n\nงา\n" + "ก".repeat(40) + "\n");
        assertEquals(3, table.size());
        assertEquals("1", table.reading("ขา"));
        assertEquals("1", table.reading("งา"));
    }

    @Test
    public void thaiSyllablesAreTrimmed() throws IOException {
        WordReadingTable table = build(WordListStore.THAI_SYLLABLES, "  กา  \n   \nขา\n");
        assertEquals(2, table.size());
        assertEquals("1", table.reading("กา"));
    }
}
