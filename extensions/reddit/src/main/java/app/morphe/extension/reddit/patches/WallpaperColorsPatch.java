/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.R;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Color;
import android.os.Build;
import android.util.TypedValue;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.util.HashMap;
import java.util.Map;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

@SuppressWarnings("unused")
public final class WallpaperColorsPatch {

    public enum WallpaperColorsStrength {
        SUBTLE,
        VIVID
    }

    private static final int[] ACCENT_RAMP = {
            0xFFF7F8FD, 0xFFEEF0FB, 0xFFE6E9FB, 0xFFDCE2FB,
            0xFFB8C5FC, 0xFF90A9FD, 0xFF648EFC, 0xFF1870F4,
            0xFF115BCA, 0xFF0A449B, 0xFF0A2F6C, 0xFF0A1A3F,
            0xFF07102B
    };

    private static final int[] NEUTRAL_RAMP = {
            0xFFF6F8F9, 0xFFEEF1F3, 0xFFE5EBEE, 0xFFDBE4E9,
            0xFFC9D7DE, 0xFFB7CAD4, 0xFFA4BDCA, 0xFF97AFBC,
            0xFF8BA2AD, 0xFF7F949F, 0xFF748791, 0xFF667780,
            0xFF5C6C74, 0xFF536168, 0xFF48545B, 0xFF3D494E,
            0xFF333D42, 0xFF2A3236, 0xFF21272A, 0xFF181C1F,
            0xFF0E1113
    };

    private static final int[] BRAND_ORANGE = {
            0xFFD93900, 0xFFFF4500, 0xFFAE2C00, 0xFF842100,
            0xFFFF895D, 0xFFFF8864
    };

    @RequiresApi(Build.VERSION_CODES.S)
    private static final int[] SYSTEM_ACCENT1_IDS = {
            R.color.system_accent1_0,
            R.color.system_accent1_10,
            R.color.system_accent1_50,
            R.color.system_accent1_100,
            R.color.system_accent1_200,
            R.color.system_accent1_300,
            R.color.system_accent1_400,
            R.color.system_accent1_500,
            R.color.system_accent1_600,
            R.color.system_accent1_700,
            R.color.system_accent1_800,
            R.color.system_accent1_900,
            R.color.system_accent1_1000
    };

    @RequiresApi(Build.VERSION_CODES.S)
    private static final int[] SYSTEM_NEUTRAL1_IDS = {
            R.color.system_neutral1_0,
            R.color.system_neutral1_10,
            R.color.system_neutral1_50,
            R.color.system_neutral1_100,
            R.color.system_neutral1_200,
            R.color.system_neutral1_300,
            R.color.system_neutral1_400,
            R.color.system_neutral1_500,
            R.color.system_neutral1_600,
            R.color.system_neutral1_700,
            R.color.system_neutral1_800,
            R.color.system_neutral1_900,
            R.color.system_neutral1_1000
    };

    private static final int COMPOSE_COLOR_SHIFT = 32;
    private static final long ARGB_MASK = 0xFFFFFFFFL;
    private static final int RGB_MASK = 0x00FFFFFF;
    private static final int ALPHA_MASK = 0xFF000000;
    private static final int COLOR_WHITE = 0xFFFFFFFF;
    private static final int SURFACE_DARK = 0xFF181C1F;
    private static final int SURFACE_LIGHT = 0xFFEEF1F3;
    private static final float DARK_LUMINANCE_THRESHOLD = 0.5f;

    private static final double BRAND_DARK_L = 80.0;
    private static final double BRAND_LIGHT_L = 40.0;
    private static final double PRIMARY_DARK_THRESHOLD_L = 25.0;
    private static final double PRIMARY_LIGHT_THRESHOLD_L = 85.0;
    private static final double PRIMARY_DARK_TARGET_L = 40.0;
    private static final double PRIMARY_LIGHT_TARGET_L = 80.0;
    private static final double VIVID_WHITE_L = 98.0;
    private static final double VIVID_MIX_SURFACE = 0.6;
    private static final double VIVID_MIX_WHITE = 0.2;

    private static final double XN = 0.95047;
    private static final double YN = 1.00000;
    private static final double ZN = 1.08883;
    private static final double LAB_EPSILON = 216.0 / 24389.0;
    private static final double LAB_KAPPA = 24389.0 / 27.0;
    private static final double LAB_DELTA = 6.0 / 29.0;
    private static final double LAB_SPAN_EPSILON = 1e-6;

    private static final String LEGACY_LIGHT_STYLE = "MorpheWallpaperLegacyLight";
    private static final String LEGACY_DARK_STYLE = "MorpheWallpaperLegacyDark";
    private static final String LOGO_PREFIX = "morphe_wallpaper_";

    private static volatile boolean initialized;
    private static volatile boolean palettesLoaded;
    private static volatile boolean isDarkTheme;
    private static boolean vivid;
    @Nullable
    private static double[][] accentLab;
    @Nullable
    private static double[][] neutralLab;
    private static int tintedWhite;
    private static final Map<Integer, Integer> LOGO_RES_CACHE = new HashMap<>();

    private WallpaperColorsPatch() {
    }

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * @return If the app version supports coloring the Reddit logo.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isLogoSupported() {
        return false; // Modified during patching.
    }

    /**
     * Injection point.
     */
    public static long color(long argb) {
        try {
            if (isActive()) {
                final int mapped = remap((int) argb);
                return packColor(mapped);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "color failure", ex);
        }

        return packColor((int) argb);
    }

    /**
     * Injection point.
     */
    public static long brandColor(long packed) {
        try {
            if (!isActive() || (packed & ARGB_MASK) != 0L) {
                return packed;
            }

            final int argb = (int) (packed >>> COMPOSE_COLOR_SHIFT);
            if (contains(BRAND_ORANGE, argb)) {
                final double targetL = isDarkTheme ? BRAND_DARK_L : BRAND_LIGHT_L;
                double[] lab = interpolateLab(targetL, accentLab);
                final int mapped = (argb & ALPHA_MASK) | (fromLab(lab[0], lab[1], lab[2]) & RGB_MASK);
                return packColor(mapped);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "brandColor failure", ex);
        }

        return packed;
    }

    /**
     * Injection point.
     */
    public static long primaryColor(long packed) {
        try {
            if (!isActive() || !vivid || (packed & ARGB_MASK) != 0L) {
                return packed;
            }

            final int argb = (int) (packed >>> COMPOSE_COLOR_SHIFT);
            final double l = toLab(argb)[0];
            final double targetL;
            if (l < PRIMARY_DARK_THRESHOLD_L) {
                targetL = PRIMARY_DARK_TARGET_L;
            } else if (l > PRIMARY_LIGHT_THRESHOLD_L) {
                targetL = PRIMARY_LIGHT_TARGET_L;
            } else {
                return packed;
            }

            double[] lab = interpolateLab(targetL, accentLab);
            final int mapped = (argb & ALPHA_MASK) | (fromLab(lab[0], lab[1], lab[2]) & RGB_MASK);
            return packColor(mapped);
        } catch (Exception ex) {
            Logger.printException(() -> "primaryColor failure", ex);
        }

        return packed;
    }

    public static int getSurfaceColor(boolean dark) {
        try {
            if (!isActive()) {
                return 0;
            }

            return remap(dark ? SURFACE_DARK : SURFACE_LIGHT);
        } catch (Exception ex) {
            Logger.printException(() -> "getSurfaceColor failure", ex);
        }

        return 0;
    }

    public static long getBarColor(long color) {
        try {
            if (!isActive()) {
                return color;
            }

            final int argb = (int) (color >>> COMPOSE_COLOR_SHIFT);
            final boolean dark = Color.luminance(argb) < DARK_LUMINANCE_THRESHOLD;
            final int surface = getSurfaceColor(dark);
            return surface != 0 ? packColor(surface) : color;
        } catch (Exception ex) {
            Logger.printException(() -> "getBarColor failure", ex);
        }

        return color;
    }

    /**
     * Injection point.
     */
    @SuppressLint("DiscouragedApi")
    public static int getLogoResource(int original) {
        try {
            if (!isLogoSupported() || !isActive() || !Settings.WALLPAPER_COLORS_LOGO.get()) {
                return original;
            }

            synchronized (LOGO_RES_CACHE) {
                Integer cached = LOGO_RES_CACHE.get(original);
                if (cached != null) {
                    return cached;
                }

                Context context = Utils.getContext();
                if (context == null) {
                    return original;
                }

                Resources res = context.getResources();
                String entry = res.getResourceEntryName(original);
                final int mapped = res.getIdentifier(
                        LOGO_PREFIX + entry,
                        "drawable",
                        res.getResourcePackageName(original)
                );
                final int result = mapped != 0 ? mapped : original;
                LOGO_RES_CACHE.put(original, result);
                return result;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getLogoResource failure", ex);
        }

        return original;
    }

    /**
     * Injection point.
     */
    @SuppressLint("DiscouragedApi")
    public static void onThemeSet(@Nullable Context context, int themeId) {
        try {
            if (context == null || themeId == 0 || !isActive()) {
                return;
            }

            Resources res = context.getResources();
            String pkg = res.getResourcePackageName(themeId);
            final int attr = res.getIdentifier("rdt_ds_color_canvas", "attr", pkg);
            if (attr == 0) {
                return;
            }

            Resources.Theme theme = context.getTheme();
            TypedValue tv = new TypedValue();
            if (!theme.resolveAttribute(attr, tv, true)) {
                return;
            }

            final int canvasColor;
            if (tv.type >= TypedValue.TYPE_FIRST_COLOR_INT
                    && tv.type <= TypedValue.TYPE_LAST_COLOR_INT) {
                canvasColor = tv.data;
            } else if (tv.resourceId != 0) {
                canvasColor = res.getColor(tv.resourceId, theme);
            } else {
                return;
            }

            final boolean dark = Color.luminance(canvasColor) < DARK_LUMINANCE_THRESHOLD;
            isDarkTheme = dark;

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                String styleName = dark ? LEGACY_DARK_STYLE : LEGACY_LIGHT_STYLE;
                final int style = res.getIdentifier(styleName, "style", pkg);
                if (style != 0) {
                    theme.applyStyle(style, true);
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onThemeSet failure", ex);
        }
    }

    private static boolean isActive() {
        if (!isPatchIncluded()
                || Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                || !Settings.WALLPAPER_COLORS.get()) {
            return false;
        }
        if (!initialized) {
            ensureInitialized();
        }
        return palettesLoaded && accentLab != null && neutralLab != null;
    }

    private static long packColor(int argb) {
        return ((long) argb & ARGB_MASK) << COMPOSE_COLOR_SHIFT;
    }

    private static int remap(int argb) {
        if (argb == COLOR_WHITE) {
            return vivid ? mapNeutralVivid(VIVID_WHITE_L, VIVID_MIX_WHITE) : tintedWhite;
        }
        if (contains(ACCENT_RAMP, argb)) {
            return mapToPalette(argb, accentLab);
        }
        if (contains(NEUTRAL_RAMP, argb)) {
            return vivid
                    ? mapNeutralVivid(toLab(argb)[0], VIVID_MIX_SURFACE)
                    : mapToPalette(argb, neutralLab);
        }
        return argb;
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private static synchronized void ensureInitialized() {
        if (initialized) {
            return;
        }
        Context context = Utils.getContext();
        if (context == null) {
            // Leave uninitialized so the next call retries once the app context is ready.
            return;
        }
        try {
            Resources res = context.getResources();
            accentLab = loadPaletteLab(res, SYSTEM_ACCENT1_IDS);
            neutralLab = loadPaletteLab(res, SYSTEM_NEUTRAL1_IDS);
            tintedWhite = res.getColor(R.color.system_neutral1_10, null);
            vivid = Settings.WALLPAPER_COLORS_STRENGTH.get() == WallpaperColorsStrength.VIVID;
            palettesLoaded = true;
        } catch (Exception ex) {
            palettesLoaded = false;
            vivid = false;
            accentLab = null;
            neutralLab = null;
            Logger.printException(() -> "ensureInitialized failure", ex);
        }
        initialized = true;
    }

    private static double[][] loadPaletteLab(Resources resources, int[] colorIds) {
        double[][] labPalette = new double[colorIds.length][];
        for (int i = 0; i < colorIds.length; i++) {
            labPalette[i] = toLab(resources.getColor(colorIds[i], null));
        }
        return labPalette;
    }

    private static boolean contains(int[] ramp, int argb) {
        for (final int value : ramp) {
            if (value == argb) {
                return true;
            }
        }
        return false;
    }

    private static int mapNeutralVivid(double targetL, double mix) {
        double[] n = interpolateLab(targetL, neutralLab);
        double[] a1 = interpolateLab(targetL, accentLab);
        return fromLab(
                targetL,
                n[1] + mix * (a1[1] - n[1]),
                n[2] + mix * (a1[2] - n[2])
        );
    }

    private static int mapToPalette(int argb, double[][] paletteLab) {
        double[] lab = interpolateLab(toLab(argb)[0], paletteLab);
        return fromLab(lab[0], lab[1], lab[2]);
    }

    private static double[] interpolateLab(double targetL, double[][] paletteLab) {
        if (targetL >= paletteLab[0][0]) {
            return paletteLab[0];
        }
        final int last = paletteLab.length - 1;
        if (targetL <= paletteLab[last][0]) {
            return paletteLab[last];
        }
        for (int i = 0; i < last; i++) {
            double[] light = paletteLab[i];
            double[] dark = paletteLab[i + 1];
            if (targetL <= light[0] && targetL >= dark[0]) {
                final double span = light[0] - dark[0];
                final double fraction = span > LAB_SPAN_EPSILON ? (light[0] - targetL) / span : 0.0;
                return new double[]{
                        light[0] + fraction * (dark[0] - light[0]),
                        light[1] + fraction * (dark[1] - light[1]),
                        light[2] + fraction * (dark[2] - light[2])
                };
            }
        }
        int nearest = 0;
        double bestDiff = Math.abs(paletteLab[0][0] - targetL);
        for (int i = 1; i < paletteLab.length; i++) {
            final double diff = Math.abs(paletteLab[i][0] - targetL);
            if (diff < bestDiff) {
                bestDiff = diff;
                nearest = i;
            }
        }
        return paletteLab[nearest];
    }

    private static double[] toLab(int argb) {
        final double r = srgbToLinear((argb >> 16) & 0xFF);
        final double g = srgbToLinear((argb >> 8) & 0xFF);
        final double b = srgbToLinear(argb & 0xFF);

        final double x = (0.4124564 * r + 0.3575761 * g + 0.1804375 * b) / XN;
        final double y = (0.2126729 * r + 0.7151522 * g + 0.0721750 * b) / YN;
        final double z = (0.0193339 * r + 0.1191920 * g + 0.9503041 * b) / ZN;

        final double fx = labForward(x);
        final double fy = labForward(y);
        final double fz = labForward(z);

        return new double[]{
                116.0 * fy - 16.0,
                500.0 * (fx - fy),
                200.0 * (fy - fz)
        };
    }

    private static int fromLab(double l, double a, double b) {
        final double fy = (l + 16.0) / 116.0;
        final double fx = a / 500.0 + fy;
        final double fz = fy - b / 200.0;

        final double x = XN * labInverse(fx);
        final double y = YN * labInverse(fy);
        final double z = ZN * labInverse(fz);

        final double r = 3.2404542 * x - 1.5371385 * y - 0.4985314 * z;
        final double g = -0.9692660 * x + 1.8760108 * y + 0.0415560 * z;
        final double bChan = 0.0556434 * x - 0.2040259 * y + 1.0572252 * z;

        return ALPHA_MASK
                | (linearToSrgb(r) << 16)
                | (linearToSrgb(g) << 8)
                | linearToSrgb(bChan);
    }

    private static double srgbToLinear(int channel) {
        final double c = channel / 255.0;
        return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    private static int linearToSrgb(double linear) {
        if (linear <= 0.0) {
            return 0;
        }
        if (linear >= 1.0) {
            return 255;
        }
        final double srgb = linear <= 0.0031308
                ? 12.92 * linear
                : 1.055 * Math.pow(linear, 1.0 / 2.4) - 0.055;
        final int quantized = (int) Math.round(srgb * 255.0);
        return Math.max(0, Math.min(255, quantized));
    }

    private static double labForward(double t) {
        return t > LAB_EPSILON ? Math.cbrt(t) : (LAB_KAPPA * t + 16.0) / 116.0;
    }

    private static double labInverse(double t) {
        return t > LAB_DELTA
                ? t * t * t
                : 3.0 * LAB_DELTA * LAB_DELTA * (t - 4.0 / 29.0);
    }
}
