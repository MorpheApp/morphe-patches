/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6700
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;

import java.util.List;

import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.requests.LyricsProvider;

public class DownloadLyricsSyncTest {

    @BeforeClass
    public static void setUpClass() {
        LyricsTestEnv.bootstrap();
    }

    @Test
    public void fetchResultRejectsMismatchedArtistAndTitle() {
        TrackInfo target = new TrackInfo("Coyote ga Naiteiru", "WHITE SCORPION", "", 251);
        Lyrics dummy = new Lyrics(
                List.of(new LyricsLine(1000L, "Silent and deadly")),
                "LrcRed", false, null, null, null, null, null, null, "lrc", null, null, null);

        LyricsProvider.FetchResult wrongSong = new LyricsProvider.FetchResult(
                dummy, "The White Scorpion", "IngrAlned", 180, null, false);
        assertFalse(wrongSong.isHighMatch(target));

        LyricsProvider.FetchResult rightSong = new LyricsProvider.FetchResult(
                dummy, "Coyote ga Naiteiru", "WHITE SCORPION", 251, null, false);
        assertTrue(rightSong.isHighMatch(target));

        LyricsProvider.FetchResult videoIdMatch = LyricsProvider.FetchResult.of(dummy);
        assertTrue(videoIdMatch.isHighMatch(target));
    }

    @Test
    public void missingLyricsSkipsPresentAndBlankIds() {
        List<String> ids = java.util.Arrays.asList("a", "b", "", null, "c", "b");
        assertEquals(List.of("a", "c"), DownloadLyricsSync.missingLyrics(ids, id -> "b".equals(id)));
        assertEquals(List.of("a", "b", "c"), DownloadLyricsSync.missingLyrics(
                List.of("a", "b", "c"), id -> false));
        assertEquals(List.of(), DownloadLyricsSync.missingLyrics(
                List.of("a"), id -> true));
    }

    @Test
    public void buildTrackInfoKeepsTitleAndArtistOrder() {
        TrackInfo info = DownloadLyricsSync.buildTrackInfo(
                "君の代わり - Kimino Kawari", "back number", 295);
        assertEquals("君の代わり - Kimino Kawari", info.title());
        assertEquals("back number", info.artist());
        assertEquals(295, info.durationSeconds());
    }
}
