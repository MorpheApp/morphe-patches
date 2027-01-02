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
 * Scales dp-based Compose RoundedCornerShape radii while leaving percent-based circles and pills alone.
 */
@SuppressWarnings("unused")
public final class CornerStylePatch {

    private static final float MIN_DP = 2f;
    private static final float MID_LOW_DP = 4f;
    private static final float MID_HIGH_DP = 16f;
    private static final float MAX_DP = 32f;

    private static final float ROUNDER_AT_4_DP = 5.5f;
    private static final float ROUNDER_AT_16_DP = 22f;
    private static final float EXPRESSIVE_AT_4_DP = 7f;
    private static final float EXPRESSIVE_AT_16_DP = 28f;

    public enum CornerStyle {
        REDDIT(MID_LOW_DP, MID_HIGH_DP),
        ROUNDER(ROUNDER_AT_4_DP, ROUNDER_AT_16_DP),
        EXPRESSIVE(EXPRESSIVE_AT_4_DP, EXPRESSIVE_AT_16_DP);

        final float at4;
        final float at16;

        CornerStyle(float at4, float at16) {
            this.at4 = at4;
            this.at16 = at16;
        }
    }

    private static final CornerStyle STYLE =
        isPatchIncluded() ? Settings.CORNER_STYLE.get() : CornerStyle.REDDIT;

    private CornerStylePatch() {
    }

    /**
     * @return If this patch was applied during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    public static float getCornerSize(float dp, CornerStyle style) {
        if (style == CornerStyle.REDDIT || Float.isNaN(dp) || dp <= MIN_DP || dp >= MAX_DP) {
            return dp;
        }
        if (dp <= MID_LOW_DP) {
            return lerp(dp, MIN_DP, MID_LOW_DP, MIN_DP, style.at4);
        }
        if (dp <= MID_HIGH_DP) {
            return lerp(dp, MID_LOW_DP, MID_HIGH_DP, style.at4, style.at16);
        }
        return lerp(dp, MID_HIGH_DP, MAX_DP, style.at16, MAX_DP);
    }

    private static float lerp(float x, float x0, float x1, float y0, float y1) {
        return y0 + (x - x0) * (y1 - y0) / (x1 - x0);
    }

    /**
     * Injection point.
     */
    public static float getCornerSize(float dp) {
        if (STYLE == CornerStyle.REDDIT) {
            return dp;
        }
        try {
            return getCornerSize(dp, STYLE);
        } catch (Exception ex) {
            Logger.printException(() -> "getCornerSize failure", ex);
            return dp;
        }
    }

    static float getPreviewCornerSize(float dp) {
        return isPatchIncluded() ? getCornerSize(dp, Settings.CORNER_STYLE.get()) : dp;
    }
}
