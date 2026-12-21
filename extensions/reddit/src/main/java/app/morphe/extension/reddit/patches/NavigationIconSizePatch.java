/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6773
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;

@SuppressWarnings("unused")
public final class NavigationIconSizePatch {

    private static final int PERCENT = SeekBarPreference.clampToRange(Settings.NAVIGATION_ICON_SIZE);
    private static final boolean CHANGE_SIZE = PERCENT != 100;

    /**
     * Size of the navigation bar icons in the app.
     */
    static final float DEFAULT_ICON_SIZE_DP = 24;

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point.
     *
     * @param original Height of the bottom navigation bar buttons, in dp.
     */
    public static float getBarRowHeight(float original) {
        // The capsule of the glass bar is already taller than the buttons.
        if (PERCENT <= 100 || (GlassNavigationBarPatch.isPatchIncluded() && Settings.GLASS_NAVIGATION_BAR.get())) {
            return original;
        }

        return getBarRowHeight(original, PERCENT);
    }

    /**
     * @param iconSizePercent Size of the icons, which only makes the bar taller above 100%.
     */
    static float getBarRowHeight(float original, int iconSizePercent) {
        if (iconSizePercent <= 100) {
            return original;
        }

        return original + DEFAULT_ICON_SIZE_DP * (iconSizePercent - 100) / 100;
    }

    /**
     * Injection point.
     *
     * @param original Size of a navigation bar icon, in dp.
     */
    public static float getIconSize(float original) {
        return CHANGE_SIZE ? original * PERCENT / 100 : original;
    }

    /**
     * @param original Size of the glass Search button icon, in pixels.
     */
    static int getSearchIconSize(int original) {
        return isPatchIncluded() && CHANGE_SIZE ? Math.round(original * PERCENT / 100f) : original;
    }
}
