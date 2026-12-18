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
import android.view.accessibility.CaptioningManager.CaptionStyle;

import androidx.annotation.Nullable;

import app.morphe.extension.youtube.settings.Settings;

/** Ordinary caption defaults shared by native windows, external rows and previews. */
@SuppressWarnings("unused")
public final class CaptionBaseStyle {
    private static final int LINE_BACKGROUND = 0xCC000000;
    private static final int TRANSPARENT_WINDOW = 0x000000FF;
    private static final int FONT_FLOOR_SP = 13;
    private static final int FONT_REFERENCE_SP = 14;

    private CaptionBaseStyle() {}

    // The native measurement paint lacks the text color. Share the last system
    // foreground with the two overlay rows without polling Android on each frame.
    private static volatile int overlayForeground = Color.WHITE;

    static int overlayForeground() { return overlayForeground; }
    static int backgroundColor() { return LINE_BACKGROUND; }
    static int windowColor() { return TRANSPARENT_WINDOW; }
    @Nullable static Typeface typeface() { return null; }

    public static int foregroundColor(CaptionStyle style) {
        if (Settings.MORPHE_CAPTION_STYLE_ACTIVE) return Color.WHITE;
        if (Settings.CAPTIONS_ACTIVE) overlayForeground = style.foregroundColor;
        return style.foregroundColor;
    }

    public static int backgroundColor(CaptionStyle style) {
        return Settings.MORPHE_CAPTION_STYLE_ACTIVE ? backgroundColor() : style.backgroundColor;
    }

    public static int windowColor(CaptionStyle style) {
        return Settings.MORPHE_CAPTION_STYLE_ACTIVE ? windowColor() : style.windowColor;
    }

    public static int edgeColor(CaptionStyle style) {
        return Settings.MORPHE_CAPTION_STYLE_ACTIVE ? Color.BLACK : style.edgeColor;
    }

    public static int edgeType(CaptionStyle style) {
        return Settings.MORPHE_CAPTION_STYLE_ACTIVE ? CaptionStyle.EDGE_TYPE_NONE : style.edgeType;
    }

    public static boolean hasBackgroundColor(CaptionStyle style) {
        return Settings.MORPHE_CAPTION_STYLE_ACTIVE || style.hasBackgroundColor();
    }

    @Nullable
    public static Typeface typeface(CaptionStyle style) {
        return Settings.MORPHE_CAPTION_STYLE_ACTIVE ? typeface() : style.getTypeface();
    }

    public static float fontScale(CaptioningManager manager) {
        return Settings.MORPHE_CAPTION_STYLE_ACTIVE ? 1f : manager.getFontScale();
    }

    public static float fontScale(float scale) {
        return Settings.MORPHE_CAPTION_STYLE_ACTIVE ? 1f : scale;
    }

    // Community cues have no native caption window to supply a scaled font.
    static float androidFontPixels(DisplayMetrics metrics, float scale) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, FONT_REFERENCE_SP, metrics) * scale;
    }

    static float fontPixels(DisplayMetrics metrics, float width, float height, int percentage) {
        final float base = CaptionViewportPolicy.ordinaryFontPixels(width, height,
                TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, FONT_FLOOR_SP, metrics),
                TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, FONT_REFERENCE_SP, metrics));
        return CaptionViewportPolicy.scaleFontSize(base, percentage);
    }
}
