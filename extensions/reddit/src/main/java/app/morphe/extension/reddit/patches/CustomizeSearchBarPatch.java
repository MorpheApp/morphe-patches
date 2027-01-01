/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7384
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import androidx.annotation.ColorInt;

import app.morphe.extension.reddit.settings.Settings;

@SuppressWarnings("unused")
public final class CustomizeSearchBarPatch {
    public enum SearchBarHeight {
        DEFAULT(48), COMPACT(44), SMALL(40), SMALLEST(36);

        final int dp;

        SearchBarHeight(int dp) {
            this.dp = dp;
        }
    }

    public enum SearchBarOutline {
        ORIGINAL, GRAY, THEME
    }

    /**
     * Compose packs the unit of a TextUnit above its float value.
     */
    private static final long TEXT_UNIT_TYPE_MASK = 0xFFFFFFFF00000000L;
    @ColorInt
    static final int GRAY = 0xFF888888;

    /**
     * Read once, because these are used inside a composable. Changing a setting without
     * a restart must not change only some parts of a search bar that is already shown.
     */
    private static final SearchBarHeight HEIGHT = Settings.SEARCH_BAR_HEIGHT.get();
    private static final SearchBarOutline OUTLINE = Settings.SEARCH_BAR_OUTLINE.get();
    private static final String TEXT = getHintText();

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false;  // Modified during patching.
    }

    /**
     * @return The saved text of the Home search bar, or an empty string to keep the text of Reddit.
     */
    static String getHintText() {
        return cleanHint(Settings.SEARCH_BAR_TEXT.get());
    }

    static String cleanHint(String value) {
        return value.replaceAll("[\\r\\n]+", " ").trim();
    }

    /**
     * Injection point.
     */
    public static String getHint(String original) {
        return TEXT.isEmpty() ? original : TEXT;
    }

    /**
     * Injection point.
     * Scales the height, corner radius, padding and logo by the same factor.
     */
    public static float scaleSize(float original) {
        return HEIGHT == SearchBarHeight.DEFAULT ? original : original * HEIGHT.dp / SearchBarHeight.DEFAULT.dp;
    }

    /**
     * Injection point.
     */
    public static boolean resizeHint() {
        return HEIGHT != SearchBarHeight.DEFAULT;
    }

    /**
     * Injection point.
     */
    public static long scaleFontSize(long original) {
        final float size = Float.intBitsToFloat((int) original);
        return (original & TEXT_UNIT_TYPE_MASK) | Integer.toUnsignedLong(Float.floatToRawIntBits(scaleSize(size)));
    }

    /**
     * Injection point.
     */
    public static boolean useSolidOutline(boolean original) {
        return OUTLINE != SearchBarOutline.ORIGINAL || original;
    }

    /**
     * Injection point.
     */
    public static long getOutlineColor(long original) {
        if (OUTLINE == SearchBarOutline.ORIGINAL) {
            return original;
        }
        final long gray = ThemePatch.toComposeColor(GRAY);
        return OUTLINE == SearchBarOutline.THEME ? ThemePatch.getAccentTint(gray) : gray;
    }

    /**
     * Injection point.
     */
    public static float getGlowAlpha(float original) {
        return OUTLINE == SearchBarOutline.ORIGINAL ? original : 0;
    }
}
