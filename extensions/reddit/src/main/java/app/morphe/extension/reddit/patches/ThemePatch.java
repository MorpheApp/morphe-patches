/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5578
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.View;

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.core.graphics.ColorUtils;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.EnumSetting;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.StringSetting;

@SuppressWarnings("unused")
public final class ThemePatch {

    // Stock colors of the Reddit palettes, as packed Compose sRGB colors.
    private static final long LIGHT_BACKGROUND = toComposeColor(0xFFFFFFFF);
    private static final long DARK_BACKGROUND = toComposeColor(0xFF0E1113);
    private static final long DARK_STRONG_BACKGROUND = toComposeColor(0xFF181C1F);
    private static final long LIGHT_STRONG_CONTAINER_BACKGROUND = toComposeColor(0xFFEEF1F3);
    private static final long DARK_STRONG_CONTAINER_BACKGROUND = toComposeColor(0xFF21272A);
    private static final long LIGHT_WEAK_BACKGROUND = toComposeColor(0xFFF6F8F9);
    private static final long DARK_WEAK_BACKGROUND = toComposeColor(0xFF000000);
    private static final long BLACK = toComposeColor(Color.BLACK);
    private static final long WHITE = toComposeColor(Color.WHITE);
    private static final long TRANSPARENT = toComposeColor(Color.TRANSPARENT);

    private static final int LIGHT_CANVAS = 0xFFEEF1F3;
    private static final int DARK_CANVAS = 0xFF181C1F;

    // Stock fills of the secondary palette.
    private static final int LIGHT_SECONDARY = 0xFFE5EBEE;
    private static final int LIGHT_SECONDARY_HOVERED = 0xFFDBE4E9;
    private static final int LIGHT_SECONDARY_SELECTED = 0xFFC9D7DE;
    private static final int DARK_SECONDARY = 0xFF2A3236;
    private static final int DARK_SECONDARY_HOVERED = 0xFF333D42;
    private static final int DARK_SECONDARY_SELECTED = 0xFF3D494E;

    /**
     * How much of black (light theme) or white (dark theme) is blended into
     * the background for each kind of fill.
     */
    private static final float CANVAS_TINT = 0.04f;
    private static final float LIGHT_STRONG_CONTAINER_TINT = 0.06f;
    private static final float DARK_STRONG_CONTAINER_TINT = 0.08f;
    private static final float LIGHT_SECONDARY_TINT = 0.08f;
    private static final float DARK_SECONDARY_TINT = 0.12f;
    private static final float LIGHT_SECONDARY_HOVERED_TINT = 0.12f;
    private static final float DARK_SECONDARY_HOVERED_TINT = 0.16f;
    private static final float LIGHT_SECONDARY_SELECTED_TINT = 0.18f;
    private static final float DARK_SECONDARY_SELECTED_TINT = 0.22f;

    /**
     * Minimum contrast of text on a tinted fill (WCAG AA).
     */
    private static final double MIN_TEXT_CONTRAST = 4.5;

    /**
     * Colors darker than this are of the dark theme.
     */
    private static final double DARK_LUMINANCE = 0.5;

    /**
     * Prefix of the XML styles with the Material You colors of the older screens, added during patching.
     */
    private static final String LEGACY_STYLE_PREFIX = "MorpheThemeLegacy";

    /**
     * Prefix of the accent color copies of the Reddit logos, added during patching.
     * Followed by the accent palette number.
     */
    static final String ACCENT_LOGO_PREFIX = "morphe_theme_accent";

    /**
     * Original logo drawable ids to their accent color copies.
     */
    private static final Map<Integer, Integer> accentLogos = new HashMap<>();

    /**
     * Stock blue accent ramp of the Compose palette, light to dark.
     */
    private static final int[] ACCENT_RAMP = {
            0xFFF7F8FD, 0xFFEEF0FB, 0xFFE6E9FB, 0xFFDCE2FB,
            0xFFB8C5FC, 0xFF90A9FD, 0xFF648EFC, 0xFF1870F4,
            0xFF115BCA, 0xFF0A449B, 0xFF0A2F6C, 0xFF0A1A3F,
            0xFF07102B
    };

    /**
     * Stock brand orange colors.
     */
    private static final int[] BRAND_ORANGE = {
            0xFFD93900, 0xFFFF4500, 0xFFAE2C00, 0xFF842100,
            0xFFFF895D, 0xFFFF8864
    };

    /**
     * Lightness of each step of the ramp built from a custom accent color.
     */
    private static final double[] CUSTOM_ACCENT_LIGHTNESS = {
            100, 99, 95, 90, 80, 70, 60, 50, 40, 30, 20, 10, 0
    };
    /**
     * Distance in lightness from white and black where a custom accent ramp starts losing its color.
     */
    private static final double CUSTOM_ACCENT_CHROMA_FADE = 40.0;

    static final double BRAND_DARK_L = 80.0;
    static final double BRAND_LIGHT_L = 40.0;
    private static final double PRIMARY_DARK_THRESHOLD_L = 25.0;
    private static final double PRIMARY_LIGHT_THRESHOLD_L = 85.0;
    static final double PRIMARY_DARK_TARGET_L = 40.0;
    static final double PRIMARY_LIGHT_TARGET_L = 80.0;
    static final float PREVIEW_OUTLINE_BLEND = 0.2f;

    /**
     * Alpha of the accent colored pill behind the selected navigation button.
     */
    private static final int PILL_ALPHA_LIGHT = 0x33;
    private static final int PILL_ALPHA_DARK = 0x47;

    /**
     * Bit of the Compose default parameters mask that marks the tint of the
     * top app bar navigation icon as not passed.
     */
    private static final int MENU_ICON_TINT_DEFAULT_BIT = 1 << 3;

    /**
     * A tonal palette of the Material You system colors, light to dark.
     */
    private enum SystemPalette {
        NEUTRAL("Neutral"),
        PRIMARY("Primary"),
        SECONDARY("Secondary"),
        TERTIARY("Tertiary");

        /**
         * Shades of the palette colors, in the order of {@link #getColorIds()}.
         * Same as SHADE_LADDER of the patch that adds the legacy styles.
         */
        private static final int[] SHADES = {0, 10, 50, 100, 200, 300, 400, 500, 600, 700, 800, 900, 1000};

        /**
         * Name of the palette in the legacy style names.
         */
        private final String legacyStyleName;

        SystemPalette(String legacyStyleName) {
            this.legacyStyleName = legacyStyleName;
        }

        @RequiresApi(Build.VERSION_CODES.S)
        @ColorInt
        private int getColor(Context context, int shade) {
            return context.getColor(getColorIds()[Arrays.binarySearch(SHADES, shade)]);
        }

        @RequiresApi(Build.VERSION_CODES.S)
        private int[] getColorIds() {
            return switch (this) {
                case NEUTRAL -> new int[]{
                        android.R.color.system_neutral1_0, android.R.color.system_neutral1_10, android.R.color.system_neutral1_50,
                        android.R.color.system_neutral1_100, android.R.color.system_neutral1_200, android.R.color.system_neutral1_300,
                        android.R.color.system_neutral1_400, android.R.color.system_neutral1_500, android.R.color.system_neutral1_600,
                        android.R.color.system_neutral1_700, android.R.color.system_neutral1_800, android.R.color.system_neutral1_900,
                        android.R.color.system_neutral1_1000
                };
                case PRIMARY -> new int[]{
                        android.R.color.system_accent1_0, android.R.color.system_accent1_10, android.R.color.system_accent1_50,
                        android.R.color.system_accent1_100, android.R.color.system_accent1_200, android.R.color.system_accent1_300,
                        android.R.color.system_accent1_400, android.R.color.system_accent1_500, android.R.color.system_accent1_600,
                        android.R.color.system_accent1_700, android.R.color.system_accent1_800, android.R.color.system_accent1_900,
                        android.R.color.system_accent1_1000
                };
                case SECONDARY -> new int[]{
                        android.R.color.system_accent2_0, android.R.color.system_accent2_10, android.R.color.system_accent2_50,
                        android.R.color.system_accent2_100, android.R.color.system_accent2_200, android.R.color.system_accent2_300,
                        android.R.color.system_accent2_400, android.R.color.system_accent2_500, android.R.color.system_accent2_600,
                        android.R.color.system_accent2_700, android.R.color.system_accent2_800, android.R.color.system_accent2_900,
                        android.R.color.system_accent2_1000
                };
                case TERTIARY -> new int[]{
                        android.R.color.system_accent3_0, android.R.color.system_accent3_10, android.R.color.system_accent3_50,
                        android.R.color.system_accent3_100, android.R.color.system_accent3_200, android.R.color.system_accent3_300,
                        android.R.color.system_accent3_400, android.R.color.system_accent3_500, android.R.color.system_accent3_600,
                        android.R.color.system_accent3_700, android.R.color.system_accent3_800, android.R.color.system_accent3_900,
                        android.R.color.system_accent3_1000
                };
            };
        }
    }

    public enum ThemeBackground {
        APP_DEFAULT(0xFFFFFFFF, 0xFF0E1113),
        PURE_BLACK(Color.WHITE, Color.BLACK),
        MATERIAL_YOU_NEUTRAL(SystemPalette.NEUTRAL),
        MATERIAL_YOU_PRIMARY(SystemPalette.PRIMARY),
        MATERIAL_YOU_SECONDARY(SystemPalette.SECONDARY),
        MATERIAL_YOU_TERTIARY(SystemPalette.TERTIARY),
        CATPPUCCIN(0xFFE6E9EF, 0xFF181825),
        PINK(0xFFFCCFF3, 0xFF290025),
        BLUE(0xFFD1E0FF, 0xFF001029),
        GREEN(0xFFCCFFCC, 0xFF002905),
        YELLOW(0xFFFDFFCC, 0xFF282900),
        ORANGE(0xFFFFE6CC, 0xFF291800),
        RED(0xFFFFD6D6, 0xFF290000),
        /** Uses the color of {@link Settings#THEME_LIGHT_COLOR} or {@link Settings#THEME_DARK_COLOR}. */
        CUSTOM(0, 0);

        /**
         * Static colors, or 0 for presets whose color is resolved at runtime.
         */
        private final int light;
        private final int dark;
        /**
         * Palette of a 'Material You' preset, otherwise null.
         */
        @Nullable
        private final SystemPalette systemPalette;

        ThemeBackground(SystemPalette systemPalette) {
            this.light = 0;
            this.dark = 0;
            this.systemPalette = systemPalette;
        }

        ThemeBackground(int light, int dark) {
            this.light = light;
            this.dark = dark;
            this.systemPalette = null;
        }

        public boolean isMaterialYou() {
            return systemPalette != null;
        }

        /**
         * Pure black is only a dark theme color, and 'Material You' colors need Android 12.
         */
        public boolean isAvailable(boolean darkTheme) {
            return (this != PURE_BLACK || darkTheme)
                    && (systemPalette == null || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S);
        }

        @ColorInt
        public int getColor(Context context, boolean darkTheme, StringSetting customColorSetting) {
            if (this == PURE_BLACK && !darkTheme) {
                return APP_DEFAULT.getColor(context, false, customColorSetting);
            }
            if (this == CUSTOM) {
                return parseCustomColor(customColorSetting);
            }
            if (systemPalette != null) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                    return APP_DEFAULT.getColor(context, darkTheme, customColorSetting);
                }
                final int shade = Settings.THEME_MATERIAL_YOU_STRENGTH.get()
                        .getShade(systemPalette == SystemPalette.NEUTRAL, darkTheme);
                return systemPalette.getColor(context, shade);
            }
            return darkTheme ? dark : light;
        }

        /**
         * @return The name of the Material You preset in the legacy style names, or null if it is not one.
         */
        @Nullable
        private String getLegacyStyleName() {
            return systemPalette == null ? null : systemPalette.legacyStyleName;
        }
    }

    /**
     * How strong the colors of the 'Material You' background presets are.
     * The shades are the same as LegacyStrength of the patch that adds the legacy styles.
     */
    public enum ThemeStrength {
        LIGHT("Light", 900, 50, 900, 100),
        MEDIUM("Medium", 900, 100, 800, 200),
        VIVID("Vivid", 800, 200, 700, 300);

        /**
         * Name of the strength in the legacy style names.
         */
        private final String legacyStyleName;
        private final int neutralDarkShade;
        private final int neutralLightShade;
        private final int accentDarkShade;
        private final int accentLightShade;

        ThemeStrength(String legacyStyleName, int neutralDarkShade, int neutralLightShade,
                      int accentDarkShade, int accentLightShade) {
            this.legacyStyleName = legacyStyleName;
            this.neutralDarkShade = neutralDarkShade;
            this.neutralLightShade = neutralLightShade;
            this.accentDarkShade = accentDarkShade;
            this.accentLightShade = accentLightShade;
        }

        private int getShade(boolean neutral, boolean darkTheme) {
            if (neutral) {
                return darkTheme ? neutralDarkShade : neutralLightShade;
            }
            return darkTheme ? accentDarkShade : accentLightShade;
        }
    }

    public enum ThemeAccent {
        APP_DEFAULT(0xFF1870F4, 1),
        MATERIAL_YOU_PRIMARY(SystemPalette.PRIMARY, 1),
        MATERIAL_YOU_SECONDARY(SystemPalette.SECONDARY, 2),
        MATERIAL_YOU_TERTIARY(SystemPalette.TERTIARY, 3),
        /** Uses the color of {@link Settings#THEME_ACCENT_COLOR}. */
        CUSTOM(0, 1);

        /**
         * Shade of the swatch color of a 'Material You' preset.
         */
        private static final int SWATCH_SHADE = 500;

        /**
         * Color, or 0 for presets whose color is resolved at runtime.
         */
        private final int color;
        /**
         * Palette of a 'Material You' preset, otherwise null.
         */
        @Nullable
        private final SystemPalette systemPalette;
        /**
         * Number of the generated Reddit logo set.
         */
        private final int logoPalette;

        ThemeAccent(SystemPalette systemPalette, int logoPalette) {
            this.color = 0;
            this.systemPalette = systemPalette;
            this.logoPalette = logoPalette;
        }

        ThemeAccent(int color, int logoPalette) {
            this.color = color;
            this.systemPalette = null;
            this.logoPalette = logoPalette;
        }

        int getLogoPalette() {
            return logoPalette;
        }

        /**
         * 'Material You' colors need Android 12.
         */
        public boolean isAvailable() {
            return systemPalette == null || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
        }

        public boolean isMaterialYou() {
            return systemPalette != null;
        }

        @ColorInt
        public int getColor(Context context) {
            if (this == CUSTOM) {
                return parseCustomColor(Settings.THEME_ACCENT_COLOR);
            }
            if (systemPalette != null) {
                return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                        ? systemPalette.getColor(context, SWATCH_SHADE)
                        : APP_DEFAULT.color;
            }
            return color;
        }
    }

    /**
     * Available while a background preset of either theme is a 'Material You' preset.
     */
    public static final class MaterialYouStrengthAvailability implements Setting.Availability {
        private final List<EnumSetting<ThemeBackground>> presets;

        @SafeVarargs
        public MaterialYouStrengthAvailability(EnumSetting<ThemeBackground>... presets) {
            this.presets = List.of(presets);
        }

        @Override
        public boolean isAvailable() {
            for (EnumSetting<ThemeBackground> preset : presets) {
                if (preset.get().isMaterialYou()) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.copyOf(presets);
        }
    }

    public static final class CustomColorAvailability implements Setting.Availability {
        private final EnumSetting<?> preset;
        private final Enum<?> custom;

        public CustomColorAvailability(EnumSetting<ThemeBackground> preset) {
            this(preset, ThemeBackground.CUSTOM);
        }

        public CustomColorAvailability(EnumSetting<?> preset, Enum<?> custom) {
            this.preset = preset;
            this.custom = custom;
        }

        @Override
        public boolean isAvailable() {
            return preset.get() == custom;
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(preset);
        }
    }

    /**
     * Colors of one theme.
     */
    private record Palette(int background, int canvas, int weakBackground) {
        private Palette(int background, boolean dark) {
            // The stock canvas is lighter than the background in the dark theme,
            // and darker in the light theme.
            this(background,
                    ColorUtils.blendARGB(background, dark ? Color.WHITE : Color.BLACK, CANVAS_TINT),
                    ColorUtils.blendARGB(background, Color.BLACK, CANVAS_TINT));
        }
    }

    /**
     * Resolved on first use, which is after the app context is set.
     */
    private static final class LegacyThemeIds {
        private static final int CANVAS_ATTR =
                ResourceUtils.getIdentifier(ResourceType.ATTR, "rdt_ds_color_canvas");
    }

    /**
     * Ids of the About tab of profiles.
     * Resolved on first use, which is after the app context is set.
     */
    private static final class ProfileAboutIds {
        private static final int BRAND_OFFICIAL_LABEL =
                ResourceUtils.getIdentifier(ResourceType.ID, "brand_official_label");
        private static final int TROPHIES_TITLE =
                ResourceUtils.getIdentifier(ResourceType.ID, "trophies_title");
    }

    /**
     * Null if the theme uses the app default colors.
     */
    @Nullable
    private static volatile Palette lightPalette;
    @Nullable
    private static volatile Palette darkPalette;
    @Nullable
    private static volatile Integer lightCanvasColor;
    @Nullable
    private static volatile Integer darkCanvasColor;
    @Nullable
    private static volatile Integer lightSecondaryColor;
    @Nullable
    private static volatile Integer darkSecondaryColor;
    /**
     * Lab colors of the accent ramp, light to dark. Null if the app default accent is used.
     */
    @Nullable
    private static volatile double[][] accentLab;
    private static volatile boolean isDarkTheme;

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * @return If the app version supports 'Material You' accents.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isAccentSupported() {
        return false; // Modified during patching.
    }

    /**
     * Injection point.
     * Reddit builds its palettes once, so the settings are read once at app startup.
     */
    public static void initialize() {
        try {
            Integer light = readColor(Settings.THEME_LIGHT, Settings.THEME_LIGHT_COLOR, false);
            lightPalette = light == null ? null : new Palette(light, false);
            Integer dark = readColor(Settings.THEME_DARK, Settings.THEME_DARK_COLOR, true);
            darkPalette = dark == null ? null : new Palette(dark, true);
            lightCanvasColor = readColor(Settings.THEME_LIGHT_CANVAS,
                    Settings.THEME_LIGHT_CANVAS_COLOR, false);
            darkCanvasColor = readColor(Settings.THEME_DARK_CANVAS,
                    Settings.THEME_DARK_CANVAS_COLOR, true);
            lightSecondaryColor = readColor(Settings.THEME_LIGHT_SECONDARY,
                    Settings.THEME_LIGHT_SECONDARY_COLOR, false);
            darkSecondaryColor = readColor(Settings.THEME_DARK_SECONDARY,
                    Settings.THEME_DARK_SECONDARY_COLOR, true);
            accentLab = readAccentLab();
        } catch (Exception ex) {
            Logger.printException(() -> "initialize failure", ex);
        }
    }

    /**
     * @return The chosen color, or null if the app default is used.
     */
    @Nullable
    private static Integer readColor(EnumSetting<ThemeBackground> setting,
                                     StringSetting customColorSetting,
                                     boolean dark) {
        ThemeBackground background = setting.get();
        if (background == ThemeBackground.CUSTOM) {
            return parseCustomColor(customColorSetting);
        }
        return readColor(background, null, dark);
    }

    @Nullable
    private static Integer readColor(ThemeBackground background,
                                     @Nullable String customColor,
                                     boolean dark) {
        if (background == ThemeBackground.APP_DEFAULT || !background.isAvailable(dark)) {
            return null;
        }
        if (background == ThemeBackground.CUSTOM) {
            return customColor != null ? Color.parseColor(customColor) | Color.BLACK : null;
        }
        return background.getColor(Utils.getContext(), dark, Settings.THEME_DARK_COLOR);
    }

    @Nullable
    static double[][] readAccentLab() {
        return readAccentLab(Settings.THEME_ACCENT.get(), null);
    }

    @Nullable
    private static double[][] readAccentLab(ThemeAccent accent, @Nullable String customColor) {
        if (!isAccentSupported() || accent == ThemeAccent.APP_DEFAULT) {
            return null;
        }

        if (accent.systemPalette == null) {
            // Spread the custom color into a ramp, fading to gray towards white and black.
            final int parsed = customColor != null
                    ? Color.parseColor(customColor) | Color.BLACK
                    : parseCustomColor(Settings.THEME_ACCENT_COLOR);
            double[] base = toLab(parsed);
            double[][] ramp = new double[CUSTOM_ACCENT_LIGHTNESS.length][];
            for (int i = 0; i < ramp.length; i++) {
                final double l = CUSTOM_ACCENT_LIGHTNESS[i];
                final double chroma = Math.min(1, Math.min(l, 100 - l) / CUSTOM_ACCENT_CHROMA_FADE);
                ramp[i] = new double[]{l, base[1] * chroma, base[2] * chroma};
            }
            return ramp;
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return null;
        }
        Context context = Utils.getContext();
        int[] colorIds = accent.systemPalette.getColorIds();
        double[][] ramp = new double[colorIds.length][];
        for (int i = 0; i < ramp.length; i++) {
            ramp[i] = toLab(context.getColor(colorIds[i]));
        }
        return ramp;
    }

    @ColorInt
    private static int parseCustomColor(StringSetting setting) {
        try {
            return Color.parseColor(setting.get()) | Color.BLACK;
        } catch (IllegalArgumentException ex) {
            Logger.printException(() -> "Invalid theme color: " + setting.key, ex);
            return Color.parseColor(setting.defaultValue);
        }
    }

    @Nullable
    private static Palette getPalette(boolean dark) {
        return dark ? darkPalette : lightPalette;
    }

    /**
     * @return The palette of the theme whose stock color is {@code color}, or null.
     */
    @Nullable
    private static Palette getPalette(long color, long stockLight, long stockDark) {
        if (color == stockLight) return lightPalette;
        if (color == stockDark) return darkPalette;
        return null;
    }

    @Nullable
    private static Integer getCanvas(boolean dark) {
        Integer canvas = dark ? darkCanvasColor : lightCanvasColor;
        if (canvas != null) {
            return canvas;
        }
        Palette palette = getPalette(dark);
        return palette == null ? null : palette.canvas();
    }

    /**
     * Injection point. Main background of the light and dark palettes.
     */
    public static long getBackgroundColor(long original) {
        Palette palette = getPalette(original, LIGHT_BACKGROUND, DARK_BACKGROUND);
        return palette == null ? original : toComposeColor(palette.background());
    }

    /**
     * Injection point. Page canvas, identified by the stock background of the same palette.
     */
    public static long getCanvasColor(long originalBackground, long originalCanvas) {
        final boolean dark;
        if (originalBackground == DARK_BACKGROUND) {
            dark = true;
        } else if (originalBackground == LIGHT_BACKGROUND) {
            dark = false;
        } else {
            return originalCanvas;
        }
        Integer canvas = getCanvas(dark);
        return canvas == null ? originalCanvas : toComposeColor(canvas);
    }

    /**
     * Injection point. Raised neutral containers, such as the visibility notice on profiles.
     */
    public static long getStrongContainerBackgroundColor(long original) {
        final boolean dark;
        if (original == DARK_STRONG_CONTAINER_BACKGROUND) {
            dark = true;
        } else if (original == LIGHT_STRONG_CONTAINER_BACKGROUND) {
            dark = false;
        } else {
            return original;
        }

        return toComposeColor(tintBackground(toColor(original), dark,
                dark ? DARK_STRONG_CONTAINER_TINT : LIGHT_STRONG_CONTAINER_TINT));
    }

    /**
     * Injection point. Hovered neutral background, used by the sort bars of
     * saved posts and communities, and the highlighted Mod Tools rows.
     */
    public static long getHoveredBackgroundColor(long original) {
        final boolean dark;
        if (original == DARK_STRONG_BACKGROUND) {
            dark = true;
        } else if (original == LIGHT_WEAK_BACKGROUND) {
            dark = false;
        } else {
            return original;
        }
        Integer canvas = getCanvas(dark);
        return canvas == null ? original : toComposeColor(canvas);
    }

    /**
     * Injection point. Strong neutral background, used by Compose bottom sheets.
     */
    public static long getStrongBackgroundColor(long original) {
        Palette palette = getPalette(original, LIGHT_BACKGROUND, DARK_STRONG_BACKGROUND);
        return palette == null ? original : toComposeColor(palette.background());
    }

    /**
     * Injection point. Weak neutral background, used behind the rows of the Reddit settings pages.
     */
    public static long getWeakBackgroundColor(long original) {
        Palette palette = getPalette(original, LIGHT_WEAK_BACKGROUND, DARK_WEAK_BACKGROUND);
        return palette == null ? original : toComposeColor(palette.weakBackground());
    }

    /**
     * Injection point. Secondary fills, used by the search field and filled controls.
     */
    public static long getSecondaryBackgroundColor(long original) {
        // Colors of other color spaces use the lower bits.
        if ((int) original != 0) return original;

        final int color = toColor(original);
        return toComposeColor(switch (color) {
            case LIGHT_SECONDARY -> tintBackground(color, false, LIGHT_SECONDARY_TINT);
            case LIGHT_SECONDARY_HOVERED -> tintBackground(color, false, LIGHT_SECONDARY_HOVERED_TINT);
            case LIGHT_SECONDARY_SELECTED -> tintBackground(color, false, LIGHT_SECONDARY_SELECTED_TINT);
            case DARK_SECONDARY -> tintBackground(color, true, DARK_SECONDARY_TINT);
            case DARK_SECONDARY_HOVERED -> tintBackground(color, true, DARK_SECONDARY_HOVERED_TINT);
            case DARK_SECONDARY_SELECTED -> tintBackground(color, true, DARK_SECONDARY_SELECTED_TINT);
            default -> color;
        });
    }

    /**
     * @return The secondary fill of the theme, or {@code original} if the theme uses the app default colors.
     */
    @ColorInt
    public static int getSecondaryBackgroundColor(@ColorInt int original, boolean dark) {
        return tintBackground(original, dark, dark ? DARK_SECONDARY_TINT : LIGHT_SECONDARY_TINT);
    }

    static ThemeColorPreset.PreviewColors getPreviewColors(ThemeColorPreset preset, boolean dark) {
        final ThemeColorPreset.ModeColors mode = dark ? preset.dark : preset.light;
        final Integer bgOverride = readColor(mode.background(), null, dark);
        final Integer canvasOverride = readColor(mode.canvas(), mode.canvasColor(), dark);
        final Integer boxesOverride = readColor(mode.boxes(), null, dark);
        final int background = getPreviewBackgroundColor(bgOverride, dark);
        final int canvas = getPreviewCanvasColor(canvasOverride, bgOverride, dark);
        final int boxes = getPreviewSecondaryColor(boxesOverride, bgOverride, dark);
        final int foreground = getPreviewForeground(background);
        final int outline = getPreviewOutline(background, foreground);
        final double[][] ramp = readAccentLab(preset.accent, preset.accentColor);
        final int upvote = getPreviewAccent(BRAND_ORANGE[1], dark ? BRAND_DARK_L : BRAND_LIGHT_L, ramp);
        return new ThemeColorPreset.PreviewColors(background, canvas, boxes, foreground, upvote, outline);
    }

    @ColorInt
    static int getPreviewForeground(@ColorInt int background) {
        return ColorUtils.calculateLuminance(background) < DARK_LUMINANCE
                ? Color.WHITE
                : Color.BLACK;
    }

    @ColorInt
    static int getPreviewOutline(@ColorInt int background, @ColorInt int foreground) {
        return ColorUtils.setAlphaComponent(
                ColorUtils.blendARGB(background, foreground, PREVIEW_OUTLINE_BLEND), 255);
    }

    @ColorInt
    static int getPreviewBackgroundColor(boolean dark) {
        Integer color = dark
                ? readColor(Settings.THEME_DARK, Settings.THEME_DARK_COLOR, true)
                : readColor(Settings.THEME_LIGHT, Settings.THEME_LIGHT_COLOR, false);
        return getPreviewBackgroundColor(color, dark);
    }

    @ColorInt
    static int getPreviewBackgroundColor(@Nullable Integer background, boolean dark) {
        return background != null ? background : (dark ? toColor(DARK_BACKGROUND) : toColor(LIGHT_BACKGROUND));
    }

    @ColorInt
    static int getPreviewCanvasColor(boolean dark) {
        Integer canvas = dark
                ? readColor(Settings.THEME_DARK_CANVAS, Settings.THEME_DARK_CANVAS_COLOR, true)
                : readColor(Settings.THEME_LIGHT_CANVAS, Settings.THEME_LIGHT_CANVAS_COLOR, false);
        Integer background = dark
                ? readColor(Settings.THEME_DARK, Settings.THEME_DARK_COLOR, true)
                : readColor(Settings.THEME_LIGHT, Settings.THEME_LIGHT_COLOR, false);
        return getPreviewCanvasColor(canvas, background, dark);
    }

    @ColorInt
    static int getPreviewCanvasColor(@Nullable Integer canvas, @Nullable Integer background, boolean dark) {
        if (canvas != null) {
            return canvas;
        }
        if (background != null) {
            return ColorUtils.blendARGB(background, dark ? Color.WHITE : Color.BLACK, CANVAS_TINT);
        }
        return dark ? DARK_CANVAS : LIGHT_CANVAS;
    }

    @ColorInt
    static int getPreviewSecondaryColor(boolean dark) {
        final Integer secondary = dark
                ? readColor(Settings.THEME_DARK_SECONDARY, Settings.THEME_DARK_SECONDARY_COLOR, true)
                : readColor(Settings.THEME_LIGHT_SECONDARY, Settings.THEME_LIGHT_SECONDARY_COLOR, false);
        final Integer background = dark
                ? readColor(Settings.THEME_DARK, Settings.THEME_DARK_COLOR, true)
                : readColor(Settings.THEME_LIGHT, Settings.THEME_LIGHT_COLOR, false);
        return getPreviewSecondaryColor(secondary, background, dark);
    }

    @ColorInt
    static int getPreviewSecondaryColor(@Nullable Integer secondary, @Nullable Integer background, boolean dark) {
        return tintBackground(
                dark ? DARK_SECONDARY : LIGHT_SECONDARY,
                dark,
                dark ? DARK_SECONDARY_TINT : LIGHT_SECONDARY_TINT,
                secondary,
                background);
    }

    @ColorInt
    static int getPreviewAccent(@ColorInt int stockColor, double lightness, @Nullable double[][] ramp) {
        return ramp == null ? stockColor : getAccentColor(stockColor, lightness, ramp);
    }

    @ColorInt
    private static int tintBackground(@ColorInt int original, boolean dark, float tint) {
        Palette palette = getPalette(dark);
        return tintBackground(original, dark, tint,
                dark ? darkSecondaryColor : lightSecondaryColor,
                palette == null ? null : palette.background());
    }

    @ColorInt
    private static int tintBackground(@ColorInt int original, boolean dark, float tint,
                                      @Nullable Integer secondary, @Nullable Integer background) {
        final int foreground = dark ? Color.WHITE : Color.BLACK;
        final int blended;
        if (secondary != null) {
            final float baseTint = dark ? DARK_SECONDARY_TINT : LIGHT_SECONDARY_TINT;
            blended = ColorUtils.blendARGB(secondary, foreground, Math.max(0f, tint - baseTint));
        } else if (background != null) {
            blended = ColorUtils.blendARGB(background, foreground, tint);
        } else {
            return original;
        }
        // blendARGB truncates float alpha; calculateContrast rejects non-opaque backgrounds.
        final int tinted = ColorUtils.setAlphaComponent(blended, 255);
        // Keep the stock fill if the icons and text on it would be hard to read.
        return ColorUtils.calculateContrast(foreground, tinted) >= MIN_TEXT_CONTRAST ? tinted : original;
    }

    /**
     * @return The tint of the Glass navigation bar for the theme,
     *         or {@code original} if the theme uses the app default colors.
     */
    @ColorInt
    public static int getGlassColor(@ColorInt int original, boolean dark) {
        // The stock glass is about as far from the background as the canvas is.
        Palette palette = getPalette(dark);
        return palette == null ? original : palette.canvas();
    }

    /**
     * @return The background of the theme, or {@code original} if the theme uses the app default colors.
     */
    @ColorInt
    public static int getThemeBackgroundColor(@ColorInt int original, boolean dark) {
        Palette palette = getPalette(dark);
        return palette == null ? original : palette.background();
    }

    /**
     * Injection point. The community drawer and the widgets of the community About tab
     * use XML backgrounds, outside the Compose palette.
     */
    public static void setLegacyBackground(View view) {
        setLegacyViewBackground(view, false);
    }

    /**
     * Injection point. The About tab of profiles is an XML layout, outside the Compose palette.
     */
    public static void setProfileAboutBackground(View root) {
        setLegacyViewBackground(root, false);
        setLegacyViewBackground(root.findViewById(ProfileAboutIds.BRAND_OFFICIAL_LABEL), true);
        setLegacyViewBackground(root.findViewById(ProfileAboutIds.TROPHIES_TITLE), true);
    }

    private static void setLegacyViewBackground(@Nullable View view, boolean canvas) {
        if (view == null || !(view.getBackground() instanceof ColorDrawable background)) return;

        final int original = background.getColor();
        final int color = getLegacyBackgroundColor(original, canvas);
        if (color != original) {
            view.setBackgroundColor(color);
        }
    }

    /**
     * Injection point. Legacy option sheets, such as the community sort sheet, inflate their
     * background from XML and never call {@link #setSheetBackground(Drawable)}.
     */
    public static void setLegacyOptionSheetBackground(@Nullable View frame) {
        if (frame != null) {
            setSheetBackground(frame.getBackground());
        }
    }

    /**
     * Injection point. Bottom sheets use an XML drawable with rounded corners and an optional stroke.
     */
    public static void setSheetBackground(@Nullable Drawable drawable) {
        setDrawableBackground(drawable, false);
    }

    /**
     * Injection point. The community About list draws the gaps between sections with an XML drawable.
     */
    public static void setCommunityAboutDivider(@Nullable Drawable drawable) {
        setDrawableBackground(drawable, true);
    }

    private static void setDrawableBackground(@Nullable Drawable drawable, boolean canvas) {
        if (!(drawable instanceof GradientDrawable background)) return;

        ColorStateList fill = background.getColor();
        if (fill == null) return;

        final int original = fill.getDefaultColor();
        final int color = getLegacyBackgroundColor(original, canvas);
        if (color != original) {
            background.mutate();
            background.setColor(color);
        }
    }

    /**
     * XML colors are resolved with the theme of the app, so the stock color tells which theme it is.
     */
    @ColorInt
    private static int getLegacyBackgroundColor(@ColorInt int original, boolean canvas) {
        final boolean dark = isDark(original);
        if (canvas) {
            Integer color = getCanvas(dark);
            return color == null ? original : color;
        }
        Palette palette = getPalette(dark);
        return palette == null ? original : palette.background();
    }

    /**
     * Injection point. Handle of bottom sheets.
     */
    @ColorInt
    public static int getSheetIndicatorColor(@ColorInt int original) {
        return getSecondaryBackgroundColor(original, isDark(original));
    }

    /**
     * Injection point. Profile banners with media always use light text, so the banner background
     * and the stops of its fade use the dark theme background, if it has enough contrast.
     */
    public static long getProfileBannerBackgroundColor(long original) {
        if (original != BLACK && original != TRANSPARENT) return original;

        Palette palette = darkPalette;
        if (palette == null) return original;

        final int background = palette.background();
        if (ColorUtils.calculateContrast(Color.WHITE, background) < MIN_TEXT_CONTRAST) return original;

        // Keep the opacity of each stop of the fade.
        return toComposeColor(ColorUtils.setAlphaComponent(background, Color.alpha(toColor(original))));
    }

    /**
     * Injection point. Reddit logo drawables.
     */
    public static int getLogoResource(int original) {
        try {
            if (!Settings.THEME_LOGO.get() || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                return original;
            }

            synchronized (accentLogos) {
                Integer accentLogo = accentLogos.get(original);
                if (accentLogo == null) {
                    String name = Utils.getContext().getResources().getResourceEntryName(original);
                    accentLogo = ResourceUtils.getIdentifier(ResourceType.DRAWABLE,
                            ACCENT_LOGO_PREFIX + Settings.THEME_ACCENT.get().logoPalette + "_" + name);
                    accentLogos.put(original, accentLogo);
                }
                return accentLogo;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getLogoResource failure", ex);
            return original;
        }
    }

    /**
     * Injection point.
     * Replaces the Color(long) call of every Compose palette constant.
     */
    public static long color(long argb) {
        final int color = (int) argb;
        try {
            double[][] ramp = accentLab;
            if (ramp != null && contains(ACCENT_RAMP, color)) {
                return toComposeColor(getAccentColor(color, toLab(color)[0], ramp));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "color failure", ex);
        }

        return toComposeColor(color);
    }

    /**
     * Injection point.
     */
    public static long brandColor(long original) {
        try {
            double[][] ramp = accentLab;
            if (ramp == null || isNotSrgb(original)) {
                return original;
            }

            final int color = toColor(original);
            if (contains(BRAND_ORANGE, color)) {
                return toComposeColor(getAccentColor(color,
                        isDarkTheme ? BRAND_DARK_L : BRAND_LIGHT_L, ramp));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "brandColor failure", ex);
        }

        return original;
    }

    /**
     * Injection point.
     * Black and white filled buttons get a dark or light accent color.
     */
    public static long primaryColor(long original) {
        try {
            double[][] ramp = accentLab;
            if (ramp == null || isNotSrgb(original)) {
                return original;
            }

            final int color = toColor(original);
            final double l = toLab(color)[0];
            if (l < PRIMARY_DARK_THRESHOLD_L) {
                return toComposeColor(getAccentColor(color, PRIMARY_DARK_TARGET_L, ramp));
            }
            if (l > PRIMARY_LIGHT_THRESHOLD_L) {
                return toComposeColor(getAccentColor(color, PRIMARY_LIGHT_TARGET_L, ramp));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "primaryColor failure", ex);
        }

        return original;
    }

    /**
     * @return The accent color of content drawn on the background of the current theme,
     *         or null if the app default accent is used.
     */
    @Nullable
    private static Long getAccentContentColor() {
        if (accentLab == null) {
            return null;
        }
        return primaryColor(isDarkTheme ? WHITE : BLACK);
    }

    /**
     * Injection point.
     * Tint of the navigation icon of the top app bar.
     */
    public static long getMenuIconTint(long original) {
        try {
            Long accent = getAccentContentColor();
            if (accent != null) {
                return accent;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getMenuIconTint failure", ex);
        }

        return original;
    }

    /**
     * Injection point.
     * Default parameters mask of the navigation icon of the top app bar.
     */
    public static int getMenuIconDefaults(int mask) {
        // Clearing the bit makes the icon use the tint argument instead of its default color.
        return accentLab == null ? mask : mask & ~MENU_ICON_TINT_DEFAULT_BIT;
    }

    /**
     * @return The pill color behind the selected navigation button, using the theme accent if set.
     */
    static long getPillColor(long original) {
        try {
            Long accent = getAccentContentColor();
            if (accent != null) {
                return toComposeColor(ColorUtils.setAlphaComponent(toColor(accent),
                        isDarkTheme ? PILL_ALPHA_DARK : PILL_ALPHA_LIGHT));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getPillColor failure", ex);
        }

        return original;
    }

    /**
     * Injection point. Called after an activity sets its XML theme, which older screens use.
     * The 'Material You' presets apply their colors on top of it, and the accent colors use the dark state.
     */
    public static void setLegacyThemeColors(Context context) {
        try {
            // The styles use the Material 3 system colors of Android 14.
            String lightStyle = null;
            String darkStyle = null;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                lightStyle = Settings.THEME_LIGHT.get().getLegacyStyleName();
                darkStyle = Settings.THEME_DARK.get().getLegacyStyleName();
            }
            // The accent colors need to know if the theme is dark.
            if (lightStyle == null && darkStyle == null && accentLab == null) {
                return;
            }

            Resources.Theme theme = context.getTheme();
            TypedValue canvas = new TypedValue();
            if (!theme.resolveAttribute(LegacyThemeIds.CANVAS_ATTR, canvas, true)) {
                Logger.printDebug(() -> "Theme has no canvas color");
                return;
            }

            // The canvas color tells if the theme Reddit set is dark.
            final boolean dark = isDark(canvas.resourceId != 0
                    ? context.getColor(canvas.resourceId)
                    : canvas.data);
            isDarkTheme = dark;
            String style = dark ? darkStyle : lightStyle;
            if (style != null) {
                String strengthName = Settings.THEME_MATERIAL_YOU_STRENGTH.get().legacyStyleName;
                theme.applyStyle(ResourceUtils.getIdentifier(ResourceType.STYLE,
                        LEGACY_STYLE_PREFIX + (dark ? "Dark" : "Light") + strengthName + style), true);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setLegacyThemeColors failure", ex);
        }
    }

    private static boolean isDark(@ColorInt int color) {
        return ColorUtils.calculateLuminance(color) < DARK_LUMINANCE;
    }

    private static boolean contains(int[] colors, @ColorInt int color) {
        for (final int value : colors) {
            if (value == color) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return The accent ramp color with the given lightness, keeping the alpha of the original.
     */
    @ColorInt
    private static int getAccentColor(@ColorInt int original, double lightness, double[][] ramp) {
        double[] lab = interpolateLab(lightness, ramp);
        return ColorUtils.setAlphaComponent(ColorUtils.LABToColor(lab[0], lab[1], lab[2]),
                Color.alpha(original));
    }

    /**
     * @param ramp Lab colors from light to dark.
     */
    private static double[] interpolateLab(double lightness, double[][] ramp) {
        for (int i = 0; i < ramp.length - 1; i++) {
            double[] light = ramp[i];
            double[] dark = ramp[i + 1];
            if (lightness >= dark[0]) {
                final double span = light[0] - dark[0];
                if (lightness >= light[0] || span <= 0) {
                    return light;
                }
                final double fraction = (light[0] - lightness) / span;
                return new double[]{
                        lightness,
                        light[1] + fraction * (dark[1] - light[1]),
                        light[2] + fraction * (dark[2] - light[2])
                };
            }
        }
        return ramp[ramp.length - 1];
    }

    static double[] toLab(@ColorInt int color) {
        double[] lab = new double[3];
        ColorUtils.colorToLAB(color, lab);
        return lab;
    }

    /**
     * Compose keeps the lower 32 bits empty for sRGB colors and uses them for other color spaces.
     */
    private static boolean isNotSrgb(long composeColor) {
        return (int) composeColor != 0;
    }

    @ColorInt
    private static int toColor(long composeColor) {
        return (int) (composeColor >>> 32);
    }

    private static long toComposeColor(@ColorInt int color) {
        // Compose stores an sRGB color in the upper 32 bits.
        return (long) color << 32;
    }
}
