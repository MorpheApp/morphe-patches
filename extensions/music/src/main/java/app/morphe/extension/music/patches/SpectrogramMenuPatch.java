/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7121
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.app.Activity;
import android.widget.ImageView;

import androidx.annotation.Nullable;

import java.util.List;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.Menu.MenuNavigationItemRenderer;
import app.morphe.extension.shared.innertube.IconOuterClass.YTIconType;

/**
 * Adds the Spectrogram to the player menu, unless its button is in the top bar.
 */
@SuppressWarnings("unused")
public final class SpectrogramMenuPatch {

    private static final PlayerMenuItem MENU_ITEM = new PlayerMenuItem(
            Settings.SPECTROGRAM,
            "morphe_music_spectrogram_title",
            YTIconType.EQUALIZER_VALUE,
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
        return Settings.SPECTROGRAM_TOP_BAR_BUTTON.get() ? null : MENU_ITEM.create(items);
    }

    /**
     * Injection point.
     * Called after a native menu item has set its icon. The app has no drawable for the icon.
     */
    public static void setMenuItemIcon(@Nullable Object item, ImageView icon) {
        if (!Settings.SPECTROGRAM.get()) return;

        try {
            if (MENU_ITEM.isItem(item)) {
                icon.setImageDrawable(new SpectrogramIcon(SpectrogramIcon.Type.SPECTROGRAM));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setMenuItemIcon failure", ex);
        }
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
