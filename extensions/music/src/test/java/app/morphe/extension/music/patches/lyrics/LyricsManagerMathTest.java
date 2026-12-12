/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4709
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics;

import static org.junit.Assert.assertEquals;

import org.junit.Before;
import org.junit.Test;

public class LyricsManagerMathTest {

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
    }

    @Test
    public void correctSmoothEstimateLargeErrorUsesFullFactor() {
        assertEquals(300L, callCorrectSmoothEstimate(0L, 300L));
    }

    @Test
    public void correctSmoothEstimateMediumErrorUsesFortyFive() {
        assertEquals(90L, callCorrectSmoothEstimate(0L, 200L));
    }

    @Test
    public void correctSmoothEstimateSmallErrorUsesTwenty() {
        assertEquals(20L, callCorrectSmoothEstimate(0L, 100L));
    }

    @Test
    public void correctSmoothEstimateNegativeError() {
        assertEquals(90L, callCorrectSmoothEstimate(100L, 50L));
    }

    @Test
    public void correctSmoothEstimateClampsToZero() {
        assertEquals(0L, callCorrectSmoothEstimate(0L, -100L));
    }

    @Test
    public void correctSmoothEstimateNoError() {
        assertEquals(100L, callCorrectSmoothEstimate(100L, 100L));
    }

    @Test
    public void correctSmoothEstimateBoundaryError120() {
        assertEquals(24L, callCorrectSmoothEstimate(0L, 120L));
    }

    @Test
    public void correctSmoothEstimateBoundaryError121() {
        assertEquals(54L, callCorrectSmoothEstimate(0L, 121L));
    }

    @Test
    public void correctSmoothEstimateBoundaryError250() {
        assertEquals(113L, callCorrectSmoothEstimate(0L, 250L));
    }

    @Test
    public void correctSmoothEstimateBoundaryError251() {
        assertEquals(251L, callCorrectSmoothEstimate(0L, 251L));
    }

    @Test
    public void correctSmoothEstimateLargeNegative() {
        assertEquals(0L, callCorrectSmoothEstimate(0L, -200L));
    }

    @Test
    public void correctSmoothEstimateFromNonZeroBase() {
        assertEquals(520L, callCorrectSmoothEstimate(500L, 600L));
    }

    private static long callCorrectSmoothEstimate(long current, long reported) {
        return PlaybackClock.correctSmoothEstimate(current, reported);
    }
}
