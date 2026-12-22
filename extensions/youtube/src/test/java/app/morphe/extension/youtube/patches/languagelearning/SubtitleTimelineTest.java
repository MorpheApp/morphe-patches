/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.languagelearning;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public final class SubtitleTimelineTest {

    @Test
    public void seekThatLandedBeforeItsLineCountsAsBeingOnIt() {
        assertEquals(202_000, SubtitleTimeline.lineOrigin(201_000, 202_000));
    }

    @Test
    public void playbackTimeIsUsedOtherwise() {
        // Landed on or after the line.
        assertEquals(202_000, SubtitleTimeline.lineOrigin(202_000, 202_000));
        assertEquals(198_267, SubtitleTimeline.lineOrigin(198_267, 198_000));
        // Moved elsewhere since.
        assertEquals(150_000, SubtitleTimeline.lineOrigin(150_000, 202_000));
        // No seek yet.
        assertEquals(5_000, SubtitleTimeline.lineOrigin(5_000, -1));
    }
}
