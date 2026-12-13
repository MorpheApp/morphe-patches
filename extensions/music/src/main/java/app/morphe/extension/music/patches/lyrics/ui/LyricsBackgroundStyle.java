/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5451
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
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

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicInteger;

import app.morphe.extension.music.patches.lyrics.LyricsDirectories;
import app.morphe.extension.music.patches.lyrics.LyricsManager;
import app.morphe.extension.music.patches.lyrics.ui.LyricsShareCardRenderer.BackgroundMode;
import app.morphe.extension.music.patches.lyrics.ui.LyricsShareCardRenderer.CardPalette;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.ActivityResultFragment;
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
    private static final int SAVED_PHOTO_JPEG_QUALITY = 92;
    /** Text color used instead of default white on a light solid background. */
    public static final int DARK_TEXT_COLOR = 0xFF141416;

    private record PendingLoad(@Nullable Bitmap cached, @Nullable File file, int generation) {}

    private static final class PhotoStore {
        final String fileName;
        final String tmpName;
        private final AtomicInteger generation = new AtomicInteger();
        private @Nullable Bitmap cached;
        private boolean loadAttempted;
        private boolean loadInFlight;

        PhotoStore(String fileName, String tmpName) {
            this.fileName = fileName;
            this.tmpName = tmpName;
        }

        synchronized boolean hasCachedBitmap() {
            return cached != null && !cached.isRecycled();
        }

        synchronized void reset(@Nullable Bitmap newCached, boolean attempted) {
            generation.incrementAndGet();
            cached = newCached;
            loadAttempted = attempted;
            loadInFlight = false;
        }

        @Nullable
        synchronized PendingLoad beginLoad(@Nullable Context context) {
            Bitmap bitmap = cached;
            if (bitmap != null && !bitmap.isRecycled()) {
                return new PendingLoad(bitmap, null, 0);
            }
            if (loadAttempted || loadInFlight) {
                return null;
            }
            File photoFile = photoFile(context, this);
            if (photoFile == null || !photoFile.isFile() || photoFile.length() <= 0) {
                loadAttempted = true;
                return null;
            }
            loadInFlight = true;
            return new PendingLoad(null, photoFile, generation.get());
        }

        synchronized boolean finishLoad(int loadGen, @Nullable Bitmap result) {
            loadInFlight = false;
            if (generation.get() != loadGen) {
                return false;
            }
            if (result != null && !result.isRecycled()) {
                cached = result;
            }
            loadAttempted = true;
            return true;
        }
    }

    private static final PhotoStore PANEL_PHOTO =
            new PhotoStore("custom_panel_bg.jpg", "custom_panel_bg.jpg.tmp");
    private static final PhotoStore FULLSCREEN_PHOTO =
            new PhotoStore("custom_fullscreen_bg.jpg", "custom_fullscreen_bg.jpg.tmp");

    @Nullable
    private static Runnable styleChangedListener;
    private static final CopyOnWriteArraySet<Runnable> photoLoadedListeners = new CopyOnWriteArraySet<>();

    private LyricsBackgroundStyle() {
    }

    /** Registers the active panel listener so Settings changes apply live. */
    static void setStyleChangedListener(@Nullable Runnable listener) {
        styleChangedListener = listener;
    }

    public static void addPhotoLoadedListener(Runnable listener) {
        photoLoadedListeners.add(listener);
    }

    public static void removePhotoLoadedListener(Runnable listener) {
        photoLoadedListeners.remove(listener);
    }

    public static void notifyStyleChanged() {
        if (styleChangedListener != null) {
            styleChangedListener.run();
        }
    }

    private static BackgroundMode parseMode(@Nullable String value) {
        if (Settings.SHARE_BG_COVER.equals(value)) return BackgroundMode.ALBUM_COVER;
        if (Settings.SHARE_BG_COLOR.equals(value)) return BackgroundMode.SOLID_COLOR;
        if (Settings.SHARE_BG_PHOTO.equals(value)) return BackgroundMode.CUSTOM_IMAGE;
        if (Settings.SHARE_BG_ANIMATED_ARTWORK.equals(value)) return BackgroundMode.ANIMATED_ARTWORK;
        return BackgroundMode.BLUR_MESH;
    }

    private static String encodeMode(BackgroundMode mode) {
        return switch (mode) {
            case ALBUM_COVER -> Settings.SHARE_BG_COVER;
            case SOLID_COLOR -> Settings.SHARE_BG_COLOR;
            case CUSTOM_IMAGE -> Settings.SHARE_BG_PHOTO;
            case ANIMATED_ARTWORK -> Settings.SHARE_BG_ANIMATED_ARTWORK;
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

    /** Resolves the selected share swatch to a color; slot 0 follows the current album palette. */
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

    public static boolean isAnimatedArtwork(boolean fullscreen) {
        return savedSurfaceMode(fullscreen) == BackgroundMode.ANIMATED_ARTWORK;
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

    /** Slot 2 is the white preset, which looks the same as the default slot. */
    public static boolean isDefaultTextColorSlot(int slot) {
        return slot == LyricsTextColor.DEFAULT_SLOT || slot == LyricsTextColor.WHITE_PRESET_SLOT;
    }

    /**
     * {@return the lyrics text colour for a slot} Default white turns dark on a light solid
     * background, so the lyrics stay readable.
     */
    public static int resolveTextColor(int slot, @Nullable String customColor, boolean lightSolidBackground) {
        if (lightSolidBackground && isDefaultTextColorSlot(slot)) {
            return DARK_TEXT_COLOR;
        }
        return LyricsTextColor.resolve(slot, customColor);
    }

    /** {@return whether the panel or fullscreen surface uses a light solid colour background} */
    static boolean hasLightSolidBackground(boolean fullscreen) {
        return savedSurfaceMode(fullscreen) == BackgroundMode.SOLID_COLOR
                && isLightColor(surfaceSolidColor(fullscreen, ThemeUtils.getAppBackgroundColor()));
    }

    /** Resolved preview backdrop state shared across lyrics appearance dialogs. */
    public record PreviewBackground(
            boolean useDynamicBlur,
            boolean animateBlur,
            @Nullable Drawable drawable,
            boolean lightSolidBackground) {
    }

    public static PreviewBackground resolvePreviewBackground(Context appContext, boolean fullscreen) {
        BackgroundMode mode = savedSurfaceMode(fullscreen);
        boolean dynamicBlur = isDynamicBlurEnabled(fullscreen);
        boolean animateBlur = isDynamicBlurAnimated(fullscreen);
        // Animated artwork previews as the dynamic background, which it falls back to.
        boolean useDynamic = mode == BackgroundMode.ANIMATED_ARTWORK
                || (dynamicBlur && (mode == BackgroundMode.BLUR_MESH
                        || (mode == BackgroundMode.ALBUM_COVER && isArtworkUnavailable())));
        int solidArgb = savedSurfaceColorSlot(fullscreen) == 0
                ? albumBackgroundColor()
                : surfaceSolidColor(fullscreen, albumBackgroundColor());
        boolean lightSolid = mode == BackgroundMode.SOLID_COLOR && isLightColor(solidArgb);
        Drawable drawable = useDynamic
                ? null
                : createPanelPreviewDrawable(
                        mode, dynamicBlur, solidArgb, getCachedSurfacePhoto(appContext, fullscreen));
        return new PreviewBackground(useDynamic, animateBlur, drawable, lightSolid);
    }

    /**
     * {@return whether the surface keeps the app's own text colours} True for the default white
     * slot, unless a light solid background needs the dark text.
     */
    static boolean keepsAppTextColor(boolean fullscreen) {
        return isDefaultTextColorSlot(savedTextColorSlot(fullscreen))
                && !hasLightSolidBackground(fullscreen);
    }

    /** {@return the saved text colour of the panel or fullscreen surface} */
    static int resolveSurfaceTextColor(boolean fullscreen) {
        return resolveTextColor(savedTextColorSlot(fullscreen), savedCustomTextColor(fullscreen),
                hasLightSolidBackground(fullscreen));
    }

    public static boolean isArtworkUnavailable() {
        Bitmap artwork = LyricsManager.getInstance().getCurrentArtworkBitmap();
        return artwork == null || artwork.isRecycled();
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

    static boolean shouldShowSurfaceDynamicBlur(boolean fullscreen, @Nullable Bitmap photo) {
        BackgroundMode mode = savedSurfaceMode(fullscreen);
        // Animated artwork falls back to the dynamic background when the song has none.
        if (mode == BackgroundMode.ANIMATED_ARTWORK) {
            return true;
        }
        if (mode == BackgroundMode.CUSTOM_IMAGE && (photo == null || photo.isRecycled())) {
            return false;
        }
        return isDynamicBlurEnabled(fullscreen);
    }

    /** App-theme color background, used when the dynamic background is turned off. */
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
        if (store.hasCachedBitmap()) {
            return true;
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
        PendingLoad pending = store.beginLoad(context);
        if (pending == null) return null;
        if (pending.cached != null) return pending.cached;
        File file = pending.file;
        if (file == null) return null;
        final int loadGen = pending.generation;
        Utils.runOnBackgroundThread(() -> {
            Bitmap loaded = null;
            try {
                loaded = decodeSampledFile(file.getAbsolutePath());
            } catch (Exception ex) {
                Logger.printException(() -> "Could not load saved custom background photo", ex);
            }
            Bitmap result = loaded;
            Utils.runOnMainThread(() -> {
                if (!store.finishLoad(loadGen, result)) {
                    if (result != null && !result.isRecycled()) {
                        result.recycle();
                    }
                    return;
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
                if (!decoded.compress(Bitmap.CompressFormat.JPEG, SAVED_PHOTO_JPEG_QUALITY, out)) {
                    decoded.recycle();
                    Utils.deleteQuietly(tmp);
                    return false;
                }
            }
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            store.reset(decoded, true);
            return true;
        } catch (Exception ex) {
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
        try {
            Files.copy(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING);
            FULLSCREEN_PHOTO.reset(null, false);
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "Failed copying panel photo to fullscreen slot", ex);
            return false;
        }
    }

    public static void clearSurfacePhoto(@Nullable Context context, boolean fullscreen) {
        clearPhoto(context, fullscreen ? FULLSCREEN_PHOTO : PANEL_PHOTO);
    }

    private static void clearPhoto(@Nullable Context context, PhotoStore store) {
        store.reset(null, true);
        File file = photoFile(context, store);
        if (file != null && file.exists()) {
            Utils.deleteQuietly(file);
        }
    }

    /**
     * Decodes a picked photo scaled down to at most {@link #MAX_PICKED_IMAGE_DIM} pixels per side.
     * On Android 9 and later the photo is also turned the way its EXIF orientation says.
     */
    @Nullable
    public static Bitmap decodeSampledImage(Context context, Uri uri) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                return decodeWithImageDecoder(context, uri);
            }
            return decodeWithBitmapFactory(context, uri);
        } catch (Exception ex) {
            Logger.printException(() -> "Failed decoding selected background photo", ex);
            return null;
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private static Bitmap decodeWithImageDecoder(Context context, Uri uri) throws IOException {
        ImageDecoder.Source source = ImageDecoder.createSource(context.getContentResolver(), uri);
        return ImageDecoder.decodeBitmap(source, (decoder, info, src) -> {
            Size size = info.getSize();
            decoder.setTargetSampleSize(sampleSizeFor(size.getWidth(), size.getHeight()));
            // The share card is drawn on a software canvas, which cannot draw hardware bitmaps.
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
        });
    }

    @Nullable
    private static Bitmap decodeWithBitmapFactory(Context context, Uri uri) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) return null;
            BitmapFactory.decodeStream(in, null, bounds);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null;
        }
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) return null;
            return BitmapFactory.decodeStream(in, null, sampledOptions(bounds));
        }
    }

    @Nullable
    private static Bitmap decodeSampledFile(String path) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null;
        }
        return BitmapFactory.decodeFile(path, sampledOptions(bounds));
    }

    private static BitmapFactory.Options sampledOptions(BitmapFactory.Options bounds) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight);
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        return options;
    }

    private static int sampleSizeFor(int width, int height) {
        int sample = 1;
        while (width / sample > MAX_PICKED_IMAGE_DIM || height / sample > MAX_PICKED_IMAGE_DIM) {
            sample *= 2;
        }
        return sample;
    }

    /** Center-crops a bitmap to the view bounds with a dark readability scrim. */
    private static final class CenterCropDrawable extends Drawable {
        private final Bitmap bitmap;
        private final boolean withScrim;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

        CenterCropDrawable(Bitmap bitmap, boolean withScrim) {
            this.bitmap = bitmap;
            this.withScrim = withScrim;
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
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

        @Deprecated
        @Override
        public int getOpacity() {
            return PixelFormat.OPAQUE;
        }
    }

    public interface PhotoPickCallback {
        void onComplete(@Nullable Bitmap bitmap, boolean failed);
    }

    /**
     * Lets the user pick a photo of the gallery, and decodes it with
     * {@link #decodeSampledImage}.
     *
     * @param chooserTitle    Title of the app chooser.
     * @param onDecodeStarted Runs on the main thread when a photo was picked and decoding starts.
     */
    public static void pickImage(Context context, String chooserTitle,
                                                Runnable onDecodeStarted, PhotoPickCallback callback) {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT)
                .setType("image/*")
                .addCategory(Intent.CATEGORY_OPENABLE);
        Context appContext = context.getApplicationContext();
        boolean started = ActivityResultFragment.start(context, Intent.createChooser(intent, chooserTitle),
                (resultCode, data) -> {
                    Uri uri = data == null ? null : data.getData();
                    if (resultCode != Activity.RESULT_OK || uri == null) {
                        // Canceled, which is not a failure.
                        callback.onComplete(null, false);
                        return;
                    }
                    onDecodeStarted.run();
                    Utils.runOnBackgroundThread(() -> {
                        Bitmap decoded = decodeSampledImage(appContext, uri);
                        Utils.runOnMainThread(() -> callback.onComplete(decoded, decoded == null));
                    });
                });
        if (!started) callback.onComplete(null, true);
    }
}
