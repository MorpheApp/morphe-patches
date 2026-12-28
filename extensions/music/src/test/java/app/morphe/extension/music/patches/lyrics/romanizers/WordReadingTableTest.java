/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4709
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

public class WordReadingTableTest {

    private static final byte[] MAGIC = {'M', 'T', 'E', 'S', 'T', '0', '0', '0'};

    @Test
    public void openReturnsNullForNullPath() {
        assertNull(WordReadingTable.open(null, MAGIC));
    }

    @Test
    public void openReturnsNullForNonexistentFile() throws Exception {
        Path path = Files.createTempFile("nonexistent", ".bin");
        Files.deleteIfExists(path);
        assertNull(WordReadingTable.open(path, MAGIC));
    }

    @Test
    public void openReturnsNullForWrongMagic() throws Exception {
        Path path = buildTable((builder) -> {
            builder.put("hello", "ハロー");
            builder.finish(1);
        });
        byte[] wrongMagic = {'X', 'Y', 'Z', 'W', '0', '0', '0', '0'};
        assertNull(WordReadingTable.open(path, wrongMagic));
    }

    @Test
    public void builderPutAndReadingFindsEntry() throws Exception {
        Path path = buildTable((builder) -> {
            builder.put("hello", "ハロー");
            builder.put("world", "ワールド");
            builder.finish(1);
        });
        WordReadingTable table = WordReadingTable.open(path, MAGIC);
        assertNotNull(table);
        assertEquals(2, table.size());
        assertEquals("ハロー", table.reading("hello"));
        assertEquals("ワールド", table.reading("world"));
    }

    @Test
    public void readingMissingReturnsNull() throws Exception {
        Path path = buildTable((builder) -> {
            builder.put("hello", "ハロー");
            builder.finish(1);
        });
        WordReadingTable table = WordReadingTable.open(path, MAGIC);
        assertNotNull(table);
        assertNull(table.reading("missing"));
        assertNull(table.reading(""));
    }

    @Test
    public void sizeReturnsEntryCount() throws Exception {
        Path path = buildTable((builder) -> {
            builder.put("one", "一");
            builder.put("two", "二");
            builder.put("three", "三");
            builder.finish(1);
        });
        WordReadingTable table = WordReadingTable.open(path, MAGIC);
        assertNotNull(table);
        assertEquals(3, table.size());
    }

    @Test
    public void builderFirstReadingWins() throws Exception {
        Path path = buildTable((builder) -> {
            builder.put("hello", "ハロー");
            builder.put("hello", "グッダイ"); // Should be ignored
            builder.finish(1);
        });
        WordReadingTable table = WordReadingTable.open(path, MAGIC);
        assertNotNull(table);
        assertEquals(1, table.size());
        assertEquals("ハロー", table.reading("hello"));
    }

    @Test
    public void builderSkipsEmptySurface() throws Exception {
        Path path = buildTable((builder) -> {
            builder.put("", "reading"); // Should be skipped
            builder.put("valid", "reading");
            builder.finish(1);
        });
        WordReadingTable table = WordReadingTable.open(path, MAGIC);
        assertNotNull(table);
        assertEquals(1, table.size());
        assertNull(table.reading(""));
    }

    @Test
    public void builderSkipsTooLongSurface() throws Exception {
        String longWord = "a".repeat(WordReadingTable.MAX_WORD_LENGTH + 1);
        Path path = buildTable((builder) -> {
            builder.put(longWord, "reading"); // Should be skipped
            builder.put("valid", "reading");
            builder.finish(1);
        });
        WordReadingTable table = WordReadingTable.open(path, MAGIC);
        assertNotNull(table);
        assertEquals(1, table.size());
        assertNull(table.reading(longWord));
    }

    @Test
    public void builderAllowsMaxLengthSurface() throws Exception {
        String maxWord = "a".repeat(WordReadingTable.MAX_WORD_LENGTH);
        Path path = buildTable((builder) -> {
            builder.put(maxWord, "reading");
            builder.finish(1);
        });
        WordReadingTable table = WordReadingTable.open(path, MAGIC);
        assertNotNull(table);
        assertEquals(1, table.size());
        assertEquals("reading", table.reading(maxWord));
    }

    @Test
    public void builderHandlesNonPackableReading() throws Exception {
        // Readings with non-katakana characters use the escape mechanism
        Path path = buildTable((builder) -> {
            builder.put("test", "テス ト"); // space is not packable
            builder.finish(1);
        });
        WordReadingTable table = WordReadingTable.open(path, MAGIC);
        assertNotNull(table);
        assertEquals(1, table.size());
        assertNotNull(table.reading("test"));
    }

    @Test
    public void openReturnsNullForEmptyFile() throws Exception {
        File file = File.createTempFile("empty-table", ".bin");
        file.deleteOnExit();
        assertNull(WordReadingTable.open(file.toPath(), MAGIC));
    }

    @Test
    public void weightedBuilderKeepsTheHeaviestReading() throws Exception {
        Path path = tempFile();
        WordReadingTable.Builder builder = new WordReadingTable.Builder(path, MAGIC, 1 << 10, true);
        builder.put("行", "hong4", 0.03f);
        builder.put("行", "haang4", 1f);
        builder.put("行", "hang4", 1f);
        builder.put("行", "hang6", 0.5f);
        builder.finish(0);
        WordReadingTable table = WordReadingTable.open(path, MAGIC);
        assertNotNull(table);
        assertEquals(1, table.size());
        assertEquals("haang4", table.reading("行"));
        assertEquals(1f, table.weight("行"), 0);
    }

    @Test
    public void fullTableKeepsItsWords() throws Exception {
        Path path = tempFile();
        WordReadingTable.Builder builder = new WordReadingTable.Builder(path, MAGIC, 1 << 2);
        for (String word : new String[]{"a", "b", "c", "d", "e"}) {
            builder.put(word, word);
        }
        builder.finish(0);
        WordReadingTable table = WordReadingTable.open(path, MAGIC);
        assertNotNull(table);
        assertEquals(4, table.size());
        for (String word : new String[]{"a", "b", "c", "d"}) {
            assertEquals(word, table.reading(word));
        }
        assertNull(table.reading("e"));
    }

    private static Path tempFile() throws Exception {
        Path path = Files.createTempFile("word-reading-test", ".bin");
        path.toFile().deleteOnExit();
        return path;
    }

    @Test
    public void weightedFlagDistinguishesBuilderKinds() throws Exception {
        Path weightedPath = Files.createTempFile("word-reading-weighted-test", ".bin");
        weightedPath.toFile().deleteOnExit();
        WordReadingTable.Builder weightedBuilder =
                new WordReadingTable.Builder(weightedPath, MAGIC, 1 << 10, true);
        weightedBuilder.put("hello", "ハロー");
        weightedBuilder.finish(0);
        assertTrue(WordReadingTable.open(weightedPath, MAGIC).weighted());

        Path plainPath = buildTable((builder) -> {
            builder.put("hello", "ハロー");
            builder.finish(1);
        });
        assertFalse(WordReadingTable.open(plainPath, MAGIC).weighted());
    }

    @FunctionalInterface
    interface BuilderAction {
        void apply(WordReadingTable.Builder builder) throws Exception;
    }

    private static Path buildTable(BuilderAction action) throws Exception {
        Path path = tempFile();
        WordReadingTable.Builder builder = new WordReadingTable.Builder(path, WordReadingTableTest.MAGIC, 1 << 10);
        action.apply(builder);
        return path;
    }
}
