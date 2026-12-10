/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6235
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;

@SuppressWarnings("unused")
public final class NavigationLabelSizePatch {

    private static final int PERCENT = Settings.NAVIGATION_LABEL_SIZE.get();
    private static final boolean ENABLED = PERCENT != 100 && PERCENT > 0;

    // Reddit's caption2 style, which the navigation bar labels use.
    private static final float BASE_FONT_SIZE_SP = 10f;
    private static final int ELLIPSIS = 2;
    private static final int STYLE_FONT_SIZE_MASK_BIT = 0x2;
    private static final int TEXT_OVERFLOW_MASK_BIT = 0x800;
    private static final int TEXT_MAX_LINES_MASK_BIT = 0x2000;

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point.
     */
    public static long getLabelFontSize(long original) {
        if (!ENABLED) {
            return original;
        }

        try {
            return 0x100000000L | (Float.floatToRawIntBits(BASE_FONT_SIZE_SP * PERCENT / 100f) & 0xFFFFFFFFL);
        } catch (Exception ex) {
            Logger.printException(() -> "getLabelFontSize failure", ex);
        }

        return original;
    }

    /**
     * Injection point.
     */
    public static int getLabelStyleMask(int original) {
        if (!ENABLED) {
            return original;
        }

        try {
            return original & ~STYLE_FONT_SIZE_MASK_BIT;
        } catch (Exception ex) {
            Logger.printException(() -> "getLabelStyleMask failure", ex);
        }

        return original;
    }

    /**
     * Injection point.
     */
    public static boolean getLabelOverflowed(boolean original) {
        if (!ENABLED) {
            return original;
        }

        try {
            return false;
        } catch (Exception ex) {
            Logger.printException(() -> "getLabelOverflowed failure", ex);
        }

        return original;
    }

    /**
     * Injection point.
     */
    public static int getLabelOverflow(int original) {
        if (!ENABLED) {
            return original;
        }

        try {
            return ELLIPSIS;
        } catch (Exception ex) {
            Logger.printException(() -> "getLabelOverflow failure", ex);
        }

        return original;
    }

    /**
     * Injection point.
     */
    public static int getLabelMaxLines(int original) {
        if (!ENABLED) {
            return original;
        }

        try {
            return 1;
        } catch (Exception ex) {
            Logger.printException(() -> "getLabelMaxLines failure", ex);
        }

        return original;
    }

    /**
     * Injection point.
     */
    public static int getLabelTextMask(int original) {
        if (!ENABLED) {
            return original;
        }

        try {
            return original & ~(TEXT_OVERFLOW_MASK_BIT | TEXT_MAX_LINES_MASK_BIT);
        } catch (Exception ex) {
            Logger.printException(() -> "getLabelTextMask failure", ex);
        }

        return original;
    }
}
