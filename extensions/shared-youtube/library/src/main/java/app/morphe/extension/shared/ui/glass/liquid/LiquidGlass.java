/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 * https://github.com/MorpheApp/morphe-patches/pull/7304
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui.glass.liquid;

import android.os.Build;

import androidx.annotation.ChecksSdkIntAtLeast;

import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.ui.glass.GlassStyle;

/**
 * If liquid glass is drawn, and how much it is tinted.
 */
public final class LiquidGlass {

    private LiquidGlass() {
    }

    public static boolean isActive() {
        return GlassStyle.getCurrent() == GlassStyle.LIQUID;
    }

    /**
     * @return If liquid glass bends what is behind it. Before Android 13 it is a simpler glass that does not.
     */
    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.TIRAMISU)
    public static boolean isBending() {
        return LiquidGlassEngine.SUPPORTED && isActive();
    }

    /**
     * @return The tint of the glass, from 0 to 1.
     */
    public static float getTint() {
        return SeekBarPreference.clampToRange(SharedYouTubeSettings.LIQUID_GLASS_TINT_OPACITY) / 100f;
    }

    /**
     * The glass is tinted more than the setting where its content would be hard to read. The added tint fades out
     * below the default of the setting, so glass without a tint is clear everywhere.
     *
     * @return How much of the added tint is used, from 0 to 1.
     */
    public static float getReadabilityTint() {
        return Math.min(1, getTint() * 100 / SharedYouTubeSettings.LIQUID_GLASS_TINT_OPACITY.defaultValue);
    }
}
