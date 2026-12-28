/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4439
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.storage;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import app.morphe.extension.music.patches.lyrics.LyricsDirectories;
import app.morphe.extension.music.patches.lyrics.LyricsMatch;

import app.morphe.extension.music.patches.lyrics.LyricsFixtures;
import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.LyricsPreference;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.model.Word;
import app.morphe.extension.music.patches.lyrics.requests.LyricsPlusProvider;
import app.morphe.extension.music.settings.Settings;

@SuppressWarnings("unused")
public class LyricsCacheTest {

    private TrackInfo track;

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
        TrackOffsetStore.clear();
        track = LyricsFixtures.track("Test Song", "Test Artist");
    }

    // -- get / put round trip --

    @Test
    public void getReturnsNullWhenNotFound() {
        assertNull(LyricsCache.get(track, "source", null));
    }

    @Test
    public void putThenGetReturnsSameLyrics() {
        Lyrics lyrics = LyricsFixtures.synced(new LyricsLine(0, "hello world"));
        LyricsCache.put(track, "TestProvider", lyrics, null);
        Lyrics result = LyricsCache.get(track, "TestProvider", null);
        assertNotNull(result);
        assertEquals(1, result.lines().size());
        assertEquals("hello world", result.lines().get(0).text());
    }

    @Test
    public void lyricsPlusJsonCacheReparseKeepsBracketsWithCurrentSetting() throws Exception {
        boolean prevSplit = Settings.LYRICS_SPLIT_BACKGROUND.get();
        boolean prevPreserve = Settings.LYRICS_PRESERVE_BACKGROUND_BRACKETS.get();
        try {
            Settings.LYRICS_SPLIT_BACKGROUND.save(true);
            Settings.LYRICS_PRESERVE_BACKGROUND_BRACKETS.save(false);
            JSONArray syllabus = new JSONArray();
            for (String text : List.of("(", "oh", "yeah ", ")")) {
                syllabus.put(new JSONObject()
                        .put("time", 1000 + syllabus.length() * 200)
                        .put("duration", 200)
                        .put("text", text)
                        .put("isBackground", true));
            }
            Lyrics parsed = new LyricsPlusProvider().parseLyricsJson(new JSONObject()
                    .put("lyrics", new JSONArray().put(new JSONObject()
                            .put("time", 1000)
                            .put("duration", 800)
                            .put("syllabus", syllabus))));
            assertNotNull(parsed);
            assertEquals("oh yeah", parsed.lines().get(0).text());
            String source = LyricsMatch.cacheSourceFor(parsed);
            LyricsCache.put(track, source, parsed, null);
            Settings.LYRICS_PRESERVE_BACKGROUND_BRACKETS.save(true);
            LyricsCache.clearMemory();
            Lyrics result = LyricsCache.get(track, source, null);
            assertNotNull(result);
            assertEquals("(oh yeah)", result.lines().get(0).text());
        } finally {
            Settings.LYRICS_SPLIT_BACKGROUND.save(prevSplit);
            Settings.LYRICS_PRESERVE_BACKGROUND_BRACKETS.save(prevPreserve);
        }
    }

    @Test
    public void instrumentalAndNotFoundAreReadBackFromDisk() {
        LyricsCache.clear();
        LyricsCache.put(track, "Instrumental", Lyrics.INSTRUMENTAL, "video");
        LyricsCache.put(track, "NotFound", Lyrics.NOT_FOUND, "video");
        // Clearing any bucket drops the entries in memory.
        LyricsCache.clear(LyricsCache.CacheBucket.TRANSLATION);

        assertSame(Lyrics.INSTRUMENTAL, LyricsCache.get(track, "Instrumental", "video"));
        assertSame(Lyrics.NOT_FOUND, LyricsCache.get(track, "NotFound", "video"));
        assertNull(LyricsCache.get(track, "Instrumental", "different"));
        assertEquals(0, LyricsCache.stats().lyrics().items());
    }

    @Test
    public void spicyLyricsCacheHitsWithProviderId() {
        Lyrics base = LyricsFixtures.synced(new LyricsLine(0, "hello"));
        Lyrics spicy = new Lyrics(base.lines(), "Spicy Lyrics (via Apple Music)", true,
                null, null, null, null, null, null, null);
        LyricsCache.put(track, LyricsMatch.cacheSourceFor(spicy), spicy, null);
        Lyrics result = LyricsCache.get(track, "SpicyLyrics", null);
        assertNotNull(result);
        assertEquals(1, result.lines().size());
        assertEquals("hello", result.lines().get(0).text());
    }

    @Test
    public void writersAndCreditsSurviveTheCache() {
        Lyrics lyrics = new Lyrics(List.of(new LyricsLine(0, "hello")), "TestProvider", true,
                null, null, null, List.of("John Doe"), List.of("Uploaded by Jane"),
                null, null, null, null, null);
        LyricsCache.put(track, "TestProvider", lyrics, null);
        Lyrics result = LyricsCache.get(track, "TestProvider", null);
        assertNotNull(result);
        assertEquals(List.of("John Doe"), result.songwriters());
        assertEquals(List.of("Uploaded by Jane"), result.credits());
    }

    @Test
    public void agentNamesSurviveTheCacheOnNonTtml() {
        // Non-TTML (LRC) is rebuilt from disk; agentNames must not be dropped, or agent
        // tags (which need agentNames[agentId]) disappear after a reload.
        LyricsLine line = new LyricsLine(0, 1000, "hello", List.of(), "v1", true, false, null);
        Map<String, String> agentNames = Map.of("v1", "Addison Rae", "v2", "Singer Two");
        Lyrics lyrics = new Lyrics(List.of(line), "TestProvider", true,
                null, null, null, null, null, null, null, null, null, agentNames);
        LyricsCache.put(track, "TestProvider", lyrics, null);
        Lyrics result = LyricsCache.get(track, "TestProvider", null);
        assertNotNull(result);
        assertEquals(agentNames, result.agentNames());
        assertEquals("v1", result.lines().get(0).agentId());
    }

    @Test
    public void getWithVideoIdMatches() {
        Lyrics lyrics = LyricsFixtures.synced(new LyricsLine(0, "hello"));
        LyricsCache.put(track, "TestProvider", lyrics, "video123");
        Lyrics result = LyricsCache.get(track, "TestProvider", "video123");
        assertNotNull(result);
    }

    @Test
    public void getWithDifferentVideoIdReturnsNull() {
        Lyrics lyrics = LyricsFixtures.synced(new LyricsLine(0, "hello"));
        LyricsCache.put(track, "TestProvider", lyrics, "video123");
        Lyrics result = LyricsCache.get(track, "TestProvider", "different");
        assertNull(result);
    }

    @Test
    public void getWithEmptyVideoIdReturnsAny() {
        Lyrics lyrics = LyricsFixtures.synced(new LyricsLine(0, "hello"));
        LyricsCache.put(track, "TestProvider", lyrics, null);
        Lyrics result = LyricsCache.get(track, "TestProvider", "anyVideo");
        assertNotNull(result);
    }

    // -- translation cache --

    @Test
    public void translationPutThenGetRoundTrip() {
        List<String> sourceLines = List.of("line 1", "line 2");
        List<String> translation = List.of("translated line 1", "translated line 2");
        LyricsCache.putTranslation(track, "TestProvider", "en", sourceLines, translation);
        List<String> result = LyricsCache.getTranslation(track, "TestProvider", "en", sourceLines);
        assertNotNull(result);
        assertEquals(translation, result);
    }

    @Test
    public void translationGetReturnsNullWhenMissing() {
        assertNull(LyricsCache.getTranslation(track, "TestProvider", "en", List.of("line 1")));
    }

    // -- section AI cache --

    @Test
    public void sectionAIPutThenGetRoundTrip() {
        List<String> sourceLines = List.of("line1", "line2", "line3");
        List<String> sections = Arrays.asList("Verse", null, "Chorus");
        LyricsCache.putSectionAI(track, "TestProvider", sourceLines, sections);
        List<String> result = LyricsCache.getSectionAI(track, "TestProvider", sourceLines);
        assertNotNull(result);
        // null elements become the string "null" when written to the file cache.
        assertEquals(3, result.size());
        assertEquals("Verse", result.get(0));
        assertEquals("Chorus", result.get(2));
    }

    @Test
    public void sectionAIGetReturnsNullWhenMissing() {
        assertNull(LyricsCache.getSectionAI(track, "TestProvider", List.of("line1")));
    }

    // -- romanization cache --

    @Test
    public void romanizationPutThenGetRoundTrip() {
        List<String> sourceLines = List.of("original line");
        List<LyricsLine> romanization = List.of(
                new LyricsLine(0, "romanized line"));
        LyricsCache.putRomanization(track, "TestProvider", sourceLines, romanization);
        List<LyricsLine> result = LyricsCache.getRomanization(track, "TestProvider", sourceLines);
        assertNotNull(result);
        assertEquals(1, result.size());
    }

    @Test
    public void romanizationGetReturnsNullWhenMissing() {
        assertNull(LyricsCache.getRomanization(track, "TestProvider", List.of("line 1")));
    }

    @Test
    public void translationPutSanitizesEmbeddedNewlines() {
        List<String> sourceLines = List.of("first", "second");
        List<String> translation = List.of("first line\nwrapped", "second line\r\nwrapped");
        LyricsCache.putTranslation(track, "TestProvider", "en", sourceLines, translation);
        List<String> result = LyricsCache.getTranslation(track, "TestProvider", "en", sourceLines);
        assertNotNull(result);
        assertEquals(2, result.size());
        assertEquals("first line wrapped", result.get(0));
        assertEquals("second line wrapped", result.get(1));
    }

    @Test
    public void wordRomanizationPutThenGetRoundTrip() {
        List<Word> origWords = List.of(
                new Word(100, 300, "君", null, false, null),
                new Word(300, 600, "と", null, true, null)
        );
        LyricsLine origLine = new LyricsLine(100, 600, "君と", origWords, "v1", false, false, "Verse");
        LyricsLine romLine = new LyricsLine(100, 600, "kimi to", List.of(
                new Word(100, 300, "君", "kimi", false, null),
                new Word(300, 600, "と", "to", true, null)
        ), "v1", false, false, "Verse");
        List<String> sourceLines = List.of("君と");

        LyricsCache.putWordRomanization(track, "TestProvider", sourceLines, List.of(romLine));
        List<LyricsLine> restored = LyricsCache.getWordRomanization(
                track, "TestProvider", sourceLines, List.of(origLine));
        assertNotNull(restored);
        assertEquals(1, restored.size());
        assertEquals("kimi to", restored.get(0).text());
        assertEquals(2, restored.get(0).words().size());
        assertEquals("kimi", restored.get(0).words().get(0).romaji());
        assertEquals("to", restored.get(0).words().get(1).romaji());
        assertEquals(100, restored.get(0).words().get(0).startMs());
        assertEquals("v1", restored.get(0).agentId());
    }

    // -- preference cache --

    @Test
    public void preferenceGetReturnsNullWhenMissing() {
        assertNull(LyricsCache.getPreference("video123", track));
    }

    @Test
    public void deletePreferenceRemovesTheSavedChoice() {
        Lyrics lyrics = LyricsFixtures.synced(new LyricsLine(0, "hello"));
        LyricsCache.putPreference("vid1", track, null, null, lyrics, List.of(), "fp1", false);
        assertNotNull(LyricsCache.getPreference("vid1", track));
        LyricsCache.deletePreference("vid1", track);
        assertNull(LyricsCache.getPreference("vid1", track));
    }

    @Test
    public void preferenceSaysWhoChoseIt() {
        Lyrics lyrics = LyricsFixtures.synced(new LyricsLine(0, "hello"));
        LyricsCache.putPreference("vid1", track, null, null, lyrics, List.of("fp2"), "fp1", true);
        assertTrue(LyricsCache.getPreference("vid1", track).chosenByUser());
        LyricsCache.putPreference("vid1", track, null, null, lyrics, List.of("fp2"), "fp1", false);
        assertFalse(LyricsCache.getPreference("vid1", track).chosenByUser());
    }

    @Test
    public void olderPreferenceCountsAsChosen() throws IOException {
        Lyrics lyrics = LyricsFixtures.synced(new LyricsLine(0, "hello"));
        LyricsCache.putPreference("vid1", track, null, null, lyrics, List.of("fp2"), "fp1", false);
        removeChosenHeader();
        LyricsPreference preference = LyricsCache.getPreference("vid1", track);
        assertTrue(preference.chosenByUser());
        assertEquals("hello", preference.preferred().lines().get(0).text());

        // Even with nothing left in the queue: all that remained after a pick looks exactly
        // like this, and losing the pick to an automatic replacement cannot be undone.
        LyricsCache.putPreference("vid1", track, null, null, lyrics, List.of(), "fp1", true);
        removeChosenHeader();
        assertTrue(LyricsCache.getPreference("vid1", track).chosenByUser());
    }

    /** Makes the stored preferences look like the ones of earlier versions. */
    private static void removeChosenHeader() throws IOException {
        File[] files = LyricsDirectories.directory(LyricsDirectories.OFFLINE).listFiles();
        for (File file : files) {
            List<String> lines = new ArrayList<>(Files.readAllLines(file.toPath()));
            lines.removeIf(line -> line.startsWith("#chosen="));
            Files.write(file.toPath(), lines);
        }
    }

    // -- clear / size --

    @Test
    public void clearRemovesAllEntries() {
        Lyrics lyrics = LyricsFixtures.synced(new LyricsLine(0, "hello"));
        LyricsCache.put(track, "TestProvider", lyrics, null);
        assertTrue(LyricsCache.size() > 0);
        long removed = LyricsCache.clear();
        assertTrue(removed > 0);
        assertNull(LyricsCache.get(track, "TestProvider", null));
    }

    @Test
    public void sizeReturnsZeroWhenEmpty() {
        long initial = LyricsCache.size();
        // After clear, size should be 0 or close to it.
        LyricsCache.clear();
        assertEquals(0, LyricsCache.size());
    }

    @Test
    public void statsAndBucketClearSeparateLyricsTranslationAndTransliteration() {
        LyricsCache.clear();
        Lyrics lyrics = LyricsFixtures.synced(new LyricsLine(0, "hello"));
        LyricsCache.put(track, "TestProvider", lyrics, null);
        LyricsCache.putTranslation(track, "TestProvider", "en", List.of("hello"), List.of("halo"));
        LyricsCache.putRomanization(track, "TestProvider", List.of("hello"),
                List.of(new LyricsLine(0, "helo")));

        LyricsCache.CacheStats stats = LyricsCache.stats();
        assertEquals(1, stats.lyrics().items());
        assertEquals(1, stats.translation().items());
        assertEquals(1, stats.transliteration().items());
        assertEquals(3, stats.total().items());
        assertTrue(stats.lyrics().bytes() > 0);
        assertTrue(stats.translation().bytes() > 0);
        assertTrue(stats.transliteration().bytes() > 0);

        assertTrue(LyricsCache.clear(LyricsCache.CacheBucket.TRANSLATION) > 0);
        assertNull(LyricsCache.getTranslation(track, "TestProvider", "en", List.of("hello")));
        assertNotNull(LyricsCache.getRomanization(track, "TestProvider", List.of("hello")));
        assertNotNull(LyricsCache.get(track, "TestProvider", null));

        LyricsCache.CacheStats afterTransClear = LyricsCache.stats();
        assertEquals(1, afterTransClear.lyrics().items());
        assertEquals(0, afterTransClear.translation().items());
        assertEquals(1, afterTransClear.transliteration().items());
        assertEquals(2, afterTransClear.total().items());

        assertTrue(LyricsCache.clear(LyricsCache.CacheBucket.TRANSLITERATION) > 0);
        assertNull(LyricsCache.getRomanization(track, "TestProvider", List.of("hello")));
        assertNotNull(LyricsCache.get(track, "TestProvider", null));

        LyricsCache.CacheStats afterRomaClear = LyricsCache.stats();
        assertEquals(1, afterRomaClear.lyrics().items());
        assertEquals(0, afterRomaClear.transliteration().items());
        assertEquals(1, afterRomaClear.total().items());

        assertTrue(LyricsCache.clear(LyricsCache.CacheBucket.LYRICS) > 0);
        assertEquals(0, LyricsCache.stats().total().items());
    }

    @Test
    public void statsExcludesNotFoundAndDuplicatePreferences() {
        LyricsCache.clear();
        Lyrics lyrics = LyricsFixtures.synced(new LyricsLine(0, "hello"));
        LyricsCache.put(track, "MissingProvider", Lyrics.NOT_FOUND, "vid1");
        LyricsCache.putPreference("vid1", track, null, null, lyrics, List.of(), "fp1", false);

        LyricsCache.CacheStats stats = LyricsCache.stats();
        assertEquals(1, stats.lyrics().items());
    }

    @Test
    public void clearLyricsRemovesEmbeddedAndRawSidecars() {
        LyricsCache.clear();
        Lyrics lyrics = new Lyrics(
                List.of(new LyricsLine(0, "hello")),
                "TestProvider",
                true,
                List.of(new LyricsLine(0, "helo")),
                Map.of("en", List.of(new LyricsLine(0, "halo"))),
                null,
                null,
                "[00:00.00]hello",
                "lrc",
                null);
        LyricsCache.put(track, "TestProvider", lyrics, null);

        File dir = LyricsDirectories.directory(LyricsDirectories.OFFLINE);
        assertNotNull(dir);
        File[] files = dir.listFiles();
        assertNotNull(files);
        assertTrue(files.length >= 4);

        LyricsCache.clear(LyricsCache.CacheBucket.LYRICS);
        files = dir.listFiles();
        assertNotNull(files);
        assertEquals(0, files.length);
        assertEquals(0, LyricsCache.stats().total().items());
    }

    @Test
    public void clearTranslationRemovesTtmlRawButPreservesNonTtmlRaw() {
        LyricsCache.clear();
        Lyrics ttmlLyrics = new Lyrics(
                List.of(new LyricsLine(0, "hello")),
                "TtmlProvider",
                true,
                List.of(new LyricsLine(0, "helo")),
                Map.of("en", List.of(new LyricsLine(0, "halo"))),
                null,
                null,
                "<tt>raw</tt>",
                "ttml",
                null);
        Lyrics krcLyrics = new Lyrics(
                List.of(new LyricsLine(0, "world")),
                "KrcProvider",
                true,
                null,
                null,
                null,
                null,
                "[00:00.00]world",
                "krc",
                null);
        LyricsCache.put(track, "TtmlProvider", ttmlLyrics, null);
        LyricsCache.put(track, "KrcProvider", krcLyrics, null);
        LyricsCache.putTranslation(track, "TtmlProvider", "en", List.of("hello"), List.of("halo"));

        LyricsCache.clear(LyricsCache.CacheBucket.TRANSLATION);
        File dir = LyricsDirectories.directory(LyricsDirectories.OFFLINE);
        assertNotNull(dir);
        File[] files = dir.listFiles();
        assertNotNull(files);
        int remainingRawCount = 0;
        for (File file : files) {
            String name = file.getName();
            assertFalse("Unexpected translation file remained: " + name, name.contains(".trans."));
            if (name.endsWith(".raw")) {
                remainingRawCount++;
            }
        }
        assertEquals(1, remainingRawCount);
        assertEquals(0, LyricsCache.stats().translation().items());
    }

    @Test
    public void statsAndClearKeepAiSectionSeparateFromLyrics() {
        LyricsCache.clear();
        Lyrics lyrics = LyricsFixtures.synced(new LyricsLine(0, "hello"));
        LyricsCache.put(track, "TestProvider", lyrics, null);
        LyricsCache.putSectionAI(track, "TestProvider", List.of("hello"), List.of("Verse"));

        LyricsCache.CacheStats stats = LyricsCache.stats();
        assertEquals(1, stats.lyrics().items());
        assertEquals(1, stats.aiSection().items());
        assertTrue(stats.aiSection().bytes() > 0);
        assertEquals(2, stats.total().items());

        assertTrue(LyricsCache.clear(LyricsCache.CacheBucket.AI_SECTION) > 0);
        assertNull(LyricsCache.getSectionAI(track, "TestProvider", List.of("hello")));
        assertNotNull(LyricsCache.get(track, "TestProvider", null));

        LyricsCache.CacheStats after = LyricsCache.stats();
        assertEquals(0, after.aiSection().items());
        assertEquals(1, after.lyrics().items());
    }

    @Test
    public void offsetBucketJoinsTotalAndClearsIndependently() {
        LyricsCache.clear();
        Lyrics lyrics = LyricsFixtures.synced(new LyricsLine(0, "hello"));
        LyricsCache.put(track, "TestProvider", lyrics, null);
        TrackOffsetStore.put(track, 500);

        LyricsCache.CacheStats stats = LyricsCache.stats();
        assertEquals(1, stats.offset().items());
        assertEquals(2, stats.total().items());

        assertEquals(0, LyricsCache.clear(LyricsCache.CacheBucket.OFFSET));
        assertEquals(0, TrackOffsetStore.get(track));
        LyricsCache.CacheStats after = LyricsCache.stats();
        assertEquals(0, after.offset().items());
        assertEquals(1, after.total().items());
        assertNotNull(LyricsCache.get(track, "TestProvider", null));
    }

    @Test
    public void clearAllAlsoClearsSavedOffsets() {
        LyricsCache.clear();
        TrackOffsetStore.put(track, 500);
        assertEquals(1, LyricsCache.stats().offset().items());

        LyricsCache.clear();
        assertEquals(0, TrackOffsetStore.get(track));
        assertEquals(0, LyricsCache.stats().total().items());
    }
}
