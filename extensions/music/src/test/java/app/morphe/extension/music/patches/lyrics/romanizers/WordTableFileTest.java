/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4709
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;

public class WordTableFileTest {

    private static final byte[] MAGIC = {'T', 'E', 'S', 'T', '0', '0', '0', '0'};

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
    }

    @Test
    public void openReturnsNullWhenFileNotBuilt() {
        WordTableFile table = new WordTableFile("nonexistent_table.bin", MAGIC, 1 << 10);
        assertNull(table.open());
    }

    @Test
    public void clearDropsCachedTable() {
        WordTableFile table = new WordTableFile("nonexistent_table.bin", MAGIC, 1 << 10);
        assertNull(table.open());
        table.clear();
        assertNull(table.open());
    }

    @Test
    public void fileReturnsNonNullWithBootstrap() {
        WordTableFile table = new WordTableFile("test_table.bin", MAGIC, 1 << 10);
        File file = table.file();
        assertNotNull(file);
    }

    @Test
    public void openAfterClearReturnsNull() {
        WordTableFile table = new WordTableFile("nonexistent_table.bin", MAGIC, 1 << 10);
        table.clear();
        assertNull(table.open());
    }

    /** An earlier version could save a table without words, which must not count as built. */
    @Test
    public void emptyTableIsBuiltAgain() throws IOException {
        WordTableFile table = new WordTableFile("rebuilt_table.bin", MAGIC, 1 << 10);
        table.delete();
        build(table, (archive, builder, listener) -> { });
        assertNull(table.open());

        build(table, (archive, builder, listener) -> builder.put("word", "reading"));
        WordReadingTable built = table.open();
        assertNotNull(built);
        assertEquals("reading", built.reading("word"));

        // A table with words is kept as it is.
        build(table, (archive, builder, listener) -> builder.put("word", "other"));
        built = table.open();
        assertNotNull(built);
        assertEquals("reading", built.reading("word"));
        table.delete();
    }

    /** Builds from an archive that is already on disk, so nothing is downloaded. */
    private static void build(WordTableFile table, WordTableFile.Source source) throws IOException {
        File directory = RomanizationDictionary.requireDirectory();
        String archiveName = "rebuilt_table.txt";
        File archive = new File(directory, archiveName);
        Files.write(archive.toPath(), new byte[]{'x'});
        try {
            table.build(directory, "", archiveName, source, null);
        } finally {
            Files.deleteIfExists(archive.toPath());
        }
    }
}
