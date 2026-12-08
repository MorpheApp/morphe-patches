/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6085
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.ambientlight;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import app.morphe.extension.youtube.ambientlight.AmbientLightController.AmbientPlacement;
import app.morphe.extension.youtube.shared.PlayerType;

public class AmbientLightControllerLogicTest {
    @Test
    public void placementEverywhereAllowsWatchFullscreenAndSlidesOnly() {
        assertTrue(AmbientLightPolicy.allowsPlacement(AmbientPlacement.EVERYWHERE, PlayerType.WATCH_WHILE_MAXIMIZED, false));
        assertTrue(AmbientLightPolicy.allowsPlacement(AmbientPlacement.EVERYWHERE, PlayerType.WATCH_WHILE_FULLSCREEN, false));
        assertTrue(AmbientLightPolicy.allowsPlacement(AmbientPlacement.EVERYWHERE, PlayerType.WATCH_WHILE_SLIDING_MAXIMIZED_FULLSCREEN, false));
        assertTrue(AmbientLightPolicy.allowsPlacement(AmbientPlacement.EVERYWHERE, PlayerType.WATCH_WHILE_SLIDING_MINIMIZED_MAXIMIZED, false));

        assertFalse(AmbientLightPolicy.allowsPlacement(AmbientPlacement.EVERYWHERE, PlayerType.NONE, true));
        assertFalse(AmbientLightPolicy.allowsPlacement(AmbientPlacement.EVERYWHERE, PlayerType.WATCH_WHILE_MINIMIZED, true));
        assertFalse(AmbientLightPolicy.allowsPlacement(AmbientPlacement.EVERYWHERE, PlayerType.WATCH_WHILE_PICTURE_IN_PICTURE, true));
    }

    @Test
    public void placementWatchPageOnlyBlocksFullscreenAndFullscreenEntrySlide() {
        assertTrue(AmbientLightPolicy.allowsPlacement(AmbientPlacement.WATCH_PAGE_ONLY, PlayerType.WATCH_WHILE_MAXIMIZED, false));
        assertTrue(AmbientLightPolicy.allowsPlacement(AmbientPlacement.WATCH_PAGE_ONLY, PlayerType.WATCH_WHILE_SLIDING_MINIMIZED_MAXIMIZED, false));
        // Pulling down from fullscreen while inactive stays off until portrait settles.
        assertFalse(AmbientLightPolicy.allowsPlacement(AmbientPlacement.WATCH_PAGE_ONLY, PlayerType.WATCH_WHILE_SLIDING_MAXIMIZED_FULLSCREEN, false));
        // Leaving portrait while active keeps fading smoothly.
        assertTrue(AmbientLightPolicy.allowsPlacement(AmbientPlacement.WATCH_PAGE_ONLY, PlayerType.WATCH_WHILE_SLIDING_MAXIMIZED_FULLSCREEN, true));
        assertFalse(AmbientLightPolicy.allowsPlacement(AmbientPlacement.WATCH_PAGE_ONLY, PlayerType.WATCH_WHILE_FULLSCREEN, true));
    }

    @Test
    public void placementFullscreenOnlyBlocksWatchPageAndMiniplayerSlide() {
        assertFalse(AmbientLightPolicy.allowsPlacement(AmbientPlacement.FULLSCREEN_ONLY, PlayerType.WATCH_WHILE_MAXIMIZED, false));
        assertFalse(AmbientLightPolicy.allowsPlacement(AmbientPlacement.FULLSCREEN_ONLY, PlayerType.WATCH_WHILE_SLIDING_MINIMIZED_MAXIMIZED, false));
        assertFalse(AmbientLightPolicy.allowsPlacement(AmbientPlacement.FULLSCREEN_ONLY, PlayerType.WATCH_WHILE_SLIDING_MINIMIZED_MAXIMIZED, true));
        // Entering fullscreen from portrait waits until fullscreen is settled.
        assertFalse(AmbientLightPolicy.allowsPlacement(AmbientPlacement.FULLSCREEN_ONLY, PlayerType.WATCH_WHILE_SLIDING_MAXIMIZED_FULLSCREEN, false));
        // Leaving fullscreen while active stays active until transition finishes.
        assertTrue(AmbientLightPolicy.allowsPlacement(AmbientPlacement.FULLSCREEN_ONLY, PlayerType.WATCH_WHILE_SLIDING_MAXIMIZED_FULLSCREEN, true));
        assertTrue(AmbientLightPolicy.allowsPlacement(AmbientPlacement.FULLSCREEN_ONLY, PlayerType.WATCH_WHILE_FULLSCREEN, false));
    }

    @Test
    public void entryFadeFollowsMonotonicSmoothstepCurve() {
        assertEquals(0, AmbientLightPolicy.entryFadeAlpha(-10));
        assertEquals(0, AmbientLightPolicy.entryFadeAlpha(0));
        int quarter = AmbientLightPolicy.entryFadeAlpha(AmbientLightPolicy.ENTRY_FADE_DURATION_MS / 4);
        int half = AmbientLightPolicy.entryFadeAlpha(AmbientLightPolicy.ENTRY_FADE_DURATION_MS / 2);
        int threeQuarters = AmbientLightPolicy.entryFadeAlpha(AmbientLightPolicy.ENTRY_FADE_DURATION_MS * 3 / 4);
        int end = AmbientLightPolicy.entryFadeAlpha(AmbientLightPolicy.ENTRY_FADE_DURATION_MS);

        assertEquals(256, end);
        assertEquals(256, AmbientLightPolicy.entryFadeAlpha(AmbientLightPolicy.ENTRY_FADE_DURATION_MS + 500));
        assertEquals(128, half);
        // Smoothstep eases slowly at start/end: quarter < 64, threeQuarters > 192.
        assertTrue(quarter > 0 && quarter < 64);
        assertTrue(threeQuarters > 192 && threeQuarters < 256);
    }

    @Test
    public void shownStrengthCombinesRestScrollDimAndEntryFadeCleanly() {
        // Entry alpha 0 always renders pure page color (no flash).
        assertEquals(0, AmbientLightPolicy.computeShownStrength(128, 256, 0));
        assertEquals(0, AmbientLightPolicy.computeShownStrength(256, 64, 0));

        // Full entry alpha reproduces exact rest & scroll-dim values.
        assertEquals(128, AmbientLightPolicy.computeShownStrength(128, 256, 256));
        assertEquals(64, AmbientLightPolicy.computeShownStrength(128, 64, 256));
        // Rest below DIMMED_STRENGTH does not brighten when scrolled.
        assertEquals(32, AmbientLightPolicy.computeShownStrength(32, 64, 256));

        // Half entry alpha halves the combined scrolled strength.
        assertEquals(64, AmbientLightPolicy.computeShownStrength(128, 256, 128));
        assertEquals(32, AmbientLightPolicy.computeShownStrength(128, 64, 128));
    }
}
