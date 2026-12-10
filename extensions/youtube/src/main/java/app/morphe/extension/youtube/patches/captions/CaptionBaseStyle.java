/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.graphics.Typeface;

import androidx.annotation.Nullable;

/**
 * Fixed caption defaults that replace the Android caption preferences in the native presenters.
 * They match Android's default preset, so the Morphe appearance settings are the only user styling.
 */
@SuppressWarnings("unused")
public final class CaptionBaseStyle {
    private CaptionBaseStyle() {}

    public static int foregroundColor() { return 0xFFFFFFFF; }
    public static int backgroundColor() { return 0xFF000000; }
    /** Android's "no window" color: fully transparent blue. */
    public static int windowColor() { return 0x000000FF; }
    public static int edgeColor() { return 0xFF000000; }
    public static int edgeType() { return 0; }
    /** False keeps the native fallback background, including the alternate presenter opacity. */
    public static boolean hasBackgroundColor() { return false; }
    @Nullable
    public static Typeface typeface() { return null; }
    public static float fontScale() { return 1f; }
}
