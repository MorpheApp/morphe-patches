/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.media.session.PlaybackState;

import org.junit.Before;
import org.junit.Test;

public class PlaybackClockTest {

    private static final long NO_DURATION = Long.MAX_VALUE;

    private PlaybackClock clock;

    @Before
    public void setUp() {
        clock = new PlaybackClock();
        clock.reset(1_000L);
    }

    @Test
    public void pauseFreezesPositionAndIgnoresDelayedCoarsePauseState() {
        clock.applyPlaybackState(PlaybackState.STATE_PLAYING, 23_000L, 1f, 23_000L, 1_000L,
                NO_DURATION);
        assertEquals(23_000L, clock.expectedPositionAt(23_000L, 1_000L, NO_DURATION));
        assertEquals(24_000L, clock.expectedPositionAt(24_000L, 2_000L, NO_DURATION));

        clock.onPause(2_400L, NO_DURATION);
        final long pausedPos = clock.expectedPositionAt(24_000L, 2_400L, NO_DURATION);
        assertEquals(24_400L, pausedPos);
        assertEquals(24_400L, clock.expectedPositionAt(24_000L, 2_900L, NO_DURATION));
        assertEquals(24_400L, clock.expectedPositionAt(24_000L, 3_400L, NO_DURATION));

        clock.applyPlaybackState(PlaybackState.STATE_PAUSED, 23_100L, 0f, 23_100L, 3_430L,
                NO_DURATION);
        assertEquals(24_400L, clock.expectedPositionAt(23_100L, 3_500L, NO_DURATION));
    }

    @Test
    public void staleExtrapolationIsBoundedWhenSamplesStall() {
        clock.applyPlaybackState(PlaybackState.STATE_PLAYING, 10_000L, 1f, 10_000L, 1_000L,
                NO_DURATION);
        clock.expectedPositionAt(10_000L, 1_000L, NO_DURATION);
        long t = 1_000L;
        for (int i = 0; i < 16; i++) {
            t += 200L;
            clock.expectedPositionAt(10_000L, t, NO_DURATION);
        }
        final long stalledPos = clock.expectedPositionAt(10_000L, t + 200L, NO_DURATION);
        assertTrue("Position should cap at <= 11,600ms, was " + stalledPos,
                stalledPos <= 11_600L);
        assertTrue("Position should have advanced while within the stale budget, was " + stalledPos,
                stalledPos >= 11_400L);
    }

    @Test
    public void genuineSeekWhilePausedStillSnapsToNewPosition() {
        clock.applyPlaybackState(PlaybackState.STATE_PLAYING, 23_000L, 1f, 23_000L, 1_000L,
                NO_DURATION);
        clock.expectedPositionAt(24_000L, 2_000L, NO_DURATION);
        clock.onPause(2_400L, NO_DURATION);
        clock.applyPlaybackState(PlaybackState.STATE_PAUSED, 23_800L, 0f, 23_800L, 3_430L,
                NO_DURATION);
        assertEquals(24_400L, clock.expectedPositionAt(23_800L, 3_500L, NO_DURATION));

        clock.applyPlaybackState(PlaybackState.STATE_PAUSED, 15_000L, 0f, 15_000L, 4_000L,
                NO_DURATION);
        assertEquals(15_000L, clock.expectedPositionAt(15_000L, 4_050L, NO_DURATION));
        assertEquals(40_000L, clock.expectedPositionAt(40_000L, 4_500L, NO_DURATION));
    }

    @Test
    public void playResumesImmediatelyAndIgnoresCoarseLaggingPlayState() {
        clock.applyPlaybackState(PlaybackState.STATE_PAUSED, 20_000L, 0f, 20_000L, 1_000L,
                NO_DURATION);
        clock.onPlay(2_000L, NO_DURATION);
        assertEquals(20_400L, clock.expectedPositionAt(20_000L, 2_400L, NO_DURATION));
        clock.applyPlaybackState(PlaybackState.STATE_PLAYING, 19_800L, 1f, 19_800L, 2_800L,
                NO_DURATION);
        assertTrue(clock.expectedPositionAt(20_000L, 3_000L, NO_DURATION) >= 20_400L);
    }

    @Test
    public void laggingVideoTimeDuringPauseGraceDoesNotSnapBack() {
        clock.applyPlaybackState(PlaybackState.STATE_PLAYING, 23_000L, 1f, 23_000L, 1_000L,
                NO_DURATION);
        clock.expectedPositionAt(24_000L, 2_000L, NO_DURATION);
        clock.onPause(2_400L, NO_DURATION);
        assertEquals(24_400L, clock.expectedPositionAt(23_100L, 2_800L, NO_DURATION));
        assertEquals(18_000L, clock.expectedPositionAt(18_000L, 3_000L, NO_DURATION));
    }

    @Test
    public void mathSeamsMatchTheExtractedLogic() {
        assertEquals(24_000L, PlaybackClock.correctSmoothEstimate(23_000L, 24_000L));
        assertEquals(1.0f, PlaybackClock.calculateDriftSpeedFactor(0L), 0.001f);
        assertEquals(1.0f, PlaybackClock.calculateDriftSpeedFactor(-15L), 0.001f);
        assertEquals(0.94f, PlaybackClock.calculateDriftSpeedFactor(-60L), 0.001f);
        assertEquals(0.90f, PlaybackClock.calculateDriftSpeedFactor(-100L), 0.001f);
        assertEquals(0.88f, PlaybackClock.calculateDriftSpeedFactor(-300L), 0.001f);
        assertEquals(1.18f, PlaybackClock.calculateDriftSpeedFactor(300L), 0.001f);
    }

    @Test
    public void trackDurationClampsExtrapolation() {
        clock.applyPlaybackState(PlaybackState.STATE_PLAYING, 10_000L, 1f, 10_000L, 1_000L,
                10_100L);
        assertEquals(10_100L, clock.expectedPositionAt(10_000L, 5_000L, 10_100L));
    }

    @Test
    public void laggingMediaSessionWhileVideoTimeIsAheadDoesNotSnapBack() {
        clock.applyPlaybackState(PlaybackState.STATE_PLAYING, 26_000L, 1f, 26_000L, 1_000L,
                NO_DURATION);
        final long syncedPos = clock.expectedPositionAt(27_219L, 2_219L, NO_DURATION);
        assertTrue(syncedPos >= 27_200L);

        // Simulate MediaSession lagging >1.2s behind smooth/videoTime while videoTime stays synced.
        clock.applyPlaybackState(PlaybackState.STATE_PLAYING, 25_600L, 1f, 27_219L, 2_250L,
                NO_DURATION);
        final long afterLag = clock.expectedPositionAt(27_219L, 2_260L, NO_DURATION);
        assertTrue("Expected monotonic position >= " + syncedPos + ", got " + afterLag,
                afterLag >= syncedPos);
    }

    @Test
    public void repeatedStaleMediaSessionWhilePlayingDoesNotStallOrSnapBack() {
        clock.applyPlaybackState(PlaybackState.STATE_PLAYING, 10_000L, 1f, 10_000L, 1_000L,
                NO_DURATION);
        final long ahead = clock.expectedPositionAt(11_000L, 2_000L, NO_DURATION);
        assertEquals(11_000L, ahead);

        // Same stale position re-emitted while clock already moved ahead.
        clock.applyPlaybackState(PlaybackState.STATE_PLAYING, 10_000L, 1f, -1L, 2_050L,
                NO_DURATION);
        final long continued = clock.expectedPositionAt(-1L, 2_250L, NO_DURATION);
        assertTrue("Expected smooth advance >= 11,200ms, got " + continued,
                continued >= 11_200L);
    }

    @Test
    public void monotonicVideoTimeSlightOverrunDoesNotSnapBackWhileTrueBackwardSeekDoes() {
        clock.applyPlaybackState(PlaybackState.STATE_PLAYING, 26_000L, 1f, 26_000L, 1_000L,
                NO_DURATION);
        clock.expectedPositionAt(27_000L, 2_000L, NO_DURATION);

        // Extrapolates to ~27,600ms while next monotonic videoTime advances only slightly to 27,050ms.
        final long smoothed = clock.expectedPositionAt(27_050L, 2_600L, NO_DURATION);
        assertTrue("Expected slight overrun not to snap back to 27,050ms, got " + smoothed,
                smoothed >= 27_500L);

        // True backward videoTime jump (> 500ms) must still snap immediately.
        final long seeked = clock.expectedPositionAt(26_400L, 2_700L, NO_DURATION);
        assertEquals(26_400L, seeked);
    }

    @Test
    public void speedUpdateAppliesEvenWhenMediaSessionPositionLagsVideoTime() {
        clock.applyPlaybackState(PlaybackState.STATE_PLAYING, 20_000L, 1f, 20_000L, 1_000L,
                NO_DURATION);
        final long syncedPos = clock.expectedPositionAt(21_000L, 2_000L, NO_DURATION);
        assertEquals(21_000L, syncedPos);

        // User switches playback speed to 1.5x while MediaSession position still lags videoTime.
        clock.applyPlaybackState(PlaybackState.STATE_PLAYING, 20_200L, 1.5f, 21_000L, 2_000L,
                NO_DURATION);
        assertEquals(1.5f, clock.getPlaybackSpeed(), 0.001f);

        final long advanced = clock.expectedPositionAt(-1L, 2_400L, NO_DURATION);
        assertTrue("Expected ~21,600ms at 1.5x speed without lagging snap, got " + advanced,
                advanced >= 21_550L);
    }

    @Test
    public void backwardSeekDetectedAfterSingleVideoTimeSample() {
        clock.applyPlaybackState(PlaybackState.STATE_PLAYING, 10_000L, 1f, 10_000L, 1_000L,
                NO_DURATION);
        clock.expectedPositionAt(10_000L, 1_000L, NO_DURATION);

        // Extrapolate 700ms ahead on the first tick, then seek backward 800ms (> 500ms threshold).
        final long seeked = clock.expectedPositionAt(9_900L, 1_700L, NO_DURATION);
        assertEquals(9_900L, seeked);
    }

    @Test
    public void explicitBackwardSeekWithin500msSnapsImmediatelyAndIgnoresStalePreSeekSamples() {
        clock.applyPlaybackState(PlaybackState.STATE_PLAYING, 20_000L, 1f, 20_000L, 1_000L,
                NO_DURATION);
        assertEquals(20_300L, clock.expectedPositionAt(20_300L, 1_300L, NO_DURATION));

        // Tap same line 300ms after its start (< 500ms backward threshold).
        clock.onSeek(20_000L, 1_300L, NO_DURATION);
        // Stale pre-seek trajectory at 1,350ms must not pull the clock back forward, and the
        // clock must hold at target instead of advancing before audio starts.
        final long held = clock.expectedPositionAt(20_350L, 1_350L, NO_DURATION);
        assertEquals(20_000L, held);
        assertTrue(clock.isExplicitSeekSettling());

        // Once the player lands near target, normal tracking resumes.
        final long landed = clock.expectedPositionAt(20_160L, 1_460L, NO_DURATION);
        assertEquals(20_160L, landed);
        assertFalse(clock.isExplicitSeekSettling());
    }

    @Test
    public void explicitLargeBackwardSeekIgnoresStalePreSeekVideoTimeAndPlaybackState() {
        clock.applyPlaybackState(PlaybackState.STATE_PLAYING, 52_000L, 1f, 52_000L, 1_000L,
                NO_DURATION);
        assertEquals(52_000L, clock.expectedPositionAt(52_000L, 1_000L, NO_DURATION));

        clock.onSeek(50_000L, 1_100L, NO_DURATION);
        clock.applyPlaybackState(PlaybackState.STATE_PLAYING, 52_100L, 1f, 52_100L, 1_150L,
                NO_DURATION);
        final long duringSettle = clock.expectedPositionAt(52_120L, 1_180L, NO_DURATION);
        assertEquals(50_000L, duringSettle);

        final long afterLanding = clock.expectedPositionAt(50_150L, 1_250L, NO_DURATION);
        assertEquals(50_150L, afterLanding);
    }

    @Test
    public void explicitSeekHoldsClockThroughSyntheticVideoTimeAndBufferingUntilPlayingSample() {
        clock.applyPlaybackState(PlaybackState.STATE_PLAYING, 46_000L, 1f, 46_000L, 1_000L,
                NO_DURATION);
        assertEquals(46_000L, clock.expectedPositionAt(46_000L, 1_000L, NO_DURATION));

        // Explicit seek writes videoTime = 44_000 synchronously and calls expectedPositionAt at 0ms.
        clock.onSeek(44_000L, 1_100L, NO_DURATION);
        assertEquals(44_000L, clock.expectedPositionAt(44_000L, 1_100L, NO_DURATION));
        assertTrue(clock.isExplicitSeekSettling());

        // During ExoPlayer buffering, clock must hold at 44_000ms instead of running ahead of audio.
        clock.applyPlaybackState(PlaybackState.STATE_BUFFERING, 44_000L, 1f, 44_000L, 1_220L,
                NO_DURATION);
        assertEquals(44_000L, clock.expectedPositionAt(44_000L, 1_350L, NO_DURATION));
        assertTrue(clock.isExplicitSeekSettling());

        // When audio actually starts playing from target, clock releases and advances smoothly.
        clock.applyPlaybackState(PlaybackState.STATE_PLAYING, 44_020L, 1f, 44_000L, 1_400L,
                NO_DURATION);
        assertFalse(clock.isExplicitSeekSettling());
        assertEquals(44_120L, clock.expectedPositionAt(44_000L, 1_500L, NO_DURATION));
    }
}
