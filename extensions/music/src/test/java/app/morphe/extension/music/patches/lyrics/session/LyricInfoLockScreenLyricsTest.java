/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6158
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.session;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.music.patches.lyrics.LyricsPresentation;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;

public class LyricInfoLockScreenLyricsTest {

    private static final LyricsPresentation.RenderState RENDER_STATE =
            new LyricsPresentation.RenderState("NONE", false, false, false, null, null);

    @Test
    public void lineLrcFormatsTimestampsAndSkipsNoise() {
        List<LyricsLine> lines = List.of(
                new LyricsLine(1500, "Hello world"),
                new LyricsLine(2000, 3000, "background", java.util.List.<app.morphe.extension.music.patches.lyrics.model.Word>of(), null, false, true, null),
                new LyricsLine(LyricsLine.NO_TIME, "untimed"),
                new LyricsLine(5000, "   "),
                new LyricsLine(65_000, "Second\nline"),
                new LyricsLine(120_250, "A\r\nB"));
        assertEquals("[00:01.500]Hello world\n[01:05.000]Second line\n[02:00.250]A B\n",
                LyricInfoLockScreenLyrics.toLineLrc(lines));
    }

    @Test
    public void lineLrcEmptyWhenNothingSingable() {
        assertEquals("", LyricInfoLockScreenLyrics.toLineLrc((List<LyricsLine>) null));
        assertEquals("", LyricInfoLockScreenLyrics.toLineLrc(List.of()));
        assertEquals("", LyricInfoLockScreenLyrics.toLineLrc(List.of(new LyricsLine(0, " "))));
    }

    @Test
    public void negativeTimestampsClampToZero() {
        assertEquals("[00:00.000]x\n", LyricInfoLockScreenLyrics.toLineLrc(List.of(new LyricsLine(-500, "x"))));
    }

    @Test
    public void timestampFormatsMinutesSecondsMillis() {
        assertEquals("[00:00.000]", LyricInfoLockScreenLyrics.timestamp(0));
        assertEquals("[00:00.999]", LyricInfoLockScreenLyrics.timestamp(999));
        assertEquals("[00:01.000]", LyricInfoLockScreenLyrics.timestamp(1000));
        assertEquals("[01:01.500]", LyricInfoLockScreenLyrics.timestamp(61_500));
        assertEquals("[123:45.678]", LyricInfoLockScreenLyrics.timestamp(7_425_678));
    }

    @Test
    public void lineLrcAppliesTimeMapperToEveryLine() {
        List<LyricsLine> lines = List.of(new LyricsLine(1000, "a"), new LyricsLine(5000, "b"));
        String lrc = LyricInfoLockScreenLyrics.toLineLrcWithSecondary(
                lines, RENDER_STATE, timeMs -> timeMs + 500).lyric();
        assertEquals("[00:01.500]a\n[00:05.500]b\n", lrc);
    }

    @Test
    public void lineLrcTimeMapperClampsNegativeToZero() {
        String lrc = LyricInfoLockScreenLyrics.toLineLrcWithSecondary(
                List.of(new LyricsLine(100, "x")), RENDER_STATE, timeMs -> timeMs - 500).lyric();
        assertEquals("[00:00.000]x\n", lrc);
    }

    @Test
    public void payloadSizeIsCapped() {
        List<LyricsLine> lines = new ArrayList<>();
        String text = "x".repeat(200);
        for (int i = 0; i < 500; i++) {
            lines.add(new LyricsLine(i * 1000L, text));
        }
        String lrc = LyricInfoLockScreenLyrics.toLineLrc(lines);
        assertTrue(lrc.length() <= 32_000);
        assertTrue(lrc.startsWith("[00:00.000]"));
        assertFalse(lrc.isEmpty());
    }

    @Test
    public void lyricInfoJsonIncludesLineTimedPayload() throws Exception {
        String json = LyricInfoLockScreenLyrics.lyricInfoJson(
                "Song", "Artist", "id123", "[00:01.000]x\n", "com.pkg");
        JSONObject info = new JSONObject(json);
        assertEquals("Song", info.getString("songName"));
        assertEquals("Artist", info.getString("artist"));
        assertEquals("id123", info.getString("songId"));
        assertEquals(0, info.getInt("lyricType"));
        assertEquals("[00:01.000]x\n", info.getString("lyric"));
        assertFalse(info.getBoolean("noLyric"));
        assertEquals("com.pkg", info.getString("provider"));
    }

    @Test
    public void lyricInfoJsonMarksNoLyric() throws Exception {
        String json = LyricInfoLockScreenLyrics.lyricInfoJson("Song", "Artist", "", null, "com.pkg");
        JSONObject info = new JSONObject(json);
        assertFalse(info.has("lyric"));
        assertTrue(info.getBoolean("noLyric"));
        assertEquals(0, info.getInt("lyricType"));
    }

    @Test
    public void lyricInfoJsonIncludesTranslationTrack() throws Exception {
        String json = LyricInfoLockScreenLyrics.lyricInfoJson(
                "Song", "Artist", "id123", "[00:01.000]x\n", "[00:01.000]y\n", "com.pkg");
        JSONObject info = new JSONObject(json);
        assertEquals("[00:01.000]x\n", info.getString("lyric"));
        assertEquals("[00:01.000]y\n", info.getString("translationLyric"));
        assertFalse(info.getBoolean("noLyric"));
    }
}
