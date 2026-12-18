/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6323
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.annotation.SuppressLint;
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
     * Player artwork of the player whose track is swiped.
     */
    private static WeakReference<ImageView> swipingArtwork = new WeakReference<>(null);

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
         * Limit of the artwork height, as a multiple of the player width.
         */
        private static final float MAX_HEIGHT_RATIO = 1.3f;
        /**
         * How far the faded edge reaches below the original artwork.
         */
        private static final float OVERLAP_RATIO = 0.20f;
        /**
         * How long the swiped artwork stays while the player artwork comes back.
         */
        private static final long SWIPE_SETTLE_MS = 600;
        /**
         * Pages at least this far from the center, as a part of the pager width, are off screen.
         */
        private static final float OFF_SCREEN_PAGE_RATIO = 0.99f;
        /**
         * Smallest page offset in pixels that counts as a swipe.
         */
        private static final float MIN_SWIPE_OFFSET = 1;
        /**
         * Alpha of the player artwork once it has fully faded back in after a swipe.
         */
        private static final float SHOWN_ALPHA = 0.99f;
        private static final int OPAQUE = 255;
        /**
         * A page with at least this much alpha is seen by the user.
         */
        private static final float MOSTLY_OPAQUE_ALPHA = 0.5f;
        private static final int MINIPLAYER_THUMBNAILS_ID =
                ResourceUtils.getIdentifier(ResourceType.ID, "swipeable_mini_player_thumbnail_container");
        private static final int PLAYER_VIEW_PAGER_ID =
                ResourceUtils.getIdentifier(ResourceType.ID, "player_view_pager");
        /**
         * How deep views drawn over the artwork are searched.
         */
        private static final int MAX_OVERLAY_DEPTH = 5;
        private static final String PATCH_VIEW_PREFIX = "app.morphe.";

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
        private ViewGroup pager;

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
        }

        @Override
        public boolean onPreDraw() {
            try {
                update();
            } catch (Exception ex) {
                Logger.printException(() -> "onPreDraw failure", ex);
            }
            return true;
        }

        private void update() {
            if (!findPlayerPage() || !isFullPlayerShown()) {
                logState("Full player is not shown");
                endSwipe();
                deactivate();
                return;
            }

            // While the track is swiped, the app shows its pager instead of the artwork.
            if (updateSwipe()) return;
            endSwipe();

            // The player hides the artwork while it shows a video.
            if (!thumbnail.isShown()) {
                logState("Player artwork is not shown");
                deactivate();
                return;
            }

            // Canvas and video shots take over once they are on screen. Until then
            // this artwork stays, so the player artwork never shows in between.
            if (AnimatedArtworkPatch.isPlayerBackgroundShown()) {
                handOff();
                // The pages of the app must not show when a swipe starts.
                hidePagerImages(playerPage);
                return;
            }

            Bitmap bitmap = getSquareArtwork();
            if (bitmap == null) {
                logState("Player artwork is not square");
                deactivate();
                return;
            }
            logState("Showing the player artwork");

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

            final int top = placeAtPageTop(view, parent);
            final int width = playerPage.getWidth();
            final int height = artworkHeight(width, top);

            view.animate().cancel();
            if (view.getAlpha() != thumbnail.getAlpha()) view.setAlpha(thumbnail.getAlpha());
            // The animated album artwork is stretched in the same way as the still artwork.
            view.setArtwork(bitmap, width, height);
            updateVideo(view, width, height);
            hidePagerImages(playerPage);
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
            ViewGroup pager = findPager();
            if (pager == null || !pager.isShown() || pager.getWidth() == 0
                    || !(pager.getParent() instanceof ViewGroup parent)) {
                return false;
            }

            final int pagerWidth = pager.getWidth();
            pagerImages.clear();
            findPagerImages(pager, pagerWidth / 2);

            pager.getLocationInWindow(parentLocation);
            final float pagerCenter = parentLocation[0] + pagerWidth / 2f;
            final int width = playerPage.getWidth();

            swipeBitmaps.clear();
            swipeOffsets.clear();
            boolean moved = false;
            // A page is centered and shown while the player is at rest.
            boolean centeredPageShown = false;
            for (ImageView image : pagerImages) {
                image.getLocationInWindow(viewLocation);
                final float offset = viewLocation[0] + image.getWidth() / 2f - pagerCenter;
                if (Math.abs(offset) >= pagerWidth * OFF_SCREEN_PAGE_RATIO) continue;

                Drawable drawable = image.getDrawable();
                if (drawable == null || !isSquare(drawable)) continue;
                Bitmap bitmap = getBitmap(drawable);
                if (bitmap == null) continue;

                moved |= Math.abs(offset) > MIN_SWIPE_OFFSET;
                centeredPageShown |= Math.abs(offset) <= MIN_SWIPE_OFFSET
                        && isMostlyOpaque(image, pager);
                swipeBitmaps.add(bitmap);
                swipeOffsets.add(offset * width / pagerWidth);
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
            } else if (thumbnail.isShown() && thumbnail.getAlpha() >= SHOWN_ALPHA
                    && getSquareArtwork() != null) {
                return false;
            } else if (centeredPageShown && (!thumbnail.isShown() || getSquareArtwork() == null)) {
                // After the player is opened from the miniplayer, the app shows the song in its
                // pager and not in the player artwork. The pager is drawn in the same way.
                logState("Using the page of the pager as the artwork");
            } else if (!justHidden && now - lastSwipeTime > SWIPE_SETTLE_MS) {
                return false;
            } else {
                // Check again, even if nothing else is redrawn.
                playerPage.postInvalidateDelayed(SWIPE_SETTLE_MS);
            }
            if (swipeBitmaps.isEmpty()) return false;

            ArtworkView view = swipeView;
            if (view == null || view.getParent() != parent) {
                addSwipeView();
                return false;
            }

            // Restore the normal artwork state before the pager is shown.
            deactivate();

            final int top = placeAtPageTop(view, parent);
            view.setVisibility(View.VISIBLE);
            view.setPages(swipeBitmaps, swipeOffsets, width, artworkHeight(width, top));
            swipingArtwork = new WeakReference<>(thumbnail);
            ParentClipping.disable(view, pager, null);
            // The black box behind the artwork must not show while swiping.
            hideViewsBehind(view);
            clearViewsAbove();

            hidePagerImages(playerPage);
            if (thumbnail.getImageAlpha() != 0) thumbnail.setImageAlpha(0);
            replacedArtwork = new WeakReference<>(thumbnail);
            return true;
        }

        /**
         * Moves a view to the top left corner of the player page.
         *
         * @return Window position of the top of the artwork.
         */
        private int placeAtPageTop(View view, ViewGroup parent) {
            ViewGroup page = playerPage;
            page.getLocationInWindow(pageLocation);
            parent.getLocationInWindow(parentLocation);

            // Also cover the status bar if the page starts just below it.
            int top = pageLocation[1];
            if (top > 0 && top <= statusBarHeight(page)) top = 0;

            final float x = pageLocation[0] - parentLocation[0] - view.getLeft();
            final float y = top - parentLocation[1] - view.getTop();
            if (view.getTranslationX() != x) view.setTranslationX(x);
            if (view.getTranslationY() != y) view.setTranslationY(y);
            return top;
        }

        /**
         * @param top Window position of the top of the artwork.
         * @return Height that covers the player from the top to just above the track title.
         */
        private int artworkHeight(int width, int top) {
            thumbnail.getLocationInWindow(thumbnailLocation);
            final int bottom = thumbnailLocation[1] + thumbnail.getHeight() - top
                    + Math.round(width * OVERLAP_RATIO);
            return Math.max(width, Math.min(Math.round(width * MAX_HEIGHT_RATIO), bottom));
        }

        @Nullable
        private ViewGroup findPager() {
            if (pager == null || !pager.isAttachedToWindow()) {
                pager = playerPage.findViewById(PLAYER_VIEW_PAGER_ID) instanceof ViewGroup group
                        ? group
                        : null;
            }
            return pager;
        }

        private boolean isSwipeShown() {
            return swipeView != null && swipeView.getVisibility() == View.VISIBLE;
        }

        /**
         * Adds the view for swiping ahead of time, so the first swipe has it.
         */
        private void addSwipeView() {
            ViewGroup pager = findPager();
            if (pager == null || !(pager.getParent() instanceof ViewGroup parent)) return;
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
         * Hides every image of the app that has the size of the player artwork, such as the
         * pages of the track pager. They would show through the faded edge for a moment.
         */
        private void hidePagerImages(ViewGroup group) {
            final int width = thumbnail.getWidth();
            final int height = thumbnail.getHeight();
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View child = group.getChildAt(i);
                if (isPatchView(child) || isMiniplayerView(child)) continue;

                if (child instanceof ViewGroup childGroup) {
                    hidePagerImages(childGroup);
                } else if (child instanceof ImageView image && image.getImageAlpha() != 0
                        // A page can still be hidden, so its position is not checked.
                        && Math.abs(image.getWidth() - width) <= width * BOUNDS_TOLERANCE
                        && Math.abs(image.getHeight() - height) <= height * BOUNDS_TOLERANCE) {
                    image.setImageAlpha(0);
                    hiddenPagerImages.add(image);
                }
            }
        }

        /**
         * The glass miniplayer scales the player artwork down to the miniplayer, but the views
         * still report their large size, so they must not be taken for the artwork.
         */
        private boolean isMiniplayerView(View view) {
            return view == miniplayer || view.getId() == MINIPLAYER_THUMBNAILS_ID;
        }

        private void restorePagerImages() {
            for (ImageView image : hiddenPagerImages) {
                image.setImageAlpha(OPAQUE);
            }
            hiddenPagerImages.clear();
        }

        /**
         * @return If the view is visible, with the alpha of its parents up to the pager included.
         */
        private static boolean isMostlyOpaque(View view, ViewGroup pager) {
            float alpha = 1;
            for (View current = view; current != null; ) {
                if (current.getVisibility() != View.VISIBLE) return false;
                alpha *= current.getAlpha();
                if (current == pager || !(current.getParent() instanceof View parent)) break;
                current = parent;
            }
            return alpha >= MOSTLY_OPAQUE_ALPHA;
        }

        private String lastState = "";

        /**
         * Logs why the artwork is drawn the way it is, but only when that changes.
         */
        private void logState(String state) {
            if (state.equals(lastState)) return;
            lastState = state;
            Logger.printDebug(() -> "Apple Music player: " + state);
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

        /**
         * The images of the app stay hidden, as the artwork replaces them in the same frame.
         * {@link #deactivate()} restores them if it does not.
         */
        private void endSwipe() {
            ArtworkView view = swipeView;
            if (view == null || view.getVisibility() != View.VISIBLE) return;
            swipingArtwork.clear();

            view.setVisibility(View.INVISIBLE);
            ParentClipping.restore(view);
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
            if (view.getVisibility() != View.VISIBLE || isPatchView(view)) return;

            final boolean matches = hasArtworkBounds(view);
            if (matches) {
                hideBackground(view);
                hideForeground(view);
            }

            if (view instanceof ViewGroup group) {
                if (depth >= MAX_OVERLAY_DEPTH) return;
                for (int i = 0, count = group.getChildCount(); i < count; i++) {
                    clearDimming(group.getChildAt(i), depth + 1);
                }
            } else if (matches && !(view instanceof TextView) && !(view instanceof ImageView)) {
                hideView(view);
            }
        }

        /**
         * @return If the view was added by a patch, such as the artwork itself.
         */
        private static boolean isPatchView(View view) {
            return view.getClass().getName().startsWith(PATCH_VIEW_PREFIX);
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
            hideForeground(thumbnail);

            View path = thumbnail;
            while (path != playerPage && path.getParent() instanceof ViewGroup group) {
                // Only views drawn before the artwork, which are behind it.
                for (int i = 0, end = group.indexOfChild(path); i < end; i++) {
                    View child = group.getChildAt(i);
                    if (child != artwork && hasArtworkBounds(child)) hideView(child);
                }
                // A parent can't be made transparent, so only its background is removed.
                if (group != playerPage && hasArtworkBounds(group)) hideBackground(group);
                path = group;
            }
        }

        private void hideView(View view) {
            if (!hiddenAlphas.containsKey(view)) {
                hiddenAlphas.put(view, view.getAlpha());
                Logger.printDebug(() -> "Hiding view at the artwork: " + view);
            }
            if (view.getAlpha() != 0) view.setAlpha(0);
        }

        private void hideBackground(View view) {
            Drawable background = view.getBackground();
            if (background == null) return;
            hiddenBackgrounds.put(view, background);
            view.setBackground(null);
        }

        private void hideForeground(View view) {
            Drawable foreground = view.getForeground();
            if (foreground == null) return;
            hiddenForegrounds.put(view, foreground);
            view.setForeground(null);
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
            if (!active) {
                // Left hidden by the end of a swipe.
                restoreViewsBehind();
                if (replacedArtwork.get() == thumbnail) {
                    clearReplacedArtwork();
                    thumbnail.setImageAlpha(OPAQUE);
                }
                return;
            }
            active = false;
            clearReplacedArtwork();

            removeVideo();
            if (artworkView != null) {
                artworkView.animate().cancel();
                artworkView.setVisibility(View.INVISIBLE);
            }
            ParentClipping.restore(this);
            restoreViewsBehind();
            thumbnail.setImageAlpha(OPAQUE);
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
            if (drawable == null || !isSquare(drawable)) return null;

            Bitmap bitmap = getBitmap(drawable);
            if (bitmap != null) return bitmap;

            final int width = drawable.getIntrinsicWidth();
            final int height = drawable.getIntrinsicHeight();
            if (drawable != shownDrawable) {
                shownDrawable = drawable;
                shownBitmap = null;
                bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                Rect bounds = drawable.copyBounds();
                final int alpha = thumbnail.getImageAlpha();
                thumbnail.setImageAlpha(OPAQUE);
                drawable.setBounds(0, 0, width, height);
                drawable.draw(new Canvas(bitmap));
                drawable.setBounds(bounds);
                thumbnail.setImageAlpha(alpha);
                shownBitmap = bitmap;
            }
            return shownBitmap;
        }

        /**
         * @return If the drawable is square, which means it is song artwork.
         */
        private static boolean isSquare(Drawable drawable) {
            final int width = drawable.getIntrinsicWidth();
            final int height = drawable.getIntrinsicHeight();
            return width > 1 && height > 1
                    && Math.abs((float) width / height - 1) <= SQUARE_TOLERANCE;
        }

        /**
         * @return The bitmap shown by the drawable, or null if it is not a bitmap.
         */
        @Nullable
        private static Bitmap getBitmap(Drawable drawable) {
            // While the artwork fades in, the new artwork is the top layer.
            if (drawable instanceof LayerDrawable layers && layers.getNumberOfLayers() > 0
                    && layers.getDrawable(layers.getNumberOfLayers() - 1) instanceof BitmapDrawable top) {
                return top.getBitmap();
            }
            return drawable instanceof BitmapDrawable bitmapDrawable
                    ? bitmapDrawable.getBitmap()
                    : null;
        }

        @SuppressWarnings("deprecation")
        private static int statusBarHeight(View view) {
            WindowInsets insets = view.getRootWindowInsets();
            if (insets == null) return 0;
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                    ? insets.getInsets(WindowInsets.Type.statusBars()).top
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
        private final Rect source = new Rect();
        private final RectF pageBounds = new RectF();
        private final RectF bounds = new RectF();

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

        void setArtwork(Bitmap bitmap, int width, int height) {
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
            if (bitmaps.equals(artworks) && pageOffsets.equals(offsets)
                    && width == artworkWidth && height == artworkHeight) {
                return;
            }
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
            // Center crop to fill the view, so the artwork is not stretched when the view is taller
            // than wide, the same way the animated artwork is scaled.
            final float viewAspect = (float) artworkWidth / artworkHeight;
            final float bitmapAspect = (float) bitmap.getWidth() / bitmap.getHeight();
            if (bitmapAspect > viewAspect) {
                final float cropWidth = bitmap.getHeight() * viewAspect;
                final int inset = Math.max(0, Math.round((bitmap.getWidth() - cropWidth) / 2));
                source.set(inset, 0, bitmap.getWidth() - inset, bitmap.getHeight());
            } else {
                final float cropHeight = bitmap.getWidth() / viewAspect;
                final int inset = Math.max(0, Math.round((bitmap.getHeight() - cropHeight) / 2));
                source.set(0, inset, bitmap.getWidth(), bitmap.getHeight() - inset);
            }
            pageBounds.set(offset, 0, offset + artworkWidth, artworkHeight);
            canvas.drawBitmap(bitmap, source, pageBounds, bitmapPaint);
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
            bounds.set(0, 0, artworkWidth, artworkHeight);
            final int layer = canvas.saveLayer(bounds, null);
            for (int i = 0, count = artworks.size(); i < count; i++) {
                Bitmap bitmap = artworks.get(i);
                if (!bitmap.isRecycled()) drawPage(canvas, bitmap, offsets.get(i));
            }
            // The animated artwork, so it fades out like the still artwork.
            super.dispatchDraw(canvas);
            canvas.drawRect(bounds, scrimPaint);
            canvas.drawRect(bounds, fadePaint);
            canvas.restoreToCount(layer);
        }
    }
}
