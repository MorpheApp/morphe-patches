/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

import app.morphe.extension.music.patches.lyrics.ui.WordAnimationUtils.WordTimestamp;

public class AnimationPreviewViewTimingTest {

    @Test
    public void sampleWordTimingsFitWithinSingleStep() {
        double stepSeconds = AnimationPreviewView.STEP_MS / 1000.0;
        int lineCount = AnimationPreviewView.sampleLineCount();
        assertTrue(lineCount > 0);

        for (int i = 0; i < lineCount; i++) {
            List<WordTimestamp> timings = AnimationPreviewView.sampleWordTimings(i);
            assertFalse("Line " + i + " should have word timings", timings.isEmpty());
            double prevEnd = 0.0;
            for (WordTimestamp word : timings) {
                assertTrue("Word startTime must be >= 0", word.startTime() >= 0.0);
                assertTrue("Word startTime must be >= previous endTime", word.startTime() >= prevEnd);
                assertTrue("Word endTime must be > startTime", word.endTime() > word.startTime());
                assertTrue("Word endTime must fit within STEP_MS", word.endTime() <= stepSeconds);
                prevEnd = word.endTime();
            }
        }
    }
}
