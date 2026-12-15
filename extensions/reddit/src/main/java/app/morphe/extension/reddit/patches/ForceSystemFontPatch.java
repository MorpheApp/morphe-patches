/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.graphics.Typeface;

import app.morphe.extension.reddit.settings.Settings;

@SuppressWarnings("unused")
public final class ForceSystemFontPatch {

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false;  // Modified during patching.
    }

    /**
     * Injection point.
     */
    public static Typeface getSystemTypeface(String path, int style) {
        if (!Settings.FORCE_SYSTEM_FONT.get() || Settings.CUSTOM_FONT.get()) {
            return null;
        }

        int weight = CustomFontPatch.weightFromPath(path);
        if ((style & Typeface.BOLD) != 0) {
            weight = Math.max(weight, 700);
        }

        return Typeface.create(Typeface.DEFAULT, weight, CustomFontPatch.isItalic(path, style));
    }
}
