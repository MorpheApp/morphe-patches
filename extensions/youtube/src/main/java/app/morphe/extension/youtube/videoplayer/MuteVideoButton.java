/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2624
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.videoplayer;

import android.view.View;
import android.widget.ImageView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.LegacyPlayerControlsPatch;
import app.morphe.extension.youtube.patches.PlayerVolumePatch;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public class MuteVideoButton {

    @Nullable
    private static LegacyPlayerControlButton legacy;

    private static WeakReference<ImageView> overlayButtonRef = new WeakReference<>(null);

    /**
     * Injection point.
     */
    public static void initializeButton(View controlsView) {
        try {
            if (LegacyPlayerControlsPatch.RESTORE_OLD_PLAYER_BUTTONS
                    || !Settings.MUTE_VIDEO_BUTTON.get()) {
                return;
            }

            // YouTube shows its own mute button to some accounts, and then this one is not needed.
            overlayButtonRef = new WeakReference<>(PlayerOverlayButton.addButton(
                    controlsView,
                    PlayerButton.MUTE_VIDEO,
                    getIconName(),
                    () -> PlayerOverlayButton.getShownMuteButton() == null,
                    view -> toggleMute(),
                    null
            ));
        } catch (Exception ex) {
            Logger.printException(() -> "initializeButton failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void initializeLegacyButton(View controlsView) {
        try {
            if (!LegacyPlayerControlsPatch.RESTORE_OLD_PLAYER_BUTTONS) {
                return;
            }

            legacy = new LegacyPlayerControlButton(
                    controlsView,
                    "morphe_mute_video_button",
                    null,
                    getIconName(),
                    Settings.MUTE_VIDEO_BUTTON,
                    view -> toggleMute(),
                    null
            );
        } catch (Exception ex) {
            Logger.printException(() -> "initializeLegacyButton failure", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * YouTube A/B test that shows its own mute button. Turned off if the mute button is not enabled.
     */
    public static boolean useNativeMuteButton(boolean original) {
        return original && Settings.MUTE_VIDEO_BUTTON.get();
    }

    /**
     * Injection point.
     * <p>
     * Mute is not persisted, since a forgotten mute looks like broken audio.
     */
    public static void resetMuteButton() {
        if (!PlayerVolumePatch.isMuted()) return;

        Utils.runOnMainThread(() -> {
            try {
                PlayerVolumePatch.setMuted(false);
                updateButtonIcon();
            } catch (Exception ex) {
                Logger.printException(() -> "resetMuteButton failure", ex);
            }
        });
    }

    private static void toggleMute() {
        try {
            PlayerVolumePatch.setMuted(!PlayerVolumePatch.isMuted());
            updateButtonIcon();
        } catch (Exception ex) {
            Logger.printException(() -> "toggleMute failure", ex);
        }
    }

    private static void updateButtonIcon() {
        Utils.verifyOnMainThread();

        final int icon = PlayerIcons.id(getIconBaseName());

        ImageView overlayButton = overlayButtonRef.get();
        if (overlayButton != null) {
            overlayButton.setImageResource(icon);
        }

        if (legacy != null) {
            legacy.setIcon(icon);
        }
    }

    private static String getIconName() {
        return PlayerIcons.name(getIconBaseName());
    }

    private static String getIconBaseName() {
        return PlayerVolumePatch.isMuted()
                ? "morphe_mute_video_button_on"
                : "morphe_mute_video_button_off";
    }
}
