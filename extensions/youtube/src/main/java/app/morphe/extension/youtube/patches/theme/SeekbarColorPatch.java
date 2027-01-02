/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.theme;

import static app.morphe.extension.shared.StringRef.str;

import android.graphics.Color;

import androidx.annotation.Nullable;

import java.util.Arrays;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeColorPatch;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public final class SeekbarColorPatch {

    public enum SeekbarColorPreset {
        /**
         * Uses the colors of {@link Settings#SEEKBAR_CUSTOM_COLOR_PRIMARY}
         * and {@link Settings#SEEKBAR_CUSTOM_COLOR_ACCENT}.
         */
        CUSTOM(0, 0),
        RED(0xFFF44336, 0xFFFF7043),
        BLUE(0xFF2196F3, 0xFF03A9F4),
        /**
         * Morphe logo colors.
         */
        BLUE_TEAL(0xFF1E5AA8, 0xFF00AFAE),
        TEAL(0xFF009688, 0xFF4DB6AC),
        PURPLE(0xFF9C27B0, 0xFFBA68C8),
        AMBER(0xFFFFC107, 0xFFFF9800),
        WHITE(0xFFFFFFFF, 0xFFFFFFFF);

        final int primaryColor;
        final int accentColor;

        SeekbarColorPreset(int primaryColor, int accentColor) {
            this.primaryColor = primaryColor;
            this.accentColor = accentColor;
        }
    }

    private static final boolean SEEKBAR_CUSTOM_COLOR_ENABLED = Settings.SEEKBAR_CUSTOM_COLOR.get();

    private static final boolean HIDE_SEEKBAR_THUMBNAIL_ENABLED = Settings.HIDE_SEEKBAR_THUMBNAIL.get();

    /**
     * If the seekbar can take the accent of the theme.
     */
    private static final boolean THEME_ACCENT_AVAILABLE = ThemeColorPatch.isPatchIncluded();

    /**
     * Default color of the litho seekbar.
     * Differs slightly from the default custom seekbar color setting.
     */
    private static final int ORIGINAL_SEEKBAR_COLOR = 0xFFFF0000;

    /**
     * Feed default colors of the gradient seekbar.
     */
    private static final int[] FEED_ORIGINAL_SEEKBAR_GRADIENT_COLORS = { 0xFFFF0033, 0xFFFF2791 };

    /**
     * Feed default positions of the gradient seekbar.
     */
    private static final float[] FEED_ORIGINAL_SEEKBAR_GRADIENT_POSITIONS = { 0.8f, 1.0f };

    /**
     * Empty seekbar gradient, if hide seekbar in feed is enabled.
     */
    private static final int[] HIDDEN_SEEKBAR_GRADIENT_COLORS = { 0x0, 0x0 };

    /**
     * Default YouTube seekbar color brightness.
     */
    private static final float ORIGINAL_SEEKBAR_COLOR_BRIGHTNESS;

    /**
     * If {@link Settings#SEEKBAR_CUSTOM_COLOR} is enabled,
     * this is the primary color of {@link Settings#SEEKBAR_COLOR_PRESET},
     * or the color value of {@link Settings#SEEKBAR_CUSTOM_COLOR_PRIMARY} if no preset is used.
     * Otherwise, this is {@link #ORIGINAL_SEEKBAR_COLOR}.
     */
    private static final int customSeekbarColor;

    /**
     * Custom seekbar color, used for linear gradient replacements.
     */
    private static final int[] customSeekbarColorGradient = new int[2];

    /**
     * The gradient of the accent of the theme, which is made again when the app shows the other theme.
     */
    @Nullable
    private static volatile int[] accentGradient;

    static {
        float[] hsv = new float[3];
        Color.colorToHSV(ORIGINAL_SEEKBAR_COLOR, hsv);
        ORIGINAL_SEEKBAR_COLOR_BRIGHTNESS = hsv[2];

        customSeekbarColor = SEEKBAR_CUSTOM_COLOR_ENABLED
                ? loadCustomSeekbarColor()
                : ORIGINAL_SEEKBAR_COLOR;
    }

    private static int loadCustomSeekbarColor() {
        SeekbarColorPreset preset = Settings.SEEKBAR_COLOR_PRESET.get();
        if (preset != SeekbarColorPreset.CUSTOM) {
            customSeekbarColorGradient[0] = preset.primaryColor;
            customSeekbarColorGradient[1] = preset.accentColor;

            return preset.primaryColor;
        }

        try {
            final int color = Color.parseColor(Settings.SEEKBAR_CUSTOM_COLOR_PRIMARY.get());
            customSeekbarColorGradient[0] = color;
            customSeekbarColorGradient[1] = Color.parseColor(Settings.SEEKBAR_CUSTOM_COLOR_ACCENT.get());

            return color;
        } catch (Exception ex) {
            Utils.showSnackbarShort(str("morphe_seekbar_custom_color_invalid"));
            Settings.SEEKBAR_CUSTOM_COLOR_PRIMARY.resetToDefault();
            Settings.SEEKBAR_CUSTOM_COLOR_ACCENT.resetToDefault();

            return loadCustomSeekbarColor();
        }
    }

    /**
     * @return The color of the seekbar, or null if it keeps the red of the app: its own color, or the accent of
     *         the theme the app shows, which changes with the theme while the app runs.
     */
    @Nullable
    private static Integer getReplacementColor() {
        if (SEEKBAR_CUSTOM_COLOR_ENABLED) {
            return customSeekbarColor;
        }
        return THEME_ACCENT_AVAILABLE ? ThemeColorPatch.getAccentColor() : null;
    }

    /**
     * @return The gradient of the seekbar, or null if it keeps the gradient of the app.
     */
    @Nullable
    private static int[] getReplacementGradient() {
        if (SEEKBAR_CUSTOM_COLOR_ENABLED) {
            return customSeekbarColorGradient;
        }

        Integer accent = THEME_ACCENT_AVAILABLE ? ThemeColorPatch.getAccentColor() : null;
        if (accent == null) {
            return null;
        }
        int[] gradient = accentGradient;
        if (gradient == null || gradient[0] != accent) {
            gradient = new int[]{accent, accent};
            accentGradient = gradient;
        }
        return gradient;
    }

    public static int getSeekbarColor() {
        Integer color = getReplacementColor();
        return color == null ? ORIGINAL_SEEKBAR_COLOR : color;
    }

    public static int getSeekbarAccentColor() {
        int[] gradient = getReplacementGradient();
        return gradient == null ? customSeekbarColorGradient[1] : gradient[1];
    }

    /**
     * @return If the seekbar has a color of its own or the accent of the theme.
     */
    public static boolean isCustomSeekbarColorEnabled() {
        return getReplacementColor() != null;
    }

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point.
     */
    public static boolean showWatchHistoryProgressDrawable(boolean original) {
        return !HIDE_SEEKBAR_THUMBNAIL_ENABLED && original;
    }

    /**
     * Injection point.
     * <p>
     * Overrides all Litho components that use the YouTube seekbar color.
     * Used only for the video thumbnails' seekbar.
     * <p>
     * If {@link Settings#HIDE_SEEKBAR_THUMBNAIL} is enabled, this returns a fully transparent color.
     */
    public static int getLithoColor(int colorValue) {
        if (colorValue == ORIGINAL_SEEKBAR_COLOR) {
            if (HIDE_SEEKBAR_THUMBNAIL_ENABLED) {
                return 0x0;
            }

            return getSeekbarColor();
        }

        return colorValue;
    }

    private static String colorArrayToHex(int[] colors) {
        final int length = colors.length;
        StringBuilder builder = new StringBuilder(length * 12);
        builder.append("[");

        int i = 0;
        for (int color : colors) {
            builder.append(String.format("#%X", color));
            if (++i < length) {
                builder.append(", ");
            }
        }

        builder.append("]");
        return builder.toString();
    }

    /**
     * Injection point.
     * 19.49+
     */
    public static int[] getPlayerLinearGradient(int[] original, int x0, int y1) {
        // This hook is used for both the player and the feed.
        // Feed usage always has x0 and y1 value of zero, and the player is always non-zero.
        if (HIDE_SEEKBAR_THUMBNAIL_ENABLED && x0 == 0 && y1 == 0) {
            return HIDDEN_SEEKBAR_GRADIENT_COLORS;
        }
        int[] gradient = getReplacementGradient();
        return gradient != null
                ? gradient
                : original;
    }

    /**
     * Injection point.
     */
    public static int[] getLithoLinearGradient(int[] colors, float[] positions) {
        int[] gradient = getReplacementGradient();
        if (gradient != null || HIDE_SEEKBAR_THUMBNAIL_ENABLED) {
            // Most litho usage of linear gradients is hooked here,
            // so must only change if the values are those for the seekbar.
            if ((Arrays.equals(FEED_ORIGINAL_SEEKBAR_GRADIENT_COLORS, colors)
                    && Arrays.equals(FEED_ORIGINAL_SEEKBAR_GRADIENT_POSITIONS, positions))) {
                return HIDE_SEEKBAR_THUMBNAIL_ENABLED
                        ? HIDDEN_SEEKBAR_GRADIENT_COLORS
                        : gradient;
            }

            Logger.printDebug(() -> "Ignoring gradient colors: " + colorArrayToHex(colors)
                    + " positions: " + Arrays.toString(positions));
        }

        return colors;
    }

    /**
     * Injection point.
     * <p>
     * Overrides color when video player seekbar is clicked.
     */
    public static int getVideoPlayerSeekbarClickedColor(int colorValue) {
        Integer color = getReplacementColor();
        if (color == null) {
            return colorValue;
        }

        return colorValue == ORIGINAL_SEEKBAR_COLOR
                ? color
                : colorValue;
    }

    /**
     * Injection point.
     * <p>
     * Overrides color used for the video player seekbar.
     */
    public static int getVideoPlayerSeekbarColor(int originalColor) {
        Integer color = getReplacementColor();
        return color != null
                ? getSeekbarColorValue(originalColor, color)
                : originalColor;
    }

    /**
     * Color parameter is changed to the custom seekbar color, while retaining
     * the brightness and alpha changes of the parameter value compared to the original seekbar color.
     */
    private static int getSeekbarColorValue(int originalColor, int seekbarColor) {
        try {
            final int alphaDifference = Color.alpha(originalColor) - Color.alpha(ORIGINAL_SEEKBAR_COLOR);

            // The seekbar uses the same color but different brightness for different situations.
            float[] hsv = new float[3];
            Color.colorToHSV(originalColor, hsv);
            final float brightnessDifference = hsv[2] - ORIGINAL_SEEKBAR_COLOR_BRIGHTNESS;

            // Apply the brightness difference to the custom seekbar color.
            float[] seekbarHsv = new float[3];
            Color.colorToHSV(seekbarColor, seekbarHsv);
            hsv[0] = seekbarHsv[0];
            hsv[1] = seekbarHsv[1];
            hsv[2] = Utils.clamp(seekbarHsv[2] + brightnessDifference, 0, 1);

            final int replacementAlpha = Utils.clamp(Color.alpha(seekbarColor) + alphaDifference, 0, 255);
            final int replacementColor = Color.HSVToColor(replacementAlpha, hsv);
            Logger.printDebug(() -> String.format("Original color: #%08X  replacement color: #%08X",
                            originalColor, replacementColor));
            return replacementColor;
        } catch (Exception ex) {
            Logger.printException(() -> "getSeekbarColorValue failure", ex);
            return originalColor;
        }
    }
}
