/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6323
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.music.patches.animatedartwork.AnimatedArtworkPatch;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.ParentClipping;
import app.morphe.extension.music.shared.PlayerPage;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;

/**
 * Shows the artwork of a song edge to edge at the top of the player, fading into the player
 * background. Music videos are not changed.
 */
@SuppressWarnings("unused")
public final class AppleMusicPlayerPatch {

    private static final long HANDOFF_FADE_MS = 300;

    /**
     * Player artwork that is currently replaced.
     */
    private static WeakReference<ImageView> replacedArtwork = new WeakReference<>(null);

    /**
     * Injection point.
     *
     * @param thumbnail Artwork of the player.
     */
    public static void setPlayerThumbnail(ImageView thumbnail) {
        if (!Settings.APPLE_MUSIC_PLAYER.get()) return;

        try {
            // Called while the player is constructed. Wait until the artwork has a parent.
            Controller controller = new Controller(thumbnail);
            thumbnail.addOnAttachStateChangeListener(controller);
            if (thumbnail.isAttachedToWindow()) {
                controller.onViewAttachedToWindow(thumbnail);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setPlayerThumbnail failure", ex);
        }
    }

    /**
     * Player artwork of the player whose track is swiped.
     */
    private static WeakReference<ImageView> swipingArtwork = new WeakReference<>(null);

    /**
     * @return If the track is swiped, and Canvas must not cover the swiped artwork.
     */
    public static boolean isSwiping(ImageView thumbnail) {
        return swipingArtwork.get() == thumbnail;
    }

    /**
     * @return If the player artwork must stay hidden.
     */
    public static boolean hidesArtwork(ImageView thumbnail) {
        return replacedArtwork.get() == thumbnail;
    }

    /**
     * Keeps the artwork view in step with the player artwork.
     */
    private static final class Controller
            implements View.OnAttachStateChangeListener, ViewTreeObserver.OnPreDrawListener {

        /**
         * Song artwork is square. Video thumbnails are 4:3 or 16:9.
         */
        private static final float SQUARE_TOLERANCE = 0.03f;
        /**
         * How long the swiped artwork stays while the player artwork comes back.
         */
        private static final long SWIPE_SETTLE_MS = 600;
        private static final int PLAYER_VIEW_PAGER_ID =
                ResourceUtils.getIdentifier(ResourceType.ID, "player_view_pager");
        /**
         * How deep views drawn over the artwork are searched.
         */
        private static final int MAX_OVERLAY_DEPTH = 5;

        /**
         * How much the bounds of a view may differ from the artwork to count as the same.
         */
        private static final float BOUNDS_TOLERANCE = 0.15f;

        private final ImageView thumbnail;
        private final Map<View, Float> hiddenAlphas = new IdentityHashMap<>();
        private final Map<View, Drawable> hiddenBackgrounds = new IdentityHashMap<>();
        private final Map<View, Drawable> hiddenForegrounds = new IdentityHashMap<>();

        // Reused for each frame.
        private final int[] pageLocation = new int[2];
        private final int[] parentLocation = new int[2];
        private final int[] thumbnailLocation = new int[2];
        private final int[] viewLocation = new int[2];

        @Nullable
        private ArtworkView artworkView;
        @Nullable
        private ViewGroup playerPage;
        @Nullable
        private View miniplayer;

        @Nullable
        private Drawable shownDrawable;
        @Nullable
        private Bitmap shownBitmap;
        private boolean active;

        @Nullable
        private ArtworkView swipeView;
        private final List<ImageView> pagerImages = new ArrayList<>();
        private final List<ImageView> hiddenPagerImages = new ArrayList<>();
        private final List<Bitmap> swipeBitmaps = new ArrayList<>();
        private final List<Float> swipeOffsets = new ArrayList<>();
        private long lastSwipeTime;
        private long artworkShownTime;
        private boolean statusBarHidden;
        private int originalSystemUiVisibility;
        private long thumbnailHiddenTime;
        private boolean addPending;
        private boolean videoPending;
        @Nullable
        private View video;
        @Nullable
        private File videoFile;

        Controller(ImageView thumbnail) {
            this.thumbnail = thumbnail;
        }

        @Override
        public void onViewAttachedToWindow(@NonNull View view) {
            ViewTreeObserver observer = thumbnail.getViewTreeObserver();
            observer.removeOnPreDrawListener(this);
            observer.addOnPreDrawListener(this);
        }

        @Override
        public void onViewDetachedFromWindow(@NonNull View view) {
            thumbnail.getViewTreeObserver().removeOnPreDrawListener(this);
            deactivate();
            setStatusBarHidden(false);
        }

        @Override
        public boolean onPreDraw() {
            try {
                update();
                updateStatusBar();
            } catch (Exception ex) {
                Logger.printException(() -> "onPreDraw failure", ex);
            }
            return true;
        }

        private void update() {
            if (!findPlayerPage() || !isFullPlayerShown()) {
                endSwipe();
                deactivate();
                return;
            }

            // While the track is swiped, the app shows its pager instead of the artwork.
            if (updateSwipe()) return;
            endSwipe();

            // The player hides the artwork while it shows a video.
            if (!thumbnail.isShown()) {
                deactivate();
                return;
            }

            // Canvas and video shots take over once they are on screen. Until then
            // this artwork stays, so the player artwork never shows in between.
            if (AnimatedArtworkPatch.isPlayerBackgroundShown()) {
                handOff();
                // The pages of the app must not show when a swipe starts.
                hidePagerImages();
                return;
            }

            Bitmap bitmap = getSquareArtwork();
            if (bitmap == null) {
                deactivate();
                return;
            }

            if (thumbnail.getWidth() == 0 || thumbnail.getHeight() == 0) return;

            ViewGroup parent = (ViewGroup) thumbnail.getParent();
            ArtworkView view = artworkView;
            if (view == null) {
                view = new ArtworkView(thumbnail.getContext());
                artworkView = view;
            }
            if (view.getParent() != parent) {
                addArtworkView(view, parent);
                return;
            }
            if (view.getVisibility() != View.VISIBLE) view.setVisibility(View.VISIBLE);
            // Keep the player artwork until the new view is laid out.
            if (!view.isLaidOut()) return;

            ViewGroup page = playerPage;
            page.getLocationInWindow(pageLocation);
            parent.getLocationInWindow(parentLocation);
            thumbnail.getLocationInWindow(thumbnailLocation);

            // Also cover the status bar if the page starts just below it.
            int top = pageLocation[1];
            if (top > 0 && top <= statusBarHeight(page)) top = 0;

            final int width = page.getWidth();
            final int height = artworkHeight(width, top);

            final float x = pageLocation[0] - parentLocation[0] - view.getLeft();
            final float y = top - parentLocation[1] - view.getTop();
            if (view.getTranslationX() != x) view.setTranslationX(x);
            if (view.getTranslationY() != y) view.setTranslationY(y);
            view.animate().cancel();
            if (view.getAlpha() != thumbnail.getAlpha()) view.setAlpha(thumbnail.getAlpha());
            // Animated album artwork is center cropped, so the still artwork under it
            // must be cropped the same way. Otherwise the artwork is stretched in height.
            view.setArtwork(bitmap, width, height,
                    AnimatedArtworkPatch.currentSquareArtworkFile() != null);
            updateVideo(view, width, height);
            hidePagerImages();
            addSwipeView();

            // The artwork is drawn outside the bounds of its parents.
            ParentClipping.disable(this, thumbnail, null);
            hideViewsBehind(view);
            clearViewsAbove();
            if (thumbnail.getImageAlpha() != 0) thumbnail.setImageAlpha(0);
            if (replacedArtwork.get() != thumbnail) replacedArtwork = new WeakReference<>(thumbnail);
            active = true;
        }

        /**
         * Draws the pages of the track pager edge to edge, so they follow the finger.
         *
         * @return If the track is swiped, or the player artwork is not yet back after a swipe.
         */
        private boolean updateSwipe() {
            ViewGroup page = playerPage;
            if (!(page.findViewById(PLAYER_VIEW_PAGER_ID) instanceof ViewGroup pager)
                    || !pager.isShown() || pager.getWidth() == 0
                    || !(pager.getParent() instanceof ViewGroup parent)) {
                return false;
            }

            pagerImages.clear();
            findPagerImages(pager, pager.getWidth() / 2);

            pager.getLocationInWindow(parentLocation);
            final float pagerCenter = parentLocation[0] + pager.getWidth() / 2f;
            final int width = page.getWidth();

            swipeBitmaps.clear();
            swipeOffsets.clear();
            boolean moved = false;
            for (ImageView image : pagerImages) {
                image.getLocationInWindow(viewLocation);
                final float offset = viewLocation[0] + image.getWidth() / 2f - pagerCenter;
                // Pages next to the screen.
                if (Math.abs(offset) >= pager.getWidth() * 0.99f) continue;

                Drawable drawable = image.getDrawable();
                if (!(drawable instanceof BitmapDrawable || drawable instanceof LayerDrawable)) continue;
                Bitmap bitmap = getSquareBitmap(drawable);
                if (bitmap == null) continue;

                moved |= Math.abs(offset) > 1;
                swipeBitmaps.add(bitmap);
                swipeOffsets.add(offset * width / pager.getWidth());
            }

            final long now = SystemClock.uptimeMillis();
            // A finger on the artwork hides it before the pages move.
            if (thumbnail.isShown()) {
                thumbnailHiddenTime = 0;
            } else if (thumbnailHiddenTime == 0 && (active || isSwipeShown()
                    || AnimatedArtworkPatch.isPlayerBackgroundShown())) {
                thumbnailHiddenTime = now;
            }
            final boolean justHidden = thumbnailHiddenTime != 0
                    && now - thumbnailHiddenTime < SWIPE_SETTLE_MS;
            if (moved) {
                lastSwipeTime = now;
            } else if ((thumbnail.isShown() && getSquareArtwork() != null)
                    || (!justHidden && now - lastSwipeTime > SWIPE_SETTLE_MS)) {
                return false;
            } else {
                // Check again, even if nothing else is redrawn.
                page.postInvalidateDelayed(SWIPE_SETTLE_MS);
            }
            if (swipeBitmaps.isEmpty()) return false;

            ArtworkView view = swipeView;
            if (view == null || view.getParent() != parent) {
                addSwipeView();
                return false;
            }

            // Restore the normal artwork state before the pager is shown.
            deactivate();

            page.getLocationInWindow(pageLocation);
            parent.getLocationInWindow(parentLocation);
            int top = pageLocation[1];
            if (top > 0 && top <= statusBarHeight(page)) top = 0;
            view.setTranslationX(pageLocation[0] - parentLocation[0] - view.getLeft());
            view.setTranslationY(top - parentLocation[1] - view.getTop());
            view.setVisibility(View.VISIBLE);
            view.setPages(swipeBitmaps, swipeOffsets, width, artworkHeight(width, top));
            swipingArtwork = new WeakReference<>(thumbnail);
            ParentClipping.disable(view, pager, null);
            clearViewsAbove();

            hidePagerImages();
            if (thumbnail.getImageAlpha() != 0) thumbnail.setImageAlpha(0);
            replacedArtwork = new WeakReference<>(thumbnail);
            return true;
        }

        /**
         * @param top Window position of the top of the artwork.
         * @return Height that covers the player from the top to just above the track title.
         */
        private int artworkHeight(int width, int top) {
            thumbnail.getLocationInWindow(thumbnailLocation);
            final int bottom = thumbnailLocation[1] + thumbnail.getHeight() - top
                    + Math.round(width * 0.05f);
            return Math.max(width, Math.min(Math.round(width * 1.3f), bottom));
        }

        private boolean isSwipeShown() {
            return swipeView != null && swipeView.getVisibility() == View.VISIBLE;
        }

        /**
         * Adds the view for swiping ahead of time, so the first swipe has it.
         */
        private void addSwipeView() {
            if (!(playerPage.findViewById(PLAYER_VIEW_PAGER_ID) instanceof ViewGroup pager)
                    || !(pager.getParent() instanceof ViewGroup parent)) {
                return;
            }
            ArtworkView view = swipeView;
            if (view != null && view.getParent() == parent) return;

            ArtworkView added = new ArtworkView(thumbnail.getContext());
            added.setVisibility(View.INVISIBLE);
            swipeView = added;
            // Views can't be added while the hierarchy is drawn.
            pager.post(() -> {
                if (added.getParent() == null) {
                    // The view draws outside its bounds, and must not change the layout.
                    parent.addView(added, parent.indexOfChild(pager) + 1,
                            new ViewGroup.LayoutParams(1, 1));
                }
            });
        }

        /**
         * The pages of the app would otherwise show for a moment when a swipe starts or ends.
         */
        private void hidePagerImages() {
            if (!(playerPage.findViewById(PLAYER_VIEW_PAGER_ID) instanceof ViewGroup pager)
                    || pager.getWidth() == 0) {
                return;
            }
            pagerImages.clear();
            findPagerImages(pager, pager.getWidth() / 2);
            for (ImageView image : pagerImages) {
                if (image.getImageAlpha() != 0) {
                    image.setImageAlpha(0);
                    hiddenPagerImages.add(image);
                }
            }
        }

        private void restorePagerImages() {
            for (ImageView image : hiddenPagerImages) {
                image.setImageAlpha(255);
            }
            hiddenPagerImages.clear();
        }

        private void findPagerImages(ViewGroup group, int minWidth) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View child = group.getChildAt(i);
                if (child.getVisibility() != View.VISIBLE) continue;
                if (child instanceof ImageView image) {
                    if (image.getWidth() >= minWidth) pagerImages.add(image);
                } else if (child instanceof ViewGroup childGroup) {
                    findPagerImages(childGroup, minWidth);
                }
            }
        }

        private void endSwipe() {
            ArtworkView view = swipeView;
            if (view == null || view.getVisibility() != View.VISIBLE) return;
            swipingArtwork.clear();

            view.setVisibility(View.INVISIBLE);
            ParentClipping.restore(view);
            restoreViewsBehind();
            restorePagerImages();
            clearReplacedArtwork();
            thumbnail.setImageAlpha(255);
        }

        /**
         * The double tap to seek overlay darkens a box where the player artwork was.
         * Only its dimming is removed. Touches and text are not changed.
         */
        private void clearViewsAbove() {
            View path = thumbnail;
            while (path != playerPage && path.getParent() instanceof ViewGroup group) {
                for (int i = group.indexOfChild(path) + 1, count = group.getChildCount(); i < count; i++) {
                    clearDimming(group.getChildAt(i), 0);
                }
                path = group;
            }
        }

        private void clearDimming(View view, int depth) {
            // Views added by patches, including the artwork itself, are kept.
            if (view.getVisibility() != View.VISIBLE
                    || view.getClass().getName().startsWith("app.morphe.")) {
                return;
            }

            final boolean matches = hasArtworkBounds(view);
            if (matches) {
                hideBackground(view);
                Drawable foreground = view.getForeground();
                if (foreground != null) {
                    hiddenForegrounds.put(view, foreground);
                    view.setForeground(null);
                }
            }

            if (view instanceof ViewGroup group) {
                if (depth >= MAX_OVERLAY_DEPTH) return;
                for (int i = 0, count = group.getChildCount(); i < count; i++) {
                    clearDimming(group.getChildAt(i), depth + 1);
                }
            } else if (matches && !(view instanceof TextView) && !(view instanceof ImageView)) {
                if (!hiddenAlphas.containsKey(view)) {
                    hiddenAlphas.put(view, view.getAlpha());
                    Logger.printDebug(() -> "Hiding view over the artwork: " + view);
                }
                if (view.getAlpha() != 0) view.setAlpha(0);
            }
        }

        /**
         * Hides the status bar as long as this player is shown.
         */
        private void updateStatusBar() {
            boolean hide = false;
            if (Settings.APPLE_MUSIC_PLAYER_HIDE_STATUS_BAR.isAvailable()
                    && Settings.APPLE_MUSIC_PLAYER_HIDE_STATUS_BAR.get()
                    && playerPage != null && playerPage.isAttachedToWindow()
                    && isFullPlayerShown()) {
                final long now = SystemClock.uptimeMillis();
                if (active || isSwipeShown() || AnimatedArtworkPatch.isPlayerBackgroundShown()) {
                    artworkShownTime = now;
                    hide = true;
                } else if (statusBarHidden && now - artworkShownTime < SWIPE_SETTLE_MS) {
                    // Don't flash the status bar while the next song loads.
                    hide = true;
                    playerPage.postInvalidateDelayed(SWIPE_SETTLE_MS);
                }
            }
            setStatusBarHidden(hide);
        }

        @SuppressWarnings("deprecation")
        private void setStatusBarHidden(boolean hidden) {
            if (!hidden && !statusBarHidden) return;
            Activity activity = Utils.getActivity();
            if (activity == null) return;
            View decorView = activity.getWindow().getDecorView();

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowInsetsController controller = decorView.getWindowInsetsController();
                if (controller == null) return;
                if (hidden) {
                    // The app can show the status bar again, such as after a dialog.
                    WindowInsets insets = decorView.getRootWindowInsets();
                    if (statusBarHidden && insets != null
                            && !insets.isVisible(WindowInsets.Type.statusBars())) {
                        return;
                    }
                    controller.setSystemBarsBehavior(
                            WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                    controller.hide(WindowInsets.Type.statusBars());
                } else {
                    controller.show(WindowInsets.Type.statusBars());
                }
            } else if (hidden) {
                final int visibility = decorView.getSystemUiVisibility();
                if (!statusBarHidden) originalSystemUiVisibility = visibility;
                if ((visibility & View.SYSTEM_UI_FLAG_FULLSCREEN) == 0) {
                    decorView.setSystemUiVisibility(visibility
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
                }
            } else {
                decorView.setSystemUiVisibility(originalSystemUiVisibility);
            }
            statusBarHidden = hidden;
        }

        /**
         * Plays the animated album artwork of Apple Music in place of the still artwork.
         * The still artwork shows until the first video frame.
         */
        private void updateVideo(ArtworkView container, int width, int height) {
            File file = AnimatedArtworkPatch.currentSquareArtworkFile();
            View current = video;
            if (current != null && (file == null || !file.equals(videoFile)
                    || current.getParent() != container)) {
                removeVideo();
                current = null;
            }
            if (current != null) {
                ViewGroup.LayoutParams params = current.getLayoutParams();
                if (params.width != width || params.height != height) {
                    params.width = width;
                    params.height = height;
                    current.setLayoutParams(params);
                }
                return;
            }
            if (file == null || videoPending) return;

            videoPending = true;
            // Views can't be added while the hierarchy is drawn.
            thumbnail.post(() -> {
                videoPending = false;
                if (!active || video != null
                        || !file.equals(AnimatedArtworkPatch.currentSquareArtworkFile())) {
                    return;
                }
                videoFile = file;
                video = AnimatedArtworkPatch.attachSquareArtwork(
                        thumbnail, container, file, width, height);
            });
        }

        private void removeVideo() {
            View current = video;
            if (current == null) return;
            video = null;
            videoFile = null;
            // Removal is posted for the same reason as adding.
            current.setVisibility(View.GONE);
            thumbnail.post(() -> AnimatedArtworkPatch.detachAnimatedArtwork(current));
        }

        /**
         * A player that is closed can be deactivated after a new player replaced its artwork.
         */
        private void clearReplacedArtwork() {
            if (replacedArtwork.get() == thumbnail) replacedArtwork.clear();
        }

        /**
         * Cross fades to the player background video, which is below this artwork.
         */
        private void handOff() {
            if (!active) return;
            active = false;
            clearReplacedArtwork();

            removeVideo();
            restoreViewsBehind();
            restorePagerImages();
            thumbnail.setImageAlpha(0);
            ArtworkView view = artworkView;
            if (view == null) {
                ParentClipping.restore(this);
                return;
            }
            // The background video keeps the clipping it needs turned off.
            view.animate().alpha(0).setDuration(HANDOFF_FADE_MS).withEndAction(() -> {
                view.setVisibility(View.GONE);
                ParentClipping.restore(this);
            });
        }

        /**
         * The app keeps a black box with the bounds of the player artwork behind it,
         * which shows through the faded edge of the new artwork.
         */
        private void hideViewsBehind(View artwork) {
            hideBackground(thumbnail);
            Drawable foreground = thumbnail.getForeground();
            if (foreground != null) {
                hiddenForegrounds.put(thumbnail, foreground);
                thumbnail.setForeground(null);
            }

            View path = thumbnail;
            while (path != playerPage && path.getParent() instanceof ViewGroup group) {
                // Only views drawn before the artwork, which are behind it.
                for (int i = 0, end = group.indexOfChild(path); i < end; i++) {
                    View child = group.getChildAt(i);
                    if (child == artwork || !hasArtworkBounds(child)) continue;
                    if (!hiddenAlphas.containsKey(child)) {
                        hiddenAlphas.put(child, child.getAlpha());
                        Logger.printDebug(() -> "Hiding view behind the artwork: " + child);
                    }
                    if (child.getAlpha() != 0) child.setAlpha(0);
                }
                // A parent can't be made transparent, so only its background is removed.
                if (group != playerPage && hasArtworkBounds(group)) hideBackground(group);
                path = group;
            }
        }

        private void hideBackground(View view) {
            Drawable background = view.getBackground();
            if (background == null) return;
            hiddenBackgrounds.put(view, background);
            view.setBackground(null);
        }

        /**
         * @return If the view is about as large as the player artwork and at the same place.
         * Larger views, such as the player background, are kept.
         */
        private boolean hasArtworkBounds(View view) {
            view.getLocationInWindow(viewLocation);
            thumbnail.getLocationInWindow(thumbnailLocation);
            final int width = thumbnail.getWidth();
            final int height = thumbnail.getHeight();
            final float toleranceX = width * BOUNDS_TOLERANCE;
            final float toleranceY = height * BOUNDS_TOLERANCE;

            return Math.abs(view.getWidth() - width) <= toleranceX
                    && Math.abs(view.getHeight() - height) <= toleranceY
                    && Math.abs(viewLocation[0] - thumbnailLocation[0]) <= toleranceX
                    && Math.abs(viewLocation[1] - thumbnailLocation[1]) <= toleranceY;
        }

        private void restoreViewsBehind() {
            for (Map.Entry<View, Float> entry : hiddenAlphas.entrySet()) {
                entry.getKey().setAlpha(entry.getValue());
            }
            for (Map.Entry<View, Drawable> entry : hiddenBackgrounds.entrySet()) {
                entry.getKey().setBackground(entry.getValue());
            }
            for (Map.Entry<View, Drawable> entry : hiddenForegrounds.entrySet()) {
                entry.getKey().setForeground(entry.getValue());
            }
            hiddenAlphas.clear();
            hiddenBackgrounds.clear();
            hiddenForegrounds.clear();
        }

        private void addArtworkView(ArtworkView view, ViewGroup parent) {
            if (addPending) return;
            addPending = true;
            // Views can't be added while the hierarchy is drawn.
            thumbnail.post(() -> {
                addPending = false;
                if (thumbnail.getParent() != parent) return;
                if (view.getParent() instanceof ViewGroup oldParent) {
                    oldParent.removeView(view);
                }
                parent.addView(view, parent.indexOfChild(thumbnail) + 1,
                        new ViewGroup.LayoutParams(thumbnail.getWidth(), thumbnail.getHeight()));
            });
        }

        private void deactivate() {
            restorePagerImages();
            if (!active) return;
            active = false;
            clearReplacedArtwork();

            removeVideo();
            if (artworkView != null) {
                artworkView.animate().cancel();
                artworkView.setVisibility(View.INVISIBLE);
            }
            ParentClipping.restore(this);
            restoreViewsBehind();
            thumbnail.setImageAlpha(255);
        }

        private boolean findPlayerPage() {
            if (playerPage != null && playerPage.isAttachedToWindow()) return true;

            playerPage = PlayerPage.find(thumbnail);
            if (playerPage == null) return false;
            miniplayer = PlayerPage.findMiniplayer(playerPage);
            return true;
        }

        /**
         * @return If the full player is shown in portrait.
         */
        private boolean isFullPlayerShown() {
            ViewGroup page = playerPage;
            return page != null && PlayerPage.isFullPlayerShown(page, miniplayer)
                    && page.getHeight() > page.getWidth();
        }

        /**
         * @return The player artwork if it is square, which means it is song artwork.
         */
        @Nullable
        private Bitmap getSquareArtwork() {
            Drawable drawable = thumbnail.getDrawable();
            return drawable == null ? null : getSquareBitmap(drawable);
        }

        @Nullable
        private Bitmap getSquareBitmap(Drawable drawable) {
            final int width = drawable.getIntrinsicWidth();
            final int height = drawable.getIntrinsicHeight();
            if (width <= 1 || height <= 1
                    || Math.abs((float) width / height - 1) > SQUARE_TOLERANCE) {
                return null;
            }

            // While the artwork fades in, the new artwork is the top layer.
            if (drawable instanceof LayerDrawable layers && layers.getNumberOfLayers() > 0
                    && layers.getDrawable(layers.getNumberOfLayers() - 1) instanceof BitmapDrawable top) {
                return top.getBitmap();
            }
            if (drawable instanceof BitmapDrawable bitmapDrawable) {
                return bitmapDrawable.getBitmap();
            }

            if (drawable != shownDrawable) {
                shownDrawable = drawable;
                shownBitmap = null;
                Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                Rect bounds = drawable.copyBounds();
                final int alpha = thumbnail.getImageAlpha();
                thumbnail.setImageAlpha(255);
                drawable.setBounds(0, 0, width, height);
                drawable.draw(new Canvas(bitmap));
                drawable.setBounds(bounds);
                thumbnail.setImageAlpha(alpha);
                shownBitmap = bitmap;
            }
            return shownBitmap;
        }

        @SuppressWarnings("deprecation")
        private static int statusBarHeight(View view) {
            WindowInsets insets = view.getRootWindowInsets();
            if (insets == null) return 0;
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                    ? insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top
                    : insets.getSystemWindowInsetTop();
        }

    }

    /**
     * Draws the artwork beyond its own bounds, so the layout of the player is not changed.
     */
    @SuppressLint("ViewConstructor")
    private static final class ArtworkView extends FrameLayout {
        private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint fadePaint = new Paint();
        private final Paint scrimPaint = new Paint();
        private boolean crop;
        private final Rect source = new Rect();
        private final RectF target = new RectF();

        private final List<Bitmap> artworks = new ArrayList<>(2);
        private final List<Float> offsets = new ArrayList<>(2);
        private int artworkWidth;
        private int artworkHeight;

        ArtworkView(Context context) {
            super(context);
            fadePaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            setWillNotDraw(false);
            setClipChildren(false);
            setClipToPadding(false);
        }

        void setArtwork(Bitmap bitmap, int width, int height, boolean cropped) {
            if (crop != cropped) {
                crop = cropped;
                invalidate();
            }
            if (artworks.size() == 1 && artworks.get(0) == bitmap && offsets.get(0) == 0
                    && width == artworkWidth && height == artworkHeight) {
                return;
            }
            artworks.clear();
            offsets.clear();
            artworks.add(bitmap);
            offsets.add(0f);
            setSize(width, height);
        }

        /**
         * @param pageOffsets Horizontal position of each square artwork.
         */
        void setPages(List<Bitmap> bitmaps, List<Float> pageOffsets, int width, int height) {
            if (crop) {
                crop = false;
                invalidate();
            }
            if (bitmaps.equals(artworks) && pageOffsets.equals(offsets)
                    && width == artworkWidth && height == artworkHeight) return;
            artworks.clear();
            offsets.clear();
            artworks.addAll(bitmaps);
            offsets.addAll(pageOffsets);
            setSize(width, height);
        }

        private void setSize(int width, int height) {
            if (width != artworkWidth || height != artworkHeight) {
                // Only the lower part fades, so the artwork stays visible.
                fadePaint.setShader(new LinearGradient(0, 0, 0, height,
                        new int[]{0xFF000000, 0xFF000000, 0xCC000000, 0x66000000, 0},
                        new float[]{0f, 0.74f, 0.84f, 0.92f, 1f},
                        Shader.TileMode.CLAMP));
                // Keeps the status bar and the top buttons readable.
                scrimPaint.setShader(new LinearGradient(0, 0, 0, height * 0.16f,
                        0x66000000, Color.TRANSPARENT, Shader.TileMode.CLAMP));
            }
            artworkWidth = width;
            artworkHeight = height;
            invalidate();
        }

        private void drawPage(Canvas canvas, Bitmap bitmap, float offset) {
            int inset = 0;
            if (crop) {
                // Center crop.
                final float cropWidth = (float) bitmap.getHeight() * artworkWidth / artworkHeight;
                inset = Math.max(0, Math.round((bitmap.getWidth() - cropWidth) / 2));
            }
            source.set(inset, 0, bitmap.getWidth() - inset, bitmap.getHeight());
            target.set(offset, 0, offset + artworkWidth, artworkHeight);
            canvas.drawBitmap(bitmap, source, target, bitmapPaint);
        }

        /**
         * Without this a partly transparent view is clipped to its bounds.
         */
        @Override
        public boolean hasOverlappingRendering() {
            return false;
        }

        @Override
        protected void dispatchDraw(@NonNull Canvas canvas) {
            if (artworks.isEmpty()) return;

            // Fading to transparent blends with any background color of the player.
            target.set(0, 0, artworkWidth, artworkHeight);
            final int layer = canvas.saveLayer(target, null);
            for (int i = 0, count = artworks.size(); i < count; i++) {
                Bitmap bitmap = artworks.get(i);
                if (bitmap.isRecycled()) continue;
                final float offset = offsets.get(i);
                drawPage(canvas, bitmap, offset);
            }
            target.set(0, 0, artworkWidth, artworkHeight);
            // The animated artwork, so it fades out like the still artwork.
            super.dispatchDraw(canvas);
            canvas.drawRect(target, scrimPaint);
            canvas.drawRect(target, fadePaint);
            canvas.restoreToCount(layer);
        }
    }
}
