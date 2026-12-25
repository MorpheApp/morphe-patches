/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6931
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.model;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;

public class MiniLyricsTimelineInstrumentalTest {

    private static final TrackInfo TRACK = new TrackInfo("Song", "Artist", "", 180);

    @BeforeClass
    public static void setUpClass() {
        // The credit line filter reads the settings.
        LyricsTestEnv.bootstrap();
    }

    @Test
    public void instrumentalTitlesMatch() {
        assertTrue(MiniLyricsTimeline.isInstrumentalTitle("Song (Instrumental)"));
        assertTrue(MiniLyricsTimeline.isInstrumentalTitle("Song [Instrumental]"));
        assertTrue(MiniLyricsTimeline.isInstrumentalTitle("Song - Instrumental"));
        assertTrue(MiniLyricsTimeline.isInstrumentalTitle("Song – Instrumental Version"));
        assertTrue(MiniLyricsTimeline.isInstrumentalTitle("Song (Instrumental Version)"));
        assertTrue(MiniLyricsTimeline.isInstrumentalTitle("Instrumental"));
        assertTrue(MiniLyricsTimeline.isInstrumentalTitle("song (instrumental)"));
    }

    @Test
    public void vocalTitlesDoNotMatch() {
        assertFalse(MiniLyricsTimeline.isInstrumentalTitle("Instrumental Dreams"));
        assertFalse(MiniLyricsTimeline.isInstrumentalTitle("My Instrumental Song"));
        assertFalse(MiniLyricsTimeline.isInstrumentalTitle("Song (Live)"));
        assertFalse(MiniLyricsTimeline.isInstrumentalTitle("Song Instrumental"));
        assertFalse(MiniLyricsTimeline.isInstrumentalTitle(""));
        assertFalse(MiniLyricsTimeline.isInstrumentalTitle(null));
    }

    private static Lyrics lyrics(String... texts) {
        List<LyricsLine> lines = new ArrayList<>();
        for (int i = 0; i < texts.length; i++) {
            lines.add(new LyricsLine(i * 1000L, i * 1000L + 500L, texts[i], List.of()));
        }
        return new Lyrics(lines, "Test", true, null, null, null, null, null, null, null);
    }

    private static boolean isInstrumental(Lyrics lyrics) {
        return MiniLyricsTimeline.isInstrumentalContent(lyrics, TRACK);
    }

    @Test
    public void placeholderContentIsInstrumental() {
        assertTrue(isInstrumental(Lyrics.INSTRUMENTAL));
        assertTrue(isInstrumental(lyrics("此歌曲为没有填词的纯音乐")));
        assertTrue(isInstrumental(lyrics("纯音乐，请欣赏")));
        assertTrue(isInstrumental(lyrics("♪", "纯音乐，请欣赏", "")));
        assertTrue(isInstrumental(
                lyrics("♪", "此歌曲为没有填词的纯音乐", "纯音乐，请欣赏", "♪♪")));
    }

    @Test
    public void noteAndBlankLinesAreNeutral() {
        assertFalse(isInstrumental(lyrics("♪", "♪♪")));
        assertFalse(isInstrumental(lyrics("", "🎵")));
        assertFalse(isInstrumental(lyrics("", "")));
        assertFalse(isInstrumental(lyrics()));
        assertFalse(isInstrumental(null));
        assertFalse(isInstrumental(Lyrics.NOT_FOUND));
    }

    @Test
    public void placeholderPlusVocalLyricsAreNotInstrumental() {
        assertFalse(isInstrumental(
                lyrics("纯音乐，请欣赏", "Hello")));
        assertFalse(isInstrumental(
                lyrics("♪", "此歌曲为没有填词的纯音乐", "Hello")));
    }

    @Test
    public void creditLinesOfThePlaceholderAreIgnored() {
        assertTrue(isInstrumental(lyrics("Song - Artist", "作曲：Artist", "纯音乐，请欣赏")));
        assertFalse(isInstrumental(lyrics("Song - Artist", "作曲：Artist")));
    }

    @Test
    public void lineWithOnlyTheWordInstrumentalIsAPlaceholder() {
        assertTrue(isInstrumental(lyrics("[Instrumental]")));
        assertTrue(isInstrumental(lyrics("♪ Instrumental ♪")));
        assertFalse(isInstrumental(lyrics("Hello", "[Instrumental]", "World")));
        assertFalse(isInstrumental(lyrics("Instrumental dreams")));
    }
}
