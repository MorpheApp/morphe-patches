/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7133
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import app.morphe.extension.shared.Utils;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Displays a nested post image without leaving the feed. */
final class NestedPostImageViewer {
    private static final ExecutorService DOWNLOADS = Executors.newFixedThreadPool(2);
    private static final int MAX_BYTES = 32 * 1024 * 1024;

    static boolean show(java.util.List<String> sources, int initialIndex) {
        Activity activity = Utils.getActivity();
        if (activity == null || activity.isFinishing() || sources == null || sources.isEmpty()
                || initialIndex < 0 || initialIndex >= sources.size()) return false;
        java.util.List<String> images = new java.util.ArrayList<>();
        for (String source : sources) {
            if (!allowed(source)) return false;
            images.add(source);
        }
        activity.runOnUiThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            Dialog dialog = new Dialog(activity, android.R.style.Theme_Material_NoActionBar_Fullscreen);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            SwipeFrame frame = new SwipeFrame(activity);
            frame.setBackgroundColor(Color.BLACK);
            ImageView image = new ImageView(activity);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            frame.addView(image, new FrameLayout.LayoutParams(-1, -1));
            ProgressBar progress = new ProgressBar(activity);
            frame.addView(progress, new FrameLayout.LayoutParams(dp(activity, 48), dp(activity, 48), Gravity.CENTER));
            TextView error = new TextView(activity);
            error.setText("Image unavailable");
            error.setTextColor(Color.WHITE);
            error.setVisibility(View.GONE);
            frame.addView(error, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
            TextView count = new TextView(activity);
            count.setTextColor(Color.WHITE);
            count.setGravity(Gravity.CENTER);
            frame.addView(count, new FrameLayout.LayoutParams(-2, dp(activity, 56), Gravity.TOP | Gravity.START));
            TextView close = new TextView(activity);
            close.setText("X");
            close.setTextSize(32);
            close.setTextColor(Color.WHITE);
            close.setGravity(Gravity.CENTER);
            close.setContentDescription(activity.getString(android.R.string.cancel));
            FrameLayout.LayoutParams closeParams = new FrameLayout.LayoutParams(dp(activity, 56), dp(activity, 56), Gravity.TOP | Gravity.END);
            closeParams.setMargins(0, dp(activity, 12), dp(activity, 12), 0);
            frame.addView(close, closeParams);
            close.setOnClickListener(v -> dialog.dismiss());
            final int[] page = {initialIndex};
            final Future<?>[] pending = {null};
            final int[] generation = {0};
            Runnable load = () -> {
                if (pending[0] != null) pending[0].cancel(true);
                int request = ++generation[0];
                String source = images.get(page[0]);
                count.setText(images.size() > 1 ? (page[0] + 1) + " / " + images.size() : "");
                image.setImageDrawable(null);
                progress.setVisibility(View.VISIBLE);
                error.setVisibility(View.GONE);
                pending[0] = DOWNLOADS.submit(() -> {
                    Bitmap bitmap = null;
                    try {
                        String original = originalImageUrl(source, true);
                        try { bitmap = download(original); }
                        catch (Exception first) {
                            String fallback = originalImageUrl(source, false);
                            if (!original.equals(fallback)) bitmap = download(fallback); else throw first;
                        }
                    } catch (Exception ignored) {}
                    Bitmap result = bitmap;
                    activity.runOnUiThread(() -> {
                        if (!dialog.isShowing() || request != generation[0]) return;
                        progress.setVisibility(View.GONE);
                        if (result == null) error.setVisibility(View.VISIBLE);
                        else image.setImageBitmap(result);
                    });
                });
            };
            frame.onSwipe = direction -> {
                int next = page[0] + direction;
                if (next >= 0 && next < images.size()) {
                    page[0] = next;
                    load.run();
                }
            };
            dialog.setContentView(frame);
            dialog.setCanceledOnTouchOutside(false);
            dialog.setOnDismissListener(d -> {
                generation[0]++;
                if (pending[0] != null) pending[0].cancel(true);
            });
            dialog.show();
            load.run();
        });
        return true;
    }

    private static final class SwipeFrame extends FrameLayout {
        interface Swipe { void move(int direction); }
        Swipe onSwipe;
        float downX, downY;
        SwipeFrame(Activity context) { super(context); setClickable(true); }
        @Override public boolean onInterceptTouchEvent(android.view.MotionEvent e) {
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
                downX = e.getX(); downY = e.getY();
                return false;
            }
            return e.getActionMasked() == android.view.MotionEvent.ACTION_MOVE
                    && Math.abs(e.getX() - downX) > dp((Activity) getContext(), 16)
                    && Math.abs(e.getX() - downX) > Math.abs(e.getY() - downY);
        }
        @Override public boolean onTouchEvent(android.view.MotionEvent e) {
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_UP) {
                float dx = e.getX() - downX;
                if (Math.abs(dx) >= dp((Activity) getContext(), 48)
                        && Math.abs(dx) > Math.abs(e.getY() - downY) && onSwipe != null)
                    onSwipe.move(dx < 0 ? 1 : -1);
            }
            return true;
        }
    }

    // The YouTube thumbnail host may re-encode or crop images. The corresponding
    // lh3 host serves the uploaded image, using the same path.
    static String originalImageUrl(String source, boolean uploadedHost) {
        int end = source.length();
        int query = source.indexOf('?');
        int fragment = source.indexOf('#');
        if (query >= 0) end = Math.min(end, query);
        if (fragment >= 0) end = Math.min(end, fragment);
        String path = source.substring(0, end);
        int options = path.indexOf('=', path.indexOf("://") + 3);
        if (options >= 0) path = path.substring(0, options);
        if (uploadedHost) {
            path = path.replaceFirst("^https://yt[0-9]\\.(ggpht|googleusercontent)\\.com/", "https://lh3.$1.com/");
        }
        return path + "=s0" + source.substring(end);
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private static boolean allowed(String value) {
        try {
            URI uri = URI.create(value);
            String host = uri.getHost();
            return "https".equalsIgnoreCase(uri.getScheme()) && host != null
                    && (host.endsWith(".googleusercontent.com") || host.endsWith(".ggpht.com"));
        } catch (Exception ignored) { return false; }
    }

    private static Bitmap download(String source) throws Exception {
        if (!allowed(source)) throw new IllegalArgumentException();
        HttpURLConnection connection = (HttpURLConnection) new URL(source).openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(12000);
        connection.setReadTimeout(12000);
        try {
            if (connection.getResponseCode() != 200) throw new java.io.IOException();
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream input = connection.getInputStream()) {
                byte[] buffer = new byte[16384];
                for (int count; (count = input.read(buffer)) != -1;) {
                    if (bytes.size() + count > MAX_BYTES) throw new java.io.IOException();
                    bytes.write(buffer, 0, count);
                }
            }
            byte[] data = bytes.toByteArray();
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, options);
            if (options.outWidth <= 0 || options.outHeight <= 0) throw new java.io.IOException();
            options.inJustDecodeBounds = false;
            options.inSampleSize = 1;
            while (options.outWidth / options.inSampleSize > 4096 || options.outHeight / options.inSampleSize > 4096) options.inSampleSize *= 2;
            Bitmap result = BitmapFactory.decodeByteArray(data, 0, data.length, options);
            return result;
        } finally { connection.disconnect(); }
    }
}
