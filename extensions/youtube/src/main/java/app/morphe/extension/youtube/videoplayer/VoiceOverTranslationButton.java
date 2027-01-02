/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.videoplayer;

import android.view.View;
import android.widget.ImageView;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.voiceovertranslation.VOTBottomSheet;
import app.morphe.extension.youtube.patches.voiceovertranslation.VoiceOverTranslationPatch;
import app.morphe.extension.youtube.patches.voiceovertranslation.YandexStatusDrawable;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public final class VoiceOverTranslationButton {

    private static WeakReference<ImageView> overlayButtonRef = new WeakReference<>(null);

    /** Injection point. */
    public static void initializeButton(View controlsView) {
        try {
            if (!Settings.VOT_ENABLED.get()) return;

            VoiceOverTranslationPatch.addOnTranslationStateChangeCallback(
                    VoiceOverTranslationButton::refreshActivatedState);

            ImageView button = PlayerOverlayButton.addButton(
                    controlsView,
                    PlayerButton.VOICE_OVER_TRANSLATION,
                    PlayerIcons.name("morphe_yt_vot"),
                    view -> {
                        VoiceOverTranslationPatch.toggleTranslation();
                        refreshActivatedState();
                    },
                    view -> {
                        VOTBottomSheet.show(view.getContext());
                        return true;
                    });
            overlayButtonRef = new WeakReference<>(button);
            if (button != null) {
                button.setContentDescription(ResourceUtils.getString("morphe_vot_screen_title"));
                button.setForeground(new YandexStatusDrawable());
                PlayerOverlayButton.setToggleAccessibilityDelegate(button, VoiceOverTranslationPatch::isSessionEnabled);
            }
            refreshActivatedState();
        } catch (Exception ex) {
            Logger.printException(() -> "initializeButton failure", ex);
        }
    }

    private static void refreshActivatedState() {
        Utils.verifyOnMainThread();
        try {
            ImageView overlay = overlayButtonRef.get();
            if (overlay != null) {
                PlayerOverlayButton.setToggleState(overlay, VoiceOverTranslationPatch.isSessionEnabled());
                overlay.invalidate();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "refreshActivatedState failure", ex);
        }
    }
}
