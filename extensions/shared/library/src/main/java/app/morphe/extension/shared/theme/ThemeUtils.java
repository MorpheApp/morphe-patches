/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.theme;

import android.content.Context;
import android.graphics.Color;
import android.util.TypedValue;
import android.widget.TextView;

import androidx.annotation.AttrRes;
import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;

import java.util.Objects;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.ColorLuma;

/**
 * The background color of both themes of the app, which Morphe uses for its own dialogs and
 * settings so that they always match the app.
 * <p>
 * Each color is resolved from the app resources when it is first used, unless a patch handed one
 * in with {@link #setThemeLightColor(int)} or {@link #setThemeDarkColor(int)}. A patch that lets
 * the user pick the background knows the color of both themes, and only it can resolve the color
 * of the theme the app does not currently show.
 */
@SuppressWarnings("unused")
public class ThemeUtils {

    @ColorInt
    private static int lightColor = Color.WHITE;
    @ColorInt
    private static int darkColor = Color.BLACK;

    @ColorInt
    @Nullable
    private static Integer customDialogBackgroundColor;
    @ColorInt
    @Nullable
    private static Integer customDialogTitleColor;
    @ColorInt
    @Nullable
    private static Integer customDialogTextColor;
    @ColorInt
    @Nullable
    private static Integer customCancelButtonBackgroundColor;
    @ColorInt
    @Nullable
    private static Integer customCancelButtonTextColor;

    /**
     * If a color was handed in by a patch or read from the app resources, and must not be
     * resolved again.
     */
    private static boolean lightColorResolved;
    private static boolean darkColorResolved;

    /**
     * The text colors the app was given for each theme, or null where it keeps its own.
     */
    @ColorInt
    @Nullable
    private static Integer themeDarkForegroundColor;
    @ColorInt
    @Nullable
    private static Integer themeLightForegroundColor;

    /**
     * Injection point.
     */
    @SuppressWarnings("SameReturnValue")
    private static String getThemeLightColorResourceName() {
        // Value is changed by Settings patch.
        return "#FFFFFFFF";
    }

    /**
     * Injection point.
     */
    @SuppressWarnings("SameReturnValue")
    private static String getThemeDarkColorResourceName() {
        // Value is changed by Settings patch.
        return "#FF000000";
    }

    /**
     * Sets the theme light color used by the app.
     */
    public static void setThemeLightColor(@ColorInt int color) {
        Logger.printDebug(() -> "Setting theme light color: " + Utils.getColorHexString(color));
        lightColorResolved = true;
        lightColor = color;
    }

    /**
     * Sets the theme dark color used by the app.
     */
    public static void setThemeDarkColor(@ColorInt int color) {
        Logger.printDebug(() -> "Setting theme dark color: " + Utils.getColorHexString(color));
        darkColorResolved = true;
        darkColor = color;
    }

    /**
     * The colors are resolved from the app resources again when they are next used, unless a patch hands them in first.
     */
    public static void resolveThemeColorsAgain() {
        lightColorResolved = false;
        darkColorResolved = false;
    }

    /**
     * @return The background color of the light theme of the app.
     */
    @ColorInt
    public static int getThemeLightColor() {
        if (!lightColorResolved && Utils.isContextSet()) {
            setThemeLightColor(themeColor(getThemeLightColorResourceName(), Color.WHITE));
        }

        return lightColor;
    }

    /**
     * @return The background color of the dark theme of the app.
     */
    @ColorInt
    public static int getThemeDarkColor() {
        if (!darkColorResolved && Utils.isContextSet()) {
            setThemeDarkColor(themeColor(getThemeDarkColorResourceName(), Color.BLACK));
        }

        return darkColor;
    }

    @ColorInt
    private static int themeColor(String resourceName, @ColorInt int defaultColor) {
        try {
            return ResourceUtils.getColor(resourceName, defaultColor);
        } catch (Exception ex) {
            // This code can never be reached since a bad custom color will
            // fail during resource compilation. So no localized strings are needed here.
            Logger.printException(() -> "Invalid custom theme color: " + resourceName, ex);
            return defaultColor;
        }
    }

    @ColorInt
    public static int getDialogBackgroundColor() {
        if (customDialogBackgroundColor != null) {
            return customDialogBackgroundColor;
        }
        if (Utils.isDarkModeEnabled()) {
            final int darkColor = getThemeDarkColor();
            return darkColor == Color.BLACK
                    // Lighten the background a little if using AMOLED dark theme
                    // as the dialogs are almost invisible.
                    ? 0xFF080808 // 3%
                    : darkColor;
        }

        return getThemeLightColor();
    }

    /**
     * Sets custom colors for dialog elements (e.g. for Reddit Compose dialog styling).
     */
    public static void setDialogThemeColors(@Nullable Integer backgroundColor,
                                            @Nullable Integer titleColor,
                                            @Nullable Integer textColor,
                                            @Nullable Integer cancelButtonBgColor,
                                            @Nullable Integer cancelButtonTextColor) {
        customDialogBackgroundColor = backgroundColor;
        customDialogTitleColor = titleColor;
        customDialogTextColor = textColor;
        customCancelButtonBackgroundColor = cancelButtonBgColor;
        customCancelButtonTextColor = cancelButtonTextColor;
    }

    @ColorInt
    public static int getDialogTitleColor() {
        return customDialogTitleColor != null ? customDialogTitleColor : getAppForegroundColor();
    }

    @ColorInt
    public static int getDialogTextColor() {
        return customDialogTextColor != null ? customDialogTextColor : getAppForegroundColor();
    }

    /**
     * @return Color of text that matters less than the surrounding text, such as a summary.
     */
    @ColorInt
    public static int getDialogSecondaryTextColor() {
        return Utils.withAlpha(getDialogTextColor(), 0xB3);
    }

    /**
     * @return Color barely visible over the dialog background, for dividers and for what is behind
     *         an icon or a thumbnail.
     */
    @ColorInt
    public static int getDialogFaintColor() {
        return Utils.withAlpha(getDialogTextColor(), 0x1F);
    }

    @ColorInt
    public static int getCancelOrNeutralButtonTextColor() {
        return Objects.requireNonNullElseGet(customCancelButtonTextColor,
                () -> Utils.isDarkModeEnabled() ? Color.WHITE : Color.BLACK);
    }

    @ColorInt
    public static int getOkButtonTextColor() {
        return Utils.isDarkModeEnabled() ? Color.BLACK : Color.WHITE;
    }

    /**
     * @return The current app background color.
     */
    @ColorInt
    public static int getAppBackgroundColor() {
        return Utils.isDarkModeEnabled() ? getThemeDarkColor() : getThemeLightColor();
    }

    /**
     * The color of the text and the icons Morphe draws on the background of the app.
     */
    @ColorInt
    public static int getAppForegroundColor() {
        Integer themeColor = Utils.isDarkModeEnabled() ? themeDarkForegroundColor : themeLightForegroundColor;
        if (themeColor != null) {
            return themeColor | 0xFF000000;
        }

        // Dark text is the readable one on a bright background.
        return ColorLuma.of(getAppBackgroundColor()) >= 128 ? Color.BLACK : Color.WHITE;
    }

    /**
     * Sets the text colors the app was given for each theme, which Morphe draws its own text and icons with,
     * so its settings match the rest of the app.
     *
     * @param dark  The text color of the dark theme, or null if the app keeps its own.
     * @param light The text color of the light theme, or null if the app keeps its own.
     */
    public static void setThemeForegroundColors(@ColorInt @Nullable Integer dark,
                                                @ColorInt @Nullable Integer light) {
        themeDarkForegroundColor = dark;
        themeLightForegroundColor = light;
    }

    @ColorInt
    public static int getOkButtonBackgroundColor() {
        return Utils.isDarkModeEnabled()
                // Must be inverted color.
                ? Color.WHITE
                : Color.BLACK;
    }

    @ColorInt
    public static int getCancelOrNeutralButtonBackgroundColor() {
        return Objects.requireNonNullElseGet(customCancelButtonBackgroundColor, () -> Utils.isDarkModeEnabled()
                ? Utils.adjustColorBrightness(getDialogBackgroundColor(), 1.10f)
                : Utils.adjustColorBrightness(getThemeLightColor(), 0.95f));
    }

    @ColorInt
    public static int getEditTextBackground() {
        return Utils.isDarkModeEnabled()
                ? Utils.adjustColorBrightness(getDialogBackgroundColor(), 1.05f)
                : Utils.adjustColorBrightness(getThemeLightColor(), 0.97f);
    }

    /**
     * @return The resource a theme attribute points to, such as a style or a drawable,
     *         or 0 if the theme does not set it.
     */
    public static int getThemeResourceId(Context context, @AttrRes int attribute) {
        TypedValue value = new TypedValue();
        return context.getTheme().resolveAttribute(attribute, value, true)
                ? value.resourceId
                : 0;
    }

    /**
     * Styles the text the way {@code android:textAppearance} and {@code android:textColor}
     * set to theme attributes do in a layout.
     */
    public static void setThemeTextStyle(TextView view, @AttrRes int textAppearanceAttribute,
                                         @AttrRes int textColorAttribute) {
        Context context = view.getContext();
        final int textAppearance = getThemeResourceId(context, textAppearanceAttribute);
        if (textAppearance != 0) {
            view.setTextAppearance(textAppearance);
        }

        TypedValue textColor = new TypedValue();
        if (context.getTheme().resolveAttribute(textColorAttribute, textColor, true)) {
            if (textColor.resourceId != 0) {
                view.setTextColor(context.getColorStateList(textColor.resourceId));
            } else {
                view.setTextColor(textColor.data);
            }
        }
    }

    private ThemeUtils() {
    }
}
