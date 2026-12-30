/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6665
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.theme;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.DrawableContainer;
import android.graphics.drawable.LayerDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.Switch;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.music.patches.ChangeHeaderPatch;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeColorPatch;
import app.morphe.extension.shared.theme.ThemeFilterPatch;

/**
 * What the filter of {@link ThemeFilterPatch} cannot do alone for the inverted colors of the app,
 * which has no light theme: the header logo keeps the colors of its icon, the white thumb of a
 * switch stays white, and a photo under text is lightened for the text, which is inverted to dark.
 */
@SuppressWarnings("unused")
public class LightThemePatch {

    /**
     * Lower than this, a full width image at the top is not the header of a page.
     */
    private static final int MIN_HEADER_HEIGHT_DP = 40;

    /**
     * The artwork of the player, which fills the top with the window when tapped.
     */
    private static final int PLAYER_THUMBNAIL_ID = ResourceUtils.getIdentifier(ResourceType.ID, "player_thumbnail");

    /**
     * The bitmaps of the photos Glide loaded. Glide hands the same bitmap to every drawable
     * it makes for one load, and the app wraps it into drawables too.
     */
    private static final Set<Bitmap> photoBitmaps =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    private static final Set<Drawable> photoDrawables =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    /**
     * The filter this class set on each drawable of a photo or switch thumb.
     */
    private static final Map<Drawable, ColorFilter> filteredDrawables = new WeakHashMap<>();

    /**
     * The header logos of the app. The ones of the Change header patch come from its settings.
     */
    private static final String[] APP_HEADER_LOGO_NAMES = {
            "action_bar_logo_ringo2",
            "action_bar_logo_ringo3"
    };

    /**
     * Each header logo, and its light version.
     */
    @Nullable
    private static Map<Bitmap, Bitmap> headerLogos;

    private static final Drawable NOT_HEADER_LOGO = new ColorDrawable();

    /**
     * Each drawable an image view showed, and its light header logo or {@link #NOT_HEADER_LOGO}.
     */
    private static final Map<Drawable, Drawable> lightHeaderLogos = new WeakHashMap<>();

    @Nullable
    private static ColorMatrixColorFilter windowFilter;

    /**
     * The inverse of the filter of the windows, for the icon of the header logo, which keeps its own colors.
     */
    @Nullable
    private static ColorMatrixColorFilter unfilteredFilter;

    @Nullable
    private static ColorMatrixColorFilter backdropFilter;

    /**
     * Reused by every image view on every frame, which are all checked on the main thread.
     */
    private static final int[] viewLocation = new int[2];

    /**
     * Injection point.
     */
    public static void onActivityCreated(Activity activity) {
        if (windowFilter != null || !ThemeColorPatch.isInverted()) return;

        float[] window = ThemeFilterPatch.createCurrentWindowMatrix();
        if (window == null) return;
        float[] inverse = ThemeFilterPatch.createCurrentPhotoMatrix();
        if (inverse == null) return;
        windowFilter = new ColorMatrixColorFilter(window);
        unfilteredFilter = new ColorMatrixColorFilter(inverse);
        backdropFilter = createBackdropFilter(window, inverse);

        ThemeFilterPatch.addWindowListener(rootView -> {
            final float density = rootView.getResources().getDisplayMetrics().density;

            // Images are often set after the layout pass without a new one, so every frame is checked.
            rootView.getViewTreeObserver().addOnPreDrawListener(() -> {
                try {
                    updateViews(rootView, density, ThemeFilterPatch.getSwitchThumbFilter(rootView));
                } catch (Exception ex) {
                    Logger.printException(() -> "updateViews failure", ex);
                }
                return true;
            });
        });
    }

    /**
     * A photo under text, lightened so the text over it, which is inverted to dark, stays readable.
     * The photo holds the inverse filter of the window, which is undone first and done again last.
     */
    private static ColorMatrixColorFilter createBackdropFilter(float[] window, float[] inverse) {
        final float scale = 0.45f;
        final float offset = 255 * (1 - scale);
        ColorMatrix matrix = new ColorMatrix(inverse);
        matrix.preConcat(new ColorMatrix(new float[]{
                scale, 0, 0, 0, offset,
                0, scale, 0, 0, offset,
                0, 0, scale, 0, offset,
                0, 0, 0, 1, 0
        }));
        matrix.preConcat(new ColorMatrix(window));
        return new ColorMatrixColorFilter(matrix);
    }

    /**
     * Injection point.
     * <p>
     * Called by Glide with the model of a request, usually its url, and the loaded image.
     */
    public static void onImageLoaded(Object model, Object image) {
        try {
            if (windowFilter == null) return;

            final boolean isPhoto = isPhotoModel(model);

            // Glide reuses the bitmaps of released images for new ones, so a bitmap that held
            // a photo can hold an icon later.
            if (image instanceof Bitmap bitmap) {
                setPhoto(photoBitmaps, bitmap, isPhoto);
            } else if (image instanceof BitmapDrawable bitmapDrawable) {
                setPhoto(photoBitmaps, bitmapDrawable.getBitmap(), isPhoto);
            } else if (image instanceof Drawable drawable) {
                setPhoto(photoDrawables, drawable, isPhoto);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onImageLoaded failure", ex);
        }
    }

    private static <T> void setPhoto(Set<T> photos, T image, boolean isPhoto) {
        if (isPhoto) {
            photos.add(image);
        } else {
            photos.remove(image);
        }
    }

    /**
     * Injection point.
     * <p>
     * Called when the app wraps a loaded bitmap into its own drawable.
     */
    public static void onImageDrawable(Drawable drawable, @Nullable Bitmap bitmap) {
        try {
            if (windowFilter == null) return;

            if (bitmap != null && photoBitmaps.contains(bitmap)) {
                photoDrawables.add(drawable);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onImageDrawable failure", ex);
        }
    }

    /**
     * Everything the app loads from the network is a photo: album art, thumbnails, avatars and
     * the covers of auto playlists. A resource id is an icon of the app, and a drawable or bitmap
     * passed in directly is a placeholder.
     */
    private static boolean isPhotoModel(Object model) {
        return model != null
                && !(model instanceof Integer)
                && !(model instanceof Drawable)
                && !(model instanceof Bitmap);
    }

    private static void updateViews(View view, float density, @Nullable ColorFilter switchThumbFilter) {
        if (view.getVisibility() != View.VISIBLE) return;

        if (view instanceof ImageView imageView) {
            Drawable drawable = imageView.getDrawable();
            Drawable lightLogo = getLightHeaderLogo(imageView, drawable);
            if (lightLogo != null) {
                imageView.setImageDrawable(lightLogo);
                return;
            }

            ColorFilter filter = isPhoto(drawable) && isBackdrop(imageView, density) ? backdropFilter : null;

            // Not ImageView.setColorFilter(), which passes the filter on to the next drawables of the
            // view, nor a filter of the view, which would also cover its background.
            setDrawableFilter(drawable, filter);
        } else if (view instanceof Switch switchView) {
            // The white thumb of a switch that is off would turn black.
            setDrawableFilter(switchView.getThumbDrawable(), switchThumbFilter);
        } else if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                updateViews(group.getChildAt(i), density, switchThumbFilter);
            }
        }
    }

    /**
     * @return The header logo with its icon in its own colors and its white name inverted to black,
     *         or null if the drawable is not a header logo.
     */
    @Nullable
    @SuppressLint("ThreadConstraint")
    private static Drawable getLightHeaderLogo(ImageView imageView, @Nullable Drawable drawable) {
        if (drawable == null) return null;

        Drawable lightLogo = lightHeaderLogos.get(drawable);
        if (lightLogo == null) {
            lightLogo = NOT_HEADER_LOGO;
            // Compares pixels on the main thread, but only once for each drawable.
            Bitmap lightBitmap = findLightHeaderLogo(drawable);
            if (lightBitmap != null) {
                lightLogo = new BitmapDrawable(imageView.getResources(), lightBitmap);
                // A logo without colors looks the same in light, and would be found as a logo again.
                lightHeaderLogos.put(lightLogo, NOT_HEADER_LOGO);
            }
            lightHeaderLogos.put(drawable, lightLogo);
        }
        return lightLogo == NOT_HEADER_LOGO ? null : lightLogo;
    }

    /**
     * The app and this class can load one resource into separate drawable states,
     * so a header logo is recognized by its pixels.
     */
    @Nullable
    private static Bitmap findLightHeaderLogo(Drawable drawable) {
        final int width = drawable.getIntrinsicWidth();
        final int height = drawable.getIntrinsicHeight();
        Bitmap bitmap = null;
        try {
            for (Map.Entry<Bitmap, Bitmap> logo : getHeaderLogos().entrySet()) {
                Bitmap original = logo.getKey();
                if (original.getWidth() != width || original.getHeight() != height) continue;

                if (bitmap == null) {
                    bitmap = drawToBitmap(drawable);
                }
                if (bitmap.sameAs(original)) return logo.getValue();
            }
            return null;
        } finally {
            if (bitmap != null) bitmap.recycle();
        }
    }

    private static Map<Bitmap, Bitmap> getHeaderLogos() {
        if (headerLogos == null) {
            Map<Bitmap, Bitmap> logos = new HashMap<>();
            for (String name : APP_HEADER_LOGO_NAMES) {
                final int id = ResourceUtils.getIdentifier(ResourceType.DRAWABLE, name);
                if (id != 0) {
                    addHeaderLogo(logos, Utils.getContext().getDrawable(id));
                }
            }
            for (ChangeHeaderPatch.HeaderLogo logo : ChangeHeaderPatch.HeaderLogo.values()) {
                addHeaderLogo(logos, logo.getPreview());
            }
            headerLogos = logos;
        }
        return headerLogos;
    }

    private static void addHeaderLogo(Map<Bitmap, Bitmap> logos, @Nullable Drawable logo) {
        if (logo != null && logo.getIntrinsicWidth() > 0 && logo.getIntrinsicHeight() > 0) {
            Bitmap original = drawToBitmap(logo);
            logos.put(original, createLightHeaderLogo(original));
        }
    }

    private static Bitmap drawToBitmap(Drawable drawable) {
        Bitmap bitmap = Bitmap.createBitmap(
                drawable.getIntrinsicWidth(), drawable.getIntrinsicHeight(), Bitmap.Config.ARGB_8888);
        Rect bounds = drawable.copyBounds();
        drawable.setBounds(0, 0, bitmap.getWidth(), bitmap.getHeight());
        drawable.draw(new Canvas(bitmap));
        drawable.setBounds(bounds);
        return bitmap;
    }

    /**
     * The icon keeps its own colors, so its pixels are inverted here and the window inverts them
     * back, while the white or gray name is inverted to black with the window. Custom logos differ
     * in layout, so the icon is found by color: a colored pixel, or a white or gray one between
     * colored pixels of its row, like the play symbol inside the circle.
     */
    private static Bitmap createLightHeaderLogo(Bitmap original) {
        final int width = original.getWidth();
        final int height = original.getHeight();

        Bitmap light = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Paint paint = new Paint();
        paint.setColorFilter(unfilteredFilter);
        new Canvas(light).drawBitmap(original, 0, 0, paint);

        int[] pixels = new int[width * height];
        int[] invertedPixels = new int[width * height];
        original.getPixels(pixels, 0, width, 0, 0, width, height);
        light.getPixels(invertedPixels, 0, width, 0, 0, width, height);

        for (int row = 0; row < pixels.length; row += width) {
            int first = -1;
            int last = -1;
            for (int x = 0; x < width; x++) {
                if (isColored(pixels[row + x])) {
                    if (first < 0) first = x;
                    last = x;
                }
            }
            if (first >= 0) {
                System.arraycopy(invertedPixels, row + first, pixels, row + first, last - first + 1);
            }
        }

        light.setPixels(pixels, 0, width, 0, 0, width, height);
        return light;
    }

    /**
     * Faint pixels and gray ones, which the edges of white text blend into, are not colored.
     */
    private static boolean isColored(int pixel) {
        final int red = Color.red(pixel);
        final int green = Color.green(pixel);
        final int blue = Color.blue(pixel);
        return Color.alpha(pixel) >= 64
                && Math.max(red, Math.max(green, blue)) - Math.min(red, Math.min(green, blue)) >= 48;
    }

    private static void setDrawableFilter(@Nullable Drawable drawable, @Nullable ColorFilter filter) {
        if (drawable != null && filteredDrawables.get(drawable) != filter) {
            drawable.mutate().setColorFilter(filter);
            filteredDrawables.put(drawable, filter);
        }
    }

    private static boolean isPhoto(Drawable drawable) {
        if (drawable instanceof DrawableContainer) {
            drawable = drawable.getCurrent();
        }
        if (drawable == null) return false;

        if (drawable instanceof LayerDrawable layers) {
            // Glide fades a loaded image in over its placeholder.
            for (int i = 0, count = layers.getNumberOfLayers(); i < count; i++) {
                if (isPhoto(layers.getDrawable(i))) return true;
            }
            return false;
        }

        return photoDrawables.contains(drawable)
                || (drawable instanceof BitmapDrawable bitmapDrawable
                && photoBitmaps.contains(bitmapDrawable.getBitmap()));
    }

    /**
     * A photo the app draws white text over, darkened for it, such as the header of a page or
     * the blurred strip under the title of a speed dial tile. The text is inverted to dark,
     * so the photo is lightened instead. The header spans the whole window from its top edge,
     * as long as it has not scrolled away, while the player in landscape is lower.
     */
    private static boolean isBackdrop(ImageView imageView, float density) {
        final int width = imageView.getWidth();
        final int height = imageView.getHeight();
        if (width == 0 || height == 0 || imageView.getId() == PLAYER_THUMBNAIL_ID) return false;

        if (width >= height * 3) {
            return true;
        }

        imageView.getLocationInWindow(viewLocation);
        return viewLocation[1] <= 0
                && width >= imageView.getRootView().getWidth()
                && height >= MIN_HEADER_HEIGHT_DP * density;
    }
}
