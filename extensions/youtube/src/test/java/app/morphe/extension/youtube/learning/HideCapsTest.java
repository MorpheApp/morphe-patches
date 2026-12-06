/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.learning;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HideCapsTest {

    private static int applyMany(HideCaps caps, boolean wanted, int count) {
        int hidden = 0;
        for (int i = 0; i < count; i++) {
            if (caps.apply(wanted)) hidden++;
        }
        return hidden;
    }

    @Test
    public void keepsSixCardsVisibleOnAShortWindow() {
        final HideCaps caps = new HideCaps();
        assertEquals(1, applyMany(caps, true, 7)); // Six cards stay visible before the first hide.
    }

    @Test
    public void hidesAtMostFortyPercent() {
        final HideCaps caps = new HideCaps();
        assertEquals(4, applyMany(caps, true, 10));
    }

    @Test
    public void fullWindowHidesAtMostFortyCards() {
        final HideCaps caps = new HideCaps();
        assertEquals(40, applyMany(caps, true, HideCaps.WINDOW_SIZE));
    }

    @Test
    public void doesNotPauseAtExactlyHalfTheWindow() {
        final HideCaps caps = new HideCaps();
        applyMany(caps, true, 50);
        applyMany(caps, false, 50);
        assertFalse(caps.isPaused());
    }

    @Test
    public void pausesWhenMoreThanHalfTheWindowWantedHiding() {
        final HideCaps caps = new HideCaps();
        applyMany(caps, true, 51);
        applyMany(caps, false, 49);
        assertTrue(caps.isPaused());
        // Paused means no more hiding until the app restarts, even for a single card.
        assertFalse(caps.apply(true));
    }

    @Test
    public void evictsOldDecisions() {
        final HideCaps caps = new HideCaps();
        applyMany(caps, true, 30);
        applyMany(caps, false, HideCaps.WINDOW_SIZE);
        // The old hides left the window, so the full window has room again.
        assertTrue(caps.apply(true));
        assertFalse(caps.isPaused());
    }
}