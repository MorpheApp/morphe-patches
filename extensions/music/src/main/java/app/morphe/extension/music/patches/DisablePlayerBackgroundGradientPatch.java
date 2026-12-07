/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6074
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import androidx.annotation.ColorInt;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.theme.ThemeUtils;

@SuppressWarnings("unused")
public final class DisablePlayerBackgroundGradientPatch {

    public static boolean disablePlayerBackgroundGradient() {
        return Settings.DISABLE_PLAYER_BACKGROUND_GRADIENT.get();
    }

    @ColorInt
    public static int getPlayerBackgroundColor() {
        return ThemeUtils.getThemeDarkColor();
    }
}
