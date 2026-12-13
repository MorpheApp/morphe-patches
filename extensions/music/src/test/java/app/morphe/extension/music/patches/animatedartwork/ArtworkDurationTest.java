/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.animatedartwork;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Unit tests for {@link ArtworkDuration}. */
public class ArtworkDurationTest {

    @Test
    public void sameDurationMatches() {
        assertTrue(ArtworkDuration.matches(202_000, 202_000));
    }

    @Test
    public void withinToleranceMatches() {
        assertTrue(ArtworkDuration.matches(202_000, 202_000 + 4_999));
        assertTrue(ArtworkDuration.matches(202_000, 202_000 - 4_999));
    }

    @Test
    public void atToleranceBoundaryMatches() {
        assertTrue(ArtworkDuration.matches(202_000, 202_000 + 5_000));
        assertTrue(ArtworkDuration.matches(202_000, 202_000 - 5_000));
    }

    @Test
    public void beyondToleranceDoesNotMatch() {
        assertFalse(ArtworkDuration.matches(202_000, 202_000 + 5_001));
        assertFalse(ArtworkDuration.matches(202_000, 202_000 - 5_001));
    }

    @Test
    public void podcastEpisodeDoesNotMatchSong() {
        // The reported case: a 33:08 episode must not match a 3:22 song.
        assertFalse(ArtworkDuration.matches(33L * 60_000 + 8_000, 3L * 60_000 + 22_000));
    }

    @Test
    public void unknownDurationsMatch() {
        assertTrue(ArtworkDuration.matches(0, 202_000));
        assertTrue(ArtworkDuration.matches(202_000, 0));
        assertTrue(ArtworkDuration.matches(0, 0));
        assertTrue(ArtworkDuration.matches(-1, -1));
    }
}
