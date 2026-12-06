/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.videoplayer;

import android.view.View;
import android.widget.ImageView;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BooleanSetting;

/**
 * A player button that turns one of the toolkit's settings on and off.
 *
 * <p>Dual subtitles and stopping at each line are wanted for one video and not the next, which
 * makes them a poor fit for a settings screen two menus deep. Dimming rather than swapping the
 * icon keeps which button is which readable while it is off.
 */
final class LanguageLearningToggleButton {

    private static final int ALPHA_ON = 255;
    private static final int ALPHA_OFF = 128;

    private final BooleanSetting setting;

    private WeakReference<ImageView> buttonRef = new WeakReference<>(null);

    LanguageLearningToggleButton(BooleanSetting setting) {
        this.setting = setting;
    }

    /**
     * Adds the button to the player, unless the viewer has asked not to have it.
     */
    void initialize(View controlsView, PlayerButton playerButton) {
        try {
            if (!playerButton.setting.get()) {
                return;
            }

            buttonRef = new WeakReference<>(PlayerOverlayButton.addButton(
                    controlsView,
                    playerButton,
                    playerButton.getIconName(),
                    view -> toggle(),
                    null));
            refresh();
        } catch (Exception ex) {
            Logger.printException(() -> "initialize failure", ex);
        }
    }

    private void toggle() {
        setting.save(!setting.get());
        refresh();
    }

    private void refresh() {
        Utils.verifyOnMainThread();

        ImageView button = buttonRef.get();
        if (button != null) {
            button.setImageAlpha(setting.get() ? ALPHA_ON : ALPHA_OFF);
        }
    }
}
