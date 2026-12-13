/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5076
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SeekStateTest {

    @Test
    public void tappedLineOwnsPositionUntilPlayerReachesIt() {
        SeekState state = new SeekState();
        state.requestTappedSeek(30_000L, 1_000L, 7);
        assertTrue(state.hasPendingSeek());
        assertEquals(7, state.pendingSeekMainIndex());
        assertEquals(30_000L, state.livePosition());

        assertEquals(30_000L, state.resolvePosition(29_000L, 1_100L, false, false));
        assertEquals(7, state.pendingSeekMainIndex());

        assertEquals(30_100L, state.resolvePosition(30_100L, 1_200L, false, false));
        assertFalse(state.hasPendingSeek());
        assertEquals(-1, state.pendingSeekMainIndex());
    }

    @Test
    public void tappedLineWaitTimesOutWhenPlayerNeverArrives() {
        SeekState state = new SeekState();
        state.requestTappedSeek(30_000L, 1_000L, 3);
        assertEquals(1_000L, state.resolvePosition(1_000L, 3_000L, false, false));
        assertFalse(state.hasPendingSeek());
    }

    @Test
    public void coarseSeekFlagIsConsumedOnce() {
        SeekState state = new SeekState();
        state.markSeekPending();
        assertTrue(state.consumeSeekPending());
        assertFalse(state.isSeekPending());
        assertFalse(state.consumeSeekPending());
    }

    @Test
    public void jumpPredicatesKeepTheirOriginalThresholds() {
        assertFalse(SeekState.isInitialJump(0L, 0L));
        assertTrue(SeekState.isInitialJump(0L, 1L));
        assertTrue(SeekState.isBackwardJump(10_000L, 9_000L));
        assertTrue(SeekState.isBackwardJump(10_000L, 100L));
        assertFalse(SeekState.isBackwardJump(10_000L, 9_800L));
        assertTrue(SeekState.isForceJump(10_000L, 11_100L));
        assertFalse(SeekState.isForceJump(10_000L, 10_900L));
        assertTrue(SeekState.crossedForwardJump(10_000L, 9_100L));
        assertFalse(SeekState.crossedForwardJump(10_000L, 8_900L));
    }

    @Test
    public void resetClearsEverything() {
        SeekState state = new SeekState();
        state.requestTappedSeek(30_000L, 1_000L, 7);
        state.reset();
        assertFalse(state.hasPendingSeek());
        assertFalse(state.isSeekPending());
        assertEquals(0L, state.livePosition());
        assertEquals(-1, state.pendingSeekMainIndex());
        assertEquals(-1, state.pinnedTappedMainIndex(30_000L, false));
    }

    @Test
    public void tappedLineStaysPinnedWhilePausedThenClearsOnPlayOrScrub() {
        SeekState state = new SeekState();
        state.requestTappedSeek(30_000L, 1_000L, 7);
        assertEquals(7, state.pinnedTappedMainIndex(29_000L, false));

        // Settle while paused near the target: pinned index remains available.
        assertEquals(29_900L, state.resolvePosition(29_900L, 1_200L, false, false));
        assertFalse(state.hasPendingSeek());
        assertEquals(7, state.pinnedTappedMainIndex(29_900L, false));

        // External paused scrub far from target clears the pin.
        assertEquals(-1, state.pinnedTappedMainIndex(32_000L, false));

        // Re-pin, settle while paused, then resume playback: pin clears on play.
        state.requestTappedSeek(40_000L, 2_000L, 9);
        assertEquals(40_000L, state.resolvePosition(40_000L, 2_200L, false, false));
        assertEquals(9, state.pinnedTappedMainIndex(40_000L, false));
        assertEquals(-1, state.pinnedTappedMainIndex(40_050L, true));
    }

    @Test
    public void playingTapSeekHoldsTargetUntilPlayerCrossesStartMs() {
        SeekState state = new SeekState();
        state.requestTappedSeek(30_000L, 1_000L, 8);

        // Player seek lands 150ms early while playing: hold at target so preceding line never flashes back on.
        assertEquals(30_000L, state.resolveDrawPosition(29_850L, 1_200L, true, false));
        assertEquals(30_000L, state.resolvePosition(29_850L, 1_200L, true, false));
        assertTrue(state.hasPendingSeek());
        assertEquals(8, state.pinnedTappedMainIndex(30_000L, true));

        // Once playback crosses targetStartMs, pending releases and pin clears.
        assertEquals(30_020L, state.resolvePosition(30_020L, 1_360L, true, false));
        assertFalse(state.hasPendingSeek());
        assertEquals(-1, state.pinnedTappedMainIndex(30_020L, true));
    }

    @Test
    public void tappedSeekGenerationIncrementsAcrossRepeatTapsOnSameLine() {
        SeekState state = new SeekState();
        int gen0 = state.tappedSeekGeneration();
        state.requestTappedSeek(50_000L, 1_000L, 4);
        int gen1 = state.tappedSeekGeneration();
        assertTrue(gen1 > gen0);

        // Repeat tap at the exact same timestamp must still bump generation.
        state.requestTappedSeek(50_000L, 1_250L, 4);
        int gen2 = state.tappedSeekGeneration();
        assertTrue(gen2 > gen1);

        // Timed-out seek still slightly before target stays pinned until entering target.
        assertEquals(49_850L, state.resolvePosition(49_850L, 3_000L, true, false));
        assertEquals(4, state.pinnedTappedMainIndex(49_850L, true));
    }

    @Test
    public void postTapSuppressRemainsActiveThroughOverlapWindowAfterSettle() {
        SeekState state = new SeekState();
        state.requestTappedSeek(20_000L, 1_000L, 8);

        // Settles once playing reaches >= 20_000 after 150ms, releasing pinned index.
        assertEquals(20_150L, state.resolvePosition(20_150L, 1_160L, true, false));
        assertEquals(-1, state.pinnedTappedMainIndex(20_150L, true));

        // Preceding overlap suppression stays active through [20_000, 20_350).
        assertEquals(8, state.postTapSuppressAfterIndex(20_150L));
        assertEquals(8, state.postTapSuppressAfterIndex(20_340L));

        // Clears cleanly once playback moves past the overlap window.
        assertEquals(-1, state.postTapSuppressAfterIndex(20_360L));
        assertEquals(-1, state.postTapSuppressAfterIndex(20_200L));
    }

    @Test
    public void playingTapSeekHoldsWhilePlaybackClockIsSettling() {
        SeekState state = new SeekState();
        state.requestTappedSeek(44_000L, 1_000L, 6);

        // Even past SEEK_SETTLE_MIN_MS (150ms), keep holding while PlaybackClock still awaits audio.
        assertEquals(44_000L, state.resolveDrawPosition(44_000L, 1_250L, true, true));
        assertEquals(44_000L, state.resolvePosition(44_000L, 1_250L, true, true));
        assertTrue(state.hasPendingSeek());

        // Once PlaybackClock confirms audio started, SeekState releases immediately.
        assertEquals(44_020L, state.resolvePosition(44_020L, 1_300L, true, false));
        assertFalse(state.hasPendingSeek());
    }
}
