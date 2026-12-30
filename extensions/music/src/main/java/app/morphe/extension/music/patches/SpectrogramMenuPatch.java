/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7121
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.shared.innertube.IconOuterClass.YTIconType.EQUALIZER_VALUE;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.widget.ImageView;

import androidx.annotation.Nullable;

import java.util.List;

import app.morphe.extension.music.patches.SpectrogramPatch.SpectrogramButton;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.Menu.MenuNavigationItemRenderer;

/**
 * Adds Spectrogram to the player menu if its button is not in the top bar of the player.
 */
@SuppressWarnings("unused")
public final class SpectrogramMenuPatch {

    private static final PlayerMenuItem MENU_ITEM = new PlayerMenuItem(
            () -> Settings.SPECTROGRAM.get() == SpectrogramButton.PLAYER_MENU,
            "morphe_music_spectrogram_title",
            EQUALIZER_VALUE,
            item -> item.setMorpheSpectrogram(true),
            MenuNavigationItemRenderer::getMorpheSpectrogram,
            SpectrogramMenuPatch::showSpectrogram
    );

    private SpectrogramMenuPatch() {
    }

    /**
     * Injection point.
     *
     * @param items The items that the app adds to the end of the player menu.
     * @return The menu item renderer of the Spectrogram item, or null if the menu gets none.
     */
    @Nullable
    public static byte[] getSpectrogramMenuItem(List<?> items) {
        return MENU_ITEM.create(items);
    }

    /**
     * Injection point.
     * Called after a native menu item has set its icon.
     */
    public static void setMenuItemIcon(@Nullable Object item, ImageView icon) {
        MENU_ITEM.setIcon(item, () -> {
            SpectrogramIcon drawable = new SpectrogramIcon(SpectrogramIcon.Type.SPECTROGRAM);
            // On the drawable, as the app reuses the view for other items.
            drawable.setColorFilter(ResourceUtils.getColor("ytm_color_white", Color.WHITE), PorterDuff.Mode.SRC_IN);
            icon.setImageDrawable(drawable);
        });
    }

    /**
     * Injection point.
     * Called on the main thread when an item of a menu is clicked, before the app closes the menu.
     */
    public static void onMenuItemClick(@Nullable Object item) {
        MENU_ITEM.handleClick(item);
    }

    private static void showSpectrogram() {
        try {
            Activity activity = Utils.getActivity();
            if (activity == null) {
                Logger.printException(() -> "No activity to show the spectrogram in");
                return;
            }
            SpectrogramScreen.show(activity);
        } catch (Exception ex) {
            Logger.printException(() -> "showSpectrogram failure", ex);
        }
    }
}
