/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2616
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.videoplayer;

import android.view.View;
import android.widget.ImageView;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.FullscreenVideoScalePatch;
import app.morphe.extension.youtube.patches.FullscreenVideoScalePatch.VideoScaleMode;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;

@SuppressWarnings("unused")
public class FullscreenVideoScaleButton {

    /**
     * Where the button is shown.
     */
    public enum ScaleButtonMode {
        OFF,
        FULLSCREEN,
        ALWAYS
    }

    private static WeakReference<ImageView> overlayButtonRef = new WeakReference<>(null);

    /**
     * Injection point.
     */
    public static void initializeButton(View controlsView) {
        try {
            if (Settings.FULLSCREEN_VIDEO_SCALE_BUTTON.get() == ScaleButtonMode.OFF) {
                return;
            }

            overlayButtonRef = new WeakReference<>(PlayerOverlayButton.addButton(
                    controlsView,
                    PlayerButton.FULLSCREEN_VIDEO_SCALE,
                    PlayerIcons.name(Settings.FULLSCREEN_VIDEO_SCALE.get().iconBaseName),
                    FullscreenVideoScaleButton::isOverlayButtonEnabled,
                    view -> cycleScaleMode(),
                    null
            ));
        } catch (Exception ex) {
            Logger.printException(() -> "initializeButton failure", ex);
        }
    }

    private static boolean isOverlayButtonEnabled() {
        ScaleButtonMode mode = Settings.FULLSCREEN_VIDEO_SCALE_BUTTON.get();
        if (mode != ScaleButtonMode.FULLSCREEN) {
            return mode == ScaleButtonMode.ALWAYS;
        }
        PlayerType type = PlayerType.getCurrent();
        return type == PlayerType.WATCH_WHILE_FULLSCREEN
                || type == PlayerType.WATCH_WHILE_SLIDING_MAXIMIZED_FULLSCREEN;
    }

    private static void cycleScaleMode() {
        try {
            VideoScaleMode current = Settings.FULLSCREEN_VIDEO_SCALE.get();
            VideoScaleMode next = switch (current) {
                case DEFAULT -> VideoScaleMode.STRETCH;
                case STRETCH -> VideoScaleMode.ZOOM;
                case ZOOM -> VideoScaleMode.DEFAULT;
            };
            Settings.FULLSCREEN_VIDEO_SCALE.save(next);
            updateButtonIcon(next);
            FullscreenVideoScalePatch.applyScale();
        } catch (Exception ex) {
            Logger.printException(() -> "cycleScaleMode failure", ex);
        }
    }

    private static void updateButtonIcon(VideoScaleMode mode) {
        Utils.verifyOnMainThread();

        final int icon = PlayerIcons.id(mode.iconBaseName);

        ImageView overlayButton = overlayButtonRef.get();
        if (overlayButton != null) {
            overlayButton.setImageResource(icon);
        }
    }
}
