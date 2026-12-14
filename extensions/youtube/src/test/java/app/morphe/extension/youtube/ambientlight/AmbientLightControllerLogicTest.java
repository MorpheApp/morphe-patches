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
    private static final int DARK_APP_PAGE = AmbientLightMath.APP_DARK_PAGE_COLOR;
    private static final int LIGHT_APP_PAGE = AmbientLightMath.APP_LIGHT_PAGE_COLOR;

    @Test
    public void placementEverywhereAllowsWatchFullscreenAndSlidesOnly() {
        for (PlayerType type : PlayerType.values()) {
            boolean expected = type == PlayerType.WATCH_WHILE_MAXIMIZED
                    || type == PlayerType.WATCH_WHILE_FULLSCREEN
                    || type == PlayerType.WATCH_WHILE_SLIDING_MAXIMIZED_FULLSCREEN
                    || type == PlayerType.WATCH_WHILE_SLIDING_MINIMIZED_MAXIMIZED;
            assertEquals("EVERYWHERE inactive " + type, expected,
                    AmbientLightPolicy.allowsPlacement(AmbientPlacement.EVERYWHERE, type, false));
            assertEquals("EVERYWHERE active " + type, expected,
                    AmbientLightPolicy.allowsPlacement(AmbientPlacement.EVERYWHERE, type, true));
        }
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
    public void entryFadeFollowsMonotonicSymmetricSmoothstepCurve() {
        assertEquals(0, AmbientLightPolicy.entryFadeAlpha(-10));
        assertEquals(0, AmbientLightPolicy.entryFadeAlpha(0));
        long dur = AmbientLightPolicy.ENTRY_FADE_DURATION_MS;
        int prev = 0;
        for (long t = 0; t <= dur; t += 16) {
            int cur = AmbientLightPolicy.entryFadeAlpha(t);
            assertTrue("Non-monotonic at " + t, cur >= prev);
            assertEquals("Symmetry at " + t, 256, cur + AmbientLightPolicy.entryFadeAlpha(dur - t), 1);
            prev = cur;
        }
        assertEquals(128, AmbientLightPolicy.entryFadeAlpha(dur / 2));
        assertEquals(256, AmbientLightPolicy.entryFadeAlpha(dur));
        assertEquals(256, AmbientLightPolicy.entryFadeAlpha(dur + 500));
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

    @Test
    public void seeThroughColorKeepsVividBannersAndVeilsRaisedCardsOfThemeColor() {
        final int darkBlueTheme = 0xFF001029;

        // Wide vivid banners, as the red subscribe banner, keep their own opaque color.
        assertEquals(0xFFFF0000, AmbientLightMath.seeThroughColor(0xFFFF0000, darkBlueTheme, DARK_APP_PAGE));

        // A raised card of the theme color becomes a see-through white veil, not fully see-through.
        final int veil = AmbientLightMath.seeThroughColor(0xFF0E1E37, darkBlueTheme, DARK_APP_PAGE);
        assertTrue((veil >>> 24) > 0 && (veil >>> 24) < 0xFF);
        assertEquals(0xFFFFFF, veil & 0xFFFFFF);

        // The page color itself is fully see-through.
        assertEquals(0, AmbientLightMath.seeThroughColor(darkBlueTheme, darkBlueTheme, DARK_APP_PAGE));
        assertEquals(0, AmbientLightMath.seeThroughColor(LIGHT_APP_PAGE, LIGHT_APP_PAGE, LIGHT_APP_PAGE));
    }
}
