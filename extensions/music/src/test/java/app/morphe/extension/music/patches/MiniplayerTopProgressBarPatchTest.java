/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6958
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static app.morphe.extension.music.patches.MiniplayerTopProgressBarPatch.showProgressBar;

import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import app.morphe.extension.music.settings.Settings;

public class MiniplayerTopProgressBarPatchTest {

    private enum PlayerState {
        MINIMIZED,
        MAXIMIZED_NOW_PLAYING,
        MAXIMIZED_PLAYER_ADDITIONAL_VIEW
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

    /**
     * The app asks for the previous state and then for the new state.
     *
     * @return If the progress bar is shown after the state changed.
     */
    private static boolean changeState(PlayerState previous, PlayerState state) {
        showProgressBar(previous);
        return showProgressBar(state);
    }

    @Test
    public void shownOnlyAtTop() {
        Settings.MINIPLAYER_TOP_PROGRESS_BAR.save(true);

        assertTrue(changeState(PlayerState.MAXIMIZED_NOW_PLAYING, PlayerState.MAXIMIZED_PLAYER_ADDITIONAL_VIEW));
        assertFalse(changeState(PlayerState.MAXIMIZED_PLAYER_ADDITIONAL_VIEW, PlayerState.MAXIMIZED_NOW_PLAYING));
        assertFalse(changeState(PlayerState.MAXIMIZED_NOW_PLAYING, PlayerState.MINIMIZED));
    }

    @Test
    public void settingChangeIsUsedAfterMiniplayerLeavesTop() {
        Settings.MINIPLAYER_TOP_PROGRESS_BAR.save(true);
        assertTrue(changeState(PlayerState.MAXIMIZED_NOW_PLAYING, PlayerState.MAXIMIZED_PLAYER_ADDITIONAL_VIEW));

        // The app must still remove the bar from where it was added.
        Settings.MINIPLAYER_TOP_PROGRESS_BAR.save(false);
        assertTrue(showProgressBar(PlayerState.MAXIMIZED_PLAYER_ADDITIONAL_VIEW));
        assertFalse(showProgressBar(PlayerState.MAXIMIZED_NOW_PLAYING));

        assertFalse(changeState(PlayerState.MAXIMIZED_NOW_PLAYING, PlayerState.MAXIMIZED_PLAYER_ADDITIONAL_VIEW));
    }

    @Test
    public void notShownIfGlassMiniplayerHidesProgressBar() {
        Settings.MINIPLAYER_TOP_PROGRESS_BAR.save(true);
        Settings.MINIPLAYER_GLASS_HIDE_PROGRESS_BAR.save(true);
        assertTrue(changeState(PlayerState.MAXIMIZED_NOW_PLAYING, PlayerState.MAXIMIZED_PLAYER_ADDITIONAL_VIEW));

        Settings.MINIPLAYER_GLASS.save(true);
        assertFalse(changeState(PlayerState.MAXIMIZED_NOW_PLAYING, PlayerState.MAXIMIZED_PLAYER_ADDITIONAL_VIEW));
    }
}
