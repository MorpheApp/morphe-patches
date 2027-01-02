/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6790
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;

import java.util.List;

import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.LyricsTextFormatter;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.model.Word;
import app.morphe.extension.music.patches.lyrics.parsers.LyricsFileFormat;
import app.morphe.extension.music.patches.lyrics.storage.DownloadedLyricsStore;
import app.morphe.extension.shared.patches.ExportLyricsTags;

public class ExportLyricsProviderTest {

    private static final LyricsFileFormat FORMATTED = new LyricsFileFormat(
            0, null, true, true, LyricsTextFormatter.HAN_NONE);

    @BeforeClass
    public static void setUp() {
        LyricsTestEnv.bootstrap();
    }

    @Test
    public void exportTagsCarryEveryDerivedState() {
        List<Word> words = List.of(new Word(1234, 1567, "東京", "tokyo", false, "とうきょう"));
        List<LyricsLine> lines = List.of(new LyricsLine(1234, 2001, "東京", words,
                "v2", true, false, "Verse 1"));
        Lyrics lyrics = new Lyrics(lines, "TestProvider", true,
                null, null, null, null, List.of("Lyricist"), null, "lrc", null, null, null);

        LyricsDisplayState state = new LyricsDisplayState();
        state.loaded(lyrics, lyrics);
        state.setTranslation(List.of("Tokyo"), false, true, "model-1", lyrics, "en");
        state.setRomanization(List.of(new LyricsLine(0, 0, "Tōkyō", List.of())), false, false,
                null, false, null, false, "ja");

        ExportLyricsTags tags = ExportLyricsProvider.playingSongTags(lyrics,
                new TrackInfo("Song", "Artist", "Album", 200), state.snapshot(), FORMATTED);
        assertNotNull(tags);
        String ttml = tags.ttml();
        assertNotNull(ttml);
        assertTrue(ttml.contains("<iTunesMetadata>"));
        assertTrue(ttml.contains("ttm:role=\"x-translation\""));
        assertTrue(ttml.contains("Tokyo"));
        assertTrue(ttml.contains("ttm:role=\"x-roman\""));
        assertTrue(ttml.contains("Tōkyō"));
        assertTrue(ttml.contains("tts:ruby=\"container\""));
        assertTrue(ttml.contains("itunes:songPart=\"Verse 1\""));
        assertTrue(ttml.contains("ttm:agent=\"v2\""));
        assertTrue(ttml.contains("morphe:translator"));
        assertTrue(ttml.contains("AI:model-1"));
        assertTrue(ttml.contains("Lyricist"));
        assertTrue(ttml.contains("begin=\"00:01.234\""));

        String lrc = tags.lrc();
        assertNotNull(lrc);
        assertTrue(lrc.contains("[00:01.234]"));
        assertFalse(lrc.contains("[Verse 1]"));
        assertTrue(lrc.contains("<00:01.234>東京"));
    }

    @Test
    public void wordLevelCapitalizeFollowsLineLevelRules() {
        List<Word> words = List.of(
                new Word(1000, 1500, "hello", null, true, null),
                new Word(1500, 2000, "world", null, false, null));
        Lyrics lyrics = new Lyrics(List.of(new LyricsLine(1000, 2000, "hello world", words,
                null, false, false, null)), "TestProvider", true,
                null, null, null, null, null, null, "lrc", null, null, null);

        ExportLyricsTags tags = ExportLyricsProvider.playingSongTags(
                lyrics, null, new LyricsDisplayState().snapshot(), FORMATTED);
        assertNotNull(tags);
        assertNotNull(tags.lrc());
        assertTrue(tags.lrc().contains("<00:01.000>Hello "));
        assertNotNull(tags.ttml());
        assertTrue(tags.ttml().contains(">Hello</span>"));
        assertTrue(tags.ttml().contains(">world</span>"));
    }

    @Test
    public void exportedTagsCarryTheBackgroundBracketsOfTheModel() {
        Lyrics kept = new Lyrics(List.of(
                new LyricsLine(1000, 2000, "hello world", List.of()),
                new LyricsLine(2000, 3000, "(oh yeah)", List.of(), null, false, true, null)),
                "TestProvider", true, null, null, null, null, null, null, "lrc", null, null, null);
        ExportLyricsTags keptTags = ExportLyricsProvider.playingSongTags(
                kept, null, new LyricsDisplayState().snapshot(), LyricsFileFormat.UNCHANGED);
        assertNotNull(keptTags);
        assertNotNull(keptTags.ttml());
        assertTrue(keptTags.ttml().contains("x-bg"));
        assertTrue(keptTags.ttml().contains("(oh yeah)"));
        assertNotNull(keptTags.lrc());
        assertTrue(keptTags.lrc().contains("(oh yeah)"));

        Lyrics stripped = new Lyrics(List.of(
                new LyricsLine(1000, 2000, "hello world", List.of()),
                new LyricsLine(2000, 3000, "oh yeah", List.of(), null, false, true, null)),
                "TestProvider", true, null, null, null, null, null, null, "lrc", null, null, null);
        ExportLyricsTags strippedTags = ExportLyricsProvider.playingSongTags(
                stripped, null, new LyricsDisplayState().snapshot(), LyricsFileFormat.UNCHANGED);
        assertNotNull(strippedTags);
        assertNotNull(strippedTags.ttml());
        assertFalse(strippedTags.ttml().contains("(oh yeah)"));

        // The formatted export capitalizes inside the brackets, like the panel shows.
        ExportLyricsTags formattedTags = ExportLyricsProvider.playingSongTags(
                kept, null, new LyricsDisplayState().snapshot(), FORMATTED);
        assertNotNull(formattedTags);
        assertNotNull(formattedTags.ttml());
        assertTrue(formattedTags.ttml().contains("(Oh yeah)"));
        assertNotNull(formattedTags.lrc());
        assertTrue(formattedTags.lrc().contains("(Oh yeah)"));
    }

    @Test
    public void savedSectionsAreAttachedOnExport() {
        Lyrics lyrics = new Lyrics(List.of(
                new LyricsLine(1000, 2000, "line one", List.of()),
                new LyricsLine(2000, 3000, "line two", List.of())),
                "TestProvider", true, null, null, null, null, null, null, "lrc", null, null, null);
        String videoId = "secExport001";
        DownloadedLyricsStore.save(videoId, lyrics);
        DownloadedLyricsStore.saveSections(videoId, List.of("Verse 1", "Chorus"));

        ExportLyricsTags tags = ExportLyricsProvider.savedSongTags(videoId);
        assertNotNull(tags);
        assertTrue(tags.ttml().contains("itunes:songPart=\"Verse 1\""));
        assertTrue(tags.ttml().contains("itunes:songPart=\"Chorus\""));
    }

    @Test
    public void fallbackTagsUseFrozenFormatting() {
        Lyrics lyrics = new Lyrics(List.of(new LyricsLine(1234, 2001, "hello world", List.of())),
                "TestProvider", true, null, null, null, null, null, null, "lrc", null, null, null);
        ExportLyricsTags tags = ExportLyricsProvider.playingSongTags(
                lyrics, null, new LyricsDisplayState().snapshot(), FORMATTED);
        assertNotNull(tags);
        assertNotNull(tags.lrc());
        assertTrue(tags.lrc().contains("[00:01.234]"));
        assertEquals("Hello world", tags.lrc().split("\n")[0].replaceAll("^\\[[^]]*\\]", ""));
    }

    @Test
    public void savedTranslationAndRomanizationAreExportedOnceWithTheirSource() {
        Lyrics lyrics = new Lyrics(List.of(new LyricsLine(1000, 2000, "東京", List.of())),
                "TestProvider", true, null, null, null, null, null, null, "lrc", null, null, null);
        String videoId = "secExport002";
        DownloadedLyricsStore.save(videoId, lyrics);
        DownloadedLyricsStore.saveDerivedTranslation(videoId, lyrics, "en", List.of("Capital"),
                true, false, null);
        DownloadedLyricsStore.saveDerivedRomanization(videoId, lyrics,
                new DownloadedLyricsStore.DerivedRomanization(
                        List.of(new LyricsLine(1000, 2000, "toukyou", List.of())), "ja",
                        false, false, true, false, "model-1", null));

        ExportLyricsTags tags = ExportLyricsProvider.savedSongTags(videoId);
        assertNotNull(tags);
        String body = tags.ttml().substring(tags.ttml().indexOf("<body>"));
        assertEquals(2, body.split("Capital", -1).length);
        assertEquals(2, body.split("toukyou", -1).length);
        assertTrue(tags.ttml().contains("<morphe:translator>Google</morphe:translator>"));
        assertTrue(tags.ttml().contains("<morphe:romanizer>AI:model-1</morphe:romanizer>"));
    }

    @Test
    public void stateOfOtherLyricsIsNotExported() {
        Lyrics lyrics = new Lyrics(List.of(new LyricsLine(1000, 2000, "line one", List.of())),
                "TestProvider", true, null, null, null, null, null, null, "lrc", null, null, null);
        Lyrics other = lyrics.withLines(List.of(new LyricsLine(1000, 2000, "other", List.of())));
        LyricsDisplayState state = new LyricsDisplayState();
        state.loaded(other, other);
        state.setTranslation(List.of("translated"), true, false, null, other, "en");

        ExportLyricsTags tags = ExportLyricsProvider.playingSongTags(
                lyrics, null, state.snapshot(), LyricsFileFormat.UNCHANGED);
        assertNotNull(tags);
        assertTrue(tags.ttml().contains("line one"));
        assertFalse(tags.ttml().contains("translated"));
    }

    @Test
    public void splitBackgroundLinesOfThePanelAreExported() {
        Lyrics lyrics = new Lyrics(List.of(new LyricsLine(1000, 2000, "main (back)", List.of())),
                "TestProvider", true, null, null, null, null, null, null, "lrc", null, null, null);
        Lyrics split = lyrics.withLines(List.of(new LyricsLine(1000, 2000, "main", List.of()),
                new LyricsLine(1000, 2000, "back", List.of(), null, false, true, null)));
        LyricsDisplayState state = new LyricsDisplayState();
        state.loaded(lyrics, split);
        state.setTranslation(List.of("translated", ""), true, false, null, split, "en");

        ExportLyricsTags tags = ExportLyricsProvider.playingSongTags(
                lyrics, null, state.snapshot(), LyricsFileFormat.UNCHANGED);
        assertNotNull(tags);
        assertTrue(tags.ttml().contains("translated"));
        assertTrue(tags.ttml().contains("ttm:role=\"x-bg\""));
    }
}
