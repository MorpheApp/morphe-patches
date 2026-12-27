/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4709
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;

public class RimeDictionaryStoreTest {

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
    }

    @Test
    public void parseBuiltinNullReturnsEmpty() {
        assertTrue(RimeDictionaryStore.parseBuiltin(null).isEmpty());
    }

    @Test
    public void parseBuiltinEmptyReturnsEmpty() {
        assertTrue(RimeDictionaryStore.parseBuiltin("").isEmpty());
    }

    @Test
    public void parseBuiltinWhitespaceReturnsEmpty() {
        assertTrue(RimeDictionaryStore.parseBuiltin("   ").isEmpty());
    }

    @Test
    public void parseBuiltinSingleCode() {
        assertEquals(1, RimeDictionaryStore.parseBuiltin("yue").size());
        assertTrue(RimeDictionaryStore.parseBuiltin("yue").contains("yue"));
    }

    @Test
    public void parseBuiltinMultipleCodes() {
        assertEquals(2, RimeDictionaryStore.parseBuiltin("yue, zh").size());
        assertTrue(RimeDictionaryStore.parseBuiltin("yue, zh").contains("yue"));
        assertTrue(RimeDictionaryStore.parseBuiltin("yue, zh").contains("zh"));
    }

    @Test
    public void parseBuiltinLowercasesCodes() {
        assertTrue(RimeDictionaryStore.parseBuiltin("YUE").contains("yue"));
    }

    @Test
    public void parseBuiltinSkipsEmptyTokens() {
        // "yue,,zh" splits to ["yue", "", "zh"]; empty is skipped, so 2 entries.
        assertEquals(2, RimeDictionaryStore.parseBuiltin("yue,,zh").size());
    }

    @Test
    public void isValidCodeTwoLetters() {
        assertTrue(RimeDictionaryStore.isValidCode("en"));
    }

    @Test
    public void isValidCodeThreeLetters() {
        assertTrue(RimeDictionaryStore.isValidCode("eng"));
    }

    @Test
    public void isValidCodeOneLetterRejected() {
        assertFalse(RimeDictionaryStore.isValidCode("e"));
    }

    @Test
    public void isValidCodeFourLettersRejected() {
        assertFalse(RimeDictionaryStore.isValidCode("engl"));
    }

    @Test
    public void isValidCodeUppercaseRejected() {
        assertFalse(RimeDictionaryStore.isValidCode("EN"));
    }

    @Test
    public void isValidCodeWithDigitRejected() {
        assertFalse(RimeDictionaryStore.isValidCode("en1"));
    }

    @Test
    public void isValidCodeWithDashRejected() {
        assertFalse(RimeDictionaryStore.isValidCode("en-US"));
    }

    @Test
    public void isSecureHttpsUrl() {
        assertTrue(RimeDictionaryStore.isSecure("https://example.com"));
    }

    @Test
    public void isSecureHttpUrlRejected() {
        assertFalse(RimeDictionaryStore.isSecure("http://example.com"));
    }

    @Test
    public void isSecureBareHttpsRejected() {
        assertFalse(RimeDictionaryStore.isSecure("https://"));
    }

    @Test
    public void isSecureNonUrlRejected() {
        assertFalse(RimeDictionaryStore.isSecure("not a url"));
    }

    @Test
    public void isZipTrueForZipUrl() {
        assertTrue(RimeDictionaryStore.isZip("https://example.com/file.zip"));
    }

    @Test
    public void isZipTrueForZipUrlWithQuery() {
        assertTrue(RimeDictionaryStore.isZip("https://example.com/file.zip?token=abc"));
    }

    @Test
    public void isZipFalseForYamlUrl() {
        assertFalse(RimeDictionaryStore.isZip("https://example.com/file.yaml"));
    }

    @Test
    public void isZipFalseForNoExtension() {
        assertFalse(RimeDictionaryStore.isZip("https://example.com/file"));
    }

    @Test
    public void isZipTrueForUppercaseZip() {
        assertTrue(RimeDictionaryStore.isZip("https://example.com/FILE.ZIP"));
    }

    @Test
    public void archiveNameEndsWithYaml() {
        String name = RimeDictionaryStore.archiveName("en", "https://example.com/file.yaml");
        assertTrue(name.endsWith(".yaml"));
        assertTrue(name.contains("en"));
    }

    @Test
    public void archiveNameEndsWithZip() {
        String name = RimeDictionaryStore.archiveName("yue", "https://example.com/file.zip");
        assertTrue(name.endsWith(".zip"));
        assertTrue(name.contains("yue"));
    }

    @Test
    public void tableNameEndsWithBin() {
        String name = RimeDictionaryStore.tableName("yue", "https://example.com/file.yaml");
        assertTrue(name.endsWith(".bin"));
        assertTrue(name.contains("yue"));
    }

    @Test
    public void tableNameSameHashAsArchive() {
        String url = "https://example.com/file.yaml";
        String archive = RimeDictionaryStore.archiveName("en", url);
        String table = RimeDictionaryStore.tableName("en", url);
        String archiveHash = archive.substring(archive.indexOf('_') + 1, archive.lastIndexOf('.'));
        String tableHash = table.substring(table.indexOf('_') + 1, table.lastIndexOf('.'));
        // The table name carries the same address hash, plus the v2 layout suffix.
        assertEquals(archiveHash + "_v2", tableHash);
    }

    @Test
    public void magicForReturnsEightBytes() {
        byte[] magic = RimeDictionaryStore.magicFor("en");
        assertEquals(8, magic.length);
    }

    @Test
    public void magicForStartsWithMRIME() {
        byte[] magic = RimeDictionaryStore.magicFor("en");
        assertEquals('M', (char) magic[0]);
        assertEquals('R', (char) magic[1]);
        assertEquals('I', (char) magic[2]);
        assertEquals('M', (char) magic[3]);
        assertEquals('E', (char) magic[4]);
    }

    @Test
    public void magicForDiffersPerCode() {
        byte[] magic1 = RimeDictionaryStore.magicFor("en");
        byte[] magic2 = RimeDictionaryStore.magicFor("zh");
        assertFalse(java.util.Arrays.equals(magic1, magic2));
    }

    @Test
    public void magicForSameCodeSame() {
        byte[] magic1 = RimeDictionaryStore.magicFor("en");
        byte[] magic2 = RimeDictionaryStore.magicFor("en");
        assertArrayEquals(magic1, magic2);
    }

    @Test
    public void parseCharSourceCantonese() {
        assertEquals(1, RimeDictionaryStore.parseCharSource("CANTONESE"));
    }

    @Test
    public void parseCharSourcePinyin() {
        assertEquals(2, RimeDictionaryStore.parseCharSource("PINYIN"));
    }

    @Test
    public void parseCharSourceNone() {
        assertEquals(3, RimeDictionaryStore.parseCharSource("NONE"));
    }

    @Test
    public void parseCharSourceAuto() {
        assertEquals(0, RimeDictionaryStore.parseCharSource("AUTO"));
    }

    @Test
    public void parseCharSourceUnknownReturnsAuto() {
        assertEquals(0, RimeDictionaryStore.parseCharSource("unknown"));
    }

    @Test
    public void parseCharSourceLowercase() {
        assertEquals(1, RimeDictionaryStore.parseCharSource("cantonese"));
    }

    @Test
    public void parseCharSourceWithWhitespace() {
        assertEquals(1, RimeDictionaryStore.parseCharSource("  CANTONESE  "));
    }

    // -- weight column parsing (librime: text, code, weight) --

    @Test
    public void parseWeightAbsolute() {
        RimeDictionaryStore.ParsedWeight weight = RimeDictionaryStore.parseWeight("249.5");
        assertTrue(weight.hasWeight());
        assertFalse(weight.percent());
        assertEquals(249.5f, weight.weight(), 0.001f);
    }

    @Test
    public void parseWeightPercent() {
        RimeDictionaryStore.ParsedWeight weight = RimeDictionaryStore.parseWeight("98%");
        assertTrue(weight.hasWeight());
        assertTrue(weight.percent());
        assertEquals(98f, weight.weight(), 0.001f);
    }

    @Test
    public void parseWeightEmptyOrInvalidIsMissing() {
        assertFalse(RimeDictionaryStore.parseWeight("").hasWeight());
        assertFalse(RimeDictionaryStore.parseWeight("   ").hasWeight());
        assertFalse(RimeDictionaryStore.parseWeight(null).hasWeight());
        assertFalse(RimeDictionaryStore.parseWeight("#漳").hasWeight());
        assertFalse(RimeDictionaryStore.parseWeight("-5").hasWeight());
        assertFalse(RimeDictionaryStore.parseWeight("NaN").hasWeight());
    }

    @Test
    public void parseInlineList() {
        assertEquals(List.of("text", "code", "weight"),
                RimeDictionaryStore.parseInlineList("[text, code, weight]"));
    }

    @Test
    public void importCandidatesAddExtensions() {
        assertEquals(List.of("part.dict.yaml", "part.yaml", "part"),
                RimeDictionaryStore.importCandidates("part"));
        assertEquals(List.of("part.dict.yaml"),
                RimeDictionaryStore.importCandidates("part.dict.yaml"));
    }

    @Test
    public void resolveImportUrlStaysBesideMainList() {
        assertEquals("https://example.com/dict/part.dict.yaml",
                RimeDictionaryStore.resolveImportUrl(
                        "https://example.com/dict/main.dict.yaml", "part.dict.yaml"));
        assertNull(RimeDictionaryStore.resolveImportUrl(
                "http://example.com/dict/main.dict.yaml", "part.dict.yaml"));
        assertNull(RimeDictionaryStore.resolveImportUrl(
                "https://example.com/dict/main.dict.yaml", "https://other.example/part.yaml"));
        assertNull(RimeDictionaryStore.resolveImportUrl(
                "https://example.com/dict/main.dict.yaml", "../part.yaml"));
    }

    @Test
    public void effectiveCharSourceResolvesAuto() {
        int auto = RimeDictionaryStore.CHAR_SOURCE_AUTO;
        assertEquals(RimeDictionaryStore.CHAR_SOURCE_CANTONESE,
                RimeDictionaryStore.effectiveCharSource(auto, "yue"));
        assertEquals(RimeDictionaryStore.CHAR_SOURCE_CANTONESE,
                RimeDictionaryStore.effectiveCharSource(auto, "hak"));
        assertEquals(RimeDictionaryStore.CHAR_SOURCE_NONE,
                RimeDictionaryStore.effectiveCharSource(auto, "nan"));
        assertEquals(RimeDictionaryStore.CHAR_SOURCE_NONE,
                RimeDictionaryStore.effectiveCharSource(auto, "cdo"));
        assertEquals(RimeDictionaryStore.CHAR_SOURCE_PINYIN,
                RimeDictionaryStore.effectiveCharSource(auto, "wuu"));
        assertEquals(RimeDictionaryStore.CHAR_SOURCE_PINYIN,
                RimeDictionaryStore.effectiveCharSource(
                        RimeDictionaryStore.CHAR_SOURCE_PINYIN, "yue"));
    }

    // -- reading a list end to end --

    private static final byte[] TEST_MAGIC = {'M', 'T', 'E', 'S', 'T', '0', '0', '2'};

    private static final RomanizationDictionary.Listener NOOP =
            new RomanizationDictionary.Listener() {
                @Override public void onDownload(String fileName, int percent) { }
                @Override public void onBuilding(int percent) { }
                @Override public void onReady(int entries) { }
                @Override public void onFailed() { }
            };

    private static WordReadingTable tableFrom(String dictText) throws Exception {
        Path path = Files.createTempFile("rime-dict-test", ".bin");
        path.toFile().deleteOnExit();
        WordReadingTable.Builder builder =
                new WordReadingTable.Builder(path, TEST_MAGIC, 1 << 10, true);
        RimeDictionaryStore.collectFromStream(
                new ByteArrayInputStream(dictText.getBytes(StandardCharsets.UTF_8)),
                builder, new RimeDictionaryStore.CollectState(), NOOP);
        builder.finish(0);
        WordReadingTable table = WordReadingTable.open(path, TEST_MAGIC);
        assertNotNull(table);
        return table;
    }

    @Test
    public void collectSkipsCommentsAndKeepsWeightedReadings() throws Exception {
        WordReadingTable table = tableFrom(
                "---\nname: t\nversion: \"1\"\n...\n"
                        + "# a comment\n#A\tai\n"
                        + "一\tyi1\t55%\n一\tyi2\t45%\n"
                        + "銀行\tngan4 hong4\t500\n"
                        + "# no comment\n#字\tzi6\n");
        assertNull(table.reading("#A"));
        assertEquals("yi1", table.reading("一"));
        assertEquals(2, table.readings("一").size());
        assertEquals("ngan4 hong4", table.reading("銀行"));
        // After "# no comment" a leading # is data again, as librime reads it.
        assertEquals("zi6", table.reading("#字"));
    }

    @Test
    public void collectHonoursDeclaredColumnsAndStem() throws Exception {
        WordReadingTable stemmed = tableFrom(
                "---\nname: t\nversion: \"1\"\ncolumns:\n  - text\n  - code\n"
                        + "  - weight\n  - stem\n...\n好\thou2\t100\thao3\n");
        assertEquals(2, stemmed.readings("好").size());
        assertEquals("hou2", stemmed.reading("好"));

        WordReadingTable reversed = tableFrom(
                "---\nname: t\nversion: \"1\"\ncolumns: [code, text, weight]\n...\n"
                        + "hou2\t好\t100\n");
        assertEquals("hou2", reversed.reading("好"));
    }

    @Test
    public void collectReadsSeparatorlessList() throws Exception {
        WordReadingTable table = tableFrom("字\tzi6\n典\tdin2\n");
        assertEquals("zi6", table.reading("字"));
        assertEquals("din2", table.reading("典"));
    }

    @Test
    public void addWordsReadsOnlyMainEntryFromZip() throws Exception {
        // Imports resolve from the main entry only; the sibling "part" entry stays unread.
        File zipFile = File.createTempFile("rime-test", ".zip");
        zipFile.deleteOnExit();
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(zipFile))) {
            writeEntry(zip, "main.dict.yaml",
                    "---\nname: main\nversion: \"1\"\nimport_tables:\n  - part\n...\n"
                            + "主\tzyu2\n");
            writeEntry(zip, "part.dict.yaml",
                    "---\nname: part\nversion: \"1\"\n...\n憑\tping4\n");
        }
        Path path = Files.createTempFile("rime-zip-test", ".bin");
        path.toFile().deleteOnExit();
        WordReadingTable.Builder builder =
                new WordReadingTable.Builder(path, TEST_MAGIC, 1 << 10, true);
        RimeDictionaryStore.addWords("https://example.com/main.zip", true,
                zipFile, builder, NOOP);
        builder.finish(0);
        WordReadingTable table = WordReadingTable.open(path, TEST_MAGIC);
        assertNotNull(table);
        assertEquals("zyu2", table.reading("主"));
        assertNull(table.reading("憑"));
    }

    @Test
    public void addWordsComposesCodelessWordsFromPlainFile() throws Exception {
        File dictFile = File.createTempFile("rime-test", ".yaml");
        dictFile.deleteOnExit();
        Files.writeString(dictFile.toPath(),
                "---\nname: main\nversion: \"1\"\n...\n"
                        + "銀\tngan4\n行\thong4\n家\tgaa1\n銀行家\n");
        Path path = Files.createTempFile("rime-plain-test", ".bin");
        path.toFile().deleteOnExit();
        WordReadingTable.Builder builder =
                new WordReadingTable.Builder(path, TEST_MAGIC, 1 << 10, true);
        RimeDictionaryStore.addWords("https://example.com/main.dict.yaml", true,
                dictFile, builder, NOOP);
        builder.finish(0);
        WordReadingTable table = WordReadingTable.open(path, TEST_MAGIC);
        assertNotNull(table);
        assertEquals("ngan4 hong4 gaa1", table.reading("銀行家"));
    }

    // -- multi-file limits --

    @Test
    public void resolveImportUrlRejectsEncodedOrParentCandidates() {
        String base = "https://example.com/dict/main.dict.yaml";
        assertNull(RimeDictionaryStore.resolveImportUrl(base, "%2e%2e/secret.yaml"));
        assertNull(RimeDictionaryStore.resolveImportUrl(base, "sub/../../secret.yaml"));
        assertNull(RimeDictionaryStore.resolveImportUrl(base, "part.yaml?x=1"));
        assertEquals("https://example.com/dict/sub/part.dict.yaml",
                RimeDictionaryStore.resolveImportUrl(base, "sub/part.dict.yaml"));
    }

    @Test
    public void canonicalImportKeyNormalizesSpellings() {
        assertEquals(
                RimeDictionaryStore.canonicalImportKey("https://EXAMPLE.com:443/dict/part.yaml"),
                RimeDictionaryStore.canonicalImportKey("https://example.com/dict/part.yaml?v=1#x"));
    }

    @Test
    public void redirectGuardStaysBesideMainList() {
        String base = "https://example.com/dict/main.dict.yaml";
        assertTrue(RimeDictionaryStore.isAllowedImportRedirect(base,
                "https://example.com/dict/part.dict.yaml"));
        assertFalse(RimeDictionaryStore.isAllowedImportRedirect(base,
                "https://other.example/dict/part.dict.yaml"));
        assertFalse(RimeDictionaryStore.isAllowedImportRedirect(base,
                "https://example.com/other/part.dict.yaml"));
        assertFalse(RimeDictionaryStore.isAllowedImportRedirect(base,
                "http://example.com/dict/part.dict.yaml"));
    }

    @Test
    public void importBlockSurvivesCommentLines() throws Exception {
        // zhung.dict.yaml notes its import with a comment line inside the block.
        RimeDictionaryStore.Header header = collectHeader(
                "---\nname: t\nversion: \"1\"\nimport_tables:\n  # a note\n\n  - tuhua\n...\n");
        assertEquals(List.of("tuhua"), header.imports);
    }

    @Test
    public void headerImportsAreCappedWhileParsing() throws Exception {
        StringBuilder text = new StringBuilder("---\nname: t\nversion: \"1\"\nimport_tables:\n");
        for (int i = 0; i < 40; i++) text.append("  - table").append(i).append('\n');
        text.append("...\n");
        RimeDictionaryStore.Header header = collectHeader(text.toString());
        assertEquals(32, header.imports.size());
    }

    private static RimeDictionaryStore.Header collectHeader(String dictText) throws Exception {
        Path path = Files.createTempFile("rime-header-test", ".bin");
        path.toFile().deleteOnExit();
        WordReadingTable.Builder builder =
                new WordReadingTable.Builder(path, TEST_MAGIC, 1 << 10, true);
        return RimeDictionaryStore.collectFromStream(
                new ByteArrayInputStream(dictText.getBytes(StandardCharsets.UTF_8)),
                builder, new RimeDictionaryStore.CollectState(), NOOP);
    }

    @Test
    public void codelessWordsPastBuilderLengthAreNotCollected() throws Exception {
        Path path = Files.createTempFile("rime-codeless-test", ".bin");
        path.toFile().deleteOnExit();
        WordReadingTable.Builder builder =
                new WordReadingTable.Builder(path, TEST_MAGIC, 1 << 10, true);
        RimeDictionaryStore.CollectState state = new RimeDictionaryStore.CollectState();
        String longWord = "一二三四五六七八九十甲乙丙"; // 13 chars: past MAX_WORD_LENGTH
        StringBuilder dict = new StringBuilder("---\nname: t\nversion: \"1\"\n...\n");
        for (int i = 0; i < longWord.length(); i++) {
            dict.append(longWord.charAt(i)).append("\tr").append(i).append('\n');
        }
        dict.append(longWord).append('\n');
        RimeDictionaryStore.collectFromStream(
                new ByteArrayInputStream(dict.toString().getBytes(StandardCharsets.UTF_8)),
                builder, state, NOOP);
        RimeDictionaryStore.composeCodeless(state, builder);
        builder.finish(0);
        WordReadingTable table = WordReadingTable.open(path, TEST_MAGIC);
        assertNotNull(table);
        assertNull(table.reading(longWord));
        assertEquals("r0", table.reading("一"));
    }

    private static void writeEntry(ZipOutputStream zip, String name, String text)
            throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(text.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
