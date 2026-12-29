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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.requests.FakeHttpConnection;
import app.morphe.extension.shared.requests.Requester;

public class RimeDictionaryStoreTest {

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
    }

    @After
    public void tearDown() {
        Requester.setConnectionProvider(null);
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
        assertEquals(archiveHash, tableHash);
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
    public void parseCharSourceIgnoresCaseAndSpaces() {
        assertEquals(RimeDictionaryStore.CHAR_SOURCE_CANTONESE,
                RimeDictionaryStore.parseCharSource("  cantonese ", "wuu"));
        assertEquals(RimeDictionaryStore.CHAR_SOURCE_PINYIN,
                RimeDictionaryStore.parseCharSource("PINYIN", "hak"));
        assertEquals(RimeDictionaryStore.CHAR_SOURCE_NONE,
                RimeDictionaryStore.parseCharSource("NONE", "hak"));
    }

    @Test
    public void automaticCharSourceDependsOnTheLanguage() {
        assertEquals(RimeDictionaryStore.CHAR_SOURCE_CANTONESE,
                RimeDictionaryStore.parseCharSource("AUTO", "hak"));
        assertEquals(RimeDictionaryStore.CHAR_SOURCE_NONE,
                RimeDictionaryStore.parseCharSource("AUTO", "nan"));
        assertEquals(RimeDictionaryStore.CHAR_SOURCE_PINYIN,
                RimeDictionaryStore.parseCharSource("AUTO", "wuu"));
        assertEquals(RimeDictionaryStore.CHAR_SOURCE_PINYIN,
                RimeDictionaryStore.parseCharSource("unknown", "wuu"));
    }

    // -- reading a downloaded list and the lists it imports --

    private static final byte[] MAGIC = RimeDictionaryStore.magicFor("hak");
    private static final String LIST_URL = "https://example.com/rime/main/example.dict.yaml";
    private static final String LIST = "---\nname: example\nimport_tables:\n  - names\n...\n字\tzi6\n";
    private static final String IMPORTED_LIST = "---\nname: names\n...\n香港\thoeng1 gong2\n";

    @Test
    public void importsAreReadFromTheFolderOfTheList() throws Exception {
        List<String> requested = new ArrayList<>();
        Requester.setConnectionProvider(url -> {
            requested.add(url.toString());
            return url.getPath().equals("/rime/main/names.yaml")
                    ? new FakeHttpConnection(url, 200, IMPORTED_LIST)
                    : new FakeHttpConnection(url, 404, "");
        });
        WordReadingTable table = read(LIST_URL, textFile(LIST));

        assertEquals(List.of("https://example.com/rime/main/names.dict.yaml",
                "https://example.com/rime/main/names.dict.yml",
                "https://example.com/rime/main/names.yaml"), requested);
        assertEquals("zi6", table.reading("字"));
        assertEquals("hoeng1 gong2", table.reading("香港"));
    }

    @Test
    public void importThatDoesNotExistIsLeftOut() throws Exception {
        Requester.setConnectionProvider(url -> new FakeHttpConnection(url, 404, ""));
        assertEquals("zi6", read(LIST_URL, textFile(LIST)).reading("字"));
    }

    @Test
    public void importThatFailsToDownloadFailsTheList() {
        // The table would be kept without the words of the import otherwise.
        Requester.setConnectionProvider(url -> new FakeHttpConnection(url, 503, ""));
        assertThrows(IOException.class, () -> read(LIST_URL, textFile(LIST)));
    }

    @Test
    public void importsAreReadFromTheArchive() throws Exception {
        Requester.setConnectionProvider(url -> {
            throw new IOException("Not part of the archive: " + url);
        });
        File archive = tempFile();
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(archive))) {
            addEntry(zip, "rime-main/settings.yaml", "a: b\n");
            addEntry(zip, "rime-main/example.dict.yaml", LIST);
            addEntry(zip, "rime-main/names.dict.yaml", IMPORTED_LIST);
        }
        WordReadingTable table = read("https://example.com/main.zip", archive);

        assertEquals("zi6", table.reading("字"));
        assertEquals("hoeng1 gong2", table.reading("香港"));
    }

    @Test
    public void somethingElseThanAListFails() {
        assertThrows(IOException.class, () -> read(LIST_URL, textFile("")));
        assertThrows(IOException.class, () -> read(LIST_URL,
                textFile("<!DOCTYPE html>\n<html>\n\t<body>Sign in</body>\n</html>\n")));
        assertThrows(IOException.class, () -> read(LIST_URL, textFile("PK is not always a zip")));
    }

    @Test
    public void importUrlStaysInTheFolderOfTheList() throws Exception {
        assertEquals("https://example.com/rime/main/cn_dicts/base.dict.yaml",
                RimeDictionaryStore.importUrl(LIST_URL + "?raw=true", "cn_dicts/base.dict.yaml"));
        assertNull(RimeDictionaryStore.importUrl(LIST_URL, "../other/base.dict.yaml"));
        assertEquals("https://example.com/rime/main/https://other.com/base.dict.yaml",
                RimeDictionaryStore.importUrl(LIST_URL, "https://other.com/base.dict.yaml"));
    }

    @Test
    public void importUrlRejectsEncodedAndQueryCandidates() throws Exception {
        assertNull(RimeDictionaryStore.importUrl(LIST_URL, "%2e%2e/secret.yaml"));
        assertNull(RimeDictionaryStore.importUrl(LIST_URL, "part.yaml?x=1"));
        assertNull(RimeDictionaryStore.importUrl(LIST_URL, "sub/../../secret.yaml"));
    }

    @Test
    public void redirectGuardStaysBesideTheList() {
        String base = "https://example.com/rime/main/example.dict.yaml";
        assertTrue(RimeDictionaryStore.isAllowedImportRedirect(base,
                "https://example.com/rime/main/part.dict.yaml"));
        assertTrue(RimeDictionaryStore.isAllowedImportRedirect(base,
                "https://cdn.example.net/rime/main/example.dict.yaml"));
        assertFalse(RimeDictionaryStore.isAllowedImportRedirect(base,
                "https://other.example/rime/main/part.dict.yaml"));
        assertFalse(RimeDictionaryStore.isAllowedImportRedirect(base,
                "https://example.com/rime/other/part.dict.yaml"));
        assertFalse(RimeDictionaryStore.isAllowedImportRedirect(base,
                "http://example.com/rime/main/part.dict.yaml"));
    }

    @Test
    public void batchReportsPartialSuccess() throws Exception {
        String dict = "---\nname: a\n...\n字\tzi6\n";
        Requester.setConnectionProvider(url -> url.getPath().endsWith("/a.dict.yaml")
                ? new FakeHttpConnection(url, 200, dict)
                : new FakeHttpConnection(url, 404, ""));
        Settings.LYRICS_RIME_CUSTOM_DICTS.save(
                "hak|Hakka|https://example.com/a.dict.yaml|NONE"
                        + "\nwuu|Wu|https://example.com/b.dict.yaml|NONE");
        RimeDictionaryStore.reset();
        try {
            CountDownLatch done = new CountDownLatch(1);
            AtomicInteger entries = new AtomicInteger(-1);
            AtomicInteger failed = new AtomicInteger(-1);
            RimeDictionaryStore.ensureSelected(new RomanizationDictionary.Listener() {
                @Override public void onDownload(String fileName, int percent) { }
                @Override public void onBuilding(int percent) { }
                @Override public void onReady(int count) {
                    entries.set(count);
                    done.countDown();
                }
                @Override public void onPartial(int count, int failedCount) {
                    entries.set(count);
                    failed.set(failedCount);
                    done.countDown();
                }
                @Override public void onFailed() {
                    failed.set(99);
                    done.countDown();
                }
            });
            assertTrue("batch did not finish", done.await(60, TimeUnit.SECONDS));
            assertEquals(1, failed.get());
            assertTrue("entries: " + entries.get(), entries.get() >= 1);
        } finally {
            Settings.LYRICS_RIME_CUSTOM_DICTS.save("");
            RimeDictionaryStore.reset();
        }
    }

    private static WordReadingTable read(String url, File list) throws Exception {
        Path path = tempFile().toPath();
        WordReadingTable.Builder builder = new WordReadingTable.Builder(path, MAGIC, 1 << 10, true);
        RimeDictionaryStore.addWords(url, list, builder, RimeDictionaryStore.SILENT, () -> true);
        builder.finish(0);
        return WordReadingTable.open(path, MAGIC);
    }

    private static File textFile(String text) throws IOException {
        File file = tempFile();
        Files.write(file.toPath(), text.getBytes(StandardCharsets.UTF_8));
        return file;
    }

    private static File tempFile() throws IOException {
        File file = File.createTempFile("rime-test", null);
        file.deleteOnExit();
        return file;
    }

    private static void addEntry(ZipOutputStream zip, String name, String text) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(text.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
