/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4415
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.series;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

public class ResumePlannerTest {
    private static final String A = "aaaaaaaaaaa", B = "bbbbbbbbbbb", C = "ccccccccccc", D = "ddddddddddd";

    private static TrackerModels.Episode episode(int ordinal, String video, boolean available) {
        return new TrackerModels.Episode(ordinal, video, video, 600_000, available);
    }

    private static TrackerModels.Series series(boolean reverse, TrackerModels.Episode... episodes) {
        return series(reverse, "", -1, Set.of(), episodes);
    }

    private static TrackerModels.Series series(
            boolean reverse, String cursor, int ordinal, Set<String> hidden, TrackerModels.Episode... episodes) {
        return new TrackerModels.Series("PLseries", "Series", "epoch", 1, cursor, ordinal, 1, "", "complete", "",
                0, 0, List.of(episodes), Map.of(), false, 0, reverse, false, true, "", hidden);
    }

    @Test
    public void hiddenEpisodeIsSkippedAndNotMarkedWatched() {
        TrackerModels.Series s = series(false, A, 1, Set.of(A, B),
                episode(1, A, true), episode(2, B, true), episode(3, C, true));
        assertEquals(C, ResumePlanner.plan(s).videoId());
        assertEquals(1, s.playableCount());
        assertEquals(0, s.watchedCount());
        assertEquals(1, s.visibleEpisodes().size());
        assertEquals(2, s.hiddenEpisodes().size());
        assertFalse(s.progress(B).watched());
        assertEquals(C, ResumePlanner.adjacent(s, A, 1, false).videoId);
    }

    @Test
    public void hiddenRemovedCursorFallsBackToVisibleEpisode() {
        TrackerModels.Series s = series(false, A, -1, Set.of(A), episode(1, B, true), episode(2, C, true));
        assertEquals(B, ResumePlanner.plan(s).videoId());
    }

    @Test
    public void hiddenCursorKeepsItsPlace() {
        // Also if the hidden episode is unavailable, and in reverse order.
        for (boolean available : new boolean[]{true, false}) {
            TrackerModels.Episode[] episodes = {
                    episode(1, A, true), episode(2, B, true), episode(3, C, available), episode(4, D, true)};
            assertEquals(D, ResumePlanner.plan(series(false, C, 3, Set.of(C), episodes)).videoId());
            assertEquals(B, ResumePlanner.plan(series(true, C, 3, Set.of(C), episodes)).videoId());
        }
    }

    @Test
    public void nothingIsPlayableIfAllEpisodesAreHidden() {
        TrackerModels.Series s = series(false, A, 1, Set.of(A, B), episode(1, A, true), episode(2, B, true));
        assertEquals(ResumePlanner.Kind.NO_PLAYABLE, ResumePlanner.plan(s).kind());
        assertNull(ResumePlanner.adjacent(s, A, 1, false));
    }

    @Test
    public void hiddenEpisodeCanBeSkippedOrPlayed() {
        TrackerModels.Series s = series(false, "", -1, Set.of(B),
                episode(1, A, true), episode(2, B, true), episode(3, C, true), episode(4, D, true));
        assertTrue(ResumePlanner.isNext(s, A, C));
        assertTrue(ResumePlanner.isNext(s, A, B));
        assertTrue(ResumePlanner.isNext(s, B, C));
        assertFalse(ResumePlanner.isNext(s, A, D));
        assertFalse(ResumePlanner.isNext(s, B, D));
    }

    @Test
    public void nextEpisode() {
        TrackerModels.Series s = series(false, episode(1, A, true), episode(2, B, true), episode(3, C, true));
        assertTrue(ResumePlanner.isNext(s, A, B));
        assertTrue(ResumePlanner.isNext(s, B, C));
    }

    @Test
    public void earlierOrLaterEpisodeIsNotNext() {
        TrackerModels.Series s = series(false, episode(1, A, true), episode(2, B, true), episode(3, C, true));
        assertFalse(ResumePlanner.isNext(s, B, A));
        assertFalse(ResumePlanner.isNext(s, A, C));
        assertFalse(ResumePlanner.isNext(s, C, A));
    }

    @Test
    public void unavailableEpisodesAreSkipped() {
        TrackerModels.Series s = series(false, episode(1, A, true), episode(2, B, false), episode(3, C, true));
        assertTrue(ResumePlanner.isNext(s, A, C));
        assertFalse(ResumePlanner.isNext(s, A, B));
    }

    @Test
    public void reverseOrder() {
        TrackerModels.Series s = series(true, episode(1, A, true), episode(2, B, true), episode(3, C, true));
        assertTrue(ResumePlanner.isNext(s, C, B));
        assertFalse(ResumePlanner.isNext(s, A, B));
    }

    @Test
    public void anyOccurrenceOfARepeatedEpisode() {
        TrackerModels.Series s = series(false,
                episode(1, A, true), episode(2, B, true), episode(3, C, true), episode(4, A, true), episode(5, D, true));
        assertTrue(ResumePlanner.isNext(s, A, B));
        assertTrue(ResumePlanner.isNext(s, A, D));
        assertFalse(ResumePlanner.isNext(s, A, C));
    }
}
