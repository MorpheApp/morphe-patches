/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.graphics.Color;
import android.graphics.Typeface;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.accessibility.CaptioningManager;

import androidx.annotation.Nullable;

/** Ordinary caption defaults shared by native windows, external rows and previews. */
@SuppressWarnings("unused")
public final class CaptionBaseStyle {
    private static final int LINE_BACKGROUND = 0xCC000000;
    private static final int TRANSPARENT_WINDOW = 0x000000FF;
    private static final int FONT_FLOOR_SP = 13;
    private static final int FONT_REFERENCE_SP = 14;

    private CaptionBaseStyle() {}

    public static int foregroundColor() { return Color.WHITE; }
    public static int backgroundColor() { return LINE_BACKGROUND; }
    /** Android's "no window" color: fully transparent blue. */
    public static int windowColor() { return TRANSPARENT_WINDOW; }
    public static int edgeColor() { return Color.BLACK; }
    public static int edgeType() { return CaptioningManager.CaptionStyle.EDGE_TYPE_NONE; }
    public static boolean hasBackgroundColor() { return true; }
    @Nullable
    public static Typeface typeface() { return null; }
    public static float fontScale() { return 1f; }

    static float fontPixels(DisplayMetrics metrics, float width, float height, int percentage) {
        final float base = CaptionViewportPolicy.ordinaryFontPixels(width, height,
                TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, FONT_FLOOR_SP, metrics),
                TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, FONT_REFERENCE_SP, metrics));
        return CaptionViewportPolicy.scaleFontSize(base, percentage);
    }
}
