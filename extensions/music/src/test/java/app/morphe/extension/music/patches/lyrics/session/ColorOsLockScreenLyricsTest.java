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

import app.morphe.extension.music.patches.lyrics.model.LyricsLine;

public class ColorOsLockScreenLyricsTest {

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
                ColorOsLockScreenLyrics.toLineLrc(lines));
    }

    @Test
    public void lineLrcEmptyWhenNothingSingable() {
        assertEquals("", ColorOsLockScreenLyrics.toLineLrc((List<LyricsLine>) null));
        assertEquals("", ColorOsLockScreenLyrics.toLineLrc(List.of()));
        assertEquals("", ColorOsLockScreenLyrics.toLineLrc(List.of(new LyricsLine(0, " "))));
    }

    @Test
    public void negativeTimestampsClampToZero() {
        assertEquals("[00:00.000]x\n", ColorOsLockScreenLyrics.toLineLrc(List.of(new LyricsLine(-500, "x"))));
    }

    @Test
    public void timestampFormatsMinutesSecondsMillis() {
        assertEquals("[00:00.000]", ColorOsLockScreenLyrics.timestamp(0));
        assertEquals("[00:00.999]", ColorOsLockScreenLyrics.timestamp(999));
        assertEquals("[00:01.000]", ColorOsLockScreenLyrics.timestamp(1000));
        assertEquals("[01:01.500]", ColorOsLockScreenLyrics.timestamp(61_500));
        assertEquals("[123:45.678]", ColorOsLockScreenLyrics.timestamp(7_425_678));
    }

    @Test
    public void payloadSizeIsCapped() {
        List<LyricsLine> lines = new ArrayList<>();
        String text = "x".repeat(200);
        for (int i = 0; i < 500; i++) {
            lines.add(new LyricsLine(i * 1000L, text));
        }
        String lrc = ColorOsLockScreenLyrics.toLineLrc(lines);
        assertTrue(lrc.length() <= 32_000);
        assertTrue(lrc.startsWith("[00:00.000]"));
        assertFalse(lrc.isEmpty());
    }

    @Test
    public void lyricInfoJsonIncludesLineTimedPayload() throws Exception {
        String json = ColorOsLockScreenLyrics.lyricInfoJson(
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
        String json = ColorOsLockScreenLyrics.lyricInfoJson("Song", "Artist", "", null, "com.pkg");
        JSONObject info = new JSONObject(json);
        assertFalse(info.has("lyric"));
        assertTrue(info.getBoolean("noLyric"));
        assertEquals(0, info.getInt("lyricType"));
    }

    @Test
    public void lyricInfoJsonIncludesTranslationTrack() throws Exception {
        String json = ColorOsLockScreenLyrics.lyricInfoJson(
                "Song", "Artist", "id123", "[00:01.000]x\n", "[00:01.000]y\n", "com.pkg");
        JSONObject info = new JSONObject(json);
        assertEquals("[00:01.000]x\n", info.getString("lyric"));
        assertEquals("[00:01.000]y\n", info.getString("translationLyric"));
        assertFalse(info.getBoolean("noLyric"));
    }

    @Test
    public void isOplusBrandMatchesOppoOnePlusRealme() {
        assertTrue(ColorOsLockScreenLyrics.isOplusBrand("OPPO", null));
        assertTrue(ColorOsLockScreenLyrics.isOplusBrand(null, "OnePlus"));
        assertTrue(ColorOsLockScreenLyrics.isOplusBrand("realme", ""));
        assertTrue(ColorOsLockScreenLyrics.isOplusBrand("Realme", null));
        assertFalse(ColorOsLockScreenLyrics.isOplusBrand("samsung", "Samsung"));
        assertFalse(ColorOsLockScreenLyrics.isOplusBrand(null, null));
        assertFalse(ColorOsLockScreenLyrics.isOplusBrand("", ""));
    }

    @Test
    public void isTabletWidthSplitsPhonesAndTablets() {
        assertFalse(ColorOsLockScreenLyrics.isTabletWidth(0));
        assertFalse(ColorOsLockScreenLyrics.isTabletWidth(599));
        assertTrue(ColorOsLockScreenLyrics.isTabletWidth(600));
        assertTrue(ColorOsLockScreenLyrics.isTabletWidth(840));
    }
}
