/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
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
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.youtube.patches.LegacyPlayerControlsPatch;

/**
 * A player button that turns one of the toolkit's settings on and off.
 *
 * <p>Dual subtitles and stopping at each line are wanted for one video and not the next, which
 * makes them a poor fit for a settings screen two menus deep. Dimming rather than swapping the
 * icon keeps which button is which readable while it is off.
 *
 * <p>The player has two sets of buttons and shows one or the other, so a button that is only added
 * to one of them is missing for anyone the app gives the other. Both are built here from the same
 * setting, and only the one in use is ever asked for.
 */
final class LanguageLearningToggleButton {

    private static final int ALPHA_ON = 255;
    private static final int ALPHA_OFF = 128;

    private final BooleanSetting setting;

    /**
     * The button in the current player style, whichever that is. Only one is ever set, because
     * only one of the two initialize methods is called.
     */
    @Nullable
    private WeakReference<ImageView> buttonRef;
    @Nullable
    private WeakReference<LegacyPlayerControlButton> legacyButtonRef;

    LanguageLearningToggleButton(BooleanSetting setting) {
        this.setting = setting;
    }

    /**
     * Adds the button to the player, unless the viewer has asked not to have it.
     *
     * @param showing Whether the button is wanted at all.
     */
    void initialize(View controlsView, BooleanSetting showing, String drawableName) {
        try {
            if (LegacyPlayerControlsPatch.RESTORE_OLD_PLAYER_BUTTONS || !showing.get()) {
                return;
            }

            ImageView button = PlayerOverlayButton.addButton(
                    controlsView,
                    drawableName,
                    view -> toggle(),
                    null);

            buttonRef = button == null ? null : new WeakReference<>(button);
            refresh();
        } catch (Exception ex) {
            Logger.printException(() -> "Adding a language learning button failed", ex);
        }
    }

    /**
     * Adds the button to the older set of player controls, which the app uses for anyone not
     * given the bold icons and for anyone who asked for the older style back.
     *
     * @param buttonId Resource name of the button added to the controls layout while patching.
     */
    void initializeLegacy(View controlsView, BooleanSetting showing, String buttonId,
                          String drawableName) {
        try {
            if (!LegacyPlayerControlsPatch.RESTORE_OLD_PLAYER_BUTTONS) {
                return;
            }

            LegacyPlayerControlButton button = new LegacyPlayerControlButton(
                    controlsView,
                    buttonId,
                    null,
                    drawableName,
                    showing,
                    view -> toggle(),
                    null);

            legacyButtonRef = new WeakReference<>(button);
            refresh();
        } catch (Exception ex) {
            Logger.printException(() -> "Adding an old style language learning button failed", ex);
        }
    }

    private void toggle() {
        setting.save(!setting.get());
        refresh();
    }

    private void refresh() {
        Utils.verifyOnMainThread();

        final int alpha = setting.get() ? ALPHA_ON : ALPHA_OFF;

        WeakReference<ImageView> ref = buttonRef;
        ImageView button = ref == null ? null : ref.get();
        if (button != null) {
            button.setImageAlpha(alpha);
        }

        WeakReference<LegacyPlayerControlButton> legacyRef = legacyButtonRef;
        LegacyPlayerControlButton legacyButton = legacyRef == null ? null : legacyRef.get();
        if (legacyButton != null) {
            legacyButton.setImageAlpha(alpha);
        }
    }
}
