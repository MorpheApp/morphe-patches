/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6958
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import app.morphe.extension.music.settings.Settings;

public class MiniplayerTopProgressBarPatchTest {

    private enum FakePlayerState {
        DISMISSED,
        MINIMIZED,
        MAXIMIZED_NOW_PLAYING,
        MAXIMIZED_NOW_PLAYING_HALF_EXPANDED,
        MAXIMIZED_PLAYER_ADDITIONAL_VIEW,
        DOCKED_ENGAGEMENT_PANEL_BELOW_MINI_PLAYER,
        DOCKED_ENGAGEMENT_PANEL_BELOW_PLAYER,
        FULLSCREEN
    }

    @BeforeClass
    public static void setUpClass() {
        CrossfadeTestEnv.bootstrap();
    }

    @Before
    public void resetSettings() {
        Settings.MINIPLAYER_TOP_PROGRESS_BAR.save(false);
        Settings.MINIPLAYER_GLASS.save(false);
        Settings.MINIPLAYER_GLASS_HIDE_PROGRESS_BAR.save(false);
    }

    @Test
    public void returnsDefaultWhenDisabledOrNull() {
        assertEquals(-1, MiniplayerTopProgressBarPatch.overrideTimeBarPlacement(null));
        assertEquals(-1, MiniplayerTopProgressBarPatch.overrideTimeBarPlacement(
                FakePlayerState.MAXIMIZED_PLAYER_ADDITIONAL_VIEW));

        Settings.MINIPLAYER_TOP_PROGRESS_BAR.save(true);
        assertEquals(-1, MiniplayerTopProgressBarPatch.overrideTimeBarPlacement(null));
    }

    @Test
    public void overridesOnlyTopPinnedStatesWhenEnabled() {
        Settings.MINIPLAYER_TOP_PROGRESS_BAR.save(true);

        assertEquals(2, MiniplayerTopProgressBarPatch.overrideTimeBarPlacement(
                FakePlayerState.MAXIMIZED_PLAYER_ADDITIONAL_VIEW));
        assertEquals(2, MiniplayerTopProgressBarPatch.overrideTimeBarPlacement(
                FakePlayerState.DOCKED_ENGAGEMENT_PANEL_BELOW_MINI_PLAYER));

        assertEquals(-1, MiniplayerTopProgressBarPatch.overrideTimeBarPlacement(
                FakePlayerState.DISMISSED));
        assertEquals(-1, MiniplayerTopProgressBarPatch.overrideTimeBarPlacement(
                FakePlayerState.MINIMIZED));
        assertEquals(-1, MiniplayerTopProgressBarPatch.overrideTimeBarPlacement(
                FakePlayerState.MAXIMIZED_NOW_PLAYING));
        assertEquals(-1, MiniplayerTopProgressBarPatch.overrideTimeBarPlacement(
                FakePlayerState.MAXIMIZED_NOW_PLAYING_HALF_EXPANDED));
        assertEquals(-1, MiniplayerTopProgressBarPatch.overrideTimeBarPlacement(
                FakePlayerState.FULLSCREEN));
    }

    @Test
    public void respectsGlassMiniplayerHideProgressBar() {
        Settings.MINIPLAYER_TOP_PROGRESS_BAR.save(true);
        Settings.MINIPLAYER_GLASS.save(true);
        Settings.MINIPLAYER_GLASS_HIDE_PROGRESS_BAR.save(true);

        assertEquals(-1, MiniplayerTopProgressBarPatch.overrideTimeBarPlacement(
                FakePlayerState.MAXIMIZED_PLAYER_ADDITIONAL_VIEW));

        Settings.MINIPLAYER_GLASS_HIDE_PROGRESS_BAR.save(false);
        assertEquals(2, MiniplayerTopProgressBarPatch.overrideTimeBarPlacement(
                FakePlayerState.MAXIMIZED_PLAYER_ADDITIONAL_VIEW));
    }

    @Test
    public void availabilityDependsOnGlassHideProgressBar() {
        Settings.MINIPLAYER_GLASS.save(false);
        Settings.MINIPLAYER_GLASS_HIDE_PROGRESS_BAR.save(false);
        assertTrue(Settings.MINIPLAYER_TOP_PROGRESS_BAR.isAvailable());

        Settings.MINIPLAYER_GLASS_HIDE_PROGRESS_BAR.save(true);
        assertTrue(Settings.MINIPLAYER_TOP_PROGRESS_BAR.isAvailable());

        Settings.MINIPLAYER_GLASS.save(true);
        assertFalse(Settings.MINIPLAYER_TOP_PROGRESS_BAR.isAvailable());

        Settings.MINIPLAYER_GLASS_HIDE_PROGRESS_BAR.save(false);
        assertTrue(Settings.MINIPLAYER_TOP_PROGRESS_BAR.isAvailable());
    }
}
