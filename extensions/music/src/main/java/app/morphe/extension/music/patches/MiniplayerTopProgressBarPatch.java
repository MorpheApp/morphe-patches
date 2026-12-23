/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6958
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import androidx.annotation.Nullable;

import app.morphe.extension.music.settings.Settings;

/**
 * Keeps the miniplayer progress bar attached to {@code mini_player} when the miniplayer is
 * pinned at the top of the screen (while the lyrics, queue, or comments sheet is open).
 */
@SuppressWarnings("unused")
public final class MiniplayerTopProgressBarPatch {

    private static final int PLACEMENT_MINIMIZED_BAR = 2;
    private static final int PLACEMENT_DEFAULT = -1;

    private MiniplayerTopProgressBarPatch() {
    }

    /**
     * Injection point.
     *
     * @return {@link #PLACEMENT_MINIMIZED_BAR} when the miniplayer is pinned at the top and the
     *         top progress bar should stay visible, or {@link #PLACEMENT_DEFAULT} to use stock behavior.
     */
    public static int overrideTimeBarPlacement(@Nullable Enum<?> state) {
        if (state == null
                || !Settings.MINIPLAYER_TOP_PROGRESS_BAR.get()
                || !Settings.MINIPLAYER_TOP_PROGRESS_BAR.isAvailable()) {
            return PLACEMENT_DEFAULT;
        }
        return switch (state.name()) {
            case "MAXIMIZED_PLAYER_ADDITIONAL_VIEW",
                 "DOCKED_ENGAGEMENT_PANEL_BELOW_MINI_PLAYER" -> PLACEMENT_MINIMIZED_BAR;
            default -> PLACEMENT_DEFAULT;
        };
    }
}
