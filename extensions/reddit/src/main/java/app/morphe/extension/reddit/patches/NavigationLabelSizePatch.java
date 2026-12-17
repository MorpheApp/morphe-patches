/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6235
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.content.res.Resources;

import app.morphe.extension.reddit.settings.Settings;

@SuppressWarnings("unused")
public final class NavigationLabelSizePatch {

    private static final int PERCENT = Settings.NAVIGATION_LABEL_SIZE.get();
    private static final boolean CHANGE_SIZE = PERCENT > 0 && PERCENT != 100;

    /**
     * Font size of the design system style the labels use.
     */
    static final float DEFAULT_FONT_SIZE_SP = 10;

    /**
     * Height added to the bar for each sp the font grows, which covers the taller line.
     */
    private static final float BAR_HEIGHT_DP_PER_FONT_SP = 1.6f;

    /**
     * Compose TextUnit is the unit type in the upper bits and the float value in the lower bits.
     */
    private static final long TEXT_UNIT_TYPE_SP = 1L << 32;
    private static final long FONT_SIZE = TEXT_UNIT_TYPE_SP |
            Integer.toUnsignedLong(Float.floatToRawIntBits(DEFAULT_FONT_SIZE_SP * PERCENT / 100));

    /**
     * Compose TextOverflow.Ellipsis.
     */
    private static final int TEXT_OVERFLOW_ELLIPSIS = 2;

    // Bits of the default parameters masks. A set bit ignores the value passed for the parameter.
    private static final int STYLE_DEFAULT_FONT_SIZE = 1 << 1;
    private static final int TEXT_DEFAULT_OVERFLOW = 1 << 11;
    private static final int TEXT_DEFAULT_MAX_LINES = 1 << 13;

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
     * @param labelSizePercent Size of the labels, which only makes the bar taller above 100%.
     */
    static float getBarRowHeight(float original, int labelSizePercent) {
        if (labelSizePercent <= 100) {
            return original;
        }

        final float addedFontSize = DEFAULT_FONT_SIZE_SP * (labelSizePercent - 100) / 100;
        final float fontScale = Resources.getSystem().getConfiguration().fontScale;
        return original + addedFontSize * fontScale * BAR_HEIGHT_DP_PER_FONT_SP;
    }

    /**
     * Injection point.
     */
    public static long getLabelFontSize(long original) {
        return CHANGE_SIZE ? FONT_SIZE : original;
    }

    /**
     * Injection point.
     */
    public static int getLabelStyleDefaults(int original) {
        return CHANGE_SIZE ? original & ~STYLE_DEFAULT_FONT_SIZE : original;
    }

    /**
     * Injection point.
     * <p>
     * The app hides all labels if one does not fit. With a changed size they are shortened instead.
     */
    public static boolean hasLabelOverflow(boolean original) {
        return !CHANGE_SIZE && original;
    }

    /**
     * Injection point.
     */
    public static int getLabelOverflow(int original) {
        return CHANGE_SIZE ? TEXT_OVERFLOW_ELLIPSIS : original;
    }

    /**
     * Injection point.
     */
    public static int getLabelMaxLines(int original) {
        return CHANGE_SIZE ? 1 : original;
    }

    /**
     * Injection point.
     */
    public static int getLabelTextDefaults(int original) {
        return CHANGE_SIZE
                ? original & ~(TEXT_DEFAULT_OVERFLOW | TEXT_DEFAULT_MAX_LINES)
                : original;
    }
}
