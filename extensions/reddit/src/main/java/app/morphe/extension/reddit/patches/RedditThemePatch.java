/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/issues/1650
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.EnumSetting;
import app.morphe.extension.shared.settings.StringSetting;

@SuppressWarnings("unused")
public final class RedditThemePatch {
    private static final long ORIGINAL_LIGHT_BACKGROUND = 0xFFFFFFFF00000000L;
    private static final long ORIGINAL_DARK_BACKGROUND = 0xFF0E111300000000L;
    private static final long ORIGINAL_DARK_STRONG_BACKGROUND = 0xFF181C1F00000000L;
    private static final long ORIGINAL_LIGHT_STRONG_CONTAINER_BACKGROUND = 0xFFEEF1F300000000L;
    private static final long ORIGINAL_DARK_STRONG_CONTAINER_BACKGROUND = 0xFF21272A00000000L;
    private static final long ORIGINAL_LIGHT_WEAK_BACKGROUND = 0xFFF6F8F900000000L;
    private static final long ORIGINAL_DARK_WEAK_BACKGROUND = 0xFF00000000000000L;
    private static final float CANVAS_TINT = 0.04f;

    public enum ThemeBackground {
        APP_DEFAULT((int) (ORIGINAL_LIGHT_BACKGROUND >>> 32), (int) (ORIGINAL_DARK_BACKGROUND >>> 32)),
        PURE_BLACK(Color.WHITE, Color.BLACK),
        MATERIAL_YOU_NEUTRAL(android.R.color.system_neutral1_100, android.R.color.system_neutral1_900, true),
        MATERIAL_YOU_PRIMARY(android.R.color.system_accent1_200, android.R.color.system_accent1_800, true),
        MATERIAL_YOU_SECONDARY(android.R.color.system_accent2_200, android.R.color.system_accent2_800, true),
        MATERIAL_YOU_TERTIARY(android.R.color.system_accent3_200, android.R.color.system_accent3_800, true),
        CATPPUCCIN(0xFFE6E9EF, 0xFF181825),
        PINK(0xFFFCCFF3, 0xFF290025),
        BLUE(0xFFD1E0FF, 0xFF001029),
        GREEN(0xFFCCFFCC, 0xFF002905),
        YELLOW(0xFFFDFFCC, 0xFF282900),
        ORANGE(0xFFFFE6CC, 0xFF291800),
        RED(0xFFFFD6D6, 0xFF290000),
        CUSTOM(Color.WHITE, Color.BLACK);

        private final int light;
        private final int dark;
        private final boolean materialYou;

        ThemeBackground(int light, int dark) {
            this(light, dark, false);
        }

        ThemeBackground(int light, int dark, boolean materialYou) {
            this.light = light;
            this.dark = dark;
            this.materialYou = materialYou;
        }

        public boolean isAvailable(boolean darkMode) {
            return (this != PURE_BLACK || darkMode)
                    && (!materialYou || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S);
        }

        public int getColor(Context context, boolean darkMode) {
            if (!isAvailable(darkMode)) {
                return APP_DEFAULT.getColor(context, darkMode);
            }
            if (this == CUSTOM) {
                return parseBackground(darkMode
                        ? Settings.REDDIT_THEME_DARK_BACKGROUND
                        : Settings.REDDIT_THEME_LIGHT_BACKGROUND);
            }
            int color = darkMode ? dark : light;
            return materialYou ? context.getColor(color) : color;
        }
    }

    private record Palette(int background, int canvas, int weakBackground) {
        private Palette(int background, boolean dark) {
            // The stock canvas is lighter in dark mode and darker in light mode.
            this(background,
                    ColorUtils.blendARGB(background, dark ? Color.WHITE : Color.BLACK, CANVAS_TINT),
                    ColorUtils.blendARGB(background, Color.BLACK, CANVAS_TINT));
        }
    }

    private record BackgroundColors(@Nullable Palette light, @Nullable Palette dark) {}

    private static volatile BackgroundColors colors = new BackgroundColors(null, null);

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point. Read settings once because Reddit builds reusable palettes at startup.
     */
    public static void initialize() {
        try {
            colors = new BackgroundColors(
                    readPalette(Settings.REDDIT_THEME_LIGHT_PRESET, false),
                    readPalette(Settings.REDDIT_THEME_DARK_PRESET, true)
            );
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

    private static int parseBackground(StringSetting setting) {
        try {
            return Color.parseColor(setting.get()) | Color.BLACK;
        } catch (IllegalArgumentException ex) {
            Logger.printException(() -> "Invalid Reddit theme color: " + setting.key, ex);
            return Color.parseColor(setting.defaultValue);
        }
    }

    /**
     * Injection point. Replace the main surface in the standard light and dark palettes.
     */
    public static long getBackgroundColor(long original) {
        Palette palette = getPalette(original, ORIGINAL_LIGHT_BACKGROUND, ORIGINAL_DARK_BACKGROUND);
        return palette == null ? original : toComposeColor(palette.background());
    }

    /**
     * Injection point. The original background identifies the palette the canvas belongs to.
     */
    public static long getCanvasColor(long originalBackground, long originalCanvas) {
        Palette palette = getPalette(originalBackground, ORIGINAL_LIGHT_BACKGROUND, ORIGINAL_DARK_BACKGROUND);
        return palette == null ? originalCanvas : toComposeColor(palette.canvas());
    }

    /**
     * Injection point. Raised neutral containers include the visibility notice on profiles.
     */
    public static long getStrongContainerBackgroundColor(long original) {
        boolean dark = original == ORIGINAL_DARK_STRONG_CONTAINER_BACKGROUND;
        if (!dark && original != ORIGINAL_LIGHT_STRONG_CONTAINER_BACKGROUND) return original;

        return toComposeColor(tintBackground((int) (original >>> 32), dark, dark ? 0.08f : 0.06f));
    }

    /**
     * Injection point. Saved and subreddit sort bars use the hovered neutral background.
     */
    public static long getHoveredBackgroundColor(long original) {
        Palette palette = getPalette(original, ORIGINAL_LIGHT_WEAK_BACKGROUND, ORIGINAL_DARK_STRONG_BACKGROUND);
        return palette == null ? original : toComposeColor(palette.canvas());
    }

    /**
     * Injection point. Compose bottom sheets use the strong neutral background.
     */
    public static long getStrongBackgroundColor(long original) {
        Palette palette = getPalette(original, ORIGINAL_LIGHT_BACKGROUND, ORIGINAL_DARK_STRONG_BACKGROUND);
        return palette == null ? original : toComposeColor(palette.background());
    }

    /**
     * Injection point. The settings subpages use a separate background behind their rows.
     */
    public static long getWeakBackgroundColor(long original) {
        Palette palette = getPalette(original, ORIGINAL_LIGHT_WEAK_BACKGROUND, ORIGINAL_DARK_WEAK_BACKGROUND);
        return palette == null ? original : toComposeColor(palette.weakBackground());
    }

    /**
     * Injection point. Tint the stock secondary fills used by the search field and filled controls.
     */
    public static long getSecondaryBackgroundColor(long original) {
        // Non-sRGB Compose colors use the lower bits for color-space information.
        if ((int) original != 0) return original;

        int color = (int) (original >>> 32);
        return toComposeColor(switch (color) {
            case 0xFFE5EBEE -> getSecondaryBackgroundColor(color, false);
            case 0xFFDBE4E9 -> tintBackground(color, false, 0.12f);
            case 0xFFC9D7DE -> tintBackground(color, false, 0.18f);
            case 0xFF2A3236 -> getSecondaryBackgroundColor(color, true);
            case 0xFF333D42 -> tintBackground(color, true, 0.16f);
            case 0xFF3D494E -> tintBackground(color, true, 0.22f);
            default -> color;
        });
    }

    public static int getSecondaryBackgroundColor(int original, boolean dark) {
        return tintBackground(original, dark, dark ? 0.12f : 0.08f);
    }

    private static int tintBackground(int original, boolean dark, float tint) {
        BackgroundColors active = colors;
        Palette palette = dark ? active.dark() : active.light();
        if (palette == null) return original;

        int foreground = dark ? Color.WHITE : Color.BLACK;
        int tinted = ColorUtils.blendARGB(palette.background(), foreground, tint);
        // Keep the stock fill if the custom color would make the original icon or text hard to read.
        return ColorUtils.calculateContrast(foreground, tinted) >= 4.5 ? tinted : original;
    }

    /**
     * Injection point. The community drawer and subreddit About widgets use legacy XML fills
     * resolved against Reddit's active theme.
     */
    public static void applyLegacyBodyBackground(View view) {
        applyViewBackground(view, false);
    }

    /**
     * Injection point. About embeds a legacy layout whose toolbar and canvas colors
     * are resolved from XML, outside the profile's Compose palette.
     */
    public static void setProfileAboutBackground(View root) {
        applyViewBackground(root, false);
        applyViewBackground(root.findViewById(ResourceUtils.getIdentifier(ResourceType.ID, "brand_official_label")), true);
        applyViewBackground(root.findViewById(ResourceUtils.getIdentifier(ResourceType.ID, "trophies_title")), true);
    }

    private static void applyViewBackground(@Nullable View view, boolean canvas) {
        if (view == null || !(view.getBackground() instanceof ColorDrawable background)) return;

        int original = background.getColor();
        int color = getLegacyBackgroundColor(original, canvas);
        if (color != original) {
            view.setBackgroundColor(color);
        }
    }

    private static int getLegacyBackgroundColor(int original, boolean canvas) {
        BackgroundColors active = colors;
        Palette palette = ColorUtils.calculateLuminance(original) < 0.5 ? active.dark() : active.light();
        if (palette == null) return original;

        return canvas ? palette.canvas() : palette.background();
    }

    /**
     * Injection point. Legacy option sheets, including subreddit sort, inflate their
     * shape from XML and never call the native sheet background setter.
     */
    public static void applyLegacyOptionSheetBackground(View frame) {
        if (frame != null) {
            applyNativeSheetBackground(frame.getBackground());
        }
    }

    /**
     * Injection point. Native bottom sheets use an XML drawable with rounded corners and an
     * optional stroke. Replace its solid fill using the mode of the original drawable.
     */
    public static void applyNativeSheetBackground(@Nullable Drawable drawable) {
        applyDrawableBackground(drawable, false);
    }

    /**
     * Injection point. The subreddit About list draws its section gaps with an XML canvas drawable.
     * Theme the drawable alongside the widget fills so stock bands do not show between sections.
     */
    public static void applySubredditAboutDivider(@Nullable Drawable drawable) {
        applyDrawableBackground(drawable, true);
    }

    private static void applyDrawableBackground(@Nullable Drawable drawable, boolean canvas) {
        if (!(drawable instanceof GradientDrawable background)) return;

        ColorStateList fill = background.getColor();
        if (fill == null) return;

        int original = fill.getDefaultColor();
        int color = getLegacyBackgroundColor(original, canvas);
        if (color != original) {
            background.mutate();
            background.setColor(color);
        }
    }

    /**
     * Injection point. Match the native sheet handle to its palette with a contrasting fill.
     */
    public static int getNativeSheetIndicatorColor(int original) {
        return getSecondaryBackgroundColor(original, ColorUtils.calculateLuminance(original) < 0.5);
    }

    /**
     * Injection point. Profile banners with media use light text in both app modes.
     * Give the cover gradient and header the same dark palette color to avoid a seam.
     */
    public static long getProfileBannerBackgroundColor(long original) {
        if (original != toComposeColor(Color.BLACK) && original != toComposeColor(Color.TRANSPARENT)) {
            return original;
        }

        int background = getSettingsBackgroundColor(Color.BLACK, true);
        if (ColorUtils.calculateContrast(Color.WHITE, background) < 4.5) return original;

        // Preserve each stop's opacity while matching its RGB to the header.
        int alpha = (int) (original >>> 56);
        return toComposeColor(ColorUtils.setAlphaComponent(background, alpha));
    }

    public static int getSettingsBackgroundColor(int original, boolean dark) {
        BackgroundColors active = colors;
        Palette palette = dark ? active.dark() : active.light();
        return palette == null ? original : palette.background();
    }

    @Nullable
    private static Palette getPalette(long color, long originalLight, long originalDark) {
        BackgroundColors active = colors;
        if (color == originalLight) return active.light();
        if (color == originalDark) return active.dark();
        return null;
    }

    private static long toComposeColor(int color) {
        // Compose stores an sRGB color in the upper 32 bits of its packed long.
        return (long) color << 32;
    }
}
