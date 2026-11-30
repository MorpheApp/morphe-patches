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
    private static final long TRANSPARENT = toComposeColor(Color.TRANSPARENT);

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
     */
    private static final String ACCENT_LOGO_PREFIX = "morphe_theme_";

    /**
     * Original logo drawable ids to their accent color copies.
     */
    private static final Map<Integer, Integer> accentLogos = new HashMap<>();

    public enum ThemeBackground {
        APP_DEFAULT(0xFFFFFFFF, 0xFF0E1113),
        PURE_BLACK(Color.WHITE, Color.BLACK),
        MATERIAL_YOU_NEUTRAL,
        MATERIAL_YOU_PRIMARY,
        MATERIAL_YOU_SECONDARY,
        MATERIAL_YOU_TERTIARY,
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
        private final boolean materialYou;

        ThemeBackground() {
            this.light = 0;
            this.dark = 0;
            this.materialYou = true;
        }

        ThemeBackground(int light, int dark) {
            this.light = light;
            this.dark = dark;
            this.materialYou = false;
        }

        /**
         * Pure black is only a dark theme color, and 'Material You' colors need Android 12.
         */
        public boolean isAvailable(boolean darkTheme) {
            return (this != PURE_BLACK || darkTheme)
                    && (!materialYou || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S);
        }

        @ColorInt
        public int getColor(Context context, boolean darkTheme) {
            if (!isAvailable(darkTheme)) {
                return APP_DEFAULT.getColor(context, darkTheme);
            }
            if (this == CUSTOM) {
                return parseCustomColor(darkTheme
                        ? Settings.THEME_DARK_COLOR
                        : Settings.THEME_LIGHT_COLOR);
            }
            if (materialYou && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                return getMaterialYouColor(context, darkTheme);
            }
            return darkTheme ? dark : light;
        }

        @RequiresApi(Build.VERSION_CODES.S)
        @ColorInt
        private int getMaterialYouColor(Context context, boolean darkTheme) {
            return context.getColor(switch (this) {
                case MATERIAL_YOU_NEUTRAL -> darkTheme
                        ? android.R.color.system_neutral1_900
                        : android.R.color.system_neutral1_100;
                case MATERIAL_YOU_PRIMARY -> darkTheme
                        ? android.R.color.system_accent1_800
                        : android.R.color.system_accent1_200;
                case MATERIAL_YOU_SECONDARY -> darkTheme
                        ? android.R.color.system_accent2_800
                        : android.R.color.system_accent2_200;
                case MATERIAL_YOU_TERTIARY -> darkTheme
                        ? android.R.color.system_accent3_800
                        : android.R.color.system_accent3_200;
                default -> throw new IllegalStateException("Not a Material You preset: " + this);
            });
        }

        /**
         * @return The name of the Material You preset in the legacy style names, or null if it is not one.
         */
        @Nullable
        private String getLegacyStyleName() {
            return switch (this) {
                case MATERIAL_YOU_NEUTRAL -> "Neutral";
                case MATERIAL_YOU_PRIMARY -> "Primary";
                case MATERIAL_YOU_SECONDARY -> "Secondary";
                case MATERIAL_YOU_TERTIARY -> "Tertiary";
                default -> null;
            };
        }
    }

    public static final class CustomColorAvailability implements Setting.Availability {
        private final EnumSetting<ThemeBackground> preset;

        public CustomColorAvailability(EnumSetting<ThemeBackground> preset) {
            this.preset = preset;
        }

        @Override
        public boolean isAvailable() {
            return preset.get() == ThemeBackground.CUSTOM;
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

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point.
     * Reddit builds its palettes once, so the settings are read once at app startup.
     */
    public static void initialize() {
        try {
            lightPalette = readPalette(Settings.THEME_LIGHT, false);
            darkPalette = readPalette(Settings.THEME_DARK, true);
        } catch (Exception ex) {
            Logger.printException(() -> "initialize failure", ex);
        }
    }

    @Nullable
    private static Palette readPalette(EnumSetting<ThemeBackground> setting, boolean dark) {
        ThemeBackground background = setting.get();
        if (background == ThemeBackground.APP_DEFAULT || !background.isAvailable(dark)) {
            return null;
        }
        return new Palette(background.getColor(Utils.getContext(), dark), dark);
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
        Palette palette = getPalette(originalBackground, LIGHT_BACKGROUND, DARK_BACKGROUND);
        return palette == null ? originalCanvas : toComposeColor(palette.canvas());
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
        Palette palette = getPalette(original, LIGHT_WEAK_BACKGROUND, DARK_STRONG_BACKGROUND);
        return palette == null ? original : toComposeColor(palette.canvas());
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

    @ColorInt
    private static int tintBackground(@ColorInt int original, boolean dark, float tint) {
        Palette palette = getPalette(dark);
        if (palette == null) return original;

        final int foreground = dark ? Color.WHITE : Color.BLACK;
        final int tinted = ColorUtils.blendARGB(palette.background(), foreground, tint);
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
        Palette palette = getPalette(isDark(original));
        if (palette == null) return original;

        return canvas ? palette.canvas() : palette.background();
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
                    accentLogo = ResourceUtils.getIdentifier(ResourceType.DRAWABLE, ACCENT_LOGO_PREFIX + name);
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
     * Injection point. Called after an activity sets its XML theme, which older screens use.
     * The 'Material You' presets apply their colors on top of it.
     */
    public static void setLegacyThemeColors(Context context) {
        try {
            // The styles use the Material 3 system colors of Android 14.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                return;
            }

            String lightStyle = Settings.THEME_LIGHT.get().getLegacyStyleName();
            String darkStyle = Settings.THEME_DARK.get().getLegacyStyleName();
            if (lightStyle == null && darkStyle == null) {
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
            String style = dark ? darkStyle : lightStyle;
            if (style != null) {
                theme.applyStyle(ResourceUtils.getIdentifier(ResourceType.STYLE,
                        LEGACY_STYLE_PREFIX + (dark ? "Dark" : "Light") + style), true);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setLegacyThemeColors failure", ex);
        }
    }

    private static boolean isDark(@ColorInt int color) {
        return ColorUtils.calculateLuminance(color) < DARK_LUMINANCE;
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
