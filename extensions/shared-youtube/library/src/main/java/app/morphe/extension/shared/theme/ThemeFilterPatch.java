/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6665
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.theme;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsetsController;
import android.widget.PopupWindow;
import android.widget.RemoteViews;
import android.widget.Switch;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.patches.FixRecycledBitmapPatch;
import app.morphe.extension.shared.utils.ActivityLifecycleAdapter;

/**
 * Inverts an app without a light theme of its own for one, with a filter of each window that keeps the hue of
 * every color. The inversion keeps the whole range of the colors, so photos get the inverse filter when they are
 * decoded, and the filter of the window gives them their own colors back. A tinted background or text color, or
 * an accent that turns every hue, would narrow the range or turn the photos, so those are left to the resources
 * and the hooks of the colors the app hands over.
 */
@SuppressWarnings("unused")
public final class ThemeFilterPatch {

    private static final Set<View> filteredWindows = Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * The filter each window shows now, which the preview of the theme dialog changes until it closes.
     */
    private static final Map<View, float[]> windowMatrices = new WeakHashMap<>();

    /**
     * The inverse of each filter of a window, which shows the thumb of a switch in its own colors.
     */
    private static final Map<float[], ColorFilter> switchThumbFilters = new WeakHashMap<>();

    /**
     * The inverse of the inversion to the light theme, made when first used.
     */
    @Nullable
    private static float[] lightThemeInverse;

    private static final List<Consumer<View>> windowListeners = new ArrayList<>();

    /**
     * The matrices of {@link #currentMatrices()} of the dark and the light theme, made when first used.
     */
    private static final float[][][] currentMatrices = new float[2][][];

    private static boolean isWatchingActivities;

    /**
     * Injection point.
     * <p>
     * If the app is inverted to show a light theme, which an app without one of its own needs. Only such an
     * app has its windows filtered.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isInvertAvailable() {
        return false; // Modified during patching.
    }

    /**
     * @return If the dark theme is shown, while the app shows dark itself or not.
     */
    private static boolean showsDark(boolean appDark, boolean invert) {
        return appDark != invert;
    }

    private static float[] rgb(@ColorInt int color) {
        return new float[]{Color.red(color), Color.green(color), Color.blue(color)};
    }

    private static float[] minus(float[] a, float[] b) {
        return new float[]{a[0] - b[0], a[1] - b[1], a[2] - b[2]};
    }

    /**
     * The part of a color difference that is not gray, which is its hue and saturation.
     */
    private static float[] chroma(float[] v) {
        final float gray = (v[0] + v[1] + v[2]) / 3;
        return new float[]{v[0] - gray, v[1] - gray, v[2] - gray};
    }

    /**
     * A chroma turned a quarter around the gray axis, which together with the gray axis and the chroma
     * itself spans every color.
     */
    private static float[] turn(float[] chroma) {
        final float k = (float) (1 / Math.sqrt(3));
        return new float[]{
                k * (chroma[2] - chroma[1]),
                k * (chroma[0] - chroma[2]),
                k * (chroma[1] - chroma[0])
        };
    }

    /**
     * @return The 3x3 matrix with these columns, inverted, or null if the columns are flat.
     */
    @Nullable
    private static float[][] invert3(float[] c1, float[] c2, float[] c3) {
        final float a = c1[0], b = c2[0], c = c3[0];
        final float d = c1[1], e = c2[1], f = c3[1];
        final float g = c1[2], h = c2[2], i = c3[2];
        final float det = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g);
        if (Math.abs(det) < 1e-4f) return null;
        return new float[][]{
                {(e * i - f * h) / det, (c * h - b * i) / det, (b * f - c * e) / det},
                {(f * g - d * i) / det, (a * i - c * g) / det, (c * d - a * f) / det},
                {(d * h - e * g) / det, (b * g - a * h) / det, (a * e - b * d) / det}
        };
    }

    /**
     * @return The filter that takes a window from the black and white of the app to the black and white of
     *         a theme, which inverts them for the other one. The whole range of the colors is kept, or null
     *         if the window keeps its colors.
     */
    @Nullable
    public static float[] createWindowMatrix(boolean appDark, boolean dark) {
        return createWindowMatrix(
                appDark ? Color.BLACK : Color.WHITE, appDark ? Color.WHITE : Color.BLACK,
                dark ? Color.BLACK : Color.WHITE, dark ? Color.WHITE : Color.BLACK);
    }

    /**
     * @return The filter that takes the background and the text of a window to these colors, and keeps its red,
     *         so the hue of every other color stays as well. Null if the window keeps its colors.
     */
    @Nullable
    public static float[] createWindowMatrix(@ColorInt int sourceBackground, @ColorInt int sourceForeground,
                                             @ColorInt int background, @ColorInt int foreground) {
        final float[] appBackground = rgb(sourceBackground);
        final float[] appForeground = rgb(sourceForeground);
        final float[] themeBackground = rgb(background);

        // Three directions of the app colors, and where the theme takes each of them.
        final float[] sourceText = minus(appForeground, appBackground);
        final float[] sourceAccent = minus(rgb(ThemeColorPatch.APP_ACCENT), appBackground);
        final float[] sourceTurn = turn(chroma(sourceAccent));

        final float[] targetText = minus(rgb(foreground), themeBackground);
        final float[] targetAccent = minus(rgb(ThemeColorPatch.APP_ACCENT), themeBackground);
        final float[] targetTurn = turn(chroma(targetAccent));

        float[][] inverse = invert3(sourceText, sourceAccent, sourceTurn);
        if (inverse == null) return null;

        final float[][] target = {targetText, targetAccent, targetTurn};
        float[] matrix = new float[20];
        boolean identity = true;
        for (int row = 0; row < 3; row++) {
            for (int column = 0; column < 3; column++) {
                float value = 0;
                for (int k = 0; k < 3; k++) {
                    value += target[k][row] * inverse[k][column];
                }
                matrix[row * 5 + column] = value;
                identity &= Math.abs(value - (row == column ? 1 : 0)) < 0.002f;
            }
        }
        for (int row = 0; row < 3; row++) {
            float mapped = 0;
            for (int column = 0; column < 3; column++) {
                mapped += matrix[row * 5 + column] * appBackground[column];
            }
            matrix[row * 5 + 4] = themeBackground[row] - mapped;
            identity &= Math.abs(matrix[row * 5 + 4]) < 0.5f;
        }
        matrix[18] = 1;

        // Without an inverse the photos could not get their colors back.
        if (identity || invertMatrix(matrix) == null) return null;
        return matrix;
    }

    /**
     * @return The color of the dark theme that the inversion to the light theme shows as the given one.
     */
    @ColorInt
    public static int darkThemeColorOf(@ColorInt int lightColor) {
        if (lightThemeInverse == null) {
            float[] inversion = createWindowMatrix(true, false);
            lightThemeInverse = inversion == null ? null : invertMatrix(inversion);
        }
        return lightThemeInverse == null ? lightColor : applyMatrix(lightColor, lightThemeInverse);
    }

    /**
     * @return The matrix that undoes an affine color matrix that leaves alpha alone, or null if there is none.
     */
    @Nullable
    public static float[] invertMatrix(float[] m) {
        float[][] inverse = invert3(
                new float[]{m[0], m[5], m[10]},
                new float[]{m[1], m[6], m[11]},
                new float[]{m[2], m[7], m[12]});
        if (inverse == null) return null;

        final float[] offset = {m[4], m[9], m[14]};
        float[] result = new float[20];
        for (int row = 0; row < 3; row++) {
            float shifted = 0;
            for (int column = 0; column < 3; column++) {
                result[row * 5 + column] = inverse[row][column];
                shifted += inverse[row][column] * offset[column];
            }
            result[row * 5 + 4] = -shifted;
        }
        result[18] = 1;
        return result;
    }

    /**
     * @return The filter of the windows with the saved settings, or null if they keep the colors of the app.
     */
    @Nullable
    public static float[] createCurrentWindowMatrix() {
        if (!isInvertAvailable()) return null;
        return currentMatrices()[0];
    }

    /**
     * @return The inverse of the filter of the windows, which photos are drawn with, or null if the windows keep
     *         the colors of the app.
     */
    @Nullable
    public static float[] createCurrentPhotoMatrix() {
        if (!isInvertAvailable()) return null;
        return currentMatrices()[1];
    }

    /**
     * The filter of the windows and its inverse for the photos, of the theme the app shows now. Every image the
     * app decodes asks for them, and the settings change only with a restart, so each theme is made once.
     */
    private static float[][] currentMatrices() {
        // The app resolves its theme after it decodes the first images, so the theme of the last run is used.
        final int theme = ThemeColorPatch.isDarkTheme() ? 0 : 1;
        float[][] matrices = currentMatrices[theme];
        if (matrices == null) {
            final boolean appDark = theme == 0;
            final boolean dark = showsDark(appDark, ThemeColorPatch.isInverted());
            float[] window = createWindowMatrix(appDark, dark);
            matrices = new float[][]{window, window == null ? null : invertMatrix(window)};
            currentMatrices[theme] = matrices;
        }
        return matrices;
    }

    /**
     * Called with each window that is filtered, before it draws.
     */
    public static void addWindowListener(Consumer<View> listener) {
        windowListeners.add(listener);
    }

    /**
     * Injection point.
     */
    public static void onActivityCreated(Activity activity) {
        if (isWatchingActivities) return;
        isWatchingActivities = true;

        // The colors of the app are kept, and the settings change only with a restart.
        if (createCurrentWindowMatrix() == null) return;

        // Settings and other screens are activities of their own. Each is filtered when it resumes,
        // this one included, as its window features are set by then, and it has not drawn yet.
        activity.getApplication().registerActivityLifecycleCallbacks(new ActivityLifecycleAdapter() {
            @Override
            public void onActivityResumed(@NonNull Activity resumed) {
                try {
                    if (resumed.isFinishing()) return;

                    Window window = resumed.getWindow();
                    filterWindow(window.getDecorView());
                    if (ThemeColorPatch.isInverted()) {
                        // The system draws the bar icons outside the filtered layer.
                        setSystemBarsDark(window, showsDark(ThemeColorPatch.isDarkTheme(), true));
                    }
                } catch (Exception ex) {
                    Logger.printException(() -> "onActivityResumed failure", ex);
                }
            }
        });
    }

    /**
     * Injection point.
     * <p>
     * Dialogs and sheets are windows of their own, which the filter of the activity does not reach.
     * The window is added but not drawn yet, so it never shows unfiltered.
     */
    public static void onDialogShown(Dialog dialog) {
        try {
            Window window = dialog.getWindow();
            if (window != null) {
                filterWindow(window.getDecorView());
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onDialogShown failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void onPopupShown(PopupWindow popup) {
        try {
            View contentView = popup.getContentView();
            if (contentView != null) {
                filterWindow(contentView.getRootView());
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onPopupShown failure", ex);
        }
    }

    private static void filterWindow(View rootView) {
        float[] matrix = createCurrentWindowMatrix();
        // A window that keeps its colors also keeps a layer the app may have given it.
        if (matrix == null || !filteredWindows.add(rootView)) return;

        // The listeners keep the thumbs of the switches in their own colors with every frame.
        windowMatrices.put(rootView, matrix);
        setLayerMatrix(rootView, matrix);
        for (Consumer<View> listener : windowListeners) {
            listener.accept(rootView);
        }
    }

    /**
     * Shows a window with a filter, or with none.
     */
    public static void setWindowMatrix(View rootView, @Nullable float[] matrix) {
        if (matrix == null) {
            windowMatrices.remove(rootView);
        } else {
            windowMatrices.put(rootView, matrix);
        }
        setLayerMatrix(rootView, matrix);
        setSwitchThumbFilter(rootView, getSwitchThumbFilter(rootView));
    }

    /**
     * Draws a view with a color filter, or with none.
     */
    public static void setLayerMatrix(View view, @Nullable float[] matrix) {
        if (matrix == null) {
            view.setLayerType(View.LAYER_TYPE_NONE, null);
            return;
        }

        Paint paint = new Paint();
        paint.setColorFilter(new ColorMatrixColorFilter(matrix));
        view.setLayerType(View.LAYER_TYPE_HARDWARE, paint);
    }

    /**
     * @return The filter that keeps the colors of the thumb of a switch under the filter of its window, so
     *         the white thumb of a switch that is off does not turn black in a window inverted to light.
     */
    @Nullable
    public static ColorFilter getSwitchThumbFilter(View rootView) {
        float[] matrix = windowMatrices.get(rootView);
        if (matrix == null) return null;
        return switchThumbFilters.computeIfAbsent(matrix, window -> {
            float[] inverse = invertMatrix(window);
            return inverse == null ? null : new ColorMatrixColorFilter(inverse);
        });
    }

    private static void setSwitchThumbFilter(View view, @Nullable ColorFilter filter) {
        if (view instanceof Switch switchView) {
            Drawable thumb = switchView.getThumbDrawable();
            if (thumb != null) {
                thumb.mutate().setColorFilter(filter);
            }
        } else if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                setSwitchThumbFilter(group.getChildAt(i), filter);
            }
        }
    }

    /**
     * Shows a window with the filter of the saved settings again.
     */
    public static void restoreWindowMatrix(View rootView) {
        setWindowMatrix(rootView, createCurrentWindowMatrix());
    }

    private static void setSystemBarsDark(Window window, boolean dark) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                final int lightBars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(dark ? 0 : lightBars, lightBars);
            }
        }
    }

    /**
     * Injection point.
     * <p>
     * Called with every image the app decodes itself, which are the photos it loads from the network.
     * Icons of the app are decoded by the resource system instead.
     *
     * @return The image with the inverse filter of the windows, which draw it in its own colors.
     */
    @Nullable
    public static Bitmap onBitmapDecoded(@Nullable Bitmap bitmap) {
        try {
            if (bitmap == null) return null;

            float[] photoMatrix = createCurrentPhotoMatrix();
            if (photoMatrix == null) return bitmap;

            Bitmap result = bitmap.isMutable() && bitmap.getConfig() == Bitmap.Config.ARGB_8888
                    ? bitmap
                    : bitmap.copy(Bitmap.Config.ARGB_8888, true);
            if (result == null) return bitmap;
            applyMatrix(result, photoMatrix);

            // An image the app decodes straight into graphics memory goes back there.
            if (bitmap.getConfig() == Bitmap.Config.HARDWARE) {
                Bitmap hardware = result.copy(Bitmap.Config.HARDWARE, false);
                if (hardware != null) {
                    result.recycle();
                    return hardware;
                }
            }
            return result;
        } catch (Exception ex) {
            Logger.printException(() -> "onBitmapDecoded failure", ex);
            return bitmap;
        }
    }

    /**
     * Injection point.
     * <p>
     * Replaces every call of the app to {@link Bitmap#compress}. A decoded photo holds the inverse filter,
     * so it is encoded with its own colors, as the cache of the image loader decodes it again.
     */
    public static boolean compressBitmap(Bitmap bitmap, Bitmap.CompressFormat format, int quality,
                                         OutputStream stream) {
        float[] windowMatrix = createCurrentWindowMatrix();
        Bitmap original = windowMatrix == null ? null : copyWithMatrix(bitmap, windowMatrix);
        if (original == null) {
            return bitmap.compress(format, quality, stream);
        }
        final boolean result = original.compress(format, quality, stream);
        original.recycle();
        return result;
    }

    /**
     * The artwork the app hands to the system, for its media controls, notifications and widgets, with the
     * colors of each image. The app sets the same image again with every change of the playback.
     */
    private static final Map<Bitmap, Artwork> artworks = Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * The artwork the extension reads back from the media controls, with the inverse filter of the windows.
     */
    private static final Map<Bitmap, Artwork> windowArtworks = Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * The image loader reuses a released bitmap for another image, which changes its generation.
     */
    private record Artwork(Bitmap bitmap, int generationId) {
    }

    /**
     * Injection point.
     * <p>
     * Replaces every call of the app to {@link MediaMetadata.Builder#putBitmap}, or to the patch that already
     * replaced it. The system draws the artwork outside the filtered windows, so it gets its own colors back first.
     */
    public static MediaMetadata.Builder putMetadataBitmap(MediaMetadata.Builder builder, String key,
                                                          @Nullable Bitmap bitmap) {
        Bitmap artwork = getArtwork(bitmap);
        // The app does not recycle the artwork made here, so it needs no other copy, which would look like a new cover.
        return artwork == bitmap
                ? FixRecycledBitmapPatch.putBitmap(builder, key, bitmap)
                : builder.putBitmap(key, artwork);
    }

    /**
     * Injection point.
     * <p>
     * Replaces every call of the app to {@link Icon#createWithBitmap}, such as for the large icon of a
     * notification. Media controls show that icon when the metadata has no artwork.
     */
    public static Icon createIconWithBitmap(Bitmap bitmap) {
        return Icon.createWithBitmap(getArtwork(bitmap));
    }

    /**
     * Injection point.
     * <p>
     * Replaces every call of the app to {@link RemoteViews#setImageViewBitmap}. The launcher draws the
     * widgets, and the system the custom notifications.
     */
    public static void setRemoteImageBitmap(RemoteViews views, int viewId, @Nullable Bitmap bitmap) {
        views.setImageViewBitmap(viewId, getArtwork(bitmap));
    }

    @Nullable
    private static Bitmap getArtwork(@Nullable Bitmap bitmap) {
        return getRecolored(artworks, bitmap, createCurrentWindowMatrix());
    }

    /**
     * @return The artwork of the media controls for a window of the app, which draws it in its own colors.
     */
    @Nullable
    public static Bitmap getWindowArtwork(@Nullable Bitmap artwork) {
        return getRecolored(windowArtworks, artwork, createCurrentPhotoMatrix());
    }

    @Nullable
    private static Bitmap getRecolored(Map<Bitmap, Artwork> cache, @Nullable Bitmap bitmap,
                                       @Nullable float[] matrix) {
        if (bitmap == null || matrix == null || bitmap.isRecycled()) return bitmap;

        final int generationId = bitmap.getGenerationId();
        Artwork cached = cache.get(bitmap);
        if (cached != null && cached.generationId == generationId) return cached.bitmap;

        Bitmap recolored = copyWithMatrix(bitmap, matrix);
        // A value that is its own key would never be released.
        if (recolored == null) return bitmap;
        cache.put(bitmap, new Artwork(recolored, generationId));
        return recolored;
    }

    @Nullable
    private static Bitmap copyWithMatrix(Bitmap bitmap, float[] matrix) {
        try {
            Bitmap copy = bitmap.copy(Bitmap.Config.ARGB_8888, true);
            if (copy != null) {
                applyMatrix(copy, matrix);
            }
            return copy;
        } catch (Exception ex) {
            Logger.printException(() -> "copyWithMatrix failure", ex);
            return null;
        }
    }

    /**
     * Pixels are read without premultiplied alpha, which is what a color matrix filter works on too.
     */
    private static void applyMatrix(Bitmap bitmap, float[] m) {
        final int width = bitmap.getWidth();
        final int height = bitmap.getHeight();
        int[] row = new int[width];
        for (int y = 0; y < height; y++) {
            bitmap.getPixels(row, 0, width, 0, y, width, 1);
            for (int x = 0; x < width; x++) {
                row[x] = applyMatrix(row[x], m);
            }
            bitmap.setPixels(row, 0, width, 0, y, width, 1);
        }
    }

    @ColorInt
    private static int applyMatrix(@ColorInt int color, float[] m) {
        final int r = (color >> 16) & 0xFF;
        final int g = (color >> 8) & 0xFF;
        final int b = color & 0xFF;
        return (color & 0xFF000000)
                | clamp(m[0] * r + m[1] * g + m[2] * b + m[4]) << 16
                | clamp(m[5] * r + m[6] * g + m[7] * b + m[9]) << 8
                | clamp(m[10] * r + m[11] * g + m[12] * b + m[14]);
    }

    private static int clamp(float value) {
        return value <= 0 ? 0 : value >= 255 ? 255 : Math.round(value);
    }
}
