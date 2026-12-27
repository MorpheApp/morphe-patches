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

    // -- multi-candidate (version 2) tables --

    private static Path buildMultiTable(BuilderAction action) throws Exception {
        Path path = Files.createTempFile("word-reading-multi-test", ".bin");
        path.toFile().deleteOnExit();
        WordReadingTable.Builder builder =
                new WordReadingTable.Builder(path, WordReadingTableTest.MAGIC, 1 << 10, true);
        action.apply(builder);
        builder.finish(0);
        return path;
    }

    @Test
    public void multiCandidatesRankedByWeight() throws Exception {
        // Reverse order on purpose: the heavier reading must win wherever it sits in the list.
        Path path = buildMultiTable((builder) -> {
            builder.putWeighted("一", "yi4", 40f, true, true);
            builder.putWeighted("一", "yi1", 60f, true, true);
        });
        WordReadingTable table = WordReadingTable.open(path, MAGIC);
        assertNotNull(table);
        assertEquals(1, table.size());
        assertEquals("yi1", table.reading("一"));
        assertEquals(2, table.readings("一").size());
        assertEquals("yi1", table.readings("一").get(0).reading());
        assertTrue(table.readings("一").get(0).percent());
    }

    @Test
    public void multiCandidatesKeepInsertionOrderWithoutWeights() throws Exception {
        Path path = buildMultiTable((builder) -> {
            builder.put("丈", "diong7");
            builder.put("丈", "dong7");
        });
        WordReadingTable table = WordReadingTable.open(path, MAGIC);
        assertNotNull(table);
        assertEquals("diong7", table.reading("丈"));
        assertEquals(2, table.readings("丈").size());
    }

    @Test
    public void multiCandidatesMergeIdenticalReadingWeights() throws Exception {
        Path path = buildMultiTable((builder) -> {
            builder.putWeighted("我", "ngai", 10f, true, false);
            builder.putWeighted("我", "ngai", 30f, true, false);
            builder.putWeighted("我", "ngo", 20f, true, false);
        });
        WordReadingTable table = WordReadingTable.open(path, MAGIC);
        assertNotNull(table);
        assertEquals(2, table.readings("我").size());
        assertEquals(30f, table.readings("我").get(0).weight(), 0.001f);
    }

    @Test
    public void multiCandidatesDropInsignificantWeights() throws Exception {
        Path path = buildMultiTable((builder) -> {
            builder.putWeighted("下", "rau", 100f, true, true);
            builder.putWeighted("下", "xia", 0f, true, true);
            builder.put("下", "unweighted");
        });
        WordReadingTable table = WordReadingTable.open(path, MAGIC);
        assertNotNull(table);
        // 0% is below 5% of the total and drops; the unweighted reading is never dropped.
        assertEquals(2, table.readings("下").size());
        assertEquals("rau", table.readings("下").get(0).reading());
    }

    @Test
    public void multiTableReadsBackThroughV1BuilderLayout() throws Exception {
        // A version 1 table still answers readings() with its single reading.
        Path path = buildTable((builder) -> {
            builder.put("hello", "ハロー");
            builder.finish(1);
        });
        WordReadingTable table = WordReadingTable.open(path, MAGIC);
        assertNotNull(table);
        assertEquals(1, table.readings("hello").size());
        assertFalse(table.readings("hello").get(0).hasWeight());
        assertEquals(0, table.readings("missing").size());
    }

    @Test
    public void builderFullTableKeepsExistingEntries() throws Exception {
        Path path = Files.createTempFile("word-reading-full-test", ".bin");
        path.toFile().deleteOnExit();
        WordReadingTable.Builder builder =
                new WordReadingTable.Builder(path, WordReadingTableTest.MAGIC, 1 << 2, true);
        builder.put("aa", "1");
        builder.put("bb", "2");
        builder.put("cc", "3");
        builder.put("dd", "4");
        // No slot left: a fifth surface form is dropped, never written over another's slot.
        builder.put("ee", "5");
        // A further reading of a surface form already present still joins its chain.
        builder.putWeighted("aa", "1b", 10f, true, false);
        builder.finish(0);
        WordReadingTable table = WordReadingTable.open(path, MAGIC);
        assertNotNull(table);
        assertNull(table.reading("ee"));
        assertEquals(4, table.size());
        assertEquals(2, table.readings("aa").size());
        assertEquals("1b", table.reading("aa"));
    }

    @FunctionalInterface
    interface BuilderAction {
        void apply(WordReadingTable.Builder builder) throws Exception;
    }

    private static Path buildTable(BuilderAction action) throws Exception {
        Path path = Files.createTempFile("word-reading-test", ".bin");
        path.toFile().deleteOnExit();
        WordReadingTable.Builder builder = new WordReadingTable.Builder(path, WordReadingTableTest.MAGIC, 1 << 10);
        action.apply(builder);
        return path;
    }
}
