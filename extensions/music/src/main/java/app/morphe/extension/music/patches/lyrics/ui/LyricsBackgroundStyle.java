/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5451
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import android.content.ContentResolver;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.ImageDecoder;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.util.Size;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicInteger;

import app.morphe.extension.music.patches.lyrics.LyricsDirectories;
import app.morphe.extension.music.patches.lyrics.LyricsManager;
import app.morphe.extension.music.patches.lyrics.ui.LyricsShareCardRenderer.BackgroundMode;
import app.morphe.extension.music.patches.lyrics.ui.LyricsShareCardRenderer.CardPalette;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.IntegerSetting;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.theme.ThemeUtils;

/**
 * Manages persisted styles for share cards (isolated) and the dedicated lyrics panel / fullscreen
 * background and text color settings.
 */
public final class LyricsBackgroundStyle {

    /** A little deeper than the share-card scrim: lyrics sit directly on the backdrop. */
    static final int[] FULLSCREEN_SCRIM_COLORS = {0x96000000, 0x86000000, 0xB2000000};
    private static final int MAX_PICKED_IMAGE_DIM = 2048;
    private static final int MAX_SOURCE_IMAGE_DIM = 32768;
    static final int MAX_IMPORTED_IMAGE_BYTES = 20 * 1024 * 1024;

    private static final class PhotoStore {
        final String fileName;
        final String tmpName;
        final AtomicInteger generation = new AtomicInteger();
        volatile @Nullable Bitmap cached;
        volatile boolean loadAttempted;
        volatile boolean loadInFlight;

        PhotoStore(String fileName, String tmpName) {
            this.fileName = fileName;
            this.tmpName = tmpName;
        }
    }

    private static final PhotoStore PANEL_PHOTO =
            new PhotoStore("custom_panel_bg.jpg", "custom_panel_bg.jpg.tmp");
    private static final PhotoStore FULLSCREEN_PHOTO =
            new PhotoStore("custom_fullscreen_bg.jpg", "custom_fullscreen_bg.jpg.tmp");

    private static final CopyOnWriteArraySet<Runnable> styleChangedListeners = new CopyOnWriteArraySet<>();
    private static final CopyOnWriteArraySet<Runnable> photoLoadedListeners = new CopyOnWriteArraySet<>();

    private LyricsBackgroundStyle() {
    }

    /** Registers the active panel listener so Settings changes apply live. */
    static void setStyleChangedListener(@Nullable Runnable listener) {
        styleChangedListeners.clear();
        if (listener != null) {
            styleChangedListeners.add(listener);
        }
    }

    public static void addPhotoLoadedListener(Runnable listener) {
        if (listener != null) {
            photoLoadedListeners.add(listener);
        }
    }

    public static void removePhotoLoadedListener(Runnable listener) {
        if (listener != null) {
            photoLoadedListeners.remove(listener);
        }
    }

    public static void notifyStyleChanged() {
        for (Runnable listener : styleChangedListeners) {
            listener.run();
        }
    }

    private static BackgroundMode parseMode(@Nullable String value) {
        if (Settings.SHARE_BG_COVER.equals(value)) return BackgroundMode.ALBUM_COVER;
        if (Settings.SHARE_BG_COLOR.equals(value)) return BackgroundMode.SOLID_COLOR;
        if (Settings.SHARE_BG_PHOTO.equals(value)) return BackgroundMode.CUSTOM_IMAGE;
        return BackgroundMode.BLUR_MESH;
    }

    private static String encodeMode(BackgroundMode mode) {
        return switch (mode) {
            case ALBUM_COVER -> Settings.SHARE_BG_COVER;
            case SOLID_COLOR -> Settings.SHARE_BG_COLOR;
            case CUSTOM_IMAGE -> Settings.SHARE_BG_PHOTO;
            default -> Settings.SHARE_BG_BLUR;
        };
    }

    private static int parseColor(@Nullable String value, int fallback) {
        if (value == null || value.isEmpty()) return fallback;
        try {
            String hex = value.trim();
            if (hex.startsWith("#")) hex = hex.substring(1);
            if (hex.length() == 6) hex = "FF" + hex;
            if (hex.length() != 8) return fallback;
            return (int) Long.parseLong(hex, 16);
        } catch (NumberFormatException ex) {
            Logger.printDebug(() -> "Invalid saved background color: " + value, ex);
            return fallback;
        }
    }

    private static int resolveSolidColor(IntegerSetting slotSetting, StringSetting colorSetting, int fallback) {
        int slot = slotSetting.get();
        if (slot == 0) {
            return LyricsPaletteCache.albumPalette().backgroundColor();
        }
        if (slot > 0) {
            return LyricsShareCardRenderer.solidPresetColor(slot);
        }
        return parseColor(colorSetting.get(), fallback);
    }

    // --- Share card style (isolated from lyrics panel / fullscreen) ---

    static BackgroundMode savedMode() {
        return parseMode(Settings.LYRICS_SHARE_BG_MODE.get());
    }

    static void saveMode(BackgroundMode mode) {
        Settings.LYRICS_SHARE_BG_MODE.save(encodeMode(mode));
    }

    static void saveColor(int argb) {
        Settings.LYRICS_SHARE_BG_COLOR.save("#" + Integer.toHexString(argb));
    }

    static void saveColorSlot(int slot) {
        Settings.LYRICS_SHARE_BG_COLOR_SLOT.save(slot);
    }

    static int savedColorSlot() {
        return Settings.LYRICS_SHARE_BG_COLOR_SLOT.get();
    }

    /** Resolves the selected share swatch to a colour; slot 0 follows the current album palette. */
    static int solidColor(int fallback) {
        return resolveSolidColor(Settings.LYRICS_SHARE_BG_COLOR_SLOT, Settings.LYRICS_SHARE_BG_COLOR, fallback);
    }

    static int savedColor(int fallback) {
        return parseColor(Settings.LYRICS_SHARE_BG_COLOR.get(), fallback);
    }

    // --- Dedicated lyrics panel / fullscreen background & text color styles ---

    private static boolean useSeparateBg(boolean fullscreen) {
        return fullscreen && Settings.LYRICS_PANEL_BG_SEPARATE.get();
    }

    private static boolean useSeparateTextColor(boolean fullscreen) {
        return fullscreen && Settings.LYRICS_TEXT_COLOR_SEPARATE.get();
    }

    private static StringSetting modeSettingFor(boolean fullscreen) {
        return useSeparateBg(fullscreen)
                ? Settings.LYRICS_FULLSCREEN_BG_MODE : Settings.LYRICS_PANEL_BG_MODE;
    }

    private static BooleanSetting dynamicSettingFor(boolean fullscreen) {
        return useSeparateBg(fullscreen)
                ? Settings.LYRICS_FULLSCREEN_DYNAMIC_BACKGROUND : Settings.LYRICS_DYNAMIC_BACKGROUND;
    }

    private static BooleanSetting animatedSettingFor(boolean fullscreen) {
        return useSeparateBg(fullscreen)
                ? Settings.LYRICS_FULLSCREEN_DYNAMIC_BACKGROUND_ANIMATED
                : Settings.LYRICS_DYNAMIC_BACKGROUND_ANIMATED;
    }

    private static IntegerSetting colorSlotSettingFor(boolean fullscreen) {
        return useSeparateBg(fullscreen)
                ? Settings.LYRICS_FULLSCREEN_BG_COLOR_SLOT : Settings.LYRICS_PANEL_BG_COLOR_SLOT;
    }

    private static StringSetting colorSettingFor(boolean fullscreen) {
        return useSeparateBg(fullscreen)
                ? Settings.LYRICS_FULLSCREEN_BG_COLOR : Settings.LYRICS_PANEL_BG_COLOR;
    }

    private static PhotoStore photoStoreFor(boolean fullscreen, boolean followSeparateSetting) {
        return (fullscreen && (!followSeparateSetting || Settings.LYRICS_PANEL_BG_SEPARATE.get()))
                ? FULLSCREEN_PHOTO : PANEL_PHOTO;
    }

    public static boolean hasSavedFullscreenBackground(@Nullable Context context) {
        return !Settings.LYRICS_FULLSCREEN_BG_MODE.isSetToDefault()
                || !Settings.LYRICS_FULLSCREEN_DYNAMIC_BACKGROUND.isSetToDefault()
                || !Settings.LYRICS_FULLSCREEN_DYNAMIC_BACKGROUND_ANIMATED.isSetToDefault()
                || !Settings.LYRICS_FULLSCREEN_BG_COLOR_SLOT.isSetToDefault()
                || !Settings.LYRICS_FULLSCREEN_BG_COLOR.isSetToDefault()
                || hasSavedSurfacePhoto(context, true, false);
    }

    public static boolean hasSavedFullscreenTextColor() {
        return !Settings.LYRICS_FULLSCREEN_TEXT_COLOR_SLOT.isSetToDefault()
                || !Settings.LYRICS_FULLSCREEN_CUSTOM_TEXT_COLOR.isSetToDefault();
    }

    public static BackgroundMode savedSurfaceMode(boolean fullscreen) {
        return parseMode(modeSettingFor(fullscreen).get());
    }

    public static void saveSurfaceMode(boolean fullscreen, BackgroundMode mode) {
        StringSetting target = fullscreen
                ? Settings.LYRICS_FULLSCREEN_BG_MODE : Settings.LYRICS_PANEL_BG_MODE;
        target.save(encodeMode(mode));
    }

    public static boolean isDynamicBlurEnabled(boolean fullscreen) {
        return dynamicSettingFor(fullscreen).get();
    }

    public static void saveDynamicBlurEnabled(boolean fullscreen, boolean enabled) {
        BooleanSetting target = fullscreen
                ? Settings.LYRICS_FULLSCREEN_DYNAMIC_BACKGROUND : Settings.LYRICS_DYNAMIC_BACKGROUND;
        target.save(enabled);
    }

    public static boolean isDynamicBlurAnimated(boolean fullscreen) {
        return animatedSettingFor(fullscreen).get();
    }

    public static void saveDynamicBlurAnimated(boolean fullscreen, boolean animated) {
        BooleanSetting target = fullscreen
                ? Settings.LYRICS_FULLSCREEN_DYNAMIC_BACKGROUND_ANIMATED
                : Settings.LYRICS_DYNAMIC_BACKGROUND_ANIMATED;
        target.save(animated);
    }

    public static void saveSurfaceColor(boolean fullscreen, int argb) {
        StringSetting target = fullscreen
                ? Settings.LYRICS_FULLSCREEN_BG_COLOR : Settings.LYRICS_PANEL_BG_COLOR;
        target.save("#" + Integer.toHexString(argb));
    }

    public static void saveSurfaceColorSlot(boolean fullscreen, int slot) {
        IntegerSetting target = fullscreen
                ? Settings.LYRICS_FULLSCREEN_BG_COLOR_SLOT : Settings.LYRICS_PANEL_BG_COLOR_SLOT;
        target.save(slot);
    }

    public static int savedSurfaceColorSlot(boolean fullscreen) {
        return colorSlotSettingFor(fullscreen).get();
    }

    public static int savedSurfaceColor(boolean fullscreen, int fallback) {
        return parseColor(colorSettingFor(fullscreen).get(), fallback);
    }

    public static int surfaceSolidColor(boolean fullscreen, int fallback) {
        return resolveSolidColor(colorSlotSettingFor(fullscreen), colorSettingFor(fullscreen), fallback);
    }

    public static int savedTextColorSlot(boolean fullscreen) {
        return (useSeparateTextColor(fullscreen)
                ? Settings.LYRICS_FULLSCREEN_TEXT_COLOR_SLOT
                : Settings.LYRICS_TEXT_COLOR_SLOT).get();
    }

    public static String savedCustomTextColor(boolean fullscreen) {
        return (useSeparateTextColor(fullscreen)
                ? Settings.LYRICS_FULLSCREEN_CUSTOM_TEXT_COLOR
                : Settings.LYRICS_FULLSCREEN_TEXT_COLOR).get();
    }

    public static void saveSurfaceTextColor(boolean fullscreen, int slot, String customHex) {
        if (fullscreen) {
            Settings.LYRICS_FULLSCREEN_TEXT_COLOR_SLOT.save(slot);
            Settings.LYRICS_FULLSCREEN_CUSTOM_TEXT_COLOR.save(customHex);
        } else {
            Settings.LYRICS_TEXT_COLOR_SLOT.save(slot);
            Settings.LYRICS_FULLSCREEN_TEXT_COLOR.save(customHex);
        }
    }

    public static int resolveSurfaceTextColor(boolean fullscreen) {
        int slot = savedTextColorSlot(fullscreen);
        return resolveTextColor(slot, savedCustomTextColor(fullscreen));
    }

    public static boolean hasAvailableArtwork() {
        Bitmap artwork = LyricsManager.getInstance().getCurrentArtworkBitmap();
        return artwork != null && !artwork.isRecycled();
    }

    public static int albumBackgroundColor() {
        return LyricsPaletteCache.albumPalette().backgroundColor();
    }

    public static int solidPresetCount() {
        return LyricsShareCardRenderer.SOLID_PRESET_COLORS.length;
    }

    public static int solidPresetColor(int slot) {
        return LyricsShareCardRenderer.solidPresetColor(slot);
    }

    public static int textColorPresetCount() {
        return LyricsShareCardRenderer.TEXT_COLOR_PRESET_COLORS.length;
    }

    public static int textColorPreset(int slot) {
        return LyricsShareCardRenderer.textColorPreset(slot);
    }

    public static int autoTextColor() {
        return LyricsTextColor.auto();
    }

    public static int resolveTextColor(int slot, @Nullable String customColor) {
        return LyricsTextColor.resolve(slot, customColor);
    }

    public static boolean isLightColor(int argb) {
        return LyricsShareCardRenderer.isLightColor(argb);
    }

    public static void resetPanelBackground(@Nullable Context context) {
        Settings.LYRICS_PANEL_BG_SEPARATE.resetToDefault();
        Settings.LYRICS_DYNAMIC_BACKGROUND.resetToDefault();
        Settings.LYRICS_DYNAMIC_BACKGROUND_ANIMATED.resetToDefault();
        Settings.LYRICS_PANEL_BG_MODE.resetToDefault();
        Settings.LYRICS_PANEL_BG_COLOR.resetToDefault();
        Settings.LYRICS_PANEL_BG_COLOR_SLOT.resetToDefault();
        Settings.LYRICS_FULLSCREEN_DYNAMIC_BACKGROUND.resetToDefault();
        Settings.LYRICS_FULLSCREEN_DYNAMIC_BACKGROUND_ANIMATED.resetToDefault();
        Settings.LYRICS_FULLSCREEN_BG_MODE.resetToDefault();
        Settings.LYRICS_FULLSCREEN_BG_COLOR.resetToDefault();
        Settings.LYRICS_FULLSCREEN_BG_COLOR_SLOT.resetToDefault();
        clearPhoto(context, PANEL_PHOTO);
        clearPhoto(context, FULLSCREEN_PHOTO);
        notifyStyleChanged();
    }

    public static void resetPanelTextColor() {
        Settings.LYRICS_TEXT_COLOR_SEPARATE.resetToDefault();
        Settings.LYRICS_TEXT_COLOR_SLOT.resetToDefault();
        Settings.LYRICS_FULLSCREEN_TEXT_COLOR.resetToDefault();
        Settings.LYRICS_FULLSCREEN_TEXT_COLOR_SLOT.resetToDefault();
        Settings.LYRICS_FULLSCREEN_CUSTOM_TEXT_COLOR.resetToDefault();
        notifyStyleChanged();
    }

    public static android.view.View createDynamicPreviewView(Context context) {
        return new DynamicBackgroundView(context, true);
    }

    public static void updateDynamicPreviewView(android.view.View view, boolean visible, boolean animated) {
        if (view instanceof DynamicBackgroundView dynamicView) {
            dynamicView.setPreviewAnimated(animated);
            dynamicView.setVisibility(visible ? android.view.View.VISIBLE : android.view.View.GONE);
        }
    }

    public static Drawable createPanelPreviewDrawable(
            BackgroundMode mode,
            boolean dynamicBlur,
            int solidColorArgb,
            @Nullable Bitmap previewPhoto) {
        if (mode == BackgroundMode.ALBUM_COVER) {
            Bitmap artwork = LyricsManager.getInstance().getCurrentArtworkBitmap();
            if (artwork != null && !artwork.isRecycled()) {
                return new CenterCropDrawable(artwork, true);
            }
            CardPalette palette = LyricsPaletteCache.albumPalette();
            return new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{
                    palette.gradientStartColor(), palette.backgroundColor(), palette.gradientEndColor()});
        }
        if (mode == BackgroundMode.CUSTOM_IMAGE) {
            if (previewPhoto != null && !previewPhoto.isRecycled()) {
                return new CenterCropDrawable(previewPhoto, true);
            }
            return createThemeBackground();
        }
        if (mode == BackgroundMode.SOLID_COLOR) {
            return createBackgroundForMode(BackgroundMode.SOLID_COLOR, solidColorArgb, null, null);
        }
        if (!dynamicBlur) {
            return createThemeBackground();
        }
        CardPalette palette = LyricsPaletteCache.albumPalette();
        return new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{
                palette.gradientStartColor(), palette.backgroundColor(), palette.gradientEndColor()});
    }

    static boolean shouldShowSurfaceDynamicBlur(boolean fullscreen, @Nullable Bitmap artwork, @Nullable Bitmap photo) {
        BackgroundMode mode = savedSurfaceMode(fullscreen);
        if (mode == BackgroundMode.CUSTOM_IMAGE && (photo == null || photo.isRecycled())) {
            return false;
        }
        return isDynamicBlurEnabled(fullscreen);
    }

    /** App-theme colour background, used when the dynamic background is turned off. */
    static Drawable createThemeBackground() {
        int color = ThemeUtils.getAppBackgroundColor();
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{color, color});
    }

    static boolean usesBlurMeshFallback(BackgroundMode mode, @Nullable Bitmap artwork, @Nullable Bitmap photo) {
        if (mode == BackgroundMode.ALBUM_COVER) {
            return artwork == null || artwork.isRecycled();
        }
        if (mode == BackgroundMode.CUSTOM_IMAGE) {
            return photo == null || photo.isRecycled();
        }
        return mode != BackgroundMode.SOLID_COLOR;
    }

    /** Share-card helper preserved for tests. */
    static boolean usesBlurMeshFallback(@Nullable Bitmap artwork, @Nullable Bitmap photo) {
        return usesBlurMeshFallback(savedMode(), artwork, photo);
    }

    static boolean usesSurfaceBlurMeshFallback(boolean fullscreen, @Nullable Bitmap artwork, @Nullable Bitmap photo) {
        return usesBlurMeshFallback(savedSurfaceMode(fullscreen), artwork, photo);
    }

    static Drawable createBackgroundForMode(
            BackgroundMode mode, int solidColorArgb, @Nullable Bitmap artwork, @Nullable Bitmap photo) {
        if (mode == BackgroundMode.ALBUM_COVER && artwork != null && !artwork.isRecycled()) {
            return new CenterCropDrawable(artwork, true);
        }
        if (mode == BackgroundMode.CUSTOM_IMAGE && photo != null && !photo.isRecycled()) {
            return new CenterCropDrawable(photo, true);
        }
        if (mode == BackgroundMode.SOLID_COLOR) {
            CardPalette palette = LyricsShareCardRenderer.forCustomSolidColor(solidColorArgb).palette();
            return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{
                    palette.gradientStartColor(), palette.backgroundColor(), palette.gradientEndColor()});
        }
        return createThemeBackground();
    }

    static Drawable createBackground(@Nullable Bitmap artwork, @Nullable Bitmap photo) {
        return createBackgroundForMode(
                savedMode(), solidColor(ThemeUtils.getAppBackgroundColor()), artwork, photo);
    }

    /** Dedicated panel or fullscreen background drawable for the resolved surface style. */
    static Drawable createSurfaceBackground(boolean fullscreen, @Nullable Bitmap artwork, @Nullable Bitmap photo) {
        return createBackgroundForMode(
                savedSurfaceMode(fullscreen),
                surfaceSolidColor(fullscreen, ThemeUtils.getAppBackgroundColor()),
                artwork,
                photo);
    }

    // --- Persistent custom photo storage for panel / fullscreen ---

    @Nullable
    private static File photoFile(@Nullable Context context, PhotoStore store) {
        File dir = LyricsDirectories.directory(context != null ? context : Utils.getContext(),
                LyricsDirectories.BACKGROUND);
        return dir != null ? new File(dir, store.fileName) : null;
    }

    public static boolean hasSavedSurfacePhoto(@Nullable Context context, boolean fullscreen) {
        return hasSavedSurfacePhoto(context, fullscreen, true);
    }

    public static boolean hasSavedSurfacePhoto(
            @Nullable Context context, boolean fullscreen, boolean followSeparateSetting) {
        return hasSavedPhoto(context, photoStoreFor(fullscreen, followSeparateSetting));
    }

    private static boolean hasSavedPhoto(@Nullable Context context, PhotoStore store) {
        synchronized (store) {
            Bitmap cached = store.cached;
            if (cached != null && !cached.isRecycled()) {
                return true;
            }
        }
        File file = photoFile(context, store);
        return file != null && file.isFile() && file.length() > 0;
    }

    @Nullable
    public static Bitmap getCachedSurfacePhoto(@Nullable Context context, boolean fullscreen) {
        return getCachedSurfacePhoto(context, fullscreen, true);
    }

    @Nullable
    public static Bitmap getCachedSurfacePhoto(
            @Nullable Context context, boolean fullscreen, boolean followSeparateSetting) {
        return getCachedPhoto(context, photoStoreFor(fullscreen, followSeparateSetting));
    }

    @Nullable
    private static Bitmap getCachedPhoto(@Nullable Context context, PhotoStore store) {
        final int loadGen;
        synchronized (store) {
            Bitmap cached = store.cached;
            if (cached != null && !cached.isRecycled()) {
                return cached;
            }
            if (store.loadAttempted || store.loadInFlight) {
                return null;
            }
            File file = photoFile(context, store);
            if (file == null || !file.isFile() || file.length() <= 0) {
                store.loadAttempted = true;
                return null;
            }
            store.loadInFlight = true;
            loadGen = store.generation.get();
        }
        File file = photoFile(context, store);
        if (file == null) {
            synchronized (store) {
                store.loadInFlight = false;
                store.loadAttempted = true;
            }
            return null;
        }
        Utils.runOnBackgroundThread(() -> {
            Bitmap loaded = null;
            try {
                loaded = decodeSampledFile(file.getAbsolutePath(), MAX_PICKED_IMAGE_DIM);
            } catch (Throwable ex) {
                Logger.printException(() -> "Could not load saved custom background photo", ex);
            }
            Bitmap result = loaded;
            Utils.runOnMainThread(() -> {
                synchronized (store) {
                    store.loadInFlight = false;
                    if (store.generation.get() != loadGen) {
                        if (result != null && !result.isRecycled()) {
                            result.recycle();
                        }
                        return;
                    }
                    if (result != null && !result.isRecycled()) {
                        store.cached = result;
                    }
                    store.loadAttempted = true;
                }
                if (result != null) {
                    notifyStyleChanged();
                    for (Runnable listener : photoLoadedListeners) {
                        listener.run();
                    }
                }
            });
        });
        return null;
    }

    /** Persists a pre-decoded photo bitmap to app storage and updates the in-memory cache. */
    public static boolean saveSurfacePhotoBitmap(Context context, boolean fullscreen, Bitmap decoded) {
        return savePhotoBitmap(context, fullscreen ? FULLSCREEN_PHOTO : PANEL_PHOTO, decoded);
    }

    private static boolean savePhotoBitmap(Context context, PhotoStore store, Bitmap decoded) {
        if (decoded == null || decoded.isRecycled()) {
            return false;
        }
        File target = photoFile(context, store);
        if (target == null) {
            decoded.recycle();
            return false;
        }
        File tmp = new File(target.getParentFile(), store.tmpName);
        try {
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                if (!decoded.compress(Bitmap.CompressFormat.JPEG, 92, out)) {
                    decoded.recycle();
                    Utils.deleteQuietly(tmp);
                    return false;
                }
            }
            if (!replaceFileWithTemp(tmp, target)) {
                decoded.recycle();
                return false;
            }
            synchronized (store) {
                store.generation.incrementAndGet();
                store.cached = decoded;
                store.loadAttempted = true;
                store.loadInFlight = false;
            }
            return true;
        } catch (Throwable ex) {
            Logger.printException(() -> "Failed persisting custom background photo", ex);
            decoded.recycle();
            Utils.deleteQuietly(tmp);
            return false;
        }
    }

    /** Copies the panel custom photo file to the fullscreen slot when enabling Separate mode. */
    public static boolean copyPanelPhotoToFullscreen(@Nullable Context context) {
        File src = photoFile(context, PANEL_PHOTO);
        File dst = photoFile(context, FULLSCREEN_PHOTO);
        if (src == null || dst == null || !src.isFile() || src.length() <= 0) {
            return false;
        }
        File tmp = new File(dst.getParentFile(), FULLSCREEN_PHOTO.tmpName);
        try {
            try (FileInputStream in = new FileInputStream(src);
                 FileOutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[8192];
                int read;
                while ((read = in.read(buf)) != -1) {
                    if (read > 0) {
                        out.write(buf, 0, read);
                    }
                }
            }
            if (!replaceFileWithTemp(tmp, dst)) {
                return false;
            }
            synchronized (FULLSCREEN_PHOTO) {
                FULLSCREEN_PHOTO.generation.incrementAndGet();
                FULLSCREEN_PHOTO.cached = null;
                FULLSCREEN_PHOTO.loadAttempted = false;
                FULLSCREEN_PHOTO.loadInFlight = false;
            }
            return true;
        } catch (Throwable ex) {
            Logger.printException(() -> "Failed copying panel photo to fullscreen slot", ex);
            Utils.deleteQuietly(tmp);
            return false;
        }
    }

    private static boolean replaceFileWithTemp(File tmp, File target) {
        if (target.exists() && !target.delete()) {
            Utils.deleteQuietly(target);
        }
        if (!tmp.renameTo(target)) {
            Utils.deleteQuietly(tmp);
            return false;
        }
        return true;
    }

    public static void clearSurfacePhoto(@Nullable Context context, boolean fullscreen) {
        clearPhoto(context, fullscreen ? FULLSCREEN_PHOTO : PANEL_PHOTO);
    }

    private static void clearPhoto(@Nullable Context context, PhotoStore store) {
        synchronized (store) {
            store.generation.incrementAndGet();
            store.cached = null;
            store.loadAttempted = true;
            store.loadInFlight = false;
        }
        File file = photoFile(context, store);
        if (file != null && file.exists()) {
            Utils.deleteQuietly(file);
        }
    }

    static boolean isAllowedPhotoScheme(@Nullable String scheme) {
        return ContentResolver.SCHEME_CONTENT.equals(scheme);
    }

    private static boolean isAllowedPhotoUri(@Nullable Uri uri) {
        return uri != null && isAllowedPhotoScheme(uri.getScheme());
    }

    static boolean isAllowedImageMimeType(@Nullable String mimeType) {
        if (mimeType == null) {
            return false;
        }
        String normalized = mimeType.trim().toLowerCase(Locale.ROOT);
        return normalized.startsWith("image/") && !normalized.equals("image/svg+xml");
    }

    static boolean isValidSourceDimensions(int width, int height) {
        return width > 0 && height > 0
                && width <= MAX_SOURCE_IMAGE_DIM
                && height <= MAX_SOURCE_IMAGE_DIM;
    }

    /** Reads at most {@code maxBytes} from {@code in}; returns null if the stream exceeds the cap. */
    @Nullable
    static byte[] readBoundedBytes(InputStream in, int maxBytes) throws IOException {
        if (maxBytes <= 0) {
            return null;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            if (read == 0) {
                continue;
            }
            if (total > maxBytes - read) {
                return null;
            }
            out.write(buffer, 0, read);
            total += read;
        }
        return out.toByteArray();
    }

    @Nullable
    private static byte[] openBoundedPhotoBytes(Context context, Uri uri, int maxBytes) throws IOException {
        ContentResolver resolver = context.getContentResolver();
        try (AssetFileDescriptor afd = resolver.openAssetFileDescriptor(uri, "r")) {
            if (afd != null && afd.getLength() > maxBytes) {
                return null;
            }
        } catch (Exception ignored) {
            // Some providers only support openInputStream or return unknown length; fall back to bounded read.
        }
        try (InputStream in = resolver.openInputStream(uri)) {
            if (in == null) {
                return null;
            }
            return readBoundedBytes(in, maxBytes);
        }
    }

    /**
     * Decodes a picked photo scaled down to at most {@link #MAX_PICKED_IMAGE_DIM} pixels per side.
     * On Android 9 and later, applies EXIF orientation automatically.
     */
    @Nullable
    public static Bitmap decodeSampledImage(Context context, Uri uri) {
        if (!isAllowedPhotoUri(uri)) {
            Logger.printDebug(() -> "Rejected non-content photo URI scheme");
            return null;
        }
        try {
            byte[] encoded = openBoundedPhotoBytes(context, uri, MAX_IMPORTED_IMAGE_BYTES);
            if (encoded == null || encoded.length == 0) {
                return null;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                return decodeWithImageDecoder(encoded);
            }
            return decodeSampledBytes(encoded, MAX_PICKED_IMAGE_DIM);
        } catch (Throwable ex) {
            Logger.printException(() -> "Failed decoding selected background photo", ex);
            return null;
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private static Bitmap decodeWithImageDecoder(byte[] encoded) throws IOException {
        ImageDecoder.Source source = ImageDecoder.createSource(ByteBuffer.wrap(encoded));
        return ImageDecoder.decodeBitmap(source, (decoder, info, src) -> {
            if (!isAllowedImageMimeType(info.getMimeType())) {
                throw new IllegalArgumentException("Unsupported image MIME type: " + info.getMimeType());
            }
            Size size = info.getSize();
            if (!isValidSourceDimensions(size.getWidth(), size.getHeight())) {
                throw new IllegalArgumentException("Unsupported image dimensions: " + size.getWidth() + "x" + size.getHeight());
            }
            decoder.setTargetSampleSize(sampleSizeFor(size.getWidth(), size.getHeight(), MAX_PICKED_IMAGE_DIM));
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
        });
    }

    @Nullable
    static Bitmap decodeSampledBytes(byte[] encoded, int maxDim) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(encoded, 0, encoded.length, bounds);
        BitmapFactory.Options decodeOpts = buildBoundedDecodeOptions(bounds, maxDim);
        if (decodeOpts == null) {
            return null;
        }
        return BitmapFactory.decodeByteArray(encoded, 0, encoded.length, decodeOpts);
    }

    @Nullable
    static Bitmap decodeSampledFile(String path, int maxDim) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, bounds);
        BitmapFactory.Options decodeOpts = buildBoundedDecodeOptions(bounds, maxDim);
        if (decodeOpts == null) {
            return null;
        }
        return BitmapFactory.decodeFile(path, decodeOpts);
    }

    @Nullable
    private static BitmapFactory.Options buildBoundedDecodeOptions(
            BitmapFactory.Options bounds, int maxDim) {
        if (!isValidSourceDimensions(bounds.outWidth, bounds.outHeight)
                || !isAllowedImageMimeType(bounds.outMimeType)) {
            return null;
        }
        BitmapFactory.Options decodeOpts = new BitmapFactory.Options();
        decodeOpts.inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, maxDim);
        decodeOpts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        return decodeOpts;
    }

    static int sampleSizeFor(int width, int height, int maxDim) {
        if (maxDim <= 0) {
            return 1;
        }
        int sample = 1;
        while ((width / sample > maxDim || height / sample > maxDim)
                && sample <= Integer.MAX_VALUE / 4) {
            sample *= 2;
        }
        return sample;
    }

    /** Centre-crops a bitmap to the view bounds with a dark readability scrim. */
    private static final class CenterCropDrawable extends Drawable {
        private final Bitmap bitmap;
        private final boolean withScrim;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

        CenterCropDrawable(Bitmap bitmap, boolean withScrim) {
            this.bitmap = bitmap;
            this.withScrim = withScrim;
        }

        @Override
        public void draw(Canvas canvas) {
            if (bitmap.isRecycled()) return;
            Rect bounds = getBounds();
            int bw = bitmap.getWidth();
            int bh = bitmap.getHeight();
            if (bw <= 0 || bh <= 0 || bounds.isEmpty()) return;
            float dstAspect = (float) bounds.width() / bounds.height();
            float srcAspect = (float) bw / bh;
            Rect src;
            if (srcAspect > dstAspect) {
                int cropW = Math.max(1, Math.round(bh * dstAspect));
                int left = (bw - cropW) / 2;
                src = new Rect(left, 0, left + cropW, bh);
            } else {
                int cropH = Math.max(1, Math.round(bw / dstAspect));
                int top = (bh - cropH) / 2;
                src = new Rect(0, top, bw, top + cropH);
            }
            canvas.drawBitmap(bitmap, src, bounds, paint);
            if (withScrim) {
                int[] colors = FULLSCREEN_SCRIM_COLORS;
                canvas.save();
                canvas.translate(bounds.left, bounds.top);
                LyricsShareCardRenderer.drawReadabilityScrim(
                        canvas, new RectF(0f, 0f, bounds.width(), bounds.height()),
                        bounds.height(), colors[0], colors[1], colors[2]);
                canvas.restore();
            }
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.OPAQUE;
        }
    }
}
