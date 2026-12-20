/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.liquidglass;

import android.content.res.ColorStateList;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.widget.Switch;

import app.morphe.extension.shared.theme.ThemeUtils;

/**
 * Resolves Morphe's live in-app light, dark, or AMOLED dialog theme directly via {@link ThemeUtils}.
 */
public final class MorpheSettingsHelper {

    // Matches Morphe's CustomDialog metrics.
    public static final float DIALOG_WIDTH_FRACTION = 0.90f;
    public static final float DIALOG_CORNER_DP = 28f;
    public static final float CARD_CORNER_DP = 16f;
    public static final float PREVIEW_CORNER_DP = 20f;
    public static final float PILL_CORNER_DP = 999f;

    public static final class ThemeColors {
        public final boolean isDark;
        public final int dialogBg;
        public final int cardBg;
        public final int titleColor;
        public final int subColor;
        public final int faintColor;
        public final int strokeColor;
        public final int accent;
        public final int onAccent;
        public final int secondaryBg;
        public final int secondaryText;

        ThemeColors(
                boolean isDark,
                int dialogBg,
                int cardBg,
                int titleColor,
                int subColor,
                int faintColor,
                int strokeColor,
                int accent,
                int onAccent,
                int secondaryBg,
                int secondaryText
        ) {
            this.isDark = isDark;
            this.dialogBg = dialogBg;
            this.cardBg = cardBg;
            this.titleColor = titleColor;
            this.subColor = subColor;
            this.faintColor = faintColor;
            this.strokeColor = strokeColor;
            this.accent = accent;
            this.onAccent = onAccent;
            this.secondaryBg = secondaryBg;
            this.secondaryText = secondaryText;
        }
    }

    private MorpheSettingsHelper() {
    }

    public static ThemeColors resolveTheme(Context context) {
        final int dialogBg = ThemeUtils.getDialogBackgroundColor();
        final int titleColor = ThemeUtils.getDialogTitleColor();
        final int subColor = ThemeUtils.getDialogSecondaryTextColor();
        final int faintColor = ThemeUtils.getDialogFaintColor();
        final int accent = ThemeUtils.getOkButtonBackgroundColor();
        final int onAccent = ThemeUtils.getOkButtonTextColor();
        final int secondaryBg = ThemeUtils.getCancelOrNeutralButtonBackgroundColor();
        final int secondaryText = ThemeUtils.getCancelOrNeutralButtonTextColor();

        final int luma = (299 * Color.red(dialogBg) + 587 * Color.green(dialogBg) + 114 * Color.blue(dialogBg)) / 1000;
        final boolean isDark = luma < 128;
        final int cardBg = blendOver(dialogBg, isDark ? 0x12FFFFFF : 0x0A000000);
        final int strokeColor = withAlpha(titleColor, isDark ? 0x1E : 0x14);

        return new ThemeColors(
                isDark, dialogBg, cardBg, titleColor, subColor, faintColor,
                strokeColor, accent, onAccent, secondaryBg, secondaryText
        );
    }

    public static void applySwitchTheme(Switch sw, ThemeColors theme) {
        final int onColor = theme.isDark ? 0xFF3EA6FF : 0xFF065FD4;
        final int offThumb = theme.isDark ? 0xFFCFCFCF : 0xFFFAFAFA;
        final int offTrack = theme.isDark ? 0xFF666666 : 0xFFB0B0B0;
        sw.setThumbTintList(new ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}},
                new int[]{onColor, offThumb}
        ));
        sw.setTrackTintList(new ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}},
                new int[]{onColor, offTrack}
        ));
    }

    public static GradientDrawable makeRoundedRect(int fillColor, float radiusPx, int strokeWidthPx, int strokeColor) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(fillColor);
        bg.setCornerRadius(radiusPx);
        if (strokeWidthPx > 0 && Color.alpha(strokeColor) > 0) {
            bg.setStroke(strokeWidthPx, strokeColor);
        }
        return bg;
    }

    public static int withAlpha(int color, int alphaByte) {
        final int a = Math.max(0, Math.min(255, alphaByte));
        return (color & 0x00FFFFFF) | (a << 24);
    }

    private static int blendOver(int base, int overlay) {
        final float a = Color.alpha(overlay) / 255f;
        final int r = Math.round(Color.red(overlay) * a + Color.red(base) * (1f - a));
        final int g = Math.round(Color.green(overlay) * a + Color.green(base) * (1f - a));
        final int b = Math.round(Color.blue(overlay) * a + Color.blue(base) * (1f - a));
        return Color.rgb(r, g, b);
    }
}
