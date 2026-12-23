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
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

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
}
