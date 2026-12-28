/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7173
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;

public class RimeDictionaryReaderTest {

    private static final byte[] MAGIC = {'M', 'T', 'E', 'S', 'T', '0', '0', '0'};
    private static final int MAX_WORDS = 1 << 9;

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
    }

    private static WordReadingTable read(String dictionary) throws Exception {
        return read(dictionary, Map.of());
    }

    private static WordReadingTable read(String dictionary, Map<String, String> imports)
            throws Exception {
        return read(dictionary, (context, fileName) -> {
            String imported = imports.get(fileName);
            return imported == null ? null : stream(imported);
        });
    }

    private static WordReadingTable read(String dictionary, RimeDictionaryReader.Imports imports)
            throws Exception {
        Path path = Files.createTempFile("rime-test", ".bin");
        path.toFile().deleteOnExit();
        WordReadingTable.Builder builder = new WordReadingTable.Builder(path, MAGIC, 1 << 10, true);
        new RimeDictionaryReader(builder, MAX_WORDS, RimeDictionaryStore.SILENT)
                .read(stream(dictionary), imports);
        builder.finish(0);
        return WordReadingTable.open(path, MAGIC);
    }

    private static InputStream stream(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    public void percentReadingOutranksAnUnweightedDuplicate() throws Exception {
        // A percentage keeps its own number, so the reading the list marks 3% still beats an
        // unweighted duplicate (the usual weight, 1); an unweighted reading in turn beats a
        // reading weighted 0.
        WordReadingTable table = read("""
                ---
                name: test
                ...
                行\thong4\t3%
                行\thaang4
                一\tyi1\t98%
                一\tyi2\t2%
                字\tzi6
                字\tci4\t0
                """);
        assertEquals("hong4", table.reading("行"));
        assertEquals("yi1", table.reading("一"));
        assertEquals("zi6", table.reading("字"));
    }

    @Test
    public void weights() {
        // A percentage is its own number; an empty column is the usual weight (the main
        // reading); a column holding a note is no weight at all.
        assertEquals(5f, RimeDictionaryReader.parseWeight("5%"), 0);
        assertEquals(100f, RimeDictionaryReader.parseWeight("100%"), 0);
        assertEquals(1f, RimeDictionaryReader.parseWeight(""), 0);
        assertEquals(249.5f, RimeDictionaryReader.parseWeight("249.5"), 0);
        assertEquals(0f, RimeDictionaryReader.parseWeight("0"), 0);
        assertEquals(0f, RimeDictionaryReader.parseWeight("#note"), 0);
        assertEquals(0f, RimeDictionaryReader.parseWeight("NaN"), 0);
        assertEquals(0f, RimeDictionaryReader.parseWeight("1.2.3"), 0);
        assertEquals(0f, RimeDictionaryReader.parseWeight("-5"), 0);
        assertEquals(0f, RimeDictionaryReader.parseWeight("1e999"), 0);
    }

    @Test
    public void linesStartingWithANumberSignAreComments() throws Exception {
        WordReadingTable table = read("""
                ---
                name: test
                ...
                # 甲\tgaap3
                #乙\tjyut6
                # no comment
                #丙\tbing2
                """);
        assertEquals(1, table.size());
        assertEquals("bing2", table.reading("#丙"));
    }

    @Test
    public void columnsAreReadInTheOrderOfTheHeader() throws Exception {
        String lines = """
                ...
                10\tzi6\t字
                90\tci4\t字
                """;
        assertEquals("ci4", read("columns: [weight, code, text] # order\n" + lines).reading("字"));
        assertEquals("ci4", read("""
                name: test
                columns:
                  - weight
                  # The reading.

                  - "code"
                  - 'text'
                """ + lines).reading("字"));
        assertEquals("ci4", read("columns: [weight,\n  code, text]\n" + lines).reading("字"));
        // A list has to say where its words are.
        assertEquals(0, read("columns: [weight, code]\n" + lines).size());
    }

    @Test
    public void otherListsInTheHeaderAreIgnored() throws Exception {
        WordReadingTable table = read("""
                ---
                name: test
                encoder:
                  exclude_patterns:
                    - '^x.*$'
                  rules:
                    - length_equal: 2
                      formula: "AaAbBaBb"
                import_tables:
                  - other
                ...
                字\tzi6
                """, Map.of("other.dict.yaml", "典\tdin2\n"));
        assertEquals(2, table.size());
        assertEquals("zi6", table.reading("字"));
        assertEquals("din2", table.reading("典"));
    }

    @Test
    public void headerIsNotRequired() throws Exception {
        WordReadingTable table = read((char) 0xFEFF + "字\tzi6\r\n典\tdin2 [tin2]\r\n\r\n書\tsyu1");
        assertEquals(3, table.size());
        assertEquals("zi6", table.reading("字"));
        assertEquals("din2", table.reading("典"));
        assertEquals("syu1", table.reading("書"));

        assertEquals("zi6", read("---\nname: test\n字\tzi6\n").reading("字"));
    }

    @Test
    public void wordWithoutReadingIsReadLikeTheWordsInIt() throws Exception {
        WordReadingTable table = read("""
                ---
                name: test
                ...
                銀行家
                銀行員
                銀\tngan4
                行\thaang4
                家\tgaa1
                銀行\tngan4 hong4
                """);
        assertEquals("ngan4 hong4 gaa1", table.reading("銀行家"));
        assertNull(table.reading("銀行員"));
    }

    @Test
    public void stemIsOnlyUsedInsideOfOtherWords() throws Exception {
        WordReadingTable table = read("""
                ---
                columns: [text, code, stem]
                ...
                好人
                好\thou2\thou
                人\tjan4
                """);
        assertEquals("hou2", table.reading("好"));
        assertEquals("hou jan4", table.reading("好人"));
    }

    @Test
    public void importsAreReadOnceAndAfterTheListItself() throws Exception {
        List<String> opened = new ArrayList<>();
        Map<String, String> files = Map.of(
                "main.dict.yaml", "import_tables: [first]\n...\n字\tmain\n",
                "first.dict.yaml", "import_tables: [second, main]\n...\n字\tfirst\n典\tfirst\n",
                "second.dict.yaml", "import_tables: [first]\n...\n典\tsecond\n書\tsecond\n");
        WordReadingTable table = read(files.get("main.dict.yaml"), (context, fileName) -> {
            opened.add(fileName);
            return files.containsKey(fileName) ? stream(files.get(fileName)) : null;
        });
        assertEquals(List.of("first.dict.yaml", "second.dict.yaml", "main.dict.yaml"), opened);
        assertEquals("main", table.reading("字"));
        assertEquals("first", table.reading("典"));
        assertEquals("second", table.reading("書"));
    }

    @Test
    public void missingImportIsLeftOutAndAFailedOneIsNot() throws Exception {
        String dictionary = "import_tables: [other]\n...\n字\tzi6\n";
        assertEquals(1, read(dictionary).size());
        assertThrows(IOException.class, () -> read(dictionary, (context, fileName) -> {
            throw new IOException("Connection reset");
        }));
    }

    @Test
    public void stopsAtTheLimits() throws Exception {
        StringBuilder words = new StringBuilder("...\n");
        for (int i = 0; i < 10_000; i++) {
            words.append("字").append(i).append("\tzi6\n");
        }
        // Checked for a block of characters at a time.
        final int size = read(words.toString()).size();
        assertTrue("size: " + size, size >= MAX_WORDS && size < 1 << 10);

        assertEquals("zi6", read("...\n" + "x".repeat(1 << 20) + "\n字\tzi6\n").reading("字"));
    }

    @Test
    public void headerlessListMayStartWithAWordWithoutReading() throws Exception {
        WordReadingTable table = read("""
                銀行家
                銀\tngan4
                行\thong4
                家\tgaa1
                """);
        assertEquals("ngan4 hong4 gaa1", table.reading("銀行家"));
    }

    @Test
    public void overlongLineIsDroppedWhole() throws Exception {
        String longLine = "x".repeat(5000) + "\tzi6\n字\tzi6\n";
        WordReadingTable table = read(longLine);
        assertEquals("zi6", table.reading("字"));
        assertEquals(1, table.size());
    }

    @Test
    public void nestedImportsResolveBesideTheirImporter() throws Exception {
        Map<String, String> files = Map.of(
                "dir/main.dict.yaml", "import_tables: [sub]\n...\n字\tmain\n",
                "dir/sub.dict.yaml", "import_tables: [leaf]\n...\n典\tsub\n",
                "dir/leaf.dict.yaml", "...\n書\tleaf\n");
        Path path = Files.createTempFile("rime-nested-test", ".bin");
        path.toFile().deleteOnExit();
        WordReadingTable.Builder builder = new WordReadingTable.Builder(path, MAGIC, 1 << 10, true);
        new RimeDictionaryReader(builder, MAX_WORDS, RimeDictionaryStore.SILENT)
                .read(stream(files.get("dir/main.dict.yaml")), (context, fileName) -> {
                    String folder = context.substring(0, context.lastIndexOf('/') + 1);
                    String imported = files.get(folder + fileName);
                    return imported == null ? null : stream(imported);
                }, "dir/main.dict.yaml");
        builder.finish(0);
        WordReadingTable table = WordReadingTable.open(path, MAGIC);
        assertEquals("main", table.reading("字"));
        assertEquals("sub", table.reading("典"));
        assertEquals("leaf", table.reading("書"));
    }

    /** An archive of a few kilobytes can unpack to something like this. */
    @Test(timeout = 60_000)
    public void endlessLineEnds() throws Exception {
        Path path = Files.createTempFile("rime-test", ".bin");
        path.toFile().deleteOnExit();
        WordReadingTable.Builder builder = new WordReadingTable.Builder(path, MAGIC, 1 << 10, true);
        new RimeDictionaryReader(builder, MAX_WORDS, RimeDictionaryStore.SILENT).read(new InputStream() {
            @Override
            public int read() {
                return 'x';
            }

            @Override
            public int read(byte[] bytes, int offset, int length) {
                Arrays.fill(bytes, offset, offset + length, (byte) 'x');
                return length;
            }
        }, (context, fileName) -> null);
        assertEquals(0, builder.size());
    }
}
