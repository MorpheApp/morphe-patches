/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.os.Build;

import app.morphe.extension.youtube.patches.captions.CaptionAppearanceStyle.Field;
import app.morphe.extension.youtube.settings.Settings;

/** Uses the shared bilingual settings as the baseline for the second language. */
public final class BilingualCaptionAppearance {
    private BilingualCaptionAppearance() {}

    static boolean independent() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && CaptionAppearanceStyle.isPatchIncluded()
                && Settings.BILINGUAL_CAPTION_INDEPENDENT.get();
    }

    public static CaptionAppearanceStyle secondaryStyle(CaptionAppearanceStyle primary,
            CaptionAppearanceStyle secondary, int primarySize, int secondarySize) {
        if (secondary.get(Field.WINDOW_COLOR) != primary.get(Field.WINDOW_COLOR)) {
            secondary = secondary.with(Field.WINDOW_COLOR, primary.get(Field.WINDOW_COLOR));
        }
        if (secondary.get(Field.WINDOW_OPACITY) != primary.get(Field.WINDOW_OPACITY)) {
            secondary = secondary.with(Field.WINDOW_OPACITY, primary.get(Field.WINDOW_OPACITY));
        }
        return secondary.withSizeMultiplier(sizeMultiplier(primarySize, secondarySize));
    }

    static float sizeMultiplier(int primary, int secondary) {
        if (secondary == -1) return 1f;
        return Math.max(30, Math.min(150, secondary)) / (float) Math.max(30, Math.min(150, primary));
    }

    static boolean primaryBelow() {
        return independent() && Settings.BILINGUAL_PRIMARY_BELOW.get();
    }

    static int gap() {
        return independent() ? Settings.BILINGUAL_CAPTION_GAP.get() : -1;
    }

    static int gapPixels(int dp, float density, int automatic) {
        return dp < 0 ? automatic : Math.round(Math.min(dp, 32) * density);
    }
}
