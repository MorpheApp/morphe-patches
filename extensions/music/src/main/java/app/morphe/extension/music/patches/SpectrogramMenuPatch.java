/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7121
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.app.Activity;

import androidx.annotation.Nullable;

import java.util.List;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.Menu.MenuNavigationItemRenderer;

/**
 * Adds the Spectrogram to the player menu, instead of the button in the top bar.
 */
@SuppressWarnings("unused")
public final class SpectrogramMenuPatch {

    /**
     * Icon of a gear.
     */
    private static final int ICON_TYPE_SETTINGS_MATERIAL = 189;

    private static final PlayerMenuItem MENU_ITEM = new PlayerMenuItem(
            Settings.SPECTROGRAM_IN_MENU,
            "morphe_music_spectrogram_title",
            ICON_TYPE_SETTINGS_MATERIAL,
            item -> item.setMorpheSpectrogram(true),
            MenuNavigationItemRenderer::getMorpheSpectrogram,
            SpectrogramMenuPatch::show
    );

    private SpectrogramMenuPatch() {
    }

    /**
     * Injection point.
     */
    @Nullable
    public static byte[] getSpectrogramMenuItem(List<?> items) {
        // The menu setting keeps its value while the spectrogram is off.
        return Settings.SPECTROGRAM.get() ? MENU_ITEM.create(items) : null;
    }

    /**
     * Injection point.
     */
    public static void onMenuItemClick(@Nullable Object item) {
        MENU_ITEM.handleClick(item);
    }

    private static void show() {
        try {
            Activity activity = Utils.getActivity();
            if (activity != null) SpectrogramScreen.show(activity);
        } catch (Exception ex) {
            Logger.printException(() -> "Could not show the spectrogram", ex);
        }
    }
}
