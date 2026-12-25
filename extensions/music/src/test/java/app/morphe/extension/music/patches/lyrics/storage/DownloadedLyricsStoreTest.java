/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6700
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.storage;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;

import app.morphe.extension.music.patches.lyrics.LyricsDirectories;
import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.Word;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.storage.LyricsCache.BucketStats;
import app.morphe.extension.music.patches.lyrics.storage.LyricsCache.CacheBucket;

public class DownloadedLyricsStoreTest {

    @BeforeClass
    public static void setUpClass() {
        LyricsTestEnv.bootstrap();
    }

    @Before
    public void cleanDirs() {
        File[] downloaded = LyricsDirectories.directory(LyricsDirectories.DOWNLOADED).listFiles();
        assertNotNull(downloaded);
        for (File file : downloaded) {
            assertTrue(file.delete());
        }
        LyricsCache.clear();
    }

    @Test
    public void saveLoadAndDeleteRoundTripWithSidecars() {
        List<LyricsLine> lines = List.of(
                new LyricsLine(1000L, "こんにちは"),
                new LyricsLine(2000L, "世界"));
        List<LyricsLine> romaji = List.of(
                new LyricsLine(LyricsLine.NO_TIME, "konnichiwa"),
                new LyricsLine(LyricsLine.NO_TIME, "sekai"));
        Map<String, List<LyricsLine>> translations = Map.of(
                "en", List.of(
                        new LyricsLine(LyricsLine.NO_TIME, "hello"),
                        new LyricsLine(LyricsLine.NO_TIME, "world")));
        Lyrics lyrics = new Lyrics(lines, "LRCLIB", true, romaji, translations,
                null, null, null, "raw-body", "lrc", null, null, null);

        DownloadedLyricsStore.save("abc12345678", lyrics);
        assertTrue(DownloadedLyricsStore.contains("abc12345678"));

        Lyrics loaded = DownloadedLyricsStore.load("abc12345678");
        assertNotNull(loaded);
        assertEquals("LRCLIB", loaded.providerName());
        assertEquals(2, loaded.lines().size());
        assertEquals("こんにちは", loaded.lines().get(0).text());
        assertNotNull(loaded.romanization());
        assertEquals("konnichiwa", loaded.romanization().get(0).text());
        assertNotNull(loaded.translations());
        assertEquals("hello", loaded.translations().get("en").get(0).text());

        BucketStats stats = DownloadedLyricsStore.stats();
        assertEquals(1, stats.items());
        assertTrue(stats.bytes() > 0);

        assertTrue(DownloadedLyricsStore.delete("abc12345678"));
        assertFalse(DownloadedLyricsStore.contains("abc12345678"));
        assertNull(DownloadedLyricsStore.load("abc12345678"));
        assertEquals(0, DownloadedLyricsStore.stats().items());
    }

    @Test
    public void missingMarkExpiresAndIsNotCountedAsLyrics() {
        String videoId = "missing0001";
        assertFalse(DownloadedLyricsStore.isRecentlyMissing(videoId));

        DownloadedLyricsStore.markMissing(videoId);
        assertTrue(DownloadedLyricsStore.isRecentlyMissing(videoId));
        assertFalse(DownloadedLyricsStore.contains(videoId));
        assertEquals(0, DownloadedLyricsStore.stats().items());

        File[] files = LyricsDirectories.directory(LyricsDirectories.DOWNLOADED).listFiles();
        assertNotNull(files);
        assertEquals(1, files.length);
        assertTrue(files[0].setLastModified(System.currentTimeMillis()
                - DownloadedLyricsStore.MISSING_RETRY_MS - 1000));
        assertFalse(DownloadedLyricsStore.isRecentlyMissing(videoId));

        DownloadedLyricsStore.markMissing(videoId);
        assertTrue(DownloadedLyricsStore.isRecentlyMissing(videoId));
        DownloadedLyricsStore.delete(videoId);
        assertFalse(DownloadedLyricsStore.isRecentlyMissing(videoId));
    }

    @Test
    public void saveClearsMissingMark() {
        String videoId = "missing0002";
        DownloadedLyricsStore.markMissing(videoId);
        assertTrue(DownloadedLyricsStore.isRecentlyMissing(videoId));

        Lyrics lyrics = new Lyrics(
                List.of(new LyricsLine(1000L, "Offline line")),
                "LRCLIB", true, null, null, null, null, null, null, "lrc", null, null, null);
        DownloadedLyricsStore.save(videoId, lyrics);

        assertTrue(DownloadedLyricsStore.contains(videoId));
        assertFalse(DownloadedLyricsStore.isRecentlyMissing(videoId));
    }

    @Test
    public void cacheClearLeavesDownloadedLyricsUntouched() {
        Lyrics downloaded = new Lyrics(
                List.of(new LyricsLine(1000L, "Offline line")),
                "LRCLIB", true, null, null, null, null, null, null, "lrc", null, null, null);
        DownloadedLyricsStore.save("dlTrack0001", downloaded);

        TrackInfo streamedTrack = new TrackInfo("Streamed", "Artist", "", 180);
        Lyrics streamed = new Lyrics(
                List.of(new LyricsLine(1000L, "Streamed line")),
                "LRCLIB", true, null, null, null, null, null, null, "lrc", null, null, null);
        LyricsCache.put(streamedTrack, "LRCLIB", streamed, "stTrack0001");

        LyricsCache.clear(CacheBucket.LYRICS);
        LyricsCache.clear(CacheBucket.TRANSLATION);
        LyricsCache.clear(CacheBucket.TRANSLITERATION);
        LyricsCache.clear(CacheBucket.ALL);

        assertTrue(DownloadedLyricsStore.contains("dlTrack0001"));
        assertNotNull(DownloadedLyricsStore.load("dlTrack0001"));
        assertNull(LyricsCache.get(streamedTrack, "LRCLIB", "stTrack0001"));
    }

    @Test
    public void promoteSidecarsCopiesCachedTranslationAndRomanization() {
        TrackInfo track = new TrackInfo("Song", "Artist", "", 180);
        List<LyricsLine> lines = List.of(new LyricsLine(1000L, "line one"));
        List<LyricsLine> romaji = List.of(new LyricsLine(LyricsLine.NO_TIME, "rom one"));
        Map<String, List<LyricsLine>> translations = Map.of(
                "id", List.of(new LyricsLine(LyricsLine.NO_TIME, "baris satu")));
        Lyrics cached = new Lyrics(lines, "LRCLIB", true, romaji, translations,
                null, null, null, null, "lrc", null, null, null);
        LyricsCache.put(track, "LRCLIB", cached, "vidProm0001");

        LyricsCache.CachedEntry entry =
                LyricsCache.findBestCached(track, "vidProm0001", List.of("LRCLIB"), false);
        assertNotNull(entry);

        Lyrics baseOnly = new Lyrics(lines, "LRCLIB", true, null, null,
                null, null, null, null, "lrc", null, null, null);
        DownloadedLyricsStore.save("vidProm0001", baseOnly);
        DownloadedLyricsStore.promoteSidecars("vidProm0001", entry.cacheKey());

        LyricsCache.clear(CacheBucket.ALL);

        Lyrics loaded = DownloadedLyricsStore.load("vidProm0001");
        assertNotNull(loaded);
        assertNotNull(loaded.romanization());
        assertEquals("rom one", loaded.romanization().get(0).text());
        assertNotNull(loaded.translations());
        assertEquals("baris satu", loaded.translations().get("id").get(0).text());
    }

    @Test
    public void expiredSpicyLyricsEntryIsDeletedOnLoad() throws Exception {
        File dir = LyricsDirectories.directory(LyricsDirectories.DOWNLOADED);
        assertNotNull(dir);
        long expiredAt = System.currentTimeMillis() - LyricsCache.PROVIDER_TTL_MS - 60_000L;
        String content = "#videoId=spicy000001\n"
                + "#provider=SpicyLyrics\n"
                + "#fetched=" + expiredAt + "\n"
                + "#synced=true\n"
                + "[00:01.00]Expired line\n";
        File file = new File(dir, "spicy000001.lrc");
        Files.write(file.toPath(), content.getBytes(StandardCharsets.UTF_8));

        assertNull(DownloadedLyricsStore.load("spicy000001"));
        assertFalse(file.exists());
    }

    @Test
    public void saveTranslationAndSectionsSurviveCacheClearAndDeleteCleansThem() {
        List<LyricsLine> lines = List.of(
                new LyricsLine(1000L, "Hello world"),
                new LyricsLine(2000L, "Second line"));
        Lyrics lyrics = new Lyrics(lines, "LRCLIB", true, null, null,
                null, null, null, null, "lrc", null, null, null);
        DownloadedLyricsStore.save("extraVid001", lyrics);
        DownloadedLyricsStore.saveTranslation("extraVid001", "id",
                List.of("Halo dunia", "Baris kedua"));
        DownloadedLyricsStore.saveSections("extraVid001",
                List.of("Verse 1", "Verse 1"));

        LyricsCache.clear(CacheBucket.ALL);

        Lyrics loaded = DownloadedLyricsStore.load("extraVid001");
        assertNotNull(loaded);
        assertNotNull(loaded.translations());
        assertEquals("Halo dunia", loaded.translations().get("id").get(0).text());
        assertEquals(List.of("Verse 1", "Verse 1"),
                DownloadedLyricsStore.loadSections("extraVid001", 2));
        assertNull(DownloadedLyricsStore.loadSections("extraVid001", 3));
        assertEquals(1, DownloadedLyricsStore.stats().items());

        assertTrue(DownloadedLyricsStore.delete("extraVid001"));
        assertNull(DownloadedLyricsStore.loadSections("extraVid001", 2));
        assertEquals(0, DownloadedLyricsStore.stats().items());
    }

    @Test
    public void findCachedTranslationReturnsTranslatedAndSkipsIdentical() {
        TrackInfo track = new TrackInfo("Test", "Artist", "", 120);
        List<String> sourceLines = List.of("Hello", "World");

        LyricsCache.putTranslation(track, "LRCLIB", "id", sourceLines, sourceLines);
        assertNull(LyricsCache.findCachedTranslation(track, "LRCLIB", "id", sourceLines));

        List<String> translated = List.of("Halo", "Dunia");
        LyricsCache.putTranslation(track, "LRCLIB", "id", sourceLines, translated);
        assertEquals(translated,
                LyricsCache.findCachedTranslation(track, "LRCLIB", "id", sourceLines));
    }

    @Test
    public void replaceKeepsAlignedSidecarsAndMatchesLinesDetectsChanges() {
        Lyrics original = new Lyrics(
                List.of(new LyricsLine(1000L, "Old one"), new LyricsLine(2000L, "Old two")),
                "LRCLIB", true, null, null, null, null, null, null, "lrc", null, null, null);
        DownloadedLyricsStore.save("wbVid00001", original);
        DownloadedLyricsStore.saveTranslation("wbVid00001", "id", List.of("Lama 1", "Lama 2"));
        DownloadedLyricsStore.saveSections("wbVid00001", List.of("Verse 1", "Verse 1"));
        DownloadedLyricsStore.saveCardAi("wbVid00001", "keyword", "{\"words\":[]}");

        assertTrue(DownloadedLyricsStore.matchesLines("wbVid00001", List.of("Old one", "Old two")));
        assertFalse(DownloadedLyricsStore.matchesLines("wbVid00001", List.of("Old one", "Changed")));
        assertFalse(DownloadedLyricsStore.matchesLines("wbVid00001", List.of("Old one")));
        assertFalse(DownloadedLyricsStore.matchesLines("missingVid", List.of("Old one", "Old two")));

        // Same line count: aligned sidecars and free-form card AI are preserved across a source swap.
        Lyrics replacement = new Lyrics(
                List.of(new LyricsLine(1000L, "New one"), new LyricsLine(2000L, "New two")),
                "Musixmatch", true, null, null, null, null, null, null, "lrc", null, null, null);
        DownloadedLyricsStore.replace("wbVid00001", replacement);

        Lyrics loaded = DownloadedLyricsStore.load("wbVid00001");
        assertNotNull(loaded);
        assertEquals("Musixmatch", loaded.providerName());
        assertNotNull(loaded.translations());
        assertEquals(List.of("Lama 1", "Lama 2"),
                loaded.translations().get("id").stream().map(LyricsLine::text).toList());
        assertEquals(List.of("Verse 1", "Verse 1"), DownloadedLyricsStore.loadSections("wbVid00001", 2));
        assertEquals("{\"words\":[]}", DownloadedLyricsStore.loadCardAi("wbVid00001", "keyword"));
        assertTrue(DownloadedLyricsStore.matchesLines("wbVid00001", List.of("New one", "New two")));
        assertTrue(DownloadedLyricsStore.matchesContent("wbVid00001", replacement));
        assertFalse(DownloadedLyricsStore.matchesContent("wbVid00001", original));
        Lyrics sameTextOtherProvider = new Lyrics(
                List.of(new LyricsLine(1000L, "New one"), new LyricsLine(2000L, "New two")),
                "LRCLIB", true, null, null, null, null, null, null, "lrc", null, null, null);
        assertFalse(DownloadedLyricsStore.matchesContent("wbVid00001", sameTextOtherProvider));
    }

    @Test
    public void replaceDropsMisalignedSidecars() {
        Lyrics original = new Lyrics(
                List.of(new LyricsLine(1000L, "One"), new LyricsLine(2000L, "Two")),
                "LRCLIB", true, null, null, null, null, null, null, "lrc", null, null, null);
        DownloadedLyricsStore.save("wbVid00002", original);
        DownloadedLyricsStore.saveTranslation("wbVid00002", "id", List.of("Satu", "Dua"));
        DownloadedLyricsStore.saveSections("wbVid00002", List.of("Verse", "Verse"));

        Lyrics replacement = new Lyrics(
                List.of(new LyricsLine(1000L, "One"),
                        new LyricsLine(2000L, "Two"),
                        new LyricsLine(3000L, "Three")),
                "Musixmatch", true, null, null, null, null, null, null, "lrc", null, null, null);
        DownloadedLyricsStore.replace("wbVid00002", replacement);

        Lyrics loaded = DownloadedLyricsStore.load("wbVid00002");
        assertNotNull(loaded);
        assertNull(loaded.translations());
        assertNull(DownloadedLyricsStore.loadSections("wbVid00002", 3));
    }

    @Test
    public void deleteRemovesEverySidecar() {
        Lyrics lyrics = new Lyrics(
                List.of(new LyricsLine(1000L, "One")),
                "LRCLIB", true, null, null, null, null, null, null, "lrc", null, null, null);
        DownloadedLyricsStore.save("wbVid00003", lyrics);
        DownloadedLyricsStore.saveTranslation("wbVid00003", "id", List.of("Satu"));
        DownloadedLyricsStore.saveSections("wbVid00003", List.of("Verse"));
        DownloadedLyricsStore.saveCardAi("wbVid00003", "story", "{\"ts\":1}");

        File dir = LyricsDirectories.directory(LyricsDirectories.DOWNLOADED);
        assertNotNull(dir);
        assertEquals(1, DownloadedLyricsStore.stats().items());
        DownloadedLyricsStore.delete("wbVid00003");
        assertFalse(DownloadedLyricsStore.contains("wbVid00003"));
        assertNull(DownloadedLyricsStore.loadCardAi("wbVid00003", "story"));
        File[] remaining = dir.listFiles((d, name) -> name.startsWith("wbVid00003"));
        assertNotNull(remaining);
        assertEquals(0, remaining.length);
    }

    @Test
    public void cardAiRoundTrip() {
        // Nothing is kept for a song without saved lyrics.
        DownloadedLyricsStore.saveCardAi("wbVid00004", "keyword", "{\"words\":[\"a\"]}");
        assertNull(DownloadedLyricsStore.loadCardAi("wbVid00004", "keyword"));

        DownloadedLyricsStore.save("wbVid00004", new Lyrics(
                List.of(new LyricsLine(1000L, "One")),
                "LRCLIB", true, null, null, null, null, null, null, "lrc", null, null, null));
        DownloadedLyricsStore.saveCardAi("wbVid00004", "keyword", "{\"words\":[\"a\"]}");
        assertEquals("{\"words\":[\"a\"]}",
                DownloadedLyricsStore.loadCardAi("wbVid00004", "keyword"));
        assertNull(DownloadedLyricsStore.loadCardAi("wbVid00004", "story"));
    }

    @Test
    public void romanizationIsOnlySavedForTheSameLyrics() {
        DownloadedLyricsStore.save("wbVid00005", new Lyrics(
                List.of(new LyricsLine(1000L, "One"), new LyricsLine(2000L, "Two")),
                "LRCLIB", true, null, null, null, null, null, null, "lrc", null, null, null));
        List<LyricsLine> romanized = List.of(
                new LyricsLine(LyricsLine.NO_TIME, "Wan"), new LyricsLine(LyricsLine.NO_TIME, "Tu"));

        DownloadedLyricsStore.saveRomanization("wbVid00005", romanized, List.of("One", "Other"));
        Lyrics loaded = DownloadedLyricsStore.load("wbVid00005");
        assertNotNull(loaded);
        assertNull(loaded.romanization());

        DownloadedLyricsStore.saveRomanization("wbVid00005", romanized, List.of("One", "Two"));
        loaded = DownloadedLyricsStore.load("wbVid00005");
        assertNotNull(loaded);
        assertNotNull(loaded.romanization());
        assertEquals("Tu", loaded.romanization().get(1).text());
    }

    private static Lyrics twoLines(String second) {
        return new Lyrics(List.of(new LyricsLine(1000L, "One"), new LyricsLine(2000L, second)),
                "LRCLIB", true, null, null, null, null, null, null, "lrc", null, null, null);
    }

    private static DownloadedLyricsStore.DerivedRomanization romanizedWords() {
        return new DownloadedLyricsStore.DerivedRomanization(List.of(
                new LyricsLine(1000L, 1500L, "Wan", List.of(
                        new Word(1000L, 1500L, "One", "Wan", false, null))),
                new LyricsLine(2000L, 2500L, "Tu", List.of())),
                "en", true, false, true, false, "model-1", null);
    }

    @Test
    public void derivedStateRoundTrip() {
        Lyrics lyrics = twoLines("Two");
        DownloadedLyricsStore.save("wbVid00006", lyrics);
        DownloadedLyricsStore.saveDerivedTranslation("wbVid00006", lyrics, "es",
                List.of("Uno", "Dos"), true, false, null);
        DownloadedLyricsStore.saveDerivedRomanization("wbVid00006", lyrics, romanizedWords());

        Lyrics loaded = DownloadedLyricsStore.load("wbVid00006");
        assertNotNull(loaded);
        assertEquals("Dos", loaded.translations().get("es").get(1).text());
        Word word = loaded.romanization().get(0).words().get(0);
        assertEquals("Wan", word.romaji());
        assertEquals(1500L, word.endMs());
        assertNull(word.ruby());

        DownloadedLyricsStore.DerivedState derived =
                DownloadedLyricsStore.loadDerivedState("wbVid00006", loaded);
        assertNotNull(derived);
        assertTrue(derived.translation().fromGoogle());
        assertNull(derived.translation().model());
        assertTrue(derived.romanization().fromAI());
        assertEquals("model-1", derived.romanization().model());
        assertNull(derived.romanization().localDictionary());
    }

    @Test
    public void derivedStateIsOnlyKeptForTheSameLyrics() {
        Lyrics lyrics = twoLines("Two");
        DownloadedLyricsStore.save("wbVid00007", lyrics);
        DownloadedLyricsStore.saveDerivedRomanization("wbVid00007", twoLines("Other"), romanizedWords());
        assertNull(DownloadedLyricsStore.loadDerivedState("wbVid00007", lyrics));

        DownloadedLyricsStore.saveDerivedRomanization("wbVid00007", lyrics, romanizedWords());
        assertNotNull(DownloadedLyricsStore.loadDerivedState("wbVid00007", lyrics));

        DownloadedLyricsStore.replace("wbVid00007", twoLines("Changed"));
        DownloadedLyricsStore.replace("wbVid00007", lyrics);
        assertNull(DownloadedLyricsStore.loadDerivedState("wbVid00007", lyrics));
    }
}
