/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2524
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.theme;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.View;
import android.view.ViewStub;
import android.view.ViewTreeObserver;
import android.widget.TextView;

import androidx.annotation.ChecksSdkIntAtLeast;
import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.ui.AfterDetached;

/**
 * Changes the app theme color while the app runs.
 * <p>
 * The color of the app is not painted by app code, it is resolved by the resource system from
 * XML: the window color is {@code ?ytBaseBackground}, which resolves to a color resource.
 * Nothing in the app can be hooked to change that, but the resource system picks a resource
 * variant using the {@link Configuration} of the context it is resolved with.
 * <p>
 * The patch writes one {@code values-mccNNNN/colors.xml} for every dark color and one
 * {@code values-mncNNNN/colors.xml} for every light color, and this class selects one of them
 * by overriding {@link Configuration#mcc} and {@link Configuration#mnc} of every context the app
 * attaches. Both qualifiers are ignored by the app itself and affect no other resource.
 * <p>
 * The config value of a color is its ordinal plus one, and {@link #APP_DEFAULT_CONFIG_VALUE}
 * is used for the unpatched colors of the app. The patch relies on the same numbering.
 * <p>
 * Only a color that was compiled in can be selected this way, so the {@code CUSTOM} color
 * uses {@link ThemeColorOverlay} instead to give the same color resources a value of its
 * own. That needs Android 14 or later.
 * <p>
 * All of this is skipped for a theme color that was set with a patch option, see
 * {@link #isPatchedTheme()}.
 */
@SuppressWarnings("unused")
public class ThemeColorPatch {

    public interface ThemeColor {
        enum Kind {
            /** A color that every Android version has. */
            PLAIN,
            /** A Material You system color, which only Android 12 and later has. */
            MATERIAL_YOU,
            /**
             * Not a Material You color, but the accents follow the palette anyway,
             * which is what an AMOLED display needs.
             */
            MATERIAL_YOU_ACCENT,
            /** A color the user picks, which is applied with an overlay. */
            CUSTOM
        }

        Kind kind();

        /**
         * If the color only exists on Android 12 and later.
         */
        default boolean isMaterialYou() {
            return kind() == Kind.MATERIAL_YOU;
        }

        /**
         * If what the app draws with a color of its own, such as the new
         * content indicator, follows the Material You palette.
         */
        default boolean usesMaterialYouAccent() {
            return kind() == Kind.MATERIAL_YOU || kind() == Kind.MATERIAL_YOU_ACCENT;
        }

        default boolean isCustom() {
            return kind() == Kind.CUSTOM;
        }
    }

    public enum ThemeColorDark implements ThemeColor {
        APP_DEFAULT,
        PURE_BLACK,
        MATERIAL_YOU_PURE_BLACK(Kind.MATERIAL_YOU_ACCENT),
        MATERIAL_YOU_NEUTRAL(Kind.MATERIAL_YOU),
        MATERIAL_YOU_PRIMARY(Kind.MATERIAL_YOU),
        MATERIAL_YOU_SECONDARY(Kind.MATERIAL_YOU),
        MATERIAL_YOU_TERTIARY(Kind.MATERIAL_YOU),
        CATPPUCCIN_MOCHA,
        CLASSIC_YOUTUBE,
        DARK_PINK,
        DARK_BLUE,
        DARK_GREEN,
        DARK_YELLOW,
        DARK_ORANGE,
        DARK_RED,
        CUSTOM(Kind.CUSTOM);

        private final Kind kind;

        ThemeColorDark() {
            this(Kind.PLAIN);
        }

        ThemeColorDark(Kind kind) {
            this.kind = kind;
        }

        @Override
        public Kind kind() {
            return kind;
        }
    }

    public enum ThemeColorLight implements ThemeColor {
        APP_DEFAULT,
        WHITE,
        MATERIAL_YOU_WHITE(Kind.MATERIAL_YOU_ACCENT),
        MATERIAL_YOU_NEUTRAL(Kind.MATERIAL_YOU),
        MATERIAL_YOU_PRIMARY(Kind.MATERIAL_YOU),
        MATERIAL_YOU_SECONDARY(Kind.MATERIAL_YOU),
        MATERIAL_YOU_TERTIARY(Kind.MATERIAL_YOU),
        CATPPUCCIN_LATTE,
        LIGHT_PINK,
        LIGHT_BLUE,
        LIGHT_GREEN,
        LIGHT_YELLOW,
        LIGHT_ORANGE,
        LIGHT_RED,
        CUSTOM(Kind.CUSTOM);

        private final Kind kind;

        ThemeColorLight() {
            this(Kind.PLAIN);
        }

        ThemeColorLight(Kind kind) {
            this.kind = kind;
        }

        @Override
        public Kind kind() {
            return kind;
        }
    }

    /**
     * Config value of {@code APP_DEFAULT}. No resource variant uses it, so the app colors are used.
     */
    private static final int APP_DEFAULT_CONFIG_VALUE = 1;

    /**
     * Resource reference every Material You color of a patch option starts with.
     */
    private static final String MATERIAL_YOU_COLOR_PREFIX = "@android:color/system_";

    /**
     * A mobile country code and a mobile network code are three digits, so a device never reports
     * one above 999. Every variant of the patch uses a code above it, otherwise the system uses a
     * variant on its own while it draws the splash screen of the app, because that is resolved
     * with the configuration of the device.
     */
    private static final int UNREACHABLE_MOBILE_CODE = 1000;

    /**
     * Index of the first color of the 8 bit palette, and the index ranges of the two themes.
     * The patch uses the same numbering.
     */
    private static final int PALETTE_INDEX_OFFSET = 100;

    /**
     * The levels of Lightness, Chroma and Hue in the 8 bit OKLCH palette.
     * The patch generates the variants with the same values, and both must stay identical.
     */
    private static final float[] PALETTE_L_LEVELS_DARK = {0.0f, 0.02f, 0.05f, 0.1f, 0.2f, 0.35f, 0.6f, 1.0f};
    private static final float[] PALETTE_L_LEVELS_LIGHT = {0.0f, 0.4f, 0.65f, 0.8f, 0.9f, 0.95f, 0.98f, 1.0f};
    private static final float[] PALETTE_C_LEVELS = {0.0f, 0.03f, 0.07f, 0.15f};
    private static final float[] PALETTE_H_LEVELS = {0f, 45f, 90f, 135f, 180f, 225f, 270f, 315f};

    private static final int DARK_INDEX_OFFSET = 0;
    private static final int LIGHT_INDEX_OFFSET = 400;

    private static int darkConfigValue = -1;
    private static int lightConfigValue = -1;

    /**
     * The variant of each theme while the app shows the other one, and draws its text and icons with it.
     */
    private static int darkTextConfigValue = DARK_INDEX_OFFSET + APP_DEFAULT_CONFIG_VALUE;
    private static int lightTextConfigValue = LIGHT_INDEX_OFFSET + APP_DEFAULT_CONFIG_VALUE;

    /**
     * The color selected for each theme, or zero for a theme the app does not have.
     * Resolved with the resource variant of the theme it belongs to, and again if the system palette changes.
     */
    @ColorInt
    private static int darkThemeColor;
    @ColorInt
    private static int lightThemeColor;

    private static boolean themeColorsResolved;

    /**
     * Hash of the Material You colors of the system that the theme colors were resolved with.
     */
    private static int systemPalette;

    /**
     * Name of the theme that draws the splash screen of a theme. The patch generates one for
     * every theme it has a color of, and uses the same numbering.
     */
    private static final String SPLASH_THEME_NAME = "morphe_splash_theme_";

    private static boolean splashScreenThemeApplied;

    /**
     * Index of the theme the system drew the splash screen of this launch with,
     * or -1 if it was given none and drew it with the theme of the launched activity.
     */
    private static int launchSplashScreenThemeIndex = -1;

    /**
     * If the system gives the app the overlay manager it needs. Resolved with the first context
     * of the app, because the API being there is not a promise that the manager is.
     */
    private static boolean overlayAvailable;

    /**
     * If a theme color of the user can be applied. An overlay that an app registers for
     * itself exists since Android 14, and no color can be added to the app on older versions.
     */
    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    public static boolean isCustomColorSupported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && overlayAvailable;
    }

    /**
     * Injection point.
     * <p>
     * Called with the base context of every context of the app that attaches one.
     */
    public static Context wrapContext(Context base) {
        try {
            if (base == null || !isPatchIncluded()) {
                return null;
            }

            if (!Utils.isContextSet()) {
                // Context might be used before context is set.
                Utils.setContext(base);
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                // The palette of the system can change while the app runs, such as with the wallpaper. The activities
                // are then created again with the new colors, and the colors of the themes are resolved again.
                // The context has no theme yet, so the colors are read from its resources.
                Resources resources = base.getResources();
                final int palette = Objects.hash(resources.getColor(android.R.color.system_neutral1_100, null),
                        resources.getColor(android.R.color.system_accent1_200, null),
                        resources.getColor(android.R.color.system_accent2_200, null),
                        resources.getColor(android.R.color.system_accent3_200, null));
                if (systemPalette != palette) {
                    systemPalette = palette;
                    themeColorsResolved = false;
                    ThemeUtils.resolveThemeColorsAgain();
                }
            }

            if (isPatchedTheme()) {
                return base;
            }

            resolveConfigValues(base);

            Configuration configuration = base.getResources().getConfiguration();

            // A variant belongs to one theme only, so the color of the theme the app shows
            // is the one to ask for. A theme change recreates the activity, and the index of the
            // other theme is used from then on.
            final boolean dark = isDarkTheme();
            if (SharedYouTubeSettings.THEME_LAST_USED_DARK_MODE.get() != dark) {
                // Contexts that attach before the app resolves its theme can then select the
                // variant of the theme the app is about to show.
                SharedYouTubeSettings.THEME_LAST_USED_DARK_MODE.save(dark);
            }

            final int darkIndex = darkVariantIndex(dark);
            final int lightIndex = lightVariantIndex(dark);

            Context context;
            if (configuration.mcc == mobileCountryCode(darkIndex)
                    && configuration.mnc == mobileNetworkCode(lightIndex)) {
                // Context is created from a context that is already wrapped.
                context = base;
            } else {
                // Only the codes are overridden. A copy of the configuration pins every other
                // value to what it is now, so the framework relaunches the activity to correct
                // a value the app pinned, and the relaunch pins it again.
                Configuration override = new Configuration();
                setVariantOf(override, darkIndex, lightIndex);

                context = base.createConfigurationContext(override);
            }

            if (isCustomColorSupported()) {
                ThemeColorOverlay.applyTo(context, dark);
            }

            resolveThemeColors(context);

            return context;
        } catch (Exception ex) {
            Logger.printException(() -> "wrapContext failure", ex);
            return base;
        }
    }

    /**
     * Injection point.
     * <p>
     * The app hands a configuration of the device to {@code Resources.updateConfiguration}, which
     * replaces the configuration of a resources object the whole app shares. The variant of the
     * selected color goes with it, and every color the app resolves after that is the one the app
     * ships with. The app does this after it leaves picture in picture.
     */
    public static Configuration keepThemeVariant(Configuration configuration) {
        try {
            // A config value is only resolved for a context the patch wrapped,
            // so this also covers an app the patch was not included in.
            if (configuration == null || darkConfigValue < 0 || isPatchedTheme()) {
                return configuration;
            }

            final boolean dark = isDarkTheme();
            Configuration variant = new Configuration(configuration);
            setVariantOf(variant, darkVariantIndex(dark), lightVariantIndex(dark));

            if (configuration.mcc != variant.mcc || configuration.mnc != variant.mnc) {
                Logger.printDebug(() -> "Theme variant the app replaced: "
                        + configuration.mcc + "/" + configuration.mnc
                        + " restored to: " + variant.mcc + "/" + variant.mnc);
            }

            return variant;
        } catch (Exception ex) {
            Logger.printException(() -> "keepThemeVariant failure", ex);
            return configuration;
        }
    }

    /**
     * The theme the app does not show has the colors the app draws its text and icons with.
     */
    private static int darkVariantIndex(boolean dark) {
        return dark ? darkConfigValue : darkTextConfigValue;
    }

    /**
     * @see #darkVariantIndex(boolean)
     */
    private static int lightVariantIndex(boolean dark) {
        return dark ? lightTextConfigValue : lightConfigValue;
    }

    /**
     * The variant of a theme that gives the other theme its text color, which keeps the colors of the app
     * unless the text has a color of its own. The variant of a color of its own is the one the overlay gives
     * the color, and without an overlay the nearest color of the palette is used.
     *
     * @param dark If the variant is of the dark theme, the one the light theme draws its text with.
     */
    private static int textConfigValue(boolean dark) {
        final int offset = dark ? DARK_INDEX_OFFSET : LIGHT_INDEX_OFFSET;
        Integer text = selectedTextColor(!dark);
        // An app without a light theme has no variant of the other theme.
        if (text == null || colorResourceNames(false).length == 0) {
            return offset + APP_DEFAULT_CONFIG_VALUE;
        }
        if (isCustomColorSupported()) {
            return configValue(dark ? ThemeColorDark.CUSTOM : ThemeColorLight.CUSTOM, dark);
        }
        return offset + PALETTE_INDEX_OFFSET + get8BitColorIndex(text, dark);
    }

    /**
     * The selected colors require an app restart to change,
     * so the preferences are read only once.
     */
    private static void resolveConfigValues(Context context) {
        if (darkConfigValue > 0) {
            return;
        }

        // A color the user picked selects a variant of the palette when no overlay can be
        // registered, so this is resolved before the config values and not with the overlay.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overlayAvailable = ThemeColorOverlay.isAvailable(context);
            if (!overlayAvailable) {
                Logger.printDebug(() -> "Overlays are not available, "
                        + "a color the user picked uses the nearest color of the palette");
            }
        }

        migrateChangeForeground(context);

        ThemeColor dark = shownThemeColor(true);
        ThemeColor light = shownThemeColor(false);

        darkConfigValue = configValue(dark, true);
        lightConfigValue = configValue(light, false);
        darkTextConfigValue = textConfigValue(true);
        lightTextConfigValue = textConfigValue(false);
        Logger.printDebug(() -> "Theme dark: " + darkConfigValue + " light: " + lightConfigValue);

        updateOverlay(context, dark, light);
    }

    /**
     * Resolves the color of both selected colors, and hands them to Morphe, which uses the
     * color of the app for its own dialogs and settings.
     * <p>
     * A context carries the resource variant of one theme only, so each color is resolved with
     * a configuration of the theme it belongs to and read back with
     * {@link #themeColor(boolean)}.
     */
    private static void resolveThemeColors(Context context) {
        if (themeColorsResolved || !Utils.isContextSet()) {
            return;
        }
        themeColorsResolved = true;

        // An app without a light theme has no light colors to replace.
        if (colorResourceNames(true).length > 0) {
            darkThemeColor = selectedThemeColor(context, true);
            ThemeUtils.setThemeDarkColor(darkThemeColor);
        }
        if (colorResourceNames(false).length > 0) {
            lightThemeColor = selectedThemeColor(context, false);
            ThemeUtils.setThemeLightColor(lightThemeColor);
        }

        ThemeUtils.setThemeForegroundColors(selectedTextColor(true), selectedTextColor(false));
    }

    /**
     * The text had the background of the other theme, which is now a text color of its own. This runs before the
     * selected colors are first read, which keeps them for the whole run.
     */
    private static void migrateChangeForeground(Context context) {
        if (!SharedYouTubeSettings.THEME_COLOR_CHANGE_FOREGROUND.get()) {
            return;
        }
        SharedYouTubeSettings.THEME_COLOR_CHANGE_FOREGROUND.save(false);

        // An app without a light theme had no text color of the other theme.
        if (colorResourceNames(false).length == 0) {
            return;
        }
        final int dark = themeColorValue(context, true, SharedYouTubeSettings.THEME_COLOR_DARK.get());
        final int light = themeColorValue(context, false, SharedYouTubeSettings.THEME_COLOR_LIGHT.get());
        SharedYouTubeSettings.THEME_COLOR_DARK_FOREGROUND.save(String.format("#%06X", light & 0xFFFFFF));
        SharedYouTubeSettings.THEME_COLOR_LIGHT_FOREGROUND.save(String.format("#%06X", dark & 0xFFFFFF));
    }

    /**
     * Injection point.
     * <p>
     * Hands the system the theme it draws the splash screen of the app with.
     * <p>
     * The system draws the splash screen before the app runs, and it resolves the resources of
     * the app with the configuration of the device, so the resource variant of the selected
     * background can never be used for it. This is the way the system takes a theme instead,
     * and it uses the one it was given for every launch that follows.
     */
    public static void setSplashScreenTheme(Activity activity) {
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                return;
            }

            // A theme handed over is used from the next launch on,
            // so this launch was drawn with the theme handed over before.
            launchSplashScreenThemeIndex = SharedYouTubeSettings.THEME_LAST_SPLASH_SCREEN_INDEX.get();

            if (splashScreenThemeApplied) {
                return;
            }
            splashScreenThemeApplied = true;

            final int index = splashScreenThemeIndex(isDarkTheme());
            final int themeId = ResourceUtils.getIdentifier(
                    ResourceType.STYLE, SPLASH_THEME_NAME + index);

            Logger.printDebug(() -> "Splash screen theme: " + SPLASH_THEME_NAME + index
                    + " id: " + themeId);
            activity.getSplashScreen().setSplashScreenTheme(themeId);
            SharedYouTubeSettings.THEME_LAST_SPLASH_SCREEN_INDEX.save(index);
        } catch (Exception ex) {
            Logger.printException(() -> "setSplashScreenTheme failure", ex);
        }
    }

    /**
     * The theme the system drew the splash screen of this launch with.
     *
     * @return The theme, or 0 if the system was given none and drew it with the theme
     *         of the launched activity.
     */
    public static int getLaunchSplashScreenTheme() {
        final int index = launchSplashScreenThemeIndex;
        return index < 0
                ? 0
                : ResourceUtils.getIdentifier(ResourceType.STYLE, SPLASH_THEME_NAME + index);
    }

    /**
     * The index of the theme that draws the splash screen of the selected color.
     * <p>
     * A color the user picked is not known while patching and has no theme of its own, so the
     * palette is used for it, which has one for every value it can be quantized to.
     */
    private static int splashScreenThemeIndex(boolean dark) {
        if (!shownThemeColor(dark).isCustom()) {
            return dark ? darkConfigValue : lightConfigValue;
        }

        return (dark ? DARK_INDEX_OFFSET : LIGHT_INDEX_OFFSET)
                + PALETTE_INDEX_OFFSET + get8BitColorIndex(customColor(dark), dark);
    }

    /**
     * The color selected for a theme.
     *
     * @param dark If the color of the dark theme is wanted.
     * @return The color, or zero for a theme the app does not have.
     */
    @ColorInt
    static int themeColor(boolean dark) {
        if (isPatchedTheme()) {
            return dark ? ThemeUtils.getThemeDarkColor() : ThemeUtils.getThemeLightColor();
        }

        return dark ? darkThemeColor : lightThemeColor;
    }

    /**
     * If the theme the app shows uses the color of the app itself.
     * <p>
     * No color of the app is replaced then, and patch code that recolors app components to match
     * a selected color must leave them untouched, otherwise the app looks different from
     * the unpatched app.
     */
    public static boolean isAppDefaultColor() {
        if (isDarkTheme()) {
            return isAppDefaultDarkColor();
        }

        // A patched color replaces the app colors, and nothing is left untouched.
        // The config value is used instead of the setting because a Material-You color
        // falls back to the app default on Android 11 and earlier.
        return !isPatchedTheme() && lightConfigValue == (LIGHT_INDEX_OFFSET + APP_DEFAULT_CONFIG_VALUE);
    }

    /**
     * If the dark theme uses the color of the app itself, whatever theme the app shows,
     * such as for a player that is always dark.
     */
    public static boolean isAppDefaultDarkColor() {
        // A patched color replaces the app colors, and nothing is left untouched.
        // The config value is used instead of the setting because a Material-You color
        // falls back to the app default on Android 11 and earlier.
        return !isPatchedTheme() && darkConfigValue == (DARK_INDEX_OFFSET + APP_DEFAULT_CONFIG_VALUE);
    }

    /**
     * If the light theme the app shows uses a white color. It is the background color of the app itself,
     * but it also replaces the lighter grays of the app, so the white of the app has nothing to stand out from.
     */
    public static boolean isWhiteLightColor() {
        // A patched color replaces the app colors, whatever color the settings have.
        return !isPatchedTheme() && !isDarkTheme()
                && (lightConfigValue == configValue(ThemeColorLight.WHITE, false)
                || lightConfigValue == configValue(ThemeColorLight.MATERIAL_YOU_WHITE, false));
    }

    /**
     * The text and the accent colors of each theme, or null for the colors of the app, which both the value hooks
     * and the filter of the windows use. The settings take effect after a restart. This class is loaded when the
     * first context attaches, before the settings can be read, so they are read when first used.
     */
    private static final class SelectedColors {
        @Nullable
        static final Integer DARK_FOREGROUND = textColor(SharedYouTubeSettings.THEME_COLOR_DARK_FOREGROUND);

        @Nullable
        static final Integer LIGHT_FOREGROUND = textColor(SharedYouTubeSettings.THEME_COLOR_LIGHT_FOREGROUND);

        /**
         * The accent replaces the red of the app.
         */
        @Nullable
        static final Integer DARK_ACCENT = textColor(SharedYouTubeSettings.THEME_COLOR_DARK_ACCENT);

        @Nullable
        static final Integer LIGHT_ACCENT = textColor(SharedYouTubeSettings.THEME_COLOR_LIGHT_ACCENT);

        /**
         * If any color the app hands over as a value can be replaced. Without one the hooks return at once,
         * because the app calls them for every color it draws.
         */
        static final boolean VALUES_REPLACED = DARK_FOREGROUND != null || LIGHT_FOREGROUND != null
                || (!ThemeFilterPatch.isInvertAvailable() && (DARK_ACCENT != null || LIGHT_ACCENT != null));

        /**
         * The text and the accent of the dark theme that the inversion shows as the ones picked for the light
         * theme. Resolved once, because the app asks for them with every color it draws.
         */
        @Nullable
        static final Integer INVERTED_FOREGROUND = isInverted() ? darkThemeColorOf(LIGHT_FOREGROUND) : null;

        @Nullable
        static final Integer INVERTED_ACCENT = isInverted() ? darkThemeColorOf(LIGHT_ACCENT) : null;

        @Nullable
        private static Integer darkThemeColorOf(@Nullable Integer lightColor) {
            return lightColor == null ? null : ThemeFilterPatch.darkThemeColorOf(lightColor);
        }
    }

    /**
     * The accent of both apps, the red of their logo and of the progress bar.
     */
    @ColorInt
    public static final int APP_ACCENT = 0xFFFF0000;

    /**
     * The reds of the app, the brand red, the one of its 2024 logo and the darker ones of each theme.
     */
    private static final int[] ACCENT_VALUES = {
            APP_ACCENT,
            0xFFFF0033,
            0xFFE1002D,
            0xFFCC0000,
    };

    /**
     * @return If an app without a light theme of its own shows its dark theme inverted.
     */
    public static boolean isInverted() {
        return InvertedLight.INVERT;
    }

    /**
     * Apart from {@link SelectedColors}, which the background is resolved without, and which may only be read
     * once an old setting moved to the text colors.
     */
    private static final class InvertedLight {
        /**
         * The light theme of an app without one of its own, which is its dark theme inverted.
         */
        static final boolean INVERT = ThemeFilterPatch.isInvertAvailable()
                && SharedYouTubeSettings.MUSIC_LIGHT_THEME.get();
    }

    /**
     * @return The accent of the theme the app shows, or null if it keeps the red of the app.
     */
    @Nullable
    @ColorInt
    public static Integer getAccentColor() {
        if (isInverted()) {
            // The light theme is the dark one inverted, so the dark one takes the inverse of the light accent.
            return SelectedColors.INVERTED_ACCENT;
        }
        return isDarkTheme() ? SelectedColors.DARK_ACCENT : SelectedColors.LIGHT_ACCENT;
    }

    /**
     * @return The accent that replaces the reds the app hands over as values, or null to keep them. An app
     *         inverted for its light theme hands over the red of its brand that way, so only its new content
     *         indicator takes the accent.
     */
    @Nullable
    @ColorInt
    private static Integer valueAccentColor() {
        return ThemeFilterPatch.isInvertAvailable() ? null : getAccentColor();
    }

    /**
     * @return The color of a setting, or null if it is left to the app.
     */
    @Nullable
    @ColorInt
    private static Integer textColor(StringSetting setting) {
        if (setting.isSetToDefault()) return null;
        try {
            String value = setting.get();
            if (isSystemColor(value)) {
                // The palette of the wallpaper is only in the resources of a context. The settings are first read
                // after the first context of the app attached, also with a theme color of a patch option.
                return Utils.isContextSet() ? getSystemColor(Utils.getContext(), value) : null;
            }
            return Color.parseColor(value);
        } catch (Exception ex) {
            Logger.printException(() -> "Invalid theme color: " + setting.get(), ex);
            return null;
        }
    }

    /**
     * @return If a color setting follows a color of the system palette, which changes with the wallpaper,
     *         instead of holding a color.
     */
    public static boolean isSystemColor(@Nullable String value) {
        return value != null && value.startsWith(MATERIAL_YOU_COLOR_PREFIX);
    }

    /**
     * @return The color a system color setting stands for now, or null without Material You or for a color
     *         no preset uses.
     */
    @Nullable
    @ColorInt
    public static Integer getSystemColor(Context context, String value) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null;

        final int id = switch (value.substring(MATERIAL_YOU_COLOR_PREFIX.length())) {
            case "neutral1_50" -> android.R.color.system_neutral1_50;
            case "neutral1_900" -> android.R.color.system_neutral1_900;
            case "accent1_200" -> android.R.color.system_accent1_200;
            case "accent1_600" -> android.R.color.system_accent1_600;
            case "accent2_200" -> android.R.color.system_accent2_200;
            case "accent2_600" -> android.R.color.system_accent2_600;
            case "accent3_200" -> android.R.color.system_accent3_200;
            case "accent3_600" -> android.R.color.system_accent3_600;
            default -> 0;
        };
        return id == 0 ? null : context.getColor(id);
    }

    /**
     * @return The text color of the theme the app shows, or null if it keeps the color of the app.
     */
    @Nullable
    @ColorInt
    private static Integer shownTextColor() {
        return selectedTextColor(isDarkTheme());
    }

    /**
     * @return The text color of a theme, or null if it keeps the color of the app. An app inverted for its light
     *         theme gives its dark theme the text that the inversion turns into the one picked for the light theme.
     */
    @Nullable
    @ColorInt
    private static Integer selectedTextColor(boolean dark) {
        if (dark && isInverted()) {
            return SelectedColors.INVERTED_FOREGROUND;
        }
        return dark ? SelectedColors.DARK_FOREGROUND : SelectedColors.LIGHT_FOREGROUND;
    }

    /**
     * If the text can have a color of its own. An app inverted for its light theme has its text replaced in color
     * resources only, which needs an overlay of the app.
     */
    public static boolean isTextColorSelectable() {
        return !ThemeFilterPatch.isInvertAvailable()
                || (isCustomColorSupported() && !textColorResourceNames().isEmpty());
    }

    /**
     * If the text of either theme has a color of its own.
     */
    public static boolean isForegroundColorChanged() {
        return SelectedColors.DARK_FOREGROUND != null || SelectedColors.LIGHT_FOREGROUND != null;
    }

    /**
     * The primary text colors of each theme. The white the app keeps for what it draws on a
     * thumbnail or a video is left out, because that has to stay readable on any of them.
     */
    private static final int[] DARK_THEME_FOREGROUND_VALUES = {
            0xFFF1F1F1, // Default palette.
            0xFFF2F2F5, // Carbon palette.
    };

    private static final int[] LIGHT_THEME_FOREGROUND_VALUES = {
            0xFF0F0F0F, // Default palette.
            0xFF09090A, // Carbon palette.
    };

    /**
     * The secondary text colors of each theme, the primary text dimmed into a gray or made translucent.
     */
    private static final int[] DARK_THEME_SECONDARY_VALUES = {
            0xFFAAAAAA, // Default palette.
            0xB3F8F8FA, // Mainstage palette.
    };

    private static final int[] LIGHT_THEME_SECONDARY_VALUES = {
            0xFF606060, // Default palette.
            0xB309090A, // Mainstage palette.
    };

    /**
     * @return The alpha the text color is given in place of a text color of the app, or -1 if the value is not
     *         one. Secondary text keeps how far it is dimmed from the primary text.
     */
    private static int foregroundAlpha(@ColorInt int value, boolean dark) {
        // An app inverted for its light theme draws its text a plain white, dimmed for secondary text. A faint
        // white is a divider or a pressed state instead.
        if (dark && ThemeFilterPatch.isInvertAvailable()
                && (value | 0xFF000000) == Color.WHITE && Color.alpha(value) >= 0x80) {
            return Color.alpha(value);
        }
        for (int foreground : dark ? DARK_THEME_FOREGROUND_VALUES : LIGHT_THEME_FOREGROUND_VALUES) {
            if (foreground == value) {
                return Color.alpha(value);
            }
        }
        for (int secondary : dark ? DARK_THEME_SECONDARY_VALUES : LIGHT_THEME_SECONDARY_VALUES) {
            if (secondary == value) {
                final int weight = dark
                        ? Math.max(Color.red(value), Math.max(Color.green(value), Color.blue(value)))
                        : 0xFF - Math.min(Color.red(value), Math.min(Color.green(value), Color.blue(value)));
                return Color.alpha(value) * weight / 0xFF;
            }
        }
        return -1;
    }

    /**
     * The app can create a drawable or a color filter before its first context attaches, when the settings
     * cannot be read yet. Loading the settings then fails, and they stay unavailable until the app is restarted.
     */
    private static boolean isValuesReplaced() {
        return Utils.isContextSet() && SelectedColors.VALUES_REPLACED;
    }

    /**
     * Injection point.
     * <p>
     * The color of a text or an icon the app colors itself, which is a value and not a color
     * resource, so the value of the app is matched instead of replacing a resource. The red of
     * the app arrives the same way, and becomes the accent.
     */
    @ColorInt
    public static int getThemedColor(@ColorInt int originalValue) {
        if (!isValuesReplaced()) {
            return originalValue;
        }

        try {
            Integer accent = valueAccentColor();
            if (accent != null) {
                final int opaque = originalValue | 0xFF000000;
                for (int red : ACCENT_VALUES) {
                    if (opaque == red) {
                        return (originalValue & 0xFF000000) | (accent & 0x00FFFFFF);
                    }
                }
            }

            // Almost every color that arrives here is not one of the app foreground, and matching
            // the value first keeps all of those to a handful of comparisons.
            int alpha = foregroundAlpha(originalValue, true);
            final boolean darkValue = alpha >= 0;
            if (!darkValue) {
                alpha = foregroundAlpha(originalValue, false);
                if (alpha < 0) {
                    return originalValue;
                }
            }

            // Only the text of the theme the app shows is its text, the other one is a background.
            Integer textColor = shownTextColor();
            if (textColor != null && isDarkTheme() == darkValue) {
                return (alpha << 24) | (textColor & 0x00FFFFFF);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getThemedColor failure", ex);
        }

        return originalValue;
    }

    /**
     * Injection point.
     * <p>
     * The colors of a tint list the app builds for a text or an icon it colors itself.
     * They are handed over as an array and not as a value, so the array is rewritten
     * before the list of it is created.
     */
    public static void replaceThemedColors(int[] colors) {
        try {
            if (colors == null || !isValuesReplaced()) {
                return;
            }

            for (int i = 0; i < colors.length; i++) {
                colors[i] = getThemedColor(colors[i]);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "replaceThemedColors failure", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * The color of a layer of a Lottie animation, which the app plays for its like button.
     * <p>
     * An animation carries the artwork of itself, and the artwork of an icon is drawn with the
     * plain white or black of a theme instead of the color the app uses everywhere else. Only a
     * layer of an animation is matched with them, because the app keeps that white for what it
     * draws on a thumbnail or a video, where it has to stay readable.
     */
    @ColorInt
    public static int getThemedLottieColor(@ColorInt int originalValue) {
        if (!isValuesReplaced()) {
            return originalValue;
        }

        try {
            // A layer is drawn with the alpha of the animation, which the color carries.
            final int opaque = originalValue | 0xFF000000;
            if (opaque != Color.WHITE && opaque != Color.BLACK) {
                return getThemedColor(originalValue);
            }

            // The artwork of an icon is white while the app is dark, and black while it is not.
            Integer textColor = shownTextColor();
            if (textColor != null && isDarkTheme() == (opaque == Color.WHITE)) {
                return (originalValue & 0xFF000000) | (textColor & 0x00FFFFFF);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getThemedLottieColor failure", ex);
        }

        return originalValue;
    }

    /**
     * The single pixel a filter is applied to, to read the color of it. The color a filter holds
     * is not part of the SDK, and what the filter leaves on an opaque pixel is the same color.
     */
    private static final Bitmap filterProbe =
            Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);

    /**
     * Injection point.
     * <p>
     * The color of an icon of a Litho component, which the app keeps inside a filter on the paint
     * of the drawable, so the filter is replaced with one of the color of the theme.
     */
    public static ColorFilter getThemedColorFilter(ColorFilter filter) {
        try {
            if (filter == null || !isValuesReplaced()
                    || (shownTextColor() == null && valueAccentColor() == null)) {
                return filter;
            }

            final int color = filterColor(filter);
            final int replaced = getThemedColor(color);
            if (replaced != color) {
                return new PorterDuffColorFilter(replaced, PorterDuff.Mode.SRC_IN);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getThemedColorFilter failure", ex);
        }

        return filter;
    }

    /**
     * The color a filter leaves on an opaque pixel, which for a filter that tints an icon is the
     * color the icon is drawn with.
     */
    @ColorInt
    private static int filterColor(ColorFilter filter) {
        Paint paint = new Paint();
        paint.setColor(Color.WHITE);
        paint.setColorFilter(filter);

        synchronized (filterProbe) {
            // The pixel is painted over, so what it holds from the filter before must be gone.
            filterProbe.eraseColor(Color.TRANSPARENT);
            new Canvas(filterProbe).drawRect(0, 0, 1, 1, paint);
            return filterProbe.getPixel(0, 0);
        }
    }

    /**
     * If the app shows its dark theme.
     * <p>
     * The theme of the app is resolved after the first contexts of the app attach, and the theme
     * of the last run is used until then. The night mode of the device is not used for it, the app
     * has a theme setting of its own and can show the other theme than the device does.
     *
     * @see Utils#isDarkModeEnabled()
     */
    static boolean isDarkTheme() {
        if (isPatchedTheme()) {
            // An app without a light theme has no light color that was patched in.
            return patchedThemeColorLight().isEmpty() || Utils.isDarkModeEnabled();
        }

        // An app without a light theme shows the dark one, whatever the device or the app report.
        if (lightColorResourceNames().isEmpty()) {
            return true;
        }

        return Utils.isDarkModeStatusKnown()
                ? Utils.isDarkModeEnabled()
                : SharedYouTubeSettings.THEME_LAST_USED_DARK_MODE.get();
    }

    private static int selectedThemeColor(Context context, boolean dark) {
        return getThemeColor(context, dark, ((Enum<?>) shownThemeColor(dark)).ordinal());
    }

    /**
     * The color a theme shows. An app inverted for its light theme shows its dark theme with the background
     * that the inversion turns into the one picked for the light theme.
     */
    private static ThemeColor shownThemeColor(boolean dark) {
        if (!dark) {
            return SharedYouTubeSettings.THEME_COLOR_LIGHT.get();
        }
        if (!isInverted()) {
            return SharedYouTubeSettings.THEME_COLOR_DARK.get();
        }
        return SharedYouTubeSettings.THEME_COLOR_LIGHT.get().isCustom()
                ? ThemeColorDark.CUSTOM
                : ThemeColorDark.PURE_BLACK;
    }

    /**
     * Asks for the variant of a theme, using a configuration a device never has.
     */
    private static void setVariantOf(Configuration configuration, int darkIndex, int lightIndex) {
        configuration.mcc = mobileCountryCode(darkIndex);
        configuration.mnc = mobileNetworkCode(lightIndex);
    }

    private static int mobileCountryCode(int index) {
        return UNREACHABLE_MOBILE_CODE + (index - DARK_INDEX_OFFSET);
    }

    private static int mobileNetworkCode(int index) {
        return UNREACHABLE_MOBILE_CODE + (index - LIGHT_INDEX_OFFSET);
    }

    private static int configValue(ThemeColor color, boolean dark) {
        // The two themes use indices that never overlap, so that a variant of one of them
        // is never used by the other.
        final int offset = dark ? DARK_INDEX_OFFSET : LIGHT_INDEX_OFFSET;

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && color.isMaterialYou()) {
            // Material-You colors do not exist and resolving them crashes the app.
            return offset + APP_DEFAULT_CONFIG_VALUE;
        }

        if (color.isCustom() && !isCustomColorSupported()) {
            return offset + PALETTE_INDEX_OFFSET + get8BitColorIndex(customColor(dark), dark);
        }

        // A custom color has no resource variant of its own,
        // the color resources are replaced by the overlay instead.
        return offset + ((Enum<?>) color).ordinal() + 1;
    }

    private static int get8BitColorIndex(@ColorInt int color, boolean dark) {
        float[] targetLab = rgbToOklab(color);

        float[] lLevels = dark ? PALETTE_L_LEVELS_DARK : PALETTE_L_LEVELS_LIGHT;

        int bestIndex = 0;
        float minDistance = Float.MAX_VALUE;

        for (int l = 0; l < 8; l++) {
            for (int c = 0; c < 4; c++) {
                for (int h = 0; h < 8; h++) {
                    float[] paletteLab = oklchToOklab(lLevels[l], PALETTE_C_LEVELS[c], PALETTE_H_LEVELS[h]);
                    final float dist = oklabDistance(targetLab, paletteLab);
                    if (dist < minDistance) {
                        minDistance = dist;
                        bestIndex = (l << 5) | (c << 3) | h;
                    }
                }
            }
        }

        return bestIndex;
    }

    private static float[] rgbToOklab(int color) {
        double r = linearizeSrgb(((color >> 16) & 0xFF) / 255.0);
        double g = linearizeSrgb(((color >> 8) & 0xFF) / 255.0);
        double b = linearizeSrgb((color & 0xFF) / 255.0);

        final double l = 0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b;
        final double m = 0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b;
        final double s = 0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b;

        final double lCubeRoot = Math.cbrt(l);
        final double mCubeRoot = Math.cbrt(m);
        final double sCubeRoot = Math.cbrt(s);

        return new float[]{
                (float) (0.2104542553 * lCubeRoot + 0.7936177850 * mCubeRoot - 0.0040720468 * sCubeRoot),
                (float) (1.9779984951 * lCubeRoot - 2.4285922050 * mCubeRoot + 0.4505937099 * sCubeRoot),
                (float) (0.0259040371 * lCubeRoot + 0.7827717662 * mCubeRoot - 0.8086757660 * sCubeRoot)
        };
    }

    private static double linearizeSrgb(double value) {
        return (value > 0.04045)
                ? Math.pow((value + 0.055) / 1.055, 2.4)
                : value / 12.92;
    }

    private static float[] oklchToOklab(float l, float c, float h) {
        final double hRad = Math.toRadians(h);
        return new float[]{
                l,
                (float) (c * Math.cos(hRad)),
                (float) (c * Math.sin(hRad))
        };
    }

    private static float oklabDistance(float[] lab1, float[] lab2) {
        final float dl = lab1[0] - lab2[0];
        final float da = lab1[1] - lab2[1];
        final float db = lab1[2] - lab2[2];
        return (float) Math.sqrt(dl * dl + da * da + db * db);
    }


    /**
     * Registers, updates or removes the overlay of both themes.
     */
    private static void updateOverlay(Context context, ThemeColor dark, ThemeColor light) {
        if (!isCustomColorSupported()) {
            return;
        }

        String[] darkNames = colorResourceNames(true);
        String[] lightNames = colorResourceNames(false);

        // A theme the app does not have declares no color resource, and has nothing to overlay.
        Map<String, Integer> darkColors = new LinkedHashMap<>();
        if (dark.isCustom() && darkNames.length > 0) {
            darkColors.putAll(overlayColors(darkNames, customColor(true)));
        }
        // The reds the app hands over as values are replaced by getThemedColor() instead.
        darkColors.putAll(overlayColors(accentColorResourceNames().split(","), SelectedColors.DARK_ACCENT));
        darkColors.putAll(overlayColors(textColorResourceNames().split(","), selectedTextColor(true)));

        Map<String, Integer> lightColors = new LinkedHashMap<>();
        if (lightNames.length > 0) {
            if (light.isCustom()) {
                lightColors.putAll(overlayColors(lightNames, customColor(false)));
            }
            lightColors.putAll(overlayColors(accentColorResourceNames().split(","), SelectedColors.LIGHT_ACCENT));
            lightColors.putAll(overlayColors(lightTextColorResourceNames().split(","), selectedTextColor(false)));

            // The app draws the text and the icons of each theme with the colors of the other one, and a context
            // is only loaded with the overlay of the theme it shows.
            darkColors.putAll(overlayColors(lightNames, selectedTextColor(true)));
            lightColors.putAll(overlayColors(darkNames, selectedTextColor(false)));
        }

        updateOverlay(context, true, darkColors);
        updateOverlay(context, false, lightColors);
    }

    /**
     * Registers, updates or removes the overlay that gives the color resources of one theme the
     * colors the user picked.
     */
    @RequiresApi(api = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private static void updateOverlay(Context context, boolean dark, Map<String, Integer> colors) {
        try {
            if (colors.isEmpty()) {
                ThemeColorOverlay.unregisterIfRegistered(context, dark);
                return;
            }

            // The system deletes an overlay of the app when the app is installed again, so it is
            // registered on every start and not only after the user picks another color.
            ThemeColorOverlay.register(context, dark, colors);
        } catch (Exception ex) {
            // Overlays are a part of the system and a manufacturer can change how they behave.
            Logger.printException(() -> "Could not update the overlay of the app", ex);
        }
    }

    /**
     * A color mapped to every color resource of a list, or nothing if the app keeps its own color.
     *
     * @param resourceNames Each name is opaque, or ends in the hexadecimal alpha the color is given in it, after
     *                      '_opacity_' for an alias of a theme color or after a colon for a resource of the app.
     */
    private static Map<String, Integer> overlayColors(String[] resourceNames, @ColorInt @Nullable Integer color) {
        Map<String, Integer> colors = new LinkedHashMap<>();
        if (color == null) {
            return colors;
        }

        for (String resourceName : resourceNames) {
            if (resourceName.isEmpty()) {
                continue;
            }

            String name = resourceName;
            String alphaHex = null;
            final int separator = resourceName.indexOf(':');
            if (separator >= 0) {
                name = resourceName.substring(0, separator);
                alphaHex = resourceName.substring(separator + 1);
            } else {
                final int opacityIndex = resourceName.indexOf("_opacity_");
                if (opacityIndex >= 0) {
                    alphaHex = resourceName.substring(opacityIndex + 9);
                }
            }

            final int alpha = alphaHex == null ? 0xFF : Integer.parseInt(alphaHex, 16);
            colors.put(name, Utils.withAlpha(color, alpha));
        }

        return colors;
    }

    /**
     * The color of a theme, used to show it next to the name in the app settings.
     *
     * @param dark  If the color is of the dark theme.
     * @param index Index of the theme, which is the ordinal of its enum value.
     */
    @ColorInt
    public static int getThemeColor(Context context, boolean dark, int index) {
        try {
            resolveConfigValues(context);

            return themeColorValue(context, dark, (dark
                    ? ThemeColorDark.values()
                    : ThemeColorLight.values())[index]);
        } catch (Exception ex) {
            Logger.printException(() -> "getThemeColor failure", ex);
            return ThemeUtils.getAppBackgroundColor();
        }
    }

    /**
     * The value of a color of a theme. The config values need not be resolved for it.
     */
    @ColorInt
    private static int themeColorValue(Context context, boolean dark, ThemeColor color) {
        try {
            // Without an overlay the app draws the nearest color of the palette and not the one
            // the user picked, and the resource variant below is what it actually shows.
            if (color.isCustom() && isCustomColorSupported()) {
                return customColor(dark);
            }

            // The color of a color is the value its resource variant declares, and the
            // variant is selected the same way the app selects the color it uses.
            Configuration configuration = new Configuration(context.getResources().getConfiguration());
            final int configValue = configValue(color, dark);
            setVariantOf(configuration,
                    dark ? configValue : DARK_INDEX_OFFSET + APP_DEFAULT_CONFIG_VALUE,
                    dark ? LIGHT_INDEX_OFFSET + APP_DEFAULT_CONFIG_VALUE : configValue);

            // The first name is the color the app uses for the color itself.
            String[] resourceNames = colorResourceNames(dark);
            String resourceName = resourceNames.length > 0 ? resourceNames[0] : "";
            if (resourceName.isEmpty()) {
                // The app has no theme of this kind, and no color of it to show.
                return ThemeUtils.getAppBackgroundColor();
            }

            final int identifier = ResourceUtils.getIdentifier(ResourceType.COLOR, resourceName);

            Context variant = context.createConfigurationContext(configuration);
            if (isCustomColorSupported()) {
                ThemeColorOverlay.removeFrom(variant);
            }

            return variant.getColor(identifier);
        } catch (Exception ex) {
            Logger.printException(() -> "themeColorValue failure", ex);
            return ThemeUtils.getAppBackgroundColor();
        }
    }

    /**
     * Injection point.
     * <p>
     * Called with the view stub of a new content indicator before it is shown.
     */
    public static void onNewContentIndicator(ViewStub stub) {
        try {
            stub.setOnInflateListener((inflatedStub, view) -> keepIndicatorColor(view));
        } catch (Exception ex) {
            Logger.printException(() -> "onNewContentIndicator failure", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * Called with a new content indicator that the layout declares as a view of its own
     * and not as a stub.
     */
    public static void onNewContentIndicator(View indicator) {
        try {
            keepIndicatorColor(indicator);
        } catch (Exception ex) {
            Logger.printException(() -> "onNewContentIndicator failure", ex);
        }
    }

    private static void keepIndicatorColor(View view) {
        Integer color = getIndicatorColor(view.getContext());
        if (color == null) {
            return;
        }

        setIndicatorColor(view, color);

        // The app gives an indicator a color of its own after it is shown, which drops the
        // color set above. Setting it again from a posted runnable is one frame too late, so the
        // color is applied before every draw and no frame can be drawn with the app color.
        ViewTreeObserver.OnPreDrawListener listener = () -> {
            setIndicatorColor(view, color);
            return true;
        };

        view.getViewTreeObserver().addOnPreDrawListener(listener);

        // The observer belongs to the window and not to the view, so a listener left behind
        // keeps a discarded indicator alive for as long as the window lives.
        view.addOnAttachStateChangeListener((AfterDetached) detached -> {
            // Asked for again because the observer a view has before it is attached
            // is replaced by the one of the window.
            detached.getViewTreeObserver().removeOnPreDrawListener(listener);
        });
    }

    private static void setIndicatorColor(View view, int color) {
        Drawable background = view.getBackground();

        // Both indicators are a shape with a stroke of the app background color, and only the
        // fill of the shape is replaced. Mutate is needed, otherwise every user of the
        // drawable is changed as well.
        if (background instanceof GradientDrawable shape) {
            // Setting the fill invalidates the drawable and asks for another draw, and this runs
            // before every draw, so an unchanged color must not be set again.
            ColorStateList fill = shape.getColor();
            if (fill == null || fill.getDefaultColor() != color) {
                ((GradientDrawable) shape.mutate()).setColor(color);
            }
        }

        // The count is a text view, and its text must stay readable on the new color.
        if (view instanceof TextView count) {
            // Never black in practice, an indicator color exists only with a Material You color.
            final int textColor = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    ? view.getContext().getColor(android.R.color.system_neutral1_900)
                    : Color.BLACK;

            if (count.getCurrentTextColor() != textColor) {
                count.setTextColor(textColor);
            }
        }
    }

    /**
     * The color of the new content indicator, or null to keep the color of the app.
     * <p>
     * The indicator is the red of the app, so it takes the accent. Without one, a Material You color
     * does not go with the red of the app, which is why the indicator follows the same palette.
     * Every other color keeps the app color.
     */
    @Nullable
    public static Integer getIndicatorColor(Context context) {
        try {
            Integer accent = getAccentColor();
            if (accent != null) {
                return accent;
            }

            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                return null;
            }

            final boolean dark = Utils.isDarkModeEnabled();

            if (!usesMaterialYouAccent(dark)) {
                return null;
            }

            return context.getColor(dark
                    ? android.R.color.system_accent1_100
                    : android.R.color.system_accent1_200);
        } catch (Exception ex) {
            Logger.printException(() -> "getIndicatorColor failure", ex);
            return null;
        }
    }

    /**
     * @see ThemeColor#usesMaterialYouAccent()
     */
    private static boolean usesMaterialYouAccent(boolean dark) {
        if (isPatchedTheme()) {
            // A patch option holds a color and nothing else, so only a Material You
            // color can be told apart.
            return (dark ? patchedThemeColorDark() : patchedThemeColorLight())
                    .startsWith(MATERIAL_YOU_COLOR_PREFIX);
        }

        return shownThemeColor(dark).usesMaterialYouAccent();
    }

    private static int customColor(boolean dark) {
        if (dark && isInverted()) {
            // The light theme is the dark one inverted, so the dark one takes the inverse of the light color.
            return ThemeFilterPatch.darkThemeColorOf(customColor(SharedYouTubeSettings.THEME_COLOR_LIGHT_CUSTOM));
        }
        return customColor(dark
                ? SharedYouTubeSettings.THEME_COLOR_DARK_CUSTOM
                : SharedYouTubeSettings.THEME_COLOR_LIGHT_CUSTOM);
    }

    /**
     * The color a custom theme setting holds, or the color of its default value if the
     * user saved something that is not a color.
     * <p>
     * A theme must be opaque, otherwise the app draws over itself.
     */
    @ColorInt
    private static int customColor(StringSetting setting) {
        String colorString = setting.get();

        try {
            return Color.parseColor(colorString) | 0xFF000000;
        } catch (IllegalArgumentException ex) {
            Logger.printException(() -> "Invalid custom color: " + colorString);
            return Color.parseColor(setting.resetToDefault()) | 0xFF000000;
        }
    }

    private static String[] colorResourceNames(boolean dark) {
        String resourceNames = dark ? darkColorResourceNames() : lightColorResourceNames();
        return resourceNames.isEmpty() ? new String[0] : resourceNames.split(",");
    }

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false;  // Modified during patching.
    }

    /**
     * Injection point.
     * <p>
     * Names of the red color resources of the app, separated by a comma, which the accent replaces.
     */
    @SuppressWarnings("SameReturnValue")
    private static String accentColorResourceNames() {
        return ""; // Modified during patching.
    }

    /**
     * Injection point.
     * <p>
     * The text color resources of the dark theme, which the text color replaces, separated by a comma. Each is
     * its name and the hexadecimal alpha the text color is given in it, separated by a colon.
     */
    @SuppressWarnings("SameReturnValue")
    private static String textColorResourceNames() {
        return ""; // Modified during patching.
    }

    /**
     * Injection point.
     * <p>
     * The text color resources of the light theme, in the form of {@link #textColorResourceNames()}.
     */
    @SuppressWarnings("SameReturnValue")
    private static String lightTextColorResourceNames() {
        return ""; // Modified during patching.
    }

    /**
     * Injection point.
     * <p>
     * Names of the dark theme color resources, separated by a comma.
     * The first name is the color the app uses for the theme itself.
     */
    @SuppressWarnings("SameReturnValue")
    private static String darkColorResourceNames() {
        return ""; // Modified during patching.
    }

    /**
     * Injection point.
     * <p>
     * Names of the light theme color resources, separated by a comma.
     * The first name is the color the app uses for the theme itself.
     */
    @SuppressWarnings("SameReturnValue")
    private static String lightColorResourceNames() {
        return ""; // Modified during patching.
    }

    /**
     * If the background can be picked in the app settings, which a patch option rules out.
     */
    public static boolean isThemeColorSelectable() {
        return !isPatchedTheme();
    }

    /**
     * If the theme color was set with a patch option, which replaces the color resources of
     * the app for good. Nothing of this class changes a color of the app then.
     */
    private static boolean isPatchedTheme() {
        return !patchedThemeColorDark().isEmpty();
    }

    /**
     * Injection point.
     * <p>
     * The dark theme color of the patch options, or an empty string if the theme is
     * selected in the app settings instead.
     */
    @SuppressWarnings("SameReturnValue")
    private static String patchedThemeColorDark() {
        return ""; // Modified during patching.
    }

    /**
     * Injection point.
     * <p>
     * Empty for an app without a light theme.
     *
     * @see #patchedThemeColorDark()
     */
    @SuppressWarnings("SameReturnValue")
    private static String patchedThemeColorLight() {
        return ""; // Modified during patching.
    }
}
