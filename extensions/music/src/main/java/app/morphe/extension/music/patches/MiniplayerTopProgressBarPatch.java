/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6958
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import java.util.List;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.ui.glass.GlassStyle;

/**
 * Shows the miniplayer progress bar while the miniplayer is at the top of the screen,
 * which is while the lyrics, queue, or comments sheet is open.
 */
@SuppressWarnings("unused")
public final class MiniplayerTopProgressBarPatch {

    /**
     * Available unless the glass miniplayer hides the progress bar.
     */
    public static final class TopProgressBarAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return !GlassStyle.isShown(Settings.MINIPLAYER_GLASS) || !Settings.MINIPLAYER_GLASS_HIDE_PROGRESS_BAR.get();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.MINIPLAYER_GLASS_HIDE_PROGRESS_BAR, Settings.MINIPLAYER_GLASS, Settings.GLASS_STYLE);
        }
    }

    /**
     * If the progress bar is shown while the miniplayer is at the top.
     * <p>
     * Not changed while the miniplayer is at the top. When the state changes, the app asks again where the
     * progress bar was in the previous state to remove it from there. With another answer than before
     * the bar is not removed, and the app crashes when it adds the bar again.
     */
    private static boolean showAtTop;

    private MiniplayerTopProgressBarPatch() {
    }

    /**
     * Injection point.
     * Called with the previous and then with the new player state, each time the state changes.
     *
     * @return If the progress bar is shown in the miniplayer, same as when the miniplayer is at the bottom.
     */
    public static boolean showProgressBar(Enum<?> playerState) {
        if (isMiniplayerAtTop(playerState)) return showAtTop;

        showAtTop = Settings.MINIPLAYER_TOP_PROGRESS_BAR.get()
                && Settings.MINIPLAYER_TOP_PROGRESS_BAR.isAvailable();
        return false;
    }

    private static boolean isMiniplayerAtTop(Enum<?> playerState) {
        return switch (playerState.name()) {
            // Lyrics, queue and related.
            case "MAXIMIZED_PLAYER_ADDITIONAL_VIEW",
                 // Comments.
                 "DOCKED_ENGAGEMENT_PANEL_BELOW_MINI_PLAYER",
                 // Comments in older app versions, such as 9.15.
                 "MAXIMIZED_PLAYER_WITH_ENGAGEMENT_PANEL_EXPANDED" -> true;
            default -> false;
        };
    }
}
