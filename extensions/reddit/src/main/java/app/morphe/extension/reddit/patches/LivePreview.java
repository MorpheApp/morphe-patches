/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7381
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.content.Context;
import android.graphics.Color;
import android.view.View;

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;

import app.morphe.extension.reddit.patches.ThemePatch.PreviewColors;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.IntegerSetting;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;

/**
 * Base class for live settings previews.
 * Reads the current saved settings so restart-only options show their result immediately.
 */
public abstract class LivePreview extends View {

    private static final float MUTED_BLEND = 0.38f;
    private static final float DIVIDER_BLEND = 0.12f;

    private static final int BG_LIGHT = Color.WHITE;
    private static final int BG_DARK = 0xFF14181E;
    private static final int CANVAS_LIGHT = 0xFFEEF1F3;
    private static final int CANVAS_DARK = 0xFF181C1F;
    private static final int BOXES_LIGHT = 0xFFE5EBEE;
    private static final int BOXES_DARK = 0xFF2A3236;
    private static final int FG_LIGHT = 0xFF181C1F;
    private static final int FG_DARK = 0xFFEEF1F3;
    private static final int MUTED_LIGHT = 0xFF5C6C74;
    private static final int MUTED_DARK = 0xFF8BA2AD;
    private static final int OUTLINE_LIGHT = 0x33000000;
    private static final int OUTLINE_DARK = 0x33FFFFFF;
    private static final int DIVIDER_LIGHT = 0x1F000000;
    private static final int DIVIDER_DARK = 0x1FFFFFFF;
    private static final int ACCENT_BUTTON = 0xFF1870F4;

    /**
     * Setting of a slider that is not saved yet, and its value.
     */
    @Nullable
    private IntegerSetting pendingSetting;
    private int pendingValue;

    boolean darkMode;
    @ColorInt
    int backgroundColor = BG_LIGHT;
    @ColorInt
    int canvasColor = CANVAS_LIGHT;
    @ColorInt
    int boxesColor = BOXES_LIGHT;
    @ColorInt
    int foregroundColor = FG_LIGHT;
    @ColorInt
    int accentContentColor = FG_LIGHT;
    @ColorInt
    int accentButtonColor = ACCENT_BUTTON;
    @ColorInt
    int mutedColor = MUTED_LIGHT;
    @ColorInt
    int outlineColor = OUTLINE_LIGHT;
    @ColorInt
    int dividerColor = DIVIDER_LIGHT;

    protected LivePreview(Context context) {
        super(context);
    }

    /**
     * Reads the current settings again.
     */
    public abstract void refresh();

    /**
     * Shows the value of a slider that is not saved yet.
     */
    public final void setPendingValue(IntegerSetting setting, int value) {
        pendingSetting = setting;
        pendingValue = value;
        refresh();
    }

    final int getValue(IntegerSetting setting) {
        return SeekBarPreference.clampToRange(setting, setting == pendingSetting ? pendingValue : setting.get());
    }

    /**
     * Reads the colors of the Theme patch settings, or the stock colors if the patch is not included.
     */
    final void readThemeColors() {
        darkMode = Utils.isDarkModeEnabled();
        if (ThemePatch.isPatchIncluded()) {
            PreviewColors colors = ThemePatch.getPreviewColors(darkMode, false);
            backgroundColor = colors.background();
            canvasColor = colors.canvas();
            boxesColor = colors.boxes();
            foregroundColor = colors.foreground();
            accentContentColor = colors.accentContent();
            accentButtonColor = colors.accentButton();
            outlineColor = colors.outline();
            mutedColor = ThemePatch.blendOpaque(foregroundColor, backgroundColor, MUTED_BLEND);
            dividerColor = ThemePatch.blendOpaque(backgroundColor, foregroundColor, DIVIDER_BLEND);
        } else {
            backgroundColor = darkMode ? BG_DARK : BG_LIGHT;
            canvasColor = darkMode ? CANVAS_DARK : CANVAS_LIGHT;
            boxesColor = darkMode ? BOXES_DARK : BOXES_LIGHT;
            foregroundColor = darkMode ? FG_DARK : FG_LIGHT;
            accentContentColor = foregroundColor;
            accentButtonColor = ACCENT_BUTTON;
            outlineColor = darkMode ? OUTLINE_DARK : OUTLINE_LIGHT;
            mutedColor = darkMode ? MUTED_DARK : MUTED_LIGHT;
            dividerColor = darkMode ? DIVIDER_DARK : DIVIDER_LIGHT;
        }
    }

    @ColorInt
    static int toArgb(long composeColor) {
        return (int) (composeColor >>> 32);
    }
}
