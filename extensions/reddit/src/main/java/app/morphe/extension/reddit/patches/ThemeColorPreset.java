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

import java.util.Locale;

import app.morphe.extension.reddit.patches.ThemePatch.ThemeAccent;
import app.morphe.extension.reddit.patches.ThemePatch.ThemeBackground;
import app.morphe.extension.reddit.settings.Settings;

public enum ThemeColorPreset {
    REDDIT(new ModeColors(ThemeBackground.APP_DEFAULT, ThemeBackground.APP_DEFAULT, ThemeBackground.APP_DEFAULT),
            new ModeColors(ThemeBackground.APP_DEFAULT, ThemeBackground.APP_DEFAULT, ThemeBackground.APP_DEFAULT),
            ThemeAccent.APP_DEFAULT, null),
    AMOLED(new ModeColors(ThemeBackground.APP_DEFAULT, ThemeBackground.APP_DEFAULT, ThemeBackground.APP_DEFAULT),
            new ModeColors(ThemeBackground.PURE_BLACK, ThemeBackground.PURE_BLACK, ThemeBackground.APP_DEFAULT),
            ThemeAccent.APP_DEFAULT, null),
    WALLPAPER(new ModeColors(ThemeBackground.MATERIAL_YOU_NEUTRAL, ThemeBackground.APP_DEFAULT, ThemeBackground.MATERIAL_YOU_SECONDARY),
            new ModeColors(ThemeBackground.MATERIAL_YOU_NEUTRAL, ThemeBackground.APP_DEFAULT, ThemeBackground.MATERIAL_YOU_SECONDARY),
            ThemeAccent.MATERIAL_YOU_PRIMARY, null),
    CATPPUCCIN(new ModeColors(ThemeBackground.CATPPUCCIN, ThemeBackground.CUSTOM, ThemeBackground.APP_DEFAULT, "#DCE0E8"),
            new ModeColors(ThemeBackground.CATPPUCCIN, ThemeBackground.CUSTOM, ThemeBackground.APP_DEFAULT, "#11111B"),
            ThemeAccent.CUSTOM, "#8839EF"),
    ROSE(new ModeColors(ThemeBackground.PINK, ThemeBackground.CUSTOM, ThemeBackground.APP_DEFAULT, "#F8BBD0"),
            new ModeColors(ThemeBackground.PINK, ThemeBackground.CUSTOM, ThemeBackground.APP_DEFAULT, "#1C0E15"),
            ThemeAccent.CUSTOM, "#D81B60"),
    OCEAN(new ModeColors(ThemeBackground.BLUE, ThemeBackground.CUSTOM, ThemeBackground.APP_DEFAULT, "#C9DDFA"),
            new ModeColors(ThemeBackground.BLUE, ThemeBackground.CUSTOM, ThemeBackground.APP_DEFAULT, "#0B1420"),
            ThemeAccent.CUSTOM, "#1E66F5"),
    FOREST(new ModeColors(ThemeBackground.GREEN, ThemeBackground.CUSTOM, ThemeBackground.APP_DEFAULT, "#CDE8D4"),
            new ModeColors(ThemeBackground.GREEN, ThemeBackground.CUSTOM, ThemeBackground.APP_DEFAULT, "#0B1710"),
            ThemeAccent.CUSTOM, "#2E7D32");

    public record ModeColors(
            ThemeBackground background,
            ThemeBackground canvas,
            ThemeBackground boxes,
            @Nullable String canvasColor
    ) {
        ModeColors(ThemeBackground background, ThemeBackground canvas, ThemeBackground boxes) {
            this(background, canvas, boxes, null);
        }
    }

    public record PreviewColors(
            @ColorInt int background,
            @ColorInt int canvas,
            @ColorInt int boxes,
            @ColorInt int foreground,
            @ColorInt int upvote,
            @ColorInt int outline
    ) {
    }

    final ModeColors light;
    final ModeColors dark;
    final ThemeAccent accent;
    @Nullable
    final String accentColor;

    ThemeColorPreset(ModeColors light, ModeColors dark, ThemeAccent accent, @Nullable String accentColor) {
        this.light = light;
        this.dark = dark;
        this.accent = accent;
        this.accentColor = accentColor;
    }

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
        Settings.THEME_LIGHT.save(light.background);
        Settings.THEME_LIGHT_CANVAS.save(light.canvas);
        if (light.canvasColor != null) {
            Settings.THEME_LIGHT_CANVAS_COLOR.save(light.canvasColor);
        }
        Settings.THEME_LIGHT_SECONDARY.save(light.boxes);
        Settings.THEME_DARK.save(dark.background);
        Settings.THEME_DARK_CANVAS.save(dark.canvas);
        if (dark.canvasColor != null) {
            Settings.THEME_DARK_CANVAS_COLOR.save(dark.canvasColor);
        }
        Settings.THEME_DARK_SECONDARY.save(dark.boxes);
        if (ThemePatch.isAccentSupported()) {
            Settings.THEME_ACCENT.save(accent);
            if (accentColor != null) {
                Settings.THEME_ACCENT_COLOR.save(accentColor);
            }
        }
    }

    public boolean matches() {
        return Settings.THEME_LIGHT.get() == light.background
                && Settings.THEME_LIGHT_CANVAS.get() == light.canvas
                && (light.canvasColor == null || light.canvasColor.equalsIgnoreCase(Settings.THEME_LIGHT_CANVAS_COLOR.get()))
                && Settings.THEME_LIGHT_SECONDARY.get() == light.boxes
                && Settings.THEME_DARK.get() == dark.background
                && Settings.THEME_DARK_CANVAS.get() == dark.canvas
                && (dark.canvasColor == null || dark.canvasColor.equalsIgnoreCase(Settings.THEME_DARK_CANVAS_COLOR.get()))
                && Settings.THEME_DARK_SECONDARY.get() == dark.boxes
                && (!ThemePatch.isAccentSupported()
                || (Settings.THEME_ACCENT.get() == accent
                && (accentColor == null || accentColor.equalsIgnoreCase(Settings.THEME_ACCENT_COLOR.get()))));
    }
}
