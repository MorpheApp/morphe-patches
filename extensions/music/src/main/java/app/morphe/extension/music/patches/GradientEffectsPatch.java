/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6074
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.view.View;

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.theme.ThemeUtils;

@SuppressWarnings("unused")
public final class GradientEffectsPatch {

    public static boolean disablePlayerBackgroundGradient() {
        return Settings.DISABLE_PLAYER_BACKGROUND_GRADIENT.get();
    }

    @ColorInt
    public static int getPlayerBackgroundColor() {
        return ThemeUtils.getThemeDarkColor();
    }

    public static void hideHomeBackdrop(@Nullable View view) {
        if (view != null && Settings.DISABLE_HOME_TAB_GRADIENT.get()) {
            view.setVisibility(View.GONE);
        }
    }
}
