/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7384
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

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

    private static final long TEXT_UNIT_TYPE_MASK = 0xFFFFFFFF00000000L;
    private static final int GRAY = 0xFF888888;
    private static final SearchBarHeight HEIGHT = Settings.SEARCH_BAR_HEIGHT.get();
    private static final SearchBarOutline OUTLINE = Settings.SEARCH_BAR_OUTLINE.get();

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false;  // Modified during patching.
    }

    public static float height(float original) {
        return HEIGHT == SearchBarHeight.DEFAULT ? original : HEIGHT.dp;
    }

    public static float radius(float original) {
        return HEIGHT == SearchBarHeight.DEFAULT ? original : HEIGHT.dp / 2f;
    }

    public static float scaleSize(float original) {
        return HEIGHT == SearchBarHeight.DEFAULT ? original : original * HEIGHT.dp / SearchBarHeight.DEFAULT.dp;
    }

    public static boolean resizeHint() {
        return HEIGHT != SearchBarHeight.DEFAULT;
    }

    public static long scaleFontSize(long original) {
        // Compose packs the unit type above the float value. Keep the unit for Android font scaling.
        final float size = Float.intBitsToFloat((int) original);
        return (original & TEXT_UNIT_TYPE_MASK) | Integer.toUnsignedLong(Float.floatToRawIntBits(scaleSize(size)));
    }

    public static boolean useSolidOutline(boolean original) {
        return OUTLINE != SearchBarOutline.ORIGINAL || original;
    }

    public static long outlineColor(long original) {
        if (OUTLINE == SearchBarOutline.ORIGINAL) return original;
        final long gray = ThemePatch.toComposeColor(GRAY);
        return OUTLINE == SearchBarOutline.THEME ? ThemePatch.getAccentTint(gray) : gray;
    }

    public static float glowAlpha(float original) {
        return OUTLINE == SearchBarOutline.ORIGINAL ? original : 0f;
    }
}
