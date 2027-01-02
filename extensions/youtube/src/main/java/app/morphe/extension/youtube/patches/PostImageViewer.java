/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7133
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.patches.PostImageDownloadPatch.PostImage;

/**
 * Shows the images of a post in fullscreen, one at a time. Swiping sideways shows the other images.
 * Used for the posts of a community shelf, as the fullscreen view of the app is black for them.
 */
@SuppressLint("ViewConstructor")
final class PostImageViewer extends Dialog {

    private static final int MIN_SWIPE_DP = 48;
    private static final int CLOSE_BUTTON_SIZE_DP = 56;

    private final List<PostImage> images;
    private final ImageView imageView;
    private final ProgressBar progressBar;
    private final TextView errorText;
    private final TextView positionText;
    private int index;

    private float downX;
    private float downY;

    /**
     * Must be called on the main thread.
     *
     * @param urls  Urls of the images of the post.
     * @param index The image to show first.
     * @return If the images are shown.
     */
    static boolean show(List<String> urls, int index) {
        Activity activity = Utils.getActivity();
        List<PostImage> images = new ArrayList<>(PostImageDownloadPatch.findImages(urls).values());
        if (activity == null || activity.isFinishing() || activity.isDestroyed() || images.isEmpty()) {
            return false;
        }
        new PostImageViewer(activity, images, Math.min(index, images.size() - 1)).show();
        return true;
    }

    private PostImageViewer(Context context, List<PostImage> images, int index) {
        super(context, android.R.style.Theme_Material_NoActionBar_Fullscreen);
        this.images = images;
        this.index = index;

        FrameLayout root = new FrameLayout(context);
        root.setBackgroundColor(Color.BLACK);

        imageView = new ImageView(context);
        root.addView(imageView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        progressBar = new ProgressBar(context);
        root.addView(progressBar, wrapContent(Gravity.CENTER));

        errorText = createText(context);
        errorText.setText(str("morphe_open_post_images_fullscreen_failed"));
        root.addView(errorText, wrapContent(Gravity.CENTER));

        positionText = createText(context);
        positionText.setVisibility(images.size() > 1 ? View.VISIBLE : View.GONE);
        root.addView(positionText, wrapContent(Gravity.TOP | Gravity.START));

        ImageView closeButton = new ImageView(context);
        closeButton.setImageDrawable(ResourceUtils.getDrawable("quantum_ic_close_white_24"));
        closeButton.setScaleType(ImageView.ScaleType.CENTER);
        closeButton.setContentDescription(str("morphe_settings_close"));
        closeButton.setOnClickListener(view -> dismiss());
        final int closeButtonSize = Dim.dp(CLOSE_BUTTON_SIZE_DP);
        root.addView(closeButton, new FrameLayout.LayoutParams(
                closeButtonSize, closeButtonSize, Gravity.TOP | Gravity.END));

        root.setOnTouchListener(this::onTouch);
        setContentView(root);
        loadImage();
    }

    private static TextView createText(Context context) {
        TextView view = new TextView(context);
        view.setTextColor(Color.WHITE);
        view.setPadding(Dim.dp16, Dim.dp16, Dim.dp16, Dim.dp16);
        return view;
    }

    private static FrameLayout.LayoutParams wrapContent(int gravity) {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, gravity);
    }

    @SuppressLint("ClickableViewAccessibility")
    private boolean onTouch(View view, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                downX = event.getX();
                downY = event.getY();
            }
            case MotionEvent.ACTION_UP -> {
                final float dx = event.getX() - downX;
                if (Math.abs(dx) >= Dim.dp(MIN_SWIPE_DP) && Math.abs(dx) > Math.abs(event.getY() - downY)) {
                    // The next image is on the left in right to left languages.
                    final boolean next = dx < 0 != (view.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL);
                    final int newIndex = index + (next ? 1 : -1);
                    if (newIndex >= 0 && newIndex < images.size()) {
                        index = newIndex;
                        loadImage();
                    }
                }
            }
        }
        return true;
    }

    private void loadImage() {
        final int loadedIndex = index;
        positionText.setText(String.format(Locale.getDefault(), "%d / %d", loadedIndex + 1, images.size()));
        imageView.setImageDrawable(null);
        errorText.setVisibility(View.GONE);
        progressBar.setVisibility(View.VISIBLE);

        PostImage image = images.get(loadedIndex);
        Utils.runOnBackgroundThread(() -> {
            byte[] data = PostImageDownloadPatch.fetch(image);
            Bitmap bitmap = data == null ? null : decode(data);
            if (bitmap == null) {
                Logger.printInfo(() -> "Could not show post image: " + image.originalUrl());
            }
            Utils.runOnMainThread(() -> {
                // Another image can be shown meanwhile.
                if (isShowing() && index == loadedIndex) {
                    progressBar.setVisibility(View.GONE);
                    errorText.setVisibility(bitmap == null ? View.VISIBLE : View.GONE);
                    imageView.setImageBitmap(bitmap);
                }
            });
        });
    }

    /**
     * An uploaded image can be much larger than the screen, so it is decoded closer to the size of the screen.
     */
    @Nullable
    private Bitmap decode(byte[] data) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, options);

        DisplayMetrics metrics = getContext().getResources().getDisplayMetrics();
        options.inSampleSize = getSampleSize(options.outWidth, options.outHeight,
                Math.max(metrics.widthPixels, metrics.heightPixels));
        options.inJustDecodeBounds = false;
        return BitmapFactory.decodeByteArray(data, 0, data.length, options);
    }

    /**
     * @param screenSize The longest side of the screen, so the image is still sharp if the screen is rotated.
     * @return The largest power of 2 the image can be divided by without its longest side becoming smaller
     *         than the screen.
     */
    static int getSampleSize(int width, int height, int screenSize) {
        final int imageSize = Math.max(width, height);
        int sampleSize = 1;
        while (imageSize / (sampleSize * 2) >= screenSize) {
            sampleSize *= 2;
        }
        return sampleSize;
    }
}
