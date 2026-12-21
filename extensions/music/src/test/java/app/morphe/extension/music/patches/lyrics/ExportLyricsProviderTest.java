/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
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

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.patches.lyrics.model.CreditInfo;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.model.Word;
import app.morphe.extension.music.patches.lyrics.storage.DownloadedLyricsStore;
import app.morphe.extension.shared.patches.ExportLyricsTags;

public class ExportLyricsProviderTest {

    @BeforeClass
    public static void setUp() {
        LyricsTestEnv.bootstrap();
    }

    @Test
    public void exportTagsCarryEveryDerivedState() {
        final List<Word> words = List.of(new Word(1234, 1567, "東京", "tokyo", false, "とうきょう"));
        final List<LyricsLine> lines = List.of(new LyricsLine(1234, 2001, "東京", words,
                "v2", true, false, "Verse 1"));
        final Lyrics lyrics = new Lyrics(lines, "TestProvider", true,
                null, null, null, null, List.of("Lyricist"), null, "lrc", null, null, null);

        final LyricsDisplayState state = new LyricsDisplayState();
        state.loaded(lyrics, "video1", new TrackInfo("Song", "Artist", "Album", 200), 0, null);
        state.setTranslation(List.of("Tokyo"), false, true, "model-1", lyrics, "en");
        state.setRomanization(List.of(new LyricsLine(0, 0, "Tōkyō", List.of())), false, false,
                null, false, null, false, "ja");
        state.formatting(true, true, 0);

        final ExportLyricsTags tags = ExportLyricsProvider.tagsFor(state.snapshot(),
                state.snapshot().exportLyrics());
        assertNotNull(tags);
        final String ttml = tags.ttml();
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

        final String lrc = tags.lrc();
        assertNotNull(lrc);
        assertTrue(lrc.contains("[00:01.234]"));
        assertFalse(lrc.contains("[Verse 1]"));
        assertTrue(lrc.contains("<00:01.234>東京"));
    }

    @Test
    public void wordLevelCapitalizeFollowsLineLevelRules() {
        final List<Word> words = List.of(
                new Word(1000, 1500, "hello", null, true, null),
                new Word(1500, 2000, "world", null, false, null));
        final Lyrics lyrics = new Lyrics(List.of(new LyricsLine(1000, 2000, "hello world", words,
                null, false, false, null)), "TestProvider", true,
                null, null, null, null, null, null, "lrc", null, null, null);

        final ExportLyricsTags tags = ExportLyricsProvider.tagsFor(null, lyrics,
                new CreditInfo(null, null), null, null, null, null,
                0, null, true, false, 0);
        assertNotNull(tags);
        assertNotNull(tags.lrc());
        assertTrue(tags.lrc().contains("<00:01.000>Hello "));
        assertNotNull(tags.ttml());
        assertTrue(tags.ttml().contains(">Hello</span>"));
        assertTrue(tags.ttml().contains(">world</span>"));
    }

    @Test
    public void savedSectionsAreAttachedOnExport() {
        final Lyrics lyrics = new Lyrics(List.of(
                new LyricsLine(1000, 2000, "line one", List.of()),
                new LyricsLine(2000, 3000, "line two", List.of())),
                "TestProvider", true, null, null, null, null, null, null, "lrc", null, null, null);
        final String videoId = "secExport001";
        DownloadedLyricsStore.save(videoId, lyrics);
        DownloadedLyricsStore.saveSections(videoId, List.of("Verse 1", "Chorus"));

        final Lyrics restored = ExportLyricsProvider.withSavedSections(videoId, lyrics);
        assertEquals("Verse 1", restored.lines().get(0).songPart());
        assertEquals("Chorus", restored.lines().get(1).songPart());
    }

    @Test
    public void fallbackTagsUseFrozenFormatting() {
        final Lyrics lyrics = new Lyrics(List.of(new LyricsLine(1234, 2001, "hello world", List.of())),
                "TestProvider", true, null, null, null, null, null, null, "lrc", null, null, null);
        final ExportLyricsTags tags = ExportLyricsProvider.tagsFor(null, lyrics,
                new CreditInfo(null, null), null, null, null, null,
                0, null, true, false, 0);
        assertNotNull(tags);
        assertNotNull(tags.lrc());
        assertTrue(tags.lrc().contains("[00:01.234]"));
        assertEquals("Hello world", tags.lrc().split("\n")[0].replaceAll("^\\[[^]]*\\]", ""));
    }
}
