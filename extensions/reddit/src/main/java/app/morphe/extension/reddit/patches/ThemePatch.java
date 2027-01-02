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
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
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

    // Reddit's AMOLED palette uses black for the main background and its own neutral grays.
    private static final long AMOLED_HOVERED_BACKGROUND = toComposeColor(0xFF1E1E1E);
    private static final long AMOLED_STRONG_BACKGROUND = toComposeColor(0xFF161616);
    private static final long AMOLED_WEAK_BACKGROUND = toComposeColor(0xFF121212);

    // Stock canvas, behind the feed.
    private static final int LIGHT_CANVAS = 0xFFEEF1F3;
    private static final int DARK_CANVAS = 0xFF181C1F;

    // Stock fills of the secondary palette.
    private static final int LIGHT_SECONDARY = 0xFFE5EBEE;
    private static final int LIGHT_SECONDARY_HOVERED = 0xFFDBE4E9;
    private static final int LIGHT_SECONDARY_SELECTED = 0xFFC9D7DE;
    private static final int DARK_SECONDARY = 0xFF2A3236;
    private static final int DARK_SECONDARY_HOVERED = 0xFF333D42;
    private static final int DARK_SECONDARY_SELECTED = 0xFF3D494E;
    private static final int AMOLED_SECONDARY = 0xFF1E1E1E;
    private static final int AMOLED_SECONDARY_HOVERED = 0xFF2A2A2A;
    private static final int AMOLED_SECONDARY_SELECTED = 0xFF3A3A3A;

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
    static final double MIN_TEXT_CONTRAST = 4.5;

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
    private static final String ACCENT_LOGO_PREFIX = "morphe_theme_accent";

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
     * Stock orange fill of a cast upvote in both themes.
     */
    private static final int STOCK_UPVOTE = 0xFFD93900;
    /**
     * Stock orange fill of the loading animation.
     */
    private static final int STOCK_LOADING = 0xFFFF4500;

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

    private static final double BRAND_DARK_L = 80.0;
    private static final double BRAND_LIGHT_L = 40.0;
    private static final double PRIMARY_DARK_THRESHOLD_L = 25.0;
    private static final double PRIMARY_LIGHT_THRESHOLD_L = 85.0;
    private static final double PRIMARY_DARK_TARGET_L = 40.0;
    private static final double PRIMARY_LIGHT_TARGET_L = 80.0;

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
            return this == CUSTOM
                    ? parseCustomColor(customColorSetting)
                    : getPresetColor(context, darkTheme);
        }

        /**
         * @return The color of a preset that is not {@link #CUSTOM}.
         */
        @ColorInt
        private int getPresetColor(Context context, boolean darkTheme) {
            if (this == PURE_BLACK && !darkTheme) {
                return APP_DEFAULT.light;
            }
            if (systemPalette != null) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                    return darkTheme ? APP_DEFAULT.dark : APP_DEFAULT.light;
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
     * Available while an accent color other than the app default is selected.
     */
    public static final class UpvoteAvailability implements Setting.Availability {
        private final EnumSetting<ThemeAccent> accent;

        public UpvoteAvailability(EnumSetting<ThemeAccent> accent) {
            this.accent = accent;
        }

        @Override
        public boolean isAvailable() {
            return accent.get() != ThemeAccent.APP_DEFAULT;
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(accent);
        }
    }

    /**
     * A background color of the light and dark themes, set by a preset and a custom color setting.
     */
    public enum ThemeColorRole {
        /**
         * Main background: the post sheet, posts and comments.
         */
        BACKGROUND,
        /**
         * Behind the feed: the top bar, tabs and the area around the post sheet.
         */
        CANVAS,
        /**
         * Search field, buttons and other raised boxes.
         */
        SECONDARY;

        public EnumSetting<ThemeBackground> getSetting(boolean dark) {
            return switch (this) {
                case BACKGROUND -> dark ? Settings.THEME_DARK : Settings.THEME_LIGHT;
                case CANVAS -> dark ? Settings.THEME_DARK_CANVAS : Settings.THEME_LIGHT_CANVAS;
                case SECONDARY -> dark ? Settings.THEME_DARK_SECONDARY : Settings.THEME_LIGHT_SECONDARY;
            };
        }

        public StringSetting getColorSetting(boolean dark) {
            return switch (this) {
                case BACKGROUND -> dark ? Settings.THEME_DARK_COLOR : Settings.THEME_LIGHT_COLOR;
                case CANVAS -> dark ? Settings.THEME_DARK_CANVAS_COLOR : Settings.THEME_LIGHT_CANVAS_COLOR;
                case SECONDARY -> dark ? Settings.THEME_DARK_SECONDARY_COLOR : Settings.THEME_LIGHT_SECONDARY_COLOR;
            };
        }
    }

    /**
     * Colors derived from the main background of one theme.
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
     * Chosen colors of one theme. Null values use the app default.
     */
    private record ThemeColors(@Nullable Palette palette,
                               @Nullable Integer canvasColor,
                               @Nullable Integer secondaryColor) {
        private static final ThemeColors APP_DEFAULT = new ThemeColors(null, null, null);

        private static ThemeColors of(@Nullable Integer background,
                                      @Nullable Integer canvas,
                                      @Nullable Integer secondary,
                                      boolean dark) {
            return new ThemeColors(background == null ? null : new Palette(background, dark), canvas, secondary);
        }

        @Nullable
        private Integer background() {
            return palette == null ? null : palette.background();
        }

        /**
         * Without a color of its own, the canvas follows the main background.
         */
        @Nullable
        private Integer canvas() {
            if (canvasColor != null) return canvasColor;
            return palette == null ? null : palette.canvas();
        }
    }

    /**
     * Colors of the settings preview of one theme, calculated the same way as the app colors.
     */
    public record PreviewColors(@ColorInt int background,
                                @ColorInt int canvas,
                                @ColorInt int boxes,
                                @ColorInt int foreground,
                                @ColorInt int accentContent,
                                @ColorInt int accentButton,
                                @ColorInt int upvote) {
        /**
         * How much of the foreground is blended into the background for outlines.
         */
        private static final float OUTLINE_BLEND = 0.2f;

        @ColorInt
        public int outline() {
            return blendOpaque(background, foreground, OUTLINE_BLEND);
        }
    }

    /**
     * Resolved on first use, which is after the app context is set.
     */
    private static final class LegacyThemeIds {
        private static final int TOOLBAR = ResourceUtils.getIdentifier(ResourceType.ID, "toolbar");
        private static final int CANVAS_ATTR =
                ResourceUtils.getIdentifier(ResourceType.ATTR, "rdt_ds_color_canvas");
    }

    private static final class ScheduledPostsIds {
        private static final int RECYCLER_VIEW = ResourceUtils.getIdentifier(ResourceType.ID, "recycler_view");
        private static final int MESSAGE_VIEW = ResourceUtils.getIdentifier(ResourceType.ID, "message_view");
    }

    private static final class FollowerListIds {
        private static final int SEARCH_INPUT = ResourceUtils.getIdentifier(ResourceType.ID, "search_input");
        private static final int SEARCH_BUTTON = ResourceUtils.getIdentifier(ResourceType.ID, "search_button");
        private static final int SEARCH_RESULT = ResourceUtils.getIdentifier(ResourceType.ID, "search_result");
    }

    private static final class CommunityInfoIds {
        private static final int QUARANTINE_INFO = ResourceUtils.getIdentifier(ResourceType.ID, "quarantine_info");
        private static final int INFO_RICHTEXT = ResourceUtils.getIdentifier(ResourceType.ID, "info_richtext");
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

    private static volatile ThemeColors lightColors = ThemeColors.APP_DEFAULT;
    private static volatile ThemeColors darkColors = ThemeColors.APP_DEFAULT;
    /**
     * Lab colors of the accent ramp, light to dark. Null if the app default accent is used.
     */
    @Nullable
    private static volatile double[][] accentLab;
    private static volatile boolean isDarkTheme;
    /**
     * Logo setting at app startup, to tell if the settings need a restart.
     */
    private static volatile boolean startupLogo;
    /**
     * Upvote setting at app startup, to tell if the settings need a restart.
     */
    private static volatile boolean startupUpvote;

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
            lightColors = readThemeColors(false);
            darkColors = readThemeColors(true);
            accentLab = readAccentLab();
            startupLogo = Settings.THEME_LOGO.get();
            startupUpvote = Settings.THEME_UPVOTE.get();
        } catch (Exception ex) {
            Logger.printException(() -> "initialize failure", ex);
        }
    }

    /**
     * @return If the theme settings no longer give the colors the app started with.
     */
    public static boolean isRestartNeeded() {
        return !readThemeColors(false).equals(lightColors)
                || !readThemeColors(true).equals(darkColors)
                || !Arrays.deepEquals(readAccentLab(), accentLab)
                || Settings.THEME_LOGO.get() != startupLogo
                || Settings.THEME_UPVOTE.get() != startupUpvote;
    }

    private static ThemeColors readThemeColors(boolean dark) {
        return ThemeColors.of(
                readColor(ThemeColorRole.BACKGROUND, dark),
                readColor(ThemeColorRole.CANVAS, dark),
                readColor(ThemeColorRole.SECONDARY, dark),
                dark);
    }

    /**
     * @return The chosen color, or null if the app default is used.
     */
    @Nullable
    private static Integer readColor(ThemeColorRole role, boolean dark) {
        ThemeBackground background = role.getSetting(dark).get();
        return readColor(background, background == ThemeBackground.CUSTOM
                ? parseCustomColor(role.getColorSetting(dark))
                : 0, dark);
    }

    /**
     * @param customColor Color of {@link ThemeBackground#CUSTOM}.
     * @return The color, or null if the app default is used.
     */
    @Nullable
    private static Integer readColor(ThemeBackground background, @ColorInt int customColor, boolean dark) {
        if (background == ThemeBackground.APP_DEFAULT || !background.isAvailable(dark)) {
            return null;
        }
        if (background == ThemeBackground.CUSTOM) {
            return customColor;
        }
        return background.getPresetColor(Utils.getContext(), dark);
    }

    @Nullable
    private static double[][] readAccentLab() {
        ThemeAccent accent = Settings.THEME_ACCENT.get();
        return readAccentLab(accent, accent == ThemeAccent.CUSTOM
                ? parseCustomColor(Settings.THEME_ACCENT_COLOR)
                : 0);
    }

    /**
     * @param customColor Color of {@link ThemeAccent#CUSTOM}.
     */
    @Nullable
    private static double[][] readAccentLab(ThemeAccent accent, @ColorInt int customColor) {
        if (!isAccentSupported() || accent == ThemeAccent.APP_DEFAULT) {
            return null;
        }

        if (accent.systemPalette == null) {
            // Spread the custom color into a ramp, fading to gray towards white and black.
            double[] base = toLab(customColor);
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
        return parseCustomColor(setting.get(), setting);
    }

    @ColorInt
    private static int parseCustomColor(String value, StringSetting setting) {
        try {
            return Color.parseColor(value) | Color.BLACK;
        } catch (IllegalArgumentException ex) {
            Logger.printException(() -> "Invalid theme color: " + setting.key, ex);
            return Color.parseColor(setting.defaultValue);
        }
    }

    private static ThemeColors getColors(boolean dark) {
        return dark ? darkColors : lightColors;
    }

    /**
     * @return The colors of the theme whose stock color is {@code color}, or null.
     */
    @Nullable
    private static ThemeColors getColors(long color, long stockLight, long stockDark, long stockAmoled) {
        if (color == stockLight) return lightColors;
        if (color == stockDark || color == stockAmoled) return darkColors;
        return null;
    }

    /**
     * @return The palette of the theme whose stock color is {@code color}, or null.
     */
    @Nullable
    private static Palette getPalette(long color, long stockLight, long stockDark, long stockAmoled) {
        ThemeColors colors = getColors(color, stockLight, stockDark, stockAmoled);
        return colors == null ? null : colors.palette();
    }

    /**
     * @return The canvas of the theme whose stock color is {@code color}, or {@code original}.
     */
    private static long getCanvas(@Nullable ThemeColors colors, long original) {
        Integer canvas = colors == null ? null : colors.canvas();
        return canvas == null ? original : toComposeColor(canvas);
    }

    /**
     * Injection point. Main background of the light and dark palettes.
     */
    public static long getBackgroundColor(long original) {
        Palette palette = getPalette(original, LIGHT_BACKGROUND, DARK_BACKGROUND, BLACK);
        return palette == null ? original : toComposeColor(palette.background());
    }

    /**
     * Injection point. Page canvas, identified by the stock background of the same palette.
     */
    public static long getCanvasColor(long originalBackground, long originalCanvas) {
        return getCanvas(getColors(originalBackground, LIGHT_BACKGROUND, DARK_BACKGROUND, BLACK), originalCanvas);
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
     * Injection point. Containers of the Reddit settings pages, and hovered backgrounds
     * such as sort bars and highlighted Mod Tools rows. Both have the same stock colors,
     * except that the AMOLED palette has its own hovered background.
     */
    public static long getContainerBackgroundColor(long original) {
        return getCanvas(getColors(original, LIGHT_WEAK_BACKGROUND, DARK_STRONG_BACKGROUND, AMOLED_HOVERED_BACKGROUND),
                original);
    }

    /**
     * Injection point. Strong neutral background, used by Compose bottom sheets.
     */
    public static long getStrongBackgroundColor(long original) {
        Palette palette = getPalette(original, LIGHT_BACKGROUND, DARK_STRONG_BACKGROUND, AMOLED_STRONG_BACKGROUND);
        return palette == null ? original : toComposeColor(palette.background());
    }

    /**
     * Injection point. Weak neutral background, used behind the rows of the Reddit settings pages.
     */
    public static long getWeakBackgroundColor(long original) {
        Palette palette = getPalette(original, LIGHT_WEAK_BACKGROUND, DARK_WEAK_BACKGROUND, AMOLED_WEAK_BACKGROUND);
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
            case DARK_SECONDARY, AMOLED_SECONDARY ->
                    tintBackground(color, true, DARK_SECONDARY_TINT);
            case DARK_SECONDARY_HOVERED, AMOLED_SECONDARY_HOVERED ->
                    tintBackground(color, true, DARK_SECONDARY_HOVERED_TINT);
            case DARK_SECONDARY_SELECTED, AMOLED_SECONDARY_SELECTED ->
                    tintBackground(color, true, DARK_SECONDARY_SELECTED_TINT);
            default -> color;
        });
    }

    /**
     * @return The secondary fill of the theme, or {@code original} if the theme uses the app default colors.
     */
    @ColorInt
    public static int getSecondaryBackgroundColor(@ColorInt int original, boolean dark) {
        return tintBackground(original, dark, getSecondaryTint(dark));
    }

    /**
     * @param stock If the app default colors are shown.
     * @return The preview colors of the current settings.
     */
    public static PreviewColors getPreviewColors(boolean dark, boolean stock) {
        return stock
                ? getPreviewColors(ThemeColors.APP_DEFAULT, null, dark)
                : getPreviewColors(readThemeColors(dark), readAccentLab(), dark);
    }

    static PreviewColors getPreviewColors(ThemeColorPreset preset, boolean dark) {
        ThemeColorPreset.ModeColors mode = preset.getModeColors(dark);
        return getPreviewColors(
                mode.getColor(ThemeColorRole.BACKGROUND), mode.getCustomColor(ThemeColorRole.BACKGROUND),
                mode.getColor(ThemeColorRole.CANVAS), mode.getCustomColor(ThemeColorRole.CANVAS),
                mode.getColor(ThemeColorRole.SECONDARY), mode.getCustomColor(ThemeColorRole.SECONDARY),
                preset.accent, preset.accentColor,
                dark);
    }

    /**
     * @return The preview colors for {@code look}, or the current settings if the look has no theme values.
     */
    public static PreviewColors getPreviewColors(AppLook look, boolean dark) {
        if (!isPatchIncluded()) {
            return getPreviewColors(ThemeColorPreset.REDDIT, dark);
        }
        if (!look.sets(ThemeColorRole.BACKGROUND.getSetting(dark))) {
            return getPreviewColors(dark, false);
        }
        ThemeBackground bg = look.valueOf(ThemeColorRole.BACKGROUND.getSetting(dark));
        ThemeBackground canvas = look.valueOf(ThemeColorRole.CANVAS.getSetting(dark));
        ThemeBackground secondary = look.valueOf(ThemeColorRole.SECONDARY.getSetting(dark));
        ThemeAccent accent = look.sets(Settings.THEME_ACCENT)
                ? look.valueOf(Settings.THEME_ACCENT)
                : Settings.THEME_ACCENT.get();
        final int accentColor = look.sets(Settings.THEME_ACCENT_COLOR)
                ? parseCustomColor(look.valueOf(Settings.THEME_ACCENT_COLOR), Settings.THEME_ACCENT_COLOR)
                : (accent == ThemeAccent.CUSTOM ? parseCustomColor(Settings.THEME_ACCENT_COLOR) : 0);
        return getPreviewColors(
                bg, parseRoleColor(look, ThemeColorRole.BACKGROUND, bg, dark),
                canvas, parseRoleColor(look, ThemeColorRole.CANVAS, canvas, dark),
                secondary, parseRoleColor(look, ThemeColorRole.SECONDARY, secondary, dark),
                accent, accentColor,
                dark);
    }

    private static PreviewColors getPreviewColors(ThemeBackground background, @ColorInt int backgroundColor,
                                                  ThemeBackground canvas, @ColorInt int canvasColor,
                                                  ThemeBackground secondary, @ColorInt int secondaryColor,
                                                  ThemeAccent accent, @ColorInt int accentColor,
                                                  boolean dark) {
        ThemeColors colors = ThemeColors.of(
                readColor(background, backgroundColor, dark),
                readColor(canvas, canvasColor, dark),
                readColor(secondary, secondaryColor, dark),
                dark);
        return getPreviewColors(colors, readAccentLab(accent, accentColor), dark);
    }

    @ColorInt
    private static int parseRoleColor(AppLook look, ThemeColorRole role,
                                      ThemeBackground background, boolean dark) {
        if (background != ThemeBackground.CUSTOM) {
            return 0;
        }
        StringSetting colorSetting = role.getColorSetting(dark);
        return parseCustomColor(look.valueOf(colorSetting), colorSetting);
    }

    private static PreviewColors getPreviewColors(ThemeColors colors, @Nullable double[][] ramp, boolean dark) {
        Integer background = colors.background();
        Integer canvas = colors.canvas();
        // The text of each theme is black or white, whatever its background.
        final int foreground = dark ? Color.WHITE : Color.BLACK;
        return new PreviewColors(
                background != null ? background : toColor(dark ? DARK_BACKGROUND : LIGHT_BACKGROUND),
                canvas != null ? canvas : (dark ? DARK_CANVAS : LIGHT_CANVAS),
                tintBackground(dark ? DARK_SECONDARY : LIGHT_SECONDARY, dark, getSecondaryTint(dark), colors),
                foreground,
                ramp == null ? foreground : getPrimaryAccentColor(foreground, ramp),
                ramp == null ? ThemeAccent.APP_DEFAULT.color : getRampAccentColor(ThemeAccent.APP_DEFAULT.color, ramp),
                ramp == null || !Settings.THEME_UPVOTE.get() ? STOCK_UPVOTE : getRampAccentColor(STOCK_UPVOTE, ramp));
    }

    /**
     * @return The color of a secondary fill preset as the app shows it, which is the
     *         stock fill if text on it would be hard to read.
     */
    @ColorInt
    public static int getSecondaryPreviewColor(@ColorInt int secondary, boolean dark) {
        return tintBackground(dark ? DARK_SECONDARY : LIGHT_SECONDARY, dark, getSecondaryTint(dark),
                new ThemeColors(null, null, secondary));
    }

    private static float getSecondaryTint(boolean dark) {
        return dark ? DARK_SECONDARY_TINT : LIGHT_SECONDARY_TINT;
    }

    @ColorInt
    private static int tintBackground(@ColorInt int original, boolean dark, float tint) {
        return tintBackground(original, dark, tint, getColors(dark));
    }

    @ColorInt
    private static int tintBackground(@ColorInt int original, boolean dark, float tint, ThemeColors colors) {
        final int foreground = dark ? Color.WHITE : Color.BLACK;
        Integer secondary = colors.secondaryColor();
        Integer background = colors.background();
        final int tinted;
        if (secondary != null) {
            tinted = blendOpaque(secondary, foreground, Math.max(0f, tint - getSecondaryTint(dark)));
        } else if (background != null) {
            tinted = blendOpaque(background, foreground, tint);
        } else {
            return original;
        }
        // Keep the stock fill if the icons and text on it would be hard to read.
        return ColorUtils.calculateContrast(foreground, tinted) >= MIN_TEXT_CONTRAST ? tinted : original;
    }

    /**
     * blendARGB truncates the float alpha, and calculateContrast rejects non-opaque backgrounds.
     */
    @ColorInt
    static int blendOpaque(@ColorInt int color1, @ColorInt int color2, float ratio) {
        return ColorUtils.setAlphaComponent(ColorUtils.blendARGB(color1, color2, ratio), 255);
    }

    /**
     * @return The tint of the Glass navigation bar for the theme,
     *         or {@code original} if the theme uses the app default colors.
     */
    @ColorInt
    public static int getGlassColor(@ColorInt int original, boolean dark) {
        // The stock glass is about as far from the background as the canvas is.
        Palette palette = getColors(dark).palette();
        return palette == null ? original : palette.canvas();
    }

    /**
     * @return The background of the theme, or {@code original} if the theme uses the app default colors.
     */
    @ColorInt
    public static int getThemeBackgroundColor(@ColorInt int original, boolean dark) {
        Integer background = getColors(dark).background();
        return background == null ? original : background;
    }

    /**
     * @return If both themes use the app default backgrounds, and XML backgrounds are left alone.
     */
    private static boolean areBackgroundsAppDefault() {
        return lightColors.equals(ThemeColors.APP_DEFAULT) && darkColors.equals(ThemeColors.APP_DEFAULT);
    }

    /**
     * Injection point. XML screen and row backgrounds outside the Compose palette.
     */
    public static void setLegacyBackground(View view) {
        if (areBackgroundsAppDefault()) return;

        try {
            setLegacyViewBackground(view, false);
        } catch (Exception ex) {
            Logger.printException(() -> "setLegacyBackground failure", ex);
        }
    }

    private static void setLegacyScreenBackground(View root, boolean canvas) {
        setLegacyViewBackground(root, canvas);
        setLegacyViewBackground(root.findViewById(LegacyThemeIds.TOOLBAR), false);
    }

    /**
     * Injection point. Custom feeds and the message composer use a canvas behind the toolbar.
     */
    public static void setLegacyCanvasScreen(View root) {
        if (areBackgroundsAppDefault()) return;

        try {
            setLegacyScreenBackground(root, true);
        } catch (Exception ex) {
            Logger.printException(() -> "setLegacyCanvasScreen failure", ex);
        }
    }

    /**
     * Injection point. The post editor uses the same background as its toolbar.
     */
    public static void setEditBackground(View root) {
        if (areBackgroundsAppDefault()) return;

        try {
            setLegacyScreenBackground(root, false);
        } catch (Exception ex) {
            Logger.printException(() -> "setEditBackground failure", ex);
        }
    }

    /**
     * Injection point. The scheduled posts list shows through the gaps between rows.
     */
    public static void setScheduledPostsBackground(View root) {
        if (areBackgroundsAppDefault()) return;

        try {
            setLegacyScreenBackground(root, false);
            setLegacyViewBackground(root.findViewById(ScheduledPostsIds.RECYCLER_VIEW), true);
            setLegacyViewBackground(root.findViewById(ScheduledPostsIds.MESSAGE_VIEW), false);
        } catch (Exception ex) {
            Logger.printException(() -> "setScheduledPostsBackground failure", ex);
        }
    }

    /**
     * Injection point. The search field has a rounded background inside the toolbar.
     */
    public static void setFollowerListBackground(View root) {
        if (areBackgroundsAppDefault()) return;

        try {
            setLegacyScreenBackground(root, true);
            setLegacyViewBackground(root.findViewById(FollowerListIds.SEARCH_BUTTON), false);
            setLegacyViewBackground(root.findViewById(FollowerListIds.SEARCH_RESULT), false);
            View input = root.findViewById(FollowerListIds.SEARCH_INPUT);
            if (input != null) setSecondaryDrawableBackground(input.getBackground());
        } catch (Exception ex) {
            Logger.printException(() -> "setFollowerListBackground failure", ex);
        }
    }

    /**
     * Injection point. Community information and the quarantine notice have their own fills.
     */
    public static void setCommunityInfoBackground(View root) {
        if (areBackgroundsAppDefault()) return;

        try {
            setLegacyScreenBackground(root, false);
            setLegacyViewBackground(root.findViewById(CommunityInfoIds.QUARANTINE_INFO), false);
            setLegacyViewBackground(root.findViewById(CommunityInfoIds.INFO_RICHTEXT), false);
        } catch (Exception ex) {
            Logger.printException(() -> "setCommunityInfoBackground failure", ex);
        }
    }

    /**
     * Injection point. Reddit applies the rounded alert background to the window.
     */
    public static void setAlertDialogBackground(View parentPanel) {
        if (areBackgroundsAppDefault()) return;

        try {
            setDrawableBackground(parentPanel.getRootView().getBackground(), false);
        } catch (Exception ex) {
            Logger.printException(() -> "setAlertDialogBackground failure", ex);
        }
    }

    /**
     * Injection point. Background of the neutral and negative alert buttons,
     * which is a ripple with a rounded fill.
     */
    public static void setAlertDialogButtonBackground(@Nullable Drawable drawable) {
        if (areBackgroundsAppDefault()) return;

        try {
            if (drawable instanceof RippleDrawable ripple) {
                // The layers are shared with the resource cache, and so with later buttons.
                ripple.mutate();
                setSecondaryDrawableBackground(ripple.getDrawable(0));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setAlertDialogButtonBackground failure", ex);
        }
    }

    /**
     * Injection point. Keep the selectable layer above the fill of the create row.
     */
    public static void setCreateCustomFeedBackground(View view) {
        if (areBackgroundsAppDefault()) return;

        try {
            if (!(view.getBackground() instanceof LayerDrawable layers)) return;

            // The layers are shared with the resource cache.
            layers.mutate();
            if (!(layers.getDrawable(0) instanceof ColorDrawable fill)) return;

            fill.setColor(getLegacyBackgroundColor(fill.getColor()));
        } catch (Exception ex) {
            Logger.printException(() -> "setCreateCustomFeedBackground failure", ex);
        }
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
     * Recolors the fill of a search field or button, and keeps the opacity of its disabled state.
     */
    private static void setSecondaryDrawableBackground(@Nullable Drawable drawable) {
        if (!(drawable instanceof GradientDrawable background)) return;

        ColorStateList fill = background.getColor();
        if (fill == null) return;

        final int original = fill.getDefaultColor();
        final int color = getSecondaryBackgroundColor(original, isDark(original));
        if (color != original) {
            int[] disabled = {-android.R.attr.state_enabled};
            final int disabledAlpha = Color.alpha(fill.getColorForState(disabled, original));
            background.mutate();
            background.setColor(new ColorStateList(
                    new int[][]{disabled, {}},
                    new int[]{ColorUtils.setAlphaComponent(color, disabledAlpha), color}
            ));
        }
    }

    /**
     * Injection point. The item decoration above the first custom feed uses the row background.
     */
    @ColorInt
    public static int getLegacyBackgroundColor(@ColorInt int original) {
        return getLegacyBackgroundColor(original, false);
    }

    /**
     * XML colors are resolved with the theme of the app, so the stock color tells which theme it is.
     */
    @ColorInt
    private static int getLegacyBackgroundColor(@ColorInt int original, boolean canvas) {
        ThemeColors colors = getColors(isDark(original));
        Integer color = canvas ? colors.canvas() : colors.background();
        return color == null ? original : color;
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

        Integer background = darkColors.background();
        if (background == null) return original;

        if (ColorUtils.calculateContrast(Color.WHITE, background) < MIN_TEXT_CONTRAST) return original;

        // Keep the opacity of each stop of the fade.
        return toComposeColor(ColorUtils.setAlphaComponent(background, Color.alpha(toColor(original))));
    }

    /**
     * Injection point. Reddit logo drawables.
     */
    public static int getLogoResource(int original) {
        try {
            if (!isLogoColored()) {
                return original;
            }

            synchronized (accentLogos) {
                Integer accentLogo = accentLogos.get(original);
                if (accentLogo == null) {
                    String name = Utils.getContext().getResources().getResourceEntryName(original);
                    accentLogo = ResourceUtils.getIdentifier(ResourceType.DRAWABLE, getAccentLogoName(name));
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
     * @return If the Reddit logo uses the accent color.
     */
    static boolean isLogoColored() {
        // The accent color of the logo is a Material You color.
        return Settings.THEME_LOGO.get() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
    }

    /**
     * @return The name of the accent color copy of a Reddit logo drawable.
     */
    static String getAccentLogoName(String name) {
        return ACCENT_LOGO_PREFIX + Settings.THEME_ACCENT.get().logoPalette + "_" + name;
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
                return toComposeColor(getRampAccentColor(color, ramp));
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
                return toComposeColor(getBrandAccentColor(color, isDarkTheme, ramp));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "brandColor failure", ex);
        }

        return original;
    }

    /**
     * Injection point.
     */
    public static long upvoteColor(long original) {
        try {
            if (isNotSrgb(original)) {
                return original;
            }

            final int color = toColor(original);
            final int replaced = getUpvoteColor(color);
            return replaced == color ? original : toComposeColor(replaced);
        } catch (Exception ex) {
            Logger.printException(() -> "upvoteColor failure", ex);
        }

        return original;
    }

    /**
     * @return The accent color for a stock upvote orange, keeping its alpha, or {@code original}.
     */
    @ColorInt
    static int getUpvoteColor(@ColorInt int original) {
        double[][] ramp = accentLab;
        if (ramp == null || !startupUpvote) {
            return original;
        }

        // Disabled upvote colors are the same oranges with 30% alpha.
        if (contains(BRAND_ORANGE, ColorUtils.setAlphaComponent(original, 255))) {
            return getRampAccentColor(original, ramp);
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

            return toComposeColor(getPrimaryAccentColor(toColor(original), ramp));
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
     * Tint of the navigation icon of the top app bar. Also used for the home search bar outline.
     *
     * @return The accent color, or {@code original} if the app default accent is used.
     */
    public static long getAccentTint(long original) {
        try {
            Long accent = getAccentContentColor();
            if (accent != null) {
                return accent;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getAccentTint failure", ex);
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
     * @return The soft accent color of tonal buttons, or the secondary fill without an accent color.
     */
    static long getTonalColor(boolean dark) {
        double[][] ramp = accentLab;
        if (ramp == null) {
            return toComposeColor(getSecondaryBackgroundColor(
                    dark ? DARK_SECONDARY : LIGHT_SECONDARY, dark));
        }
        final int accent = getPrimaryAccentColor(dark ? Color.WHITE : Color.BLACK, ramp);
        final int base = toColor(getBackgroundColor(dark ? DARK_BACKGROUND : LIGHT_BACKGROUND));
        final float ratio = (dark ? PILL_ALPHA_DARK : PILL_ALPHA_LIGHT) / 255f;
        return toComposeColor(blendOpaque(base, accent, ratio));
    }

    /**
     * @return The tonal button color of the current settings.
     */
    @ColorInt
    static int getTonalPreviewColor(boolean dark) {
        return isPatchIncluded()
                ? getTonalPreviewColor(getPreviewColors(dark, false), false, dark)
                : toColor(getTonalColor(dark));
    }

    /**
     * @param stock If the app default colors are shown.
     */
    @ColorInt
    static int getTonalPreviewColor(PreviewColors colors, boolean stock, boolean dark) {
        if (stock || readAccentLab() == null) {
            return colors.boxes();
        }
        final float ratio = (dark ? PILL_ALPHA_DARK : PILL_ALPHA_LIGHT) / 255f;
        return blendOpaque(colors.background(), colors.accentContent(), ratio);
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
     * @return The loading animation color for the active startup accent ramp.
     */
    @ColorInt
    static int getLoadingColor() {
        return getLoadingColor(accentLab);
    }

    /**
     * @return The loading animation color for the currently saved accent setting.
     */
    @ColorInt
    static int getPreviewLoadingColor() {
        return getLoadingColor(readAccentLab());
    }

    @ColorInt
    private static int getLoadingColor(@Nullable double[][] ramp) {
        return ramp == null ? STOCK_LOADING : getRampAccentColor(STOCK_LOADING, ramp);
    }

    /**
     * @return The accent color of a stock accent ramp color, with the same lightness.
     */
    @ColorInt
    private static int getRampAccentColor(@ColorInt int color, double[][] ramp) {
        return getAccentColor(color, toLab(color)[0], ramp);
    }

    /**
     * @return The accent color of a stock brand orange color.
     */
    @ColorInt
    private static int getBrandAccentColor(@ColorInt int color, boolean dark, double[][] ramp) {
        return getAccentColor(color, dark ? BRAND_DARK_L : BRAND_LIGHT_L, ramp);
    }

    /**
     * @return A dark or light accent color for a black or white color, otherwise the color itself.
     */
    @ColorInt
    private static int getPrimaryAccentColor(@ColorInt int color, double[][] ramp) {
        final double l = toLab(color)[0];
        if (l < PRIMARY_DARK_THRESHOLD_L) {
            return getAccentColor(color, PRIMARY_DARK_TARGET_L, ramp);
        }
        if (l > PRIMARY_LIGHT_THRESHOLD_L) {
            return getAccentColor(color, PRIMARY_LIGHT_TARGET_L, ramp);
        }
        return color;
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

    private static double[] toLab(@ColorInt int color) {
        double[] lab = new double[3];
        ColorUtils.colorToLAB(color, lab);
        return lab;
    }

    /**
     * Compose keeps the lower 32 bits empty for sRGB colors and uses them for other color spaces.
     */
    static boolean isNotSrgb(long composeColor) {
        return (int) composeColor != 0;
    }

    @ColorInt
    private static int toColor(long composeColor) {
        return (int) (composeColor >>> 32);
    }

    static long toComposeColor(@ColorInt int color) {
        // Compose stores an sRGB color in the upper 32 bits.
        return (long) color << 32;
    }
}
