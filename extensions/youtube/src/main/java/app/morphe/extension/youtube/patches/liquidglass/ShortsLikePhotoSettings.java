package app.morphe.extension.youtube.patches.liquidglass;

import android.app.Activity;
import android.app.Fragment;
import android.app.FragmentManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.net.Uri;
import android.util.Log;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * Settings, file storage, photo picker (zero extra permissions), and cached heart-masked Bitmap
 * for the Shorts custom liked-heart photo feature.
 */
@SuppressWarnings({"unused", "deprecation"})
public final class ShortsLikePhotoSettings {

    private static final String TAG = "ShortsCustomLike";
    private static final String PREFS_NAME = "morphe_prefs";
    private static final String FILE_NAME = "shorts_like_custom.png";
    private static final String PICKER_TAG = "custom_shorts_like_picker_frag";
    private static final int MAX_DIM_PX = 384;

    public static final String KEY_SCREEN = "custom_shorts_like_photo_screen";
    public static final String KEY_ENABLED = "custom_shorts_like_enabled";
    public static final String KEY_BIG_HEART = "custom_shorts_like_big_heart";
    public static final String KEY_HEART_MASK = "custom_shorts_like_heart_mask";
    public static final String KEY_SIZE_PCT = "custom_shorts_like_size_pct";
    public static final String KEY_BORDER = "custom_shorts_like_border";

    private static volatile boolean initialized;
    private static volatile SharedPreferences prefs;
    private static volatile Context appContext;

    public static volatile boolean enabled = true;
    public static volatile boolean bigHeartEnabled = true;
    public static volatile boolean heartMask = true;
    public static volatile int sizePercent = 112;
    public static volatile boolean borderEnabled = false;

    private static volatile Bitmap rawBitmap;
    private static volatile Bitmap renderBitmap;
    private static volatile boolean renderMaskState;
    private static volatile boolean renderBorderState;
    private static volatile boolean bitmapLoaded;
    private static volatile Runnable pendingPickCallback;

    private ShortsLikePhotoSettings() {
    }

    public static void ensureLoaded(Context context) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        if (app != null) appContext = app;
        if (!initialized) {
            reload(context);
        }
    }

    public static void reload(Context context) {
        if (context == null) return;
        SharedPreferences sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs = sp;
        enabled = sp.getBoolean(KEY_ENABLED, true);
        bigHeartEnabled = sp.getBoolean(KEY_BIG_HEART, true);
        heartMask = sp.getBoolean(KEY_HEART_MASK, true);
        sizePercent = clamp(sp.getInt(KEY_SIZE_PCT, 112), 80, 145);
        borderEnabled = sp.getBoolean(KEY_BORDER, false);
        initialized = true;
        ensureBitmapLoaded(context);
    }

    public static void saveAll() {
        SharedPreferences sp = prefs;
        if (sp == null) return;
        sp.edit()
                .putBoolean(KEY_ENABLED, enabled)
                .putBoolean(KEY_BIG_HEART, bigHeartEnabled)
                .putBoolean(KEY_HEART_MASK, heartMask)
                .putInt(KEY_SIZE_PCT, sizePercent)
                .putBoolean(KEY_BORDER, borderEnabled)
                .apply();
    }

    public static boolean isActive() {
        return enabled && getRenderBitmap(appContext) != null;
    }

    public static boolean hasPhoto(Context context) {
        ensureBitmapLoaded(context);
        return rawBitmap != null;
    }

    public static Bitmap getRawBitmap(Context context) {
        ensureBitmapLoaded(context);
        return rawBitmap;
    }

    public static synchronized Bitmap getRenderBitmap(Context context) {
        ensureBitmapLoaded(context);
        if (rawBitmap == null) {
            renderBitmap = null;
            return null;
        }
        if (renderBitmap != null
                && renderMaskState == heartMask
                && renderBorderState == borderEnabled) {
            return renderBitmap;
        }
        renderBitmap = buildRenderBitmap(rawBitmap, heartMask, borderEnabled);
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

    public static void clearPhoto(Context context) {
        if (context != null) {
            File f = photoFile(context);
            if (f.exists()) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
        synchronized (ShortsLikePhotoSettings.class) {
            rawBitmap = null;
            renderBitmap = null;
            bitmapLoaded = true;
        }
        ShortsCustomLikePatch.invalidateAll();
    }

    private static synchronized void ensureBitmapLoaded(Context context) {
        if (bitmapLoaded || context == null) return;
        bitmapLoaded = true;
        try {
            File f = photoFile(context);
            if (f.exists() && f.length() > 0) {
                rawBitmap = BitmapFactory.decodeFile(f.getAbsolutePath());
                renderBitmap = null;
                Log.i(TAG, "Loaded saved photo: " + (rawBitmap != null
                        ? rawBitmap.getWidth() + "x" + rawBitmap.getHeight() : "null"));
            }
        } catch (Throwable t) {
            Log.e(TAG, "Failed loading saved Shorts like photo", t);
        }
    }

    private static File photoFile(Context context) {
        return new File(context.getFilesDir(), FILE_NAME);
    }

    private static boolean savePickedUri(Context context, Uri uri) {
        if (context == null || uri == null) return false;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream is = context.getContentResolver().openInputStream(uri)) {
                if (is == null) return false;
                BitmapFactory.decodeStream(is, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return false;
            }
            int sample = 1;
            int maxSrc = Math.max(bounds.outWidth, bounds.outHeight);
            while (maxSrc / (sample * 2) >= MAX_DIM_PX) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap decoded;
            try (InputStream is = context.getContentResolver().openInputStream(uri)) {
                if (is == null) return false;
                decoded = BitmapFactory.decodeStream(is, null, opts);
            }
            if (decoded == null) return false;

            Bitmap scaled = scaleDownToFit(decoded, MAX_DIM_PX);
            File out = photoFile(context);
            try (FileOutputStream fos = new FileOutputStream(out)) {
                scaled.compress(Bitmap.CompressFormat.PNG, 100, fos);
                fos.flush();
            }
            synchronized (ShortsLikePhotoSettings.class) {
                rawBitmap = scaled;
                renderBitmap = null;
                bitmapLoaded = true;
            }
            enabled = true;
            saveAll();
            ShortsCustomLikePatch.invalidateAll();
            Log.i(TAG, "Saved custom photo: " + scaled.getWidth() + "x" + scaled.getHeight()
                    + " bytes=" + out.length());
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "Failed saving picked image", t);
            return false;
        }
    }

    private static Bitmap scaleDownToFit(Bitmap src, int maxDim) {
        int w = src.getWidth();
        int h = src.getHeight();
        int largest = Math.max(w, h);
        if (largest <= maxDim) return src;
        float ratio = (float) maxDim / largest;
        int tw = Math.max(1, Math.round(w * ratio));
        int th = Math.max(1, Math.round(h * ratio));
        return Bitmap.createScaledBitmap(src, tw, th, true);
    }

    /**
     * Builds either a crisp heart-masked center-cropped bitmap (fills the red Shorts heart)
     * or returns the original transparent PNG scaled squarely.
     */
    public static Bitmap buildRenderBitmap(Bitmap src, boolean asHeart, boolean withRim) {
        final int outSize = 384;
        Bitmap out = Bitmap.createBitmap(outSize, outSize, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

        if (!asHeart) {
            float scale = Math.min((float) outSize / src.getWidth(), (float) outSize / src.getHeight());
            float dw = src.getWidth() * scale;
            float dh = src.getHeight() * scale;
            float left = (outSize - dw) * 0.5f;
            float top = (outSize - dh) * 0.5f;
            canvas.drawBitmap(src, null, new RectF(left, top, left + dw, top + dh), paint);
            return out;
        }

        float pad = withRim ? outSize * 0.045f : outSize * 0.02f;
        Path heart = createHeartPath(outSize, pad);

        // Draw photo cropped inside the heart mask.
        canvas.drawPath(heart, paint);
        paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));
        float scale = Math.max((float) outSize / src.getWidth(), (float) outSize / src.getHeight());
        Matrix m = new Matrix();
        m.setScale(scale, scale);
        m.postTranslate((outSize - src.getWidth() * scale) * 0.5f,
                (outSize - src.getHeight() * scale) * 0.5f);
        canvas.drawBitmap(src, m, paint);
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
        float w = size - pad * 2f;
        float h = size - pad * 2f;
        float ox = pad;
        float oy = pad + h * 0.03f;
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

    /** Opens Android's photo/PNG picker via a tiny headless fragment (no manifest changes needed). */
    public static void launchPicker(Activity activity, Runnable onPicked) {
        if (activity == null || activity.isFinishing()) return;
        pendingPickCallback = onPicked;
        try {
            FragmentManager fm = activity.getFragmentManager();
            Fragment prev = fm.findFragmentByTag(PICKER_TAG);
            if (prev != null) {
                fm.beginTransaction().remove(prev).commitNowAllowingStateLoss();
            }
            PickerFragment frag = new PickerFragment();
            fm.beginTransaction().add(frag, PICKER_TAG).commitNowAllowingStateLoss();
        } catch (Throwable t) {
            Log.e(TAG, "Unable to open photo picker", t);
            Toast.makeText(activity, "Could not open image picker", Toast.LENGTH_SHORT).show();
        }
    }

    public static final class PickerFragment extends Fragment {
        private static final int REQ_PICK = 9417;

        @Override
        public void onCreate(android.os.Bundle savedInstanceState) {
            super.onCreate(savedInstanceState);
            if (savedInstanceState != null) return;
            try {
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("image/*");
                startActivityForResult(intent, REQ_PICK);
            } catch (Throwable t) {
                try {
                    Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
                    fallback.addCategory(Intent.CATEGORY_OPENABLE);
                    fallback.setType("image/*");
                    startActivityForResult(fallback, REQ_PICK);
                } catch (Throwable t2) {
                    finishSelf();
                }
            }
        }

        @Override
        public void onActivityResult(int requestCode, int resultCode, Intent data) {
            super.onActivityResult(requestCode, resultCode, data);
            Activity act = getActivity();
            if (requestCode == REQ_PICK && resultCode == Activity.RESULT_OK
                    && data != null && data.getData() != null && act != null) {
                boolean ok = savePickedUri(act, data.getData());
                Toast.makeText(act,
                        ok ? "Shorts liked heart updated!" : "Could not load that image",
                        Toast.LENGTH_SHORT).show();
                Runnable cb = pendingPickCallback;
                if (ok && cb != null) cb.run();
            }
            pendingPickCallback = null;
            finishSelf();
        }

        private void finishSelf() {
            try {
                FragmentManager fm = getFragmentManager();
                if (fm != null) {
                    fm.beginTransaction().remove(this).commitAllowingStateLoss();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    public static String buildSummary(Context context) {
        if (!hasPhoto(context)) {
            return "Pick a PNG or photo to fill the red heart on Shorts";
        }
        if (!enabled) {
            return "Off • Photo saved (tap to turn on)";
        }
        return (heartMask ? "Heart fill" : "Original PNG") + " • Only on Shorts";
    }

    

    private static int clamp(int val, int min, int max) {
        return Math.max(min, Math.min(max, val));
    }
}
