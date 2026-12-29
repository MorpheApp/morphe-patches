/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.liquidglass;

import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Where liquid glass is drawn, and how it looks.
 */
public final class LiquidGlassSettings {

    // Matches the sliding droplet across all surfaces.
    static final int REFRACTION_PERCENT = 90;
    static final int DISPERSION_PERCENT = 90;
    static final int GLOSS_PERCENT = 92;
    static final int VIBRANCE_PERCENT = 124;

    private LiquidGlassSettings() {
    }

    /**
     * @return If the liquid glass patch is included.
     */
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * @param surface The setting of where the liquid glass is drawn.
     */
    public static boolean isActive(BooleanSetting surface) {
        return isPatchIncluded() && Settings.LIQUID_GLASS.get() && surface.get();
    }

    public static boolean isNavbarActive() {
        return isActive(Settings.LIQUID_GLASS_NAVIGATION_BAR);
    }

    public static boolean isMiniplayerActive() {
        return isActive(Settings.LIQUID_GLASS_MINIPLAYER);
    }

    public static boolean isMenusActive() {
        return isActive(Settings.LIQUID_GLASS_MENUS);
    }

    public static boolean isBadgesActive() {
        return isActive(Settings.LIQUID_GLASS_BADGES);
    }

    public static boolean isSnackbarActive() {
        return isActive(Settings.LIQUID_GLASS_SNACKBAR);
    }

    /**
     * @return If the top bar is liquid glass, which takes the place of its other glass. There is no simpler liquid
     * glass for it, so before Android 13 it keeps the other glass.
     */
    public static boolean isTopBarActive() {
        return LiquidGlassEngine.SUPPORTED && isActive(Settings.LIQUID_GLASS_TOP_BAR);
    }

    /**
     * @return If the detached search button is shown.
     */
    public static boolean isDetachedSearchActive() {
        return isNavbarActive() && Settings.LIQUID_GLASS_DETACHED_SEARCH.get();
    }

    /**
     * @return The tint of the glass, from 0 to 1.
     */
    static float getTint() {
        return SeekBarPreference.clampToRange(Settings.LIQUID_GLASS_TINT_OPACITY) / 100f;
    }

    /**
     * The glass is tinted more than the setting where its content would be hard to read. The added tint fades out
     * below the default of the setting, so glass without a tint is clear everywhere.
     *
     * @return How much of the added tint is used, from 0 to 1.
     */
    static float getReadabilityTint() {
        return Math.min(1, getTint() * 100 / Settings.LIQUID_GLASS_TINT_OPACITY.defaultValue);
    }
}
