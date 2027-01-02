/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6649
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.os.Build;

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

import app.morphe.extension.reddit.patches.ThemePatch.PreviewColors;
import app.morphe.extension.reddit.patches.ThemePatch.ThemeAccent;
import app.morphe.extension.reddit.patches.ThemePatch.ThemeBackground;
import app.morphe.extension.reddit.patches.ThemePatch.ThemeColorRole;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.settings.Setting;

/**
 * A theme that sets every theme color at once.
 */
public enum ThemeColorPreset {
    REDDIT(ModeColors.APP_DEFAULT, ModeColors.APP_DEFAULT, ThemeAccent.APP_DEFAULT, 0),
    AMOLED(ModeColors.APP_DEFAULT,
            new ModeColors(ThemeBackground.PURE_BLACK, ThemeBackground.PURE_BLACK, ThemeBackground.APP_DEFAULT, 0),
            ThemeAccent.APP_DEFAULT, 0),
    WALLPAPER(ModeColors.WALLPAPER, ModeColors.WALLPAPER, ThemeAccent.MATERIAL_YOU_PRIMARY, 0),
    CATPPUCCIN(ModeColors.customCanvas(ThemeBackground.CATPPUCCIN, 0xFFDCE0E8),
            ModeColors.customCanvas(ThemeBackground.CATPPUCCIN, 0xFF11111B),
            ThemeAccent.CUSTOM, 0xFF8839EF),
    ROSE(ModeColors.customCanvas(ThemeBackground.PINK, 0xFFF8BBD0),
            ModeColors.customCanvas(ThemeBackground.PINK, 0xFF1C0E15),
            ThemeAccent.CUSTOM, 0xFFD81B60),
    OCEAN(ModeColors.customCanvas(ThemeBackground.BLUE, 0xFFC9DDFA),
            ModeColors.customCanvas(ThemeBackground.BLUE, 0xFF0B1420),
            ThemeAccent.CUSTOM, 0xFF1E66F5),
    FOREST(ModeColors.customCanvas(ThemeBackground.GREEN, 0xFFCDE8D4),
            ModeColors.customCanvas(ThemeBackground.GREEN, 0xFF0B1710),
            ThemeAccent.CUSTOM, 0xFF2E7D32);

    /**
     * Colors of the light or dark theme.
     *
     * @param canvasColor Color of a {@link ThemeBackground#CUSTOM} canvas.
     */
    record ModeColors(ThemeBackground background,
                      ThemeBackground canvas,
                      ThemeBackground secondary,
                      @ColorInt int canvasColor) {
        private static final ModeColors APP_DEFAULT = new ModeColors(ThemeBackground.APP_DEFAULT,
                ThemeBackground.APP_DEFAULT, ThemeBackground.APP_DEFAULT, 0);
        private static final ModeColors WALLPAPER = new ModeColors(ThemeBackground.MATERIAL_YOU_NEUTRAL,
                ThemeBackground.APP_DEFAULT, ThemeBackground.MATERIAL_YOU_SECONDARY, 0);

        private static ModeColors customCanvas(ThemeBackground background, @ColorInt int canvasColor) {
            return new ModeColors(background, ThemeBackground.CUSTOM, ThemeBackground.APP_DEFAULT, canvasColor);
        }

        ThemeBackground getColor(ThemeColorRole role) {
            return switch (role) {
                case BACKGROUND -> background;
                case CANVAS -> canvas;
                case SECONDARY -> secondary;
            };
        }

        /**
         * @return The color used if the role is {@link ThemeBackground#CUSTOM}.
         */
        @ColorInt
        int getCustomColor(ThemeColorRole role) {
            return role == ThemeColorRole.CANVAS ? canvasColor : 0;
        }
    }

    /**
     * Value a preset gives to a setting.
     */
    record PresetValue<T>(Setting<T> setting, T value) {
        void save() {
            setting.save(value);
        }

        boolean matches(Object current) {
            // Custom colors can be saved in lower case.
            return value instanceof String color
                    ? color.equalsIgnoreCase((String) current)
                    : value.equals(current);
        }
    }

    private final ModeColors light;
    private final ModeColors dark;
    final ThemeAccent accent;
    /**
     * Color of a {@link ThemeAccent#CUSTOM} accent.
     */
    @ColorInt
    final int accentColor;

    /**
     * The settings this theme sets. Apply and match use the same list, so a theme
     * is always marked after it is applied.
     */
    final List<PresetValue<?>> values = new ArrayList<>();

    ThemeColorPreset(ModeColors light, ModeColors dark, ThemeAccent accent, @ColorInt int accentColor) {
        this.light = light;
        this.dark = dark;
        this.accent = accent;
        this.accentColor = accentColor;

        for (ThemeColorRole role : ThemeColorRole.values()) {
            addValues(role, false);
            addValues(role, true);
        }
        // Without accent support the accent settings do nothing.
        if (ThemePatch.isAccentSupported()) {
            values.add(new PresetValue<>(Settings.THEME_ACCENT, accent));
            if (accent == ThemeAccent.CUSTOM) {
                values.add(new PresetValue<>(Settings.THEME_ACCENT_COLOR, toColorString(accentColor)));
            }
        }
    }

    private void addValues(ThemeColorRole role, boolean darkMode) {
        ModeColors mode = getModeColors(darkMode);
        ThemeBackground background = mode.getColor(role);
        values.add(new PresetValue<>(role.getSetting(darkMode), background));
        if (background == ThemeBackground.CUSTOM) {
            values.add(new PresetValue<>(role.getColorSetting(darkMode),
                    toColorString(mode.getCustomColor(role))));
        }
    }

    private static String toColorString(@ColorInt int color) {
        // ColorPickerPreference.getColorString() loads resources that do not exist in unit tests.
        // Not the locale of the device, which can format digits that Color.parseColor() rejects.
        return String.format(Locale.US, "#%06X", color & 0x00FFFFFF);
    }

    ModeColors getModeColors(boolean darkMode) {
        return darkMode ? dark : light;
    }

    /**
     * 'Material You' colors need Android 12.
     */
    public boolean isAvailable() {
        return this != WALLPAPER || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
    }

    public String getName() {
        return str("morphe_theme_card_" + name().toLowerCase(Locale.ROOT));
    }

    public PreviewColors getPreviewColors(boolean darkMode) {
        return ThemePatch.getPreviewColors(this, darkMode);
    }

    public void apply() {
        for (PresetValue<?> value : values) {
            value.save();
        }
    }

    /**
     * @return The first available theme whose values all match {@code values}, or null.
     */
    @Nullable
    public static ThemeColorPreset find(Function<Setting<?>, Object> values) {
        for (ThemeColorPreset preset : values()) {
            if (preset.isAvailable() && preset.matches(values)) {
                return preset;
            }
        }
        return null;
    }

    public boolean matches() {
        return matches(Setting::get);
    }

    private boolean matches(Function<Setting<?>, Object> reader) {
        for (PresetValue<?> value : values) {
            if (!value.matches(reader.apply(value.setting))) {
                return false;
            }
        }
        return true;
    }
}
