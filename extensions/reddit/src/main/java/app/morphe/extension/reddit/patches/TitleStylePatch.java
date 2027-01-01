/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7381
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;

/**
 * Scales and bolds page title and heading Compose TextStyles while leaving feed post titles alone.
 */
@SuppressWarnings("unused")
public final class TitleStylePatch {

    private static final float LARGER_FACTOR = 1.12f;
    private static final float EXPRESSIVE_FACTOR = 1.25f;
    private static final float LINE_HEIGHT_MULTIPLIER = 1.25f;
    private static final float HALF_SP_STEPS = 2f;
    private static final long SP_TYPE = 1L;
    private static final long LOW_BITS_MASK = 0xFFFFFFFFL;

    public enum TitleStyle {
        REDDIT(1f),
        LARGER(LARGER_FACTOR),
        EXPRESSIVE(EXPRESSIVE_FACTOR);

        final float factor;

        TitleStyle(float factor) {
            this.factor = factor;
        }
    }

    /**
     * Compose TextStyle. Interface added during patching.
     */
    public interface TextStyle {
        long patch_getFontSize();

        Object patch_copyTitle(long fontSize, long lineHeight);
    }

    private static final TitleStyle STYLE = Settings.TITLE_STYLE.get();

    private TitleStylePatch() {
    }

    /**
     * @return If this patch was applied during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    static long packSp(float sp) {
        return (SP_TYPE << 32) | (Float.floatToRawIntBits(sp) & LOW_BITS_MASK);
    }

    static float roundToHalfSp(float sp) {
        return Math.round(sp * HALF_SP_STEPS) / HALF_SP_STEPS;
    }

    static long computeScaledFontSize(long fontSize, TitleStyle style) {
        final float sp = Float.intBitsToFloat((int) fontSize);
        return packSp(roundToHalfSp(sp * style.factor));
    }

    static long computeLineHeight(long scaledFontSize) {
        final float sp = Float.intBitsToFloat((int) scaledFontSize);
        return packSp(roundToHalfSp(sp * LINE_HEIGHT_MULTIPLIER));
    }

    /**
     * Injection point.
     */
    public static Object getTitleStyle(Object style) {
        if (STYLE == TitleStyle.REDDIT) {
            return style;
        }
        try {
            TextStyle textStyle = (TextStyle) style;
            final long fontSize = textStyle.patch_getFontSize();
            if ((fontSize >>> 32) != SP_TYPE) {
                return style;
            }
            final float sp = Float.intBitsToFloat((int) fontSize);
            if (!(sp > 0f)) {
                return style;
            }
            final long newFontSize = computeScaledFontSize(fontSize, STYLE);
            final long newLineHeight = computeLineHeight(newFontSize);
            return textStyle.patch_copyTitle(newFontSize, newLineHeight);
        } catch (Exception ex) {
            Logger.printException(() -> "getTitleStyle failure", ex);
            return style;
        }
    }

    static TitleStyle getPreviewTitleStyle() {
        return isPatchIncluded() ? Settings.TITLE_STYLE.get() : TitleStyle.REDDIT;
    }
}
