package app.morphe.extension.music.patches.askmusic;

import android.app.Activity;
import android.app.Fragment;
import android.app.FragmentManager;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import androidx.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.concurrent.Executors;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

@SuppressWarnings("deprecation")
public final class ImagePickerFragment extends Fragment {

    public interface PickCallback {
        void onImagePicked(@Nullable Bitmap previewBitmap, @Nullable String base64Jpeg);
    }

    private static final int REQUEST_PICK_IMAGE = 9412;
    private static final String FRAGMENT_TAG = "morphe_ask_music_image_picker";
    private static PickCallback pendingCallback;

    public ImagePickerFragment() {}

    public static void launch(Context context, PickCallback callback) {
        Activity activity = unwrapActivity(context);
        if (activity == null) {
            activity = Utils.getActivity();
        }
        if (activity == null || activity.isFinishing()) {
            if (callback != null) callback.onImagePicked(null, null);
            return;
        }

        pendingCallback = callback;
        FragmentManager fm = activity.getFragmentManager();
        Fragment existing = fm.findFragmentByTag(FRAGMENT_TAG);
        if (existing != null) {
            fm.beginTransaction().remove(existing).commitAllowingStateLoss();
        }

        ImagePickerFragment fragment = new ImagePickerFragment();
        fm.beginTransaction().add(fragment, FRAGMENT_TAG).commitAllowingStateLoss();
        fm.executePendingTransactions();

        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        fragment.startActivityForResult(intent, REQUEST_PICK_IMAGE);
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_PICK_IMAGE) return;

        final PickCallback cb = pendingCallback;
        pendingCallback = null;

        Activity activity = getActivity();
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null || activity == null) {
            detachSafely();
            if (cb != null) cb.onImagePicked(null, null);
            return;
        }

        final Uri uri = data.getData();
        final Context appContext = activity.getApplicationContext();
        detachSafely();

        Handler mainHandler = new Handler(Looper.getMainLooper());
        Executors.newSingleThreadExecutor().execute(() -> {
            Bitmap scaled = null;
            String base64 = null;
            try {
                scaled = decodeScaledBitmap(appContext, uri, 1024);
                if (scaled != null) {
                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                    scaled.compress(Bitmap.CompressFormat.JPEG, 85, baos);
                    base64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "Ask Music image decode failed", ex);
            }
            final Bitmap finalBmp = scaled;
            final String finalB64 = base64;
            mainHandler.post(() -> {
                if (cb != null) cb.onImagePicked(finalBmp, finalB64);
            });
        });
    }

    private void detachSafely() {
        try {
            if (getFragmentManager() != null) {
                getFragmentManager().beginTransaction().remove(this).commitAllowingStateLoss();
            }
        } catch (Exception ignored) {
        }
    }

    @Nullable
    private static Bitmap decodeScaledBitmap(Context ctx, Uri uri, int maxDim) throws Exception {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream is1 = ctx.getContentResolver().openInputStream(uri)) {
            if (is1 == null) return null;
            BitmapFactory.decodeStream(is1, null, bounds);
        }

        int sampleSize = 1;
        int maxSide = Math.max(bounds.outWidth, bounds.outHeight);
        while (maxSide / sampleSize > maxDim) {
            sampleSize *= 2;
        }

        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sampleSize;
        try (InputStream is2 = ctx.getContentResolver().openInputStream(uri)) {
            if (is2 == null) return null;
            return BitmapFactory.decodeStream(is2, null, opts);
        }
    }

    @Nullable
    private static Activity unwrapActivity(@Nullable Context ctx) {
        while (ctx instanceof ContextWrapper) {
            if (ctx instanceof Activity) return (Activity) ctx;
            ctx = ((ContextWrapper) ctx).getBaseContext();
        }
        return null;
    }
}
