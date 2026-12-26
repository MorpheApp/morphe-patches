/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.voiceovertranslation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import app.morphe.extension.youtube.yandex.YandexTranslationJob.Step;

public class TrackClockTest {
    private final TrackClock clock = new TrackClock();

    private boolean addAll(long... distances) {
        boolean seek = false;
        for (long distance : distances) {
            seek |= clock.add(distance);
        }
        return seek;
    }

    @Test
    public void ignoresSmallDistanceAndSingleWrongTime() {
        assertFalse(addAll(20, -60, 5_000, 30, -20));
        assertEquals(1, clock.getAdjustment(), 0);
    }

    @Test
    public void slowsTrackThatIsAheadUntilItIsAligned() {
        assertFalse(addAll(300, 310, 290));
        assertTrue(clock.getAdjustment() < 1);
        assertFalse(addAll(90, 90, 90));
        assertTrue(clock.getAdjustment() < 1);
        assertFalse(addAll(20, 20, 20));
        assertEquals(1, clock.getAdjustment(), 0);
    }

    @Test
    public void speedsUpTrackThatIsBehindAndStopsIfItPassed() {
        assertFalse(addAll(-400, -400, -400));
        assertTrue(clock.getAdjustment() > 1);
        assertFalse(addAll(70, 70, 70));
        assertEquals(1, clock.getAdjustment(), 0);
    }

    @Test
    public void seeksOnlyForLargeDistance() {
        assertTrue(addAll(-900, -900, -900));
        assertFalse(addAll(-900, -900));
    }

    @Test
    public void progressOnlyGrows() {
        final float[] progress = {
                YandexVoiceOver.progressOf(Step.CHECKING, 0, 0, 0, 0),
                YandexVoiceOver.progressOf(Step.DOWNLOADING, 0, 0, 0, 0),
                YandexVoiceOver.progressOf(Step.DOWNLOADING, 50, 100, 0, 0),
                YandexVoiceOver.progressOf(Step.UPLOADING, 0, 2, 0, 0),
                YandexVoiceOver.progressOf(Step.UPLOADING, 1, 2, 0, 0),
                YandexVoiceOver.progressOf(Step.TRANSLATING, 0, 0, 0, 0),
                YandexVoiceOver.progressOf(Step.TRANSLATING, 0, 0, 30_000, 15_000),
                YandexVoiceOver.progressOf(Step.TRANSLATING, 0, 0, 30_000, -5_000),
        };
        for (int i = 1; i < progress.length; i++) {
            assertTrue("Step " + i, progress[i] >= progress[i - 1]);
        }
        assertEquals(0.95f, progress[progress.length - 1], 0.001f);
    }
}
