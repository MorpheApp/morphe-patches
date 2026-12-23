/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6931
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.model;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class MiniLyricsTimelineInstrumentalTest {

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
        List<LyricsLine> lines = new java.util.ArrayList<>();
        for (int i = 0; i < texts.length; i++) {
            lines.add(new LyricsLine(i * 1000L, i * 1000L + 500L, texts[i], List.of()));
        }
        return new Lyrics(lines, "Test", true, null, null, null, null, null, null, null);
    }

    @Test
    public void placeholderContentIsInstrumental() {
        assertTrue(MiniLyricsTimeline.isInstrumentalContent(Lyrics.INSTRUMENTAL));
        assertTrue(MiniLyricsTimeline.isInstrumentalContent(lyrics("此歌曲为没有填词的纯音乐")));
        assertTrue(MiniLyricsTimeline.isInstrumentalContent(lyrics("纯音乐，请欣赏")));
        assertTrue(MiniLyricsTimeline.isInstrumentalContent(lyrics("♪", "纯音乐，请欣赏", "")));
        assertTrue(MiniLyricsTimeline.isInstrumentalContent(
                lyrics("♪", "此歌曲为没有填词的纯音乐", "纯音乐，请欣赏", "♪♪")));
    }

    @Test
    public void noteAndBlankLinesAreNeutral() {
        assertFalse(MiniLyricsTimeline.isInstrumentalContent(lyrics("♪", "♪♪")));
        assertFalse(MiniLyricsTimeline.isInstrumentalContent(lyrics("", "🎵")));
        assertFalse(MiniLyricsTimeline.isInstrumentalContent(lyrics("", "")));
        assertFalse(MiniLyricsTimeline.isInstrumentalContent(lyrics()));
        assertFalse(MiniLyricsTimeline.isInstrumentalContent(null));
        assertFalse(MiniLyricsTimeline.isInstrumentalContent(Lyrics.NOT_FOUND));
    }

    @Test
    public void placeholderPlusVocalLyricsAreNotInstrumental() {
        assertFalse(MiniLyricsTimeline.isInstrumentalContent(
                lyrics("纯音乐，请欣赏", "Hello")));
        assertFalse(MiniLyricsTimeline.isInstrumentalContent(
                lyrics("♪", "此歌曲为没有填词的纯音乐", "Hello")));
    }
}
