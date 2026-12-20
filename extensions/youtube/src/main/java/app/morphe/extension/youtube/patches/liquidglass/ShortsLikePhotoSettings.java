/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.liquidglass;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.media.ExifInterface;
import android.net.Uri;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.youtube.settings.Settings;

/**
 * The settings of the Shorts liked heart photo, the saved photo, and the photo picker.
 * The values are kept here while {@link ShortsLikePhotoStudio} edits them, and saved with {@link #saveAll()}.
 */
public final class ShortsLikePhotoSettings {

    /**
     * Request code of the photo picker, handled by the settings fragment.
     */
    public static final int PICK_PHOTO_REQUEST_CODE = 0xC003;

    public static final int SIZE_MIN = 80;
    public static final int SIZE_MAX = 145;

    private static final String FILE_NAME = "shorts_like_custom.png";
    private static final int MAX_DIM_PX = 384;

    public static volatile boolean enabled;
    public static volatile boolean bigHeartEnabled;
    public static volatile boolean heartMask;
    public static volatile int sizePercent;
    public static volatile boolean borderEnabled;

    @Nullable
    private static volatile Bitmap rawBitmap;
    @Nullable
    private static volatile Bitmap renderBitmap;
    private static volatile boolean renderMaskState;
    private static volatile boolean renderBorderState;
    private static volatile boolean bitmapLoaded;
    @Nullable
    private static volatile WeakReference<Runnable> pendingPickCallbackRef;
    private static final AtomicLong PHOTO_GENERATION = new AtomicLong(0);
    private static final ExecutorService PHOTO_IO_EXECUTOR = Executors.newSingleThreadExecutor();

    static {
        load();
    }

    private ShortsLikePhotoSettings() {
    }

    private static void load() {
        enabled = Settings.SHORTS_LIKE_PHOTO_ENABLED.get();
        bigHeartEnabled = Settings.SHORTS_LIKE_PHOTO_BIG_HEART.get();
        heartMask = Settings.SHORTS_LIKE_PHOTO_HEART_SHAPE.get();
        sizePercent = Math.max(SIZE_MIN, Math.min(SIZE_MAX, Settings.SHORTS_LIKE_PHOTO_SIZE.get()));
        borderEnabled = Settings.SHORTS_LIKE_PHOTO_RIM.get();
    }

    public static void saveAll() {
        Settings.SHORTS_LIKE_PHOTO_ENABLED.save(enabled);
        Settings.SHORTS_LIKE_PHOTO_BIG_HEART.save(bigHeartEnabled);
        Settings.SHORTS_LIKE_PHOTO_HEART_SHAPE.save(heartMask);
        Settings.SHORTS_LIKE_PHOTO_SIZE.save(sizePercent);
        Settings.SHORTS_LIKE_PHOTO_RIM.save(borderEnabled);
    }

    /**
     * @return If the liked heart is replaced.
     */
    public static boolean isActive() {
        return enabled && getRenderBitmap() != null;
    }

    public static boolean hasPhoto() {
        ensureBitmapLoaded();
        return rawBitmap != null;
    }

    @Nullable
    public static synchronized Bitmap getRenderBitmap() {
        ensureBitmapLoaded();
        Bitmap raw = rawBitmap;
        if (raw == null) {
            renderBitmap = null;
            return null;
        }
        if (renderBitmap != null
                && renderMaskState == heartMask
                && renderBorderState == borderEnabled) {
            return renderBitmap;
        }
        renderBitmap = buildRenderBitmap(raw, heartMask, borderEnabled);
        renderMaskState = heartMask;
        renderBorderState = borderEnabled;
        return renderBitmap;
    }

    public static void invalidateRenderCache() {
        synchronized (ShortsLikePhotoSettings.class) {
            renderBitmap = null;
        }
        ShortsCustomLikePatch.invalidateAll();
    }

    public static void clearPendingPickCallback() {
        pendingPickCallbackRef = null;
    }

    public static void clearPhoto() {
        synchronized (ShortsLikePhotoSettings.class) {
            PHOTO_GENERATION.incrementAndGet();
            File file = photoFile();
            if (file.exists() && !file.delete()) {
                Logger.printException(() -> "Could not delete the Shorts like photo");
            }
            File tmp = tempPhotoFile();
            if (tmp.exists() && !tmp.delete()) {
                Logger.printException(() -> "Could not delete temporary Shorts like photo");
            }
            File backup = new File(Utils.getContext().getFilesDir(), FILE_NAME + ".bak");
            if (backup.exists() && !backup.delete()) {
                Logger.printException(() -> "Could not delete backup Shorts like photo");
            }
            rawBitmap = null;
            renderBitmap = null;
            bitmapLoaded = true;
        }
        ShortsCustomLikePatch.invalidateAll();
    }

    private static synchronized void ensureBitmapLoaded() {
        if (bitmapLoaded) return;
        bitmapLoaded = true;
        File file = photoFile();
        if (file.exists() && file.length() > 0) {
            rawBitmap = BitmapFactory.decodeFile(file.getAbsolutePath());
            renderBitmap = null;
            if (rawBitmap == null) {
                Logger.printException(() -> "Could not decode the saved Shorts like photo");
            }
        }
    }

    private static File photoFile() {
        return new File(Utils.getContext().getFilesDir(), FILE_NAME);
    }

    private static File tempPhotoFile() {
        return new File(Utils.getContext().getFilesDir(), FILE_NAME + ".tmp");
    }

    private static Bitmap applyExifOrientation(Context context, Uri uri, Bitmap decoded) {
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            if (is == null) return decoded;
            ExifInterface exif = new ExifInterface(is);
            final int orientation = exif.getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            Matrix matrix = new Matrix();
            switch (orientation) {
                case ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f);
                case ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f);
                case ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f);
                case ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f);
                case ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f);
                case ExifInterface.ORIENTATION_TRANSPOSE -> {
                    matrix.setRotate(90f);
                    matrix.postScale(-1f, 1f);
                }
                case ExifInterface.ORIENTATION_TRANSVERSE -> {
                    matrix.setRotate(270f);
                    matrix.postScale(-1f, 1f);
                }
                default -> {
                    return decoded;
                }
            }
            Bitmap oriented = Bitmap.createBitmap(
                    decoded, 0, 0, decoded.getWidth(), decoded.getHeight(), matrix, true);
            if (oriented != decoded) {
                decoded.recycle();
            }
            return oriented;
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not read EXIF orientation: " + ex.getMessage());
            return decoded;
        }
    }

    /**
     * Decodes, orients, scales and atomically saves the picked photo. Called on a serial background executor.
     */
    @Nullable
    private static Bitmap savePickedUri(Context context, Uri uri, long generation) throws IOException {
        if (PHOTO_GENERATION.get() != generation) {
            return null;
        }
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            if (is == null) return null;
            BitmapFactory.decodeStream(is, null, bounds);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null;
        }
        int sample = 1;
        final int maxSrc = Math.max(bounds.outWidth, bounds.outHeight);
        while (maxSrc / (sample * 2) >= MAX_DIM_PX) {
            sample *= 2;
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap decoded;
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            if (is == null) return null;
            decoded = BitmapFactory.decodeStream(is, null, opts);
        }
        if (decoded == null || PHOTO_GENERATION.get() != generation) {
            return null;
        }

        decoded = applyExifOrientation(context, uri, decoded);
        Bitmap scaled = scaleDownToFit(decoded, MAX_DIM_PX);

        File tmp = tempPhotoFile();
        boolean compressed;
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            compressed = scaled.compress(Bitmap.CompressFormat.PNG, 100, fos);
            fos.flush();
        }
        if (!compressed || tmp.length() == 0) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return null;
        }
        synchronized (ShortsLikePhotoSettings.class) {
            if (PHOTO_GENERATION.get() != generation) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                return null;
            }
            File out = photoFile();
            if (!tmp.renameTo(out)) {
                File backup = new File(Utils.getContext().getFilesDir(), FILE_NAME + ".bak");
                boolean hadOut = out.exists();
                if (hadOut && backup.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    backup.delete();
                }
                boolean backedUp = !hadOut || out.renameTo(backup);
                if (!backedUp || !tmp.renameTo(out)) {
                    if (backedUp && backup.exists() && !out.exists()) {
                        //noinspection ResultOfMethodCallIgnored
                        backup.renameTo(out);
                    }
                    //noinspection ResultOfMethodCallIgnored
                    tmp.delete();
                    return null;
                }
                if (backup.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    backup.delete();
                }
            }
        }
        return scaled;
    }

    private static Bitmap scaleDownToFit(Bitmap src, int maxDim) {
        final int w = src.getWidth();
        final int h = src.getHeight();
        final int largest = Math.max(w, h);
        if (largest <= maxDim) return src;
        final float ratio = (float) maxDim / largest;
        return Bitmap.createScaledBitmap(src,
                Math.max(1, Math.round(w * ratio)), Math.max(1, Math.round(h * ratio)), true);
    }

    /**
     * Builds the photo cropped to a heart, which fills the liked heart,
     * or the photo as it is (such as a transparent PNG) scaled into a square.
     */
    public static Bitmap buildRenderBitmap(Bitmap src, boolean asHeart, boolean withRim) {
        final int outSize = MAX_DIM_PX;
        Bitmap out = Bitmap.createBitmap(outSize, outSize, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

        if (!asHeart) {
            final float scale = Math.min((float) outSize / src.getWidth(), (float) outSize / src.getHeight());
            final float dw = src.getWidth() * scale;
            final float dh = src.getHeight() * scale;
            final float left = (outSize - dw) * 0.5f;
            final float top = (outSize - dh) * 0.5f;
            canvas.drawBitmap(src, null, new RectF(left, top, left + dw, top + dh), paint);
            return out;
        }

        final float pad = withRim ? outSize * 0.045f : outSize * 0.02f;
        Path heart = createHeartPath(outSize, pad);

        // The photo is cropped to the heart.
        canvas.drawPath(heart, paint);
        paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));
        final float scale = Math.max((float) outSize / src.getWidth(), (float) outSize / src.getHeight());
        Matrix matrix = new Matrix();
        matrix.setScale(scale, scale);
        matrix.postTranslate((outSize - src.getWidth() * scale) * 0.5f,
                (outSize - src.getHeight() * scale) * 0.5f);
        canvas.drawBitmap(src, matrix, paint);
        paint.setXfermode(null);

        if (withRim) {
            Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
            rim.setStyle(Paint.Style.STROKE);
            rim.setStrokeWidth(outSize * 0.032f);
            rim.setColor(0xEEFFFFFF);
            rim.setStrokeJoin(Paint.Join.ROUND);
            canvas.drawPath(heart, rim);
        }
        return out;
    }

    public static Path createHeartPath(float size, float pad) {
        final float w = size - pad * 2f;
        final float h = size - pad * 2f;
        final float ox = pad;
        final float oy = pad + h * 0.03f;
        Path p = new Path();
        p.moveTo(ox + w * 0.50f, oy + h * 0.90f);
        p.cubicTo(
                ox + w * 0.12f, oy + h * 0.66f,
                ox + w * 0.01f, oy + h * 0.36f,
                ox + w * 0.18f, oy + h * 0.17f
        );
        p.cubicTo(
                ox + w * 0.31f, oy + h * 0.03f,
                ox + w * 0.46f, oy + h * 0.10f,
                ox + w * 0.50f, oy + h * 0.25f
        );
        p.cubicTo(
                ox + w * 0.54f, oy + h * 0.10f,
                ox + w * 0.69f, oy + h * 0.03f,
                ox + w * 0.82f, oy + h * 0.17f
        );
        p.cubicTo(
                ox + w * 0.99f, oy + h * 0.36f,
                ox + w * 0.88f, oy + h * 0.66f,
                ox + w * 0.50f, oy + h * 0.90f
        );
        p.close();
        return p;
    }

    /**
     * Opens the photo picker from the settings fragment, which gets the result.
     *
     * @param onPicked Called after a photo is picked and saved.
     */
    public static void launchPicker(Runnable onPicked) {
        AbstractPreferenceFragment fragment = AbstractPreferenceFragment.instance.get();
        if (fragment == null) {
            Logger.printException(() -> "No settings fragment to open the photo picker");
            return;
        }

        pendingPickCallbackRef = new WeakReference<>(onPicked);
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        try {
            fragment.startActivityForResult(intent, PICK_PHOTO_REQUEST_CODE);
        } catch (ActivityNotFoundException ex) {
            pendingPickCallbackRef = null;
            Logger.printException(() -> "No photo picker found", ex);
        }
    }

    /**
     * Called by the settings fragment with the result of the photo picker.
     */
    public static void handleActivityResult(Context context, int resultCode, @Nullable Intent data) {
        try {
            WeakReference<Runnable> callbackRef = pendingPickCallbackRef;
            pendingPickCallbackRef = null;
            if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
                return;
            }

            Uri uri = data.getData();
            Context appContext = context.getApplicationContext();
            final long generation = PHOTO_GENERATION.incrementAndGet();
            // Serial executor guarantees newer picks and Remove never race older writes.
            PHOTO_IO_EXECUTOR.execute(() -> {
                Bitmap saved = null;
                try {
                    saved = savePickedUri(appContext, uri, generation);
                } catch (Exception ex) {
                    Logger.printException(() -> "Could not save the picked photo", ex);
                }
                final Bitmap picked = saved;

                Utils.runOnMainThread(() -> {
                    try {
                        if (PHOTO_GENERATION.get() != generation) {
                            return;
                        }
                        if (picked == null) {
                            Utils.showToastShort(str("morphe_shorts_like_photo_toast_invalid"));
                            return;
                        }
                        synchronized (ShortsLikePhotoSettings.class) {
                            if (PHOTO_GENERATION.get() != generation) {
                                return;
                            }
                            rawBitmap = picked;
                            renderBitmap = null;
                            bitmapLoaded = true;
                        }
                        enabled = true;
                        saveAll();
                        ShortsCustomLikePatch.invalidateAll();
                        Utils.showToastShort(str("morphe_shorts_like_photo_toast_updated"));
                        Runnable callback = callbackRef != null ? callbackRef.get() : null;
                        if (callback != null) callback.run();
                    } catch (Exception ex) {
                        Logger.printException(() -> "handleActivityResult picked failure", ex);
                    }
                });
            });
        } catch (Exception ex) {
            Logger.printException(() -> "handleActivityResult failure", ex);
        }
    }

    public static String buildSummary() {
        if (!hasPhoto()) {
            return str("morphe_shorts_like_photo_summary_no_photo");
        }
        if (!enabled) {
            return str("morphe_shorts_like_photo_summary_off");
        }
        return heartMask
                ? str("morphe_shorts_like_photo_summary_heart_fill")
                : str("morphe_shorts_like_photo_summary_original");
    }
}
