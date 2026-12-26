/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.shortslikephoto;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.settings.preference.SettingsChangeListener;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.ViewParents;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Fills the liked heart of the Shorts player with a picked photo.
 * <p>
 * The liked heart of the action buttons is drawn by
 * {@link app.morphe.extension.youtube.videoplayer.AppPlayerIconDrawable} with {@link #drawLikedHeart(Canvas, Rect)}.
 * The big heart of a double tap is an animation, so a view with the photo is placed over it
 * while it shows. Regular videos, posts and comments are not changed.
 */
@SuppressWarnings("unused")
public final class ShortsCustomLikePatch {

    /**
     * The size of the picture a view is drawn into to find a red heart.
     */
    private static final int SAMPLE_SIZE = 48;
    /**
     * The fewest red pixels of a sample that are a red heart.
     */
    private static final int MIN_RED_HEART_PIXELS = 14;
    /**
     * A view with less opacity than this is treated as not shown.
     */
    private static final float MIN_VISIBLE_ALPHA = 0.02f;
    /**
     * The size of the big heart, in parts of the view that shows it, if it is not found in the view.
     */
    private static final float DEFAULT_BIG_HEART_SIZE = 0.85f;
    private static final float MIN_BIG_HEART_SIZE = 0.45f;
    private static final float MAX_BIG_HEART_SIZE = 1.1f;
    /**
     * The photo is a little larger than the red heart, so no edge of the heart is seen.
     */
    private static final float BIG_HEART_MARGIN = 1.06f;
    /**
     * How much of the size setting is used for the big heart, which must still cover the red one.
     */
    private static final float MIN_BIG_HEART_SCALE = 0.95f;
    private static final float MAX_BIG_HEART_SCALE = 1.22f;
    private static final int BIG_HEART_MIN_SIZE = Dim.dp(64);
    private static final int BIG_HEART_ELEVATION = Dim.dp24;

    /**
     * The views that only show the big heart of a double tap.
     */
    private static final int[] bigHeartIds = getIds(
            "like_tap_feedback_shorts_heart",
            "like_tap_feedback",
            "like_tap_feedback_cairo",
            "reel_player_overlay_tap_feedback_shorts_heart",
            "reel_player_overlay_tap_feedback_shorts_heart_with_lens"
    );
    /**
     * The views of any tap feedback. Only a red heart in them is replaced, so play and pause stay.
     */
    private static final int[] bigHeartContainerIds = getIds(
            "reel_player_overlay_tap_feedback",
            "reel_player_overlay_tap_feedback_with_lens",
            "reel_player_overlay_tap_feedback_container",
            "reel_player_overlay_tap_feedback_stub"
    );
    private static final Set<RootListener> rootListeners = Collections.newSetFromMap(new WeakHashMap<>());
    private static final int[] HEART_LOCATION = new int[2];
    private static final int[] ROOT_LOCATION = new int[2];
    private static final RectF HEART_RECT = new RectF();

    // Reused sampling buffer, only used on the main thread.
    private static final Bitmap SAMPLE_BITMAP = Bitmap.createBitmap(SAMPLE_SIZE, SAMPLE_SIZE, Bitmap.Config.ARGB_8888);
    private static final Canvas SAMPLE_CANVAS = new Canvas(SAMPLE_BITMAP);
    private static final int[] SAMPLE_PIXELS = new int[SAMPLE_SIZE * SAMPLE_SIZE];

    // The Shorts player is behind the settings while a setting changes.
    private static final SettingsChangeListener SETTINGS_LISTENER =
            new SettingsChangeListener(ShortsCustomLikePatch::invalidateAll);

    static {
        SETTINGS_LISTENER.register();
    }

    private ShortsCustomLikePatch() {
    }

    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    private static boolean isBigHeartActive() {
        return isPatchIncluded() && Settings.SHORTS_LIKE_PHOTO_BIG_HEART.get() && ShortsLikePhotoSettings.isActive()
                && (bigHeartIds.length > 0 || bigHeartContainerIds.length > 0);
    }

    /**
     * Called by the liked heart icon of the Shorts action buttons.
     *
     * @return If the photo was drawn instead of the icon.
     */
    public static boolean drawLikedHeart(Canvas canvas, Rect bounds) {
        try {
            if (!isPatchIncluded() || !Settings.SHORTS_LIKE_PHOTO_ENABLED.get() || bounds.isEmpty()) {
                return false;
            }
            Bitmap photo = ShortsLikePhotoSettings.getRenderBitmap();
            if (photo == null) {
                return false;
            }

            final float size = Math.min(bounds.width(), bounds.height()) * ShortsLikePhotoSettings.HEART_ICON_FRACTION
                    * ShortsLikePhotoSettings.getScale();
            final float half = size / 2;
            HEART_RECT.set(bounds.exactCenterX() - half, bounds.exactCenterY() - half,
                    bounds.exactCenterX() + half, bounds.exactCenterY() + half);
            canvas.drawBitmap(photo, null, HEART_RECT, ShortsLikePhotoSettings.BITMAP_PAINT);
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "drawLikedHeart failure", ex);
            return false;
        }
    }

    /**
     * Called when a Shorts player view is created.
     */
    public static void onShortsViewCreated(View view) {
        try {
            if (!isPatchIncluded() || !(view instanceof ViewGroup root)) {
                return;
            }
            for (RootListener listener : rootListeners) {
                if (listener.root == root) return;
            }
            RootListener listener = new RootListener(root);
            rootListeners.add(listener);
            root.addOnAttachStateChangeListener(listener);
        } catch (Exception ex) {
            Logger.printException(() -> "onShortsViewCreated failure", ex);
        }
    }

    private static int[] getIds(String... names) {
        List<Integer> list = new ArrayList<>();
        for (String name : names) {
            final int id = ResourceUtils.getIdIdentifier(name);
            if (id != 0) list.add(id);
        }
        int[] ids = new int[list.size()];
        for (int i = 0; i < ids.length; i++) ids[i] = list.get(i);
        return ids;
    }

    /**
     * Applies changed settings to the Shorts players that are open.
     */
    public static void invalidateAll() {
        for (RootListener listener : new ArrayList<>(rootListeners)) {
            listener.updateObservers();
            listener.root.postInvalidate();
        }
    }

    private static final class RootListener implements View.OnAttachStateChangeListener,
            ViewTreeObserver.OnGlobalLayoutListener, ViewTreeObserver.OnPreDrawListener {
        private final ViewGroup root;
        private final List<View> bigHeartTargets = new ArrayList<>();
        private final List<View> genericTapTargets = new ArrayList<>();
        @Nullable
        private ViewTreeObserver observer;
        @Nullable
        private ImageView bigHeartOverlay;
        @Nullable
        private Bitmap lastBigBitmap;
        /**
         * The view of the big heart, which is drawn see-through while the photo is over it.
         */
        private WeakReference<ImageView> mutedBigTargetRef = new WeakReference<>(null);
        /**
         * The view the photo is over, and where the red heart is in it, in parts of the view.
         */
        private WeakReference<View> lockedBigViewRef = new WeakReference<>(null);
        private float lockedCenterX;
        private float lockedCenterY;
        private float lockedSize;
        /**
         * If the views were laid out since they were last searched, as on the first double tap, which creates them.
         */
        private boolean layoutChanged;

        RootListener(ViewGroup root) {
            this.root = root;
            updateObservers();
        }

        @Override
        public void onViewAttachedToWindow(@NonNull View v) {
            updateObservers();
        }

        @Override
        public void onViewDetachedFromWindow(@NonNull View v) {
            removeObservers();
        }

        /**
         * Listens to every draw only while the big heart is replaced.
         */
        void updateObservers() {
            if (root.isAttachedToWindow() && isBigHeartActive()) {
                if (observer == null) {
                    ViewTreeObserver vto = root.getViewTreeObserver();
                    vto.addOnGlobalLayoutListener(this);
                    vto.addOnPreDrawListener(this);
                    observer = vto;
                    layoutChanged = true;
                }
            } else {
                removeObservers();
            }
        }

        private void removeObservers() {
            if (observer != null) {
                if (observer.isAlive()) {
                    observer.removeOnGlobalLayoutListener(this);
                    observer.removeOnPreDrawListener(this);
                }
                observer = null;
            }
            bigHeartTargets.clear();
            genericTapTargets.clear();
            hideBigHeart(true);
        }

        private void hideBigHeart(boolean releaseView) {
            ImageView muted = mutedBigTargetRef.get();
            if (muted != null && muted.getImageAlpha() == 0) {
                muted.setImageAlpha(255);
            }
            mutedBigTargetRef = new WeakReference<>(null);
            lockedBigViewRef = new WeakReference<>(null);
            if (bigHeartOverlay != null) {
                if (bigHeartOverlay.getVisibility() != View.GONE) {
                    bigHeartOverlay.setVisibility(View.GONE);
                }
                if (releaseView) {
                    if (bigHeartOverlay.getParent() instanceof ViewGroup pg) {
                        pg.removeView(bigHeartOverlay);
                    }
                    bigHeartOverlay = null;
                    lastBigBitmap = null;
                }
            }
        }

        private void updateBigHeart() {
            Bitmap photo = ShortsLikePhotoSettings.getRenderBitmap();
            if (photo == null) {
                hideBigHeart(false);
                return;
            }

            if (layoutChanged) {
                layoutChanged = false;
                bigHeartTargets.clear();
                genericTapTargets.clear();
                collectTapFeedbackViews(root.getRootView());
            }

            View heart = findShownHeart();
            if (heart == null) {
                hideBigHeart(false);
                return;
            }

            ImageView overlay = getOverlay(heart);
            if (lastBigBitmap != photo) {
                overlay.setImageBitmap(photo);
                lastBigBitmap = photo;
            }

            final int width = heart.getWidth();
            final int height = heart.getHeight();
            final float scale = Math.min(MAX_BIG_HEART_SCALE,
                    Math.max(MIN_BIG_HEART_SCALE, ShortsLikePhotoSettings.getScale()));
            final int size = Math.max(BIG_HEART_MIN_SIZE, Math.round(Math.max(width, height) * lockedSize * scale));
            ViewGroup.LayoutParams params = overlay.getLayoutParams();
            if (params.width != size || params.height != size) {
                params.width = size;
                params.height = size;
                overlay.setLayoutParams(params);
            }

            // The photo moves and fades as the heart does.
            root.getLocationOnScreen(ROOT_LOCATION);
            heart.getLocationOnScreen(HEART_LOCATION);
            final float scaleX = heart.getScaleX();
            final float scaleY = heart.getScaleY();
            overlay.setPivotX(size / 2f);
            overlay.setPivotY(size / 2f);
            overlay.setX(HEART_LOCATION[0] - ROOT_LOCATION[0] + width * scaleX * lockedCenterX - size / 2f);
            overlay.setY(HEART_LOCATION[1] - ROOT_LOCATION[1] + height * scaleY * lockedCenterY - size / 2f);
            overlay.setScaleX(scaleX);
            overlay.setScaleY(scaleY);
            overlay.setRotation(heart.getRotation());
            // The photo already fades with the Shorts player it is in.
            overlay.setAlpha(getShownAlpha(heart, ViewParents.isInside(heart, root) ? root : null));
            if (root.getChildAt(root.getChildCount() - 1) != overlay) {
                overlay.bringToFront();
            }
            overlay.setVisibility(View.VISIBLE);

            // The alpha of the image and not of the view, as the app animates the alpha of the view.
            if (heart instanceof ImageView image) {
                ImageView muted = mutedBigTargetRef.get();
                if (muted != image) {
                    if (muted != null) muted.setImageAlpha(255);
                    mutedBigTargetRef = new WeakReference<>(image);
                }
                if (image.getImageAlpha() != 0) image.setImageAlpha(0);
            }
        }

        /**
         * @return The view that shows the big heart, or null if it is not shown.
         */
        @Nullable
        private View findShownHeart() {
            View locked = lockedBigViewRef.get();
            if (locked != null && isShown(locked)) return locked;

            for (View target : bigHeartTargets) {
                if (isShown(target)) {
                    View heart = findShownImage(target);
                    if (heart == null) heart = target;
                    lockHeart(heart, sampleRed(heart));
                    return heart;
                }
            }
            // Any tap feedback, only with a red heart in it, so the white play and pause icons are not replaced.
            for (View target : genericTapTargets) {
                if (!isShown(target)) continue;
                View heart = findShownImage(target);
                if (heart == null) heart = target;
                if (!isShown(heart)) continue;
                RedPixels red = sampleRed(heart);
                if (red.count >= MIN_RED_HEART_PIXELS) {
                    lockHeart(heart, red);
                    return heart;
                }
            }
            return null;
        }

        private void lockHeart(View heart, RedPixels red) {
            lockedBigViewRef = new WeakReference<>(heart);
            if (red.count >= MIN_RED_HEART_PIXELS) {
                lockedCenterX = (red.sumX / (float) red.count + 0.5f) / SAMPLE_SIZE;
                lockedCenterY = (red.sumY / (float) red.count + 0.5f) / SAMPLE_SIZE;
                final int size = Math.max(red.right - red.left, red.bottom - red.top) + 1;
                lockedSize = Math.max(MIN_BIG_HEART_SIZE,
                        Math.min(MAX_BIG_HEART_SIZE, size * BIG_HEART_MARGIN / SAMPLE_SIZE));
            } else {
                lockedCenterX = 0.5f;
                lockedCenterY = 0.5f;
                lockedSize = DEFAULT_BIG_HEART_SIZE;
            }
        }

        /**
         * The photo is a child of the Shorts player and not of the view with the heart, which lays its children out.
         */
        private ImageView getOverlay(View heart) {
            ImageView overlay = bigHeartOverlay;
            if (overlay == null || overlay.getParent() != root) {
                overlay = new ImageView(root.getContext());
                overlay.setScaleType(ImageView.ScaleType.FIT_CENTER);
                overlay.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                overlay.setElevation(BIG_HEART_ELEVATION);
                root.addView(overlay, new ViewGroup.LayoutParams(heart.getWidth(), heart.getHeight()));
                bigHeartOverlay = overlay;
                lastBigBitmap = null;
            }
            return overlay;
        }

        private void collectTapFeedbackViews(View view) {
            final int id = view.getId();
            if (containsId(bigHeartIds, id)) {
                bigHeartTargets.add(view);
            } else if (containsId(bigHeartContainerIds, id)) {
                genericTapTargets.add(view);
            }
            if (view instanceof ViewGroup group) {
                for (int i = 0, count = group.getChildCount(); i < count; i++) {
                    collectTapFeedbackViews(group.getChildAt(i));
                }
            }
        }

        private static boolean isShown(View view) {
            return view.isAttachedToWindow() && view.getWidth() > 0 && view.getHeight() > 0
                    && getShownAlpha(view, null) > MIN_VISIBLE_ALPHA;
        }

        /**
         * @param ancestor The ancestor whose alpha is left out, with the ones above it, or null.
         * @return The alpha the view is shown with, or 0 if it is not shown.
         */
        private static float getShownAlpha(View view, @Nullable View ancestor) {
            float alpha = 1;
            for (View current = view; current != null && current != ancestor; current = ViewParents.parentOf(current)) {
                if (current.getVisibility() != View.VISIBLE) return 0;
                alpha *= current.getAlpha();
            }
            return alpha;
        }

        @Override
        public void onGlobalLayout() {
            layoutChanged = true;
        }

        @Override
        public boolean onPreDraw() {
            try {
                updateBigHeart();
            } catch (Exception ex) {
                Logger.printException(() -> "onPreDraw failure", ex);
            }
            return true;
        }
    }

    private static boolean containsId(int[] ids, int id) {
        for (int value : ids) {
            if (value == id) return true;
        }
        return false;
    }

    /**
     * @return The first shown image that is or is inside the view, or null.
     */
    @Nullable
    private static View findShownImage(View view) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (view instanceof ImageView) return view;
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View found = findShownImage(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    /**
     * The red pixels of a sample: how many, their bounds, and the sum of their places.
     */
    private static final class RedPixels {
        int count;
        int left = SAMPLE_SIZE;
        int top = SAMPLE_SIZE;
        int right = -1;
        int bottom = -1;
        int sumX;
        int sumY;
    }

    /**
     * Finds the red heart in a view, or in its image if the view does not draw it yet.
     */
    private static RedPixels sampleRed(View view) {
        SAMPLE_BITMAP.eraseColor(Color.TRANSPARENT);
        final int saveCount = SAMPLE_CANVAS.save();
        SAMPLE_CANVAS.scale(SAMPLE_SIZE / (float) view.getWidth(), SAMPLE_SIZE / (float) view.getHeight());
        view.draw(SAMPLE_CANVAS);
        SAMPLE_CANVAS.restoreToCount(saveCount);
        RedPixels red = findRedPixels();

        Drawable image = view instanceof ImageView imageView ? imageView.getDrawable() : null;
        if (red.count < MIN_RED_HEART_PIXELS && image != null) {
            SAMPLE_BITMAP.eraseColor(Color.TRANSPARENT);
            Rect bounds = image.copyBounds();
            image.setBounds(0, 0, SAMPLE_SIZE, SAMPLE_SIZE);
            image.draw(SAMPLE_CANVAS);
            image.setBounds(bounds);
            RedPixels imageRed = findRedPixels();
            if (imageRed.count > red.count) return imageRed;
        }
        return red;
    }

    private static RedPixels findRedPixels() {
        SAMPLE_BITMAP.getPixels(SAMPLE_PIXELS, 0, SAMPLE_SIZE, 0, 0, SAMPLE_SIZE, SAMPLE_SIZE);
        RedPixels red = new RedPixels();
        for (int y = 0; y < SAMPLE_SIZE; y++) {
            for (int x = 0; x < SAMPLE_SIZE; x++) {
                if (isHeartRed(SAMPLE_PIXELS[y * SAMPLE_SIZE + x])) {
                    red.count++;
                    red.sumX += x;
                    red.sumY += y;
                    red.left = Math.min(red.left, x);
                    red.top = Math.min(red.top, y);
                    red.right = Math.max(red.right, x);
                    red.bottom = Math.max(red.bottom, y);
                }
            }
        }
        return red;
    }

    /**
     * @return If the color is one of the reds and pinks of the liked hearts, such as #FF0033, #FF2D55 and #E62117.
     */
    private static boolean isHeartRed(int color) {
        final int red = Color.red(color);
        return Color.alpha(color) >= 100 && red > 155
                && red - Color.green(color) > 65 && red - Color.blue(color) > 40;
    }
}
