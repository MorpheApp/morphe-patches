/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7(b) and 7(c) terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Build;
import android.view.View;
import android.view.ViewTreeObserver;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.WindowListeners;
import app.morphe.extension.shared.ui.glass.GlassBackdrop;
import app.morphe.extension.shared.ui.glass.GlassCapsuleDrawable;
import app.morphe.extension.youtube.patches.GlassPlayerControlsPatch.VideoCopy;
import app.morphe.extension.youtube.shared.VideoSurfaces;

/**
 * Draws the page behind a view as its glass, blurred. The page is any view that is drawn
 * before the view, with a copy of the video that plays in it.
 */
abstract class PageGlassHost implements GlassCapsuleDrawable.Host {
    private static final float BLUR_RADIUS = Dim.dp20;

    private final View glass;
    private final boolean insidePage;
    private final List<View> viewsBehind = new ArrayList<>();
    private final int[] location = new int[2];
    private int lastX;
    private int lastY;
    @Nullable
    private GlassBackdrop backdrop;
    private boolean backdropFailed;
    /**
     * The video behind the glass, or null before Android 12.
     */
    @Nullable
    private final VideoBehind video;

    PageGlassHost(View glass) {
        this(glass, false);
    }

    /**
     * @param insidePage If the page holds the glass, so also the background of the page is behind it.
     */
    PageGlassHost(View glass, boolean insidePage) {
        this.glass = glass;
        this.insidePage = insidePage;
        video = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? new VideoBehind(glass) : null;
        // A view that fades in is drawn in a layer of its own. Where the page is see-through for the light of
        // the ambient mode, the glass is clear in that layer, and the sharp text of the page would show.
        glass.forceHasOverlappingRendering(false);
        // The page is blurred again when it scrolls, and while the view slides over it.
        ViewTreeObserver.OnScrollChangedListener scrollListener = glass::invalidate;
        ViewTreeObserver.OnPreDrawListener preDrawListener = () -> {
            glass.getLocationInWindow(location);
            if (location[0] != lastX || location[1] != lastY) {
                // Also remembered if the view is not drawn, or each frame would ask for another one.
                lastX = location[0];
                lastY = location[1];
                glass.invalidate();
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) video.update();
            return true;
        };
        WindowListeners.addWhileAttached(glass,
                observer -> {
                    observer.addOnScrollChangedListener(scrollListener);
                    observer.addOnPreDrawListener(preDrawListener);
                },
                observer -> {
                    observer.removeOnScrollChangedListener(scrollListener);
                    observer.removeOnPreDrawListener(preDrawListener);
                });
    }

    @Override
    public void getCapsule(Rect bounds, RectF capsule) {
        capsule.set(bounds);
    }

    @Nullable
    @Override
    public View getSelectedTabView() {
        return null;
    }

    @Nullable
    @Override
    public GlassBackdrop.SurfaceDrawer getSurfaceDrawer() {
        return video;
    }

    /**
     * The page is blurred on Android 12 and later. Before, the glass has the background of the app.
     */
    @Override
    public void drawBackdrop(Canvas canvas) {
        final int background = ThemeUtils.getAppBackgroundColor();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || backdropFailed || !canvas.isHardwareAccelerated()) {
            canvas.drawColor(background);
            return;
        }

        try {
            GlassBackdrop.collectViewsBehind(glass, null, insidePage, viewsBehind);
            if (backdrop == null) {
                backdrop = new GlassBackdrop("PageGlass", BLUR_RADIUS);
            }
            backdrop.draw(canvas, glass, viewsBehind, background, video);
        } catch (Exception ex) {
            backdropFailed = true;
            Logger.printException(() -> "Page glass backdrop failure", ex);
            canvas.drawColor(background);
        } finally {
            viewsBehind.clear();
        }
    }

    /**
     * Draws a copy of the video behind the glass, such as a Short that plays above its comments. The video is on a
     * surface of its own, which the glass cannot draw, and would be black behind it.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private static final class VideoBehind implements GlassBackdrop.SurfaceDrawer, VideoCopy.User {
        private final View glass;
        private final Matrix matrix = new Matrix();
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        /**
         * Where the video is, relative to the glass.
         */
        private final RectF bounds = new RectF();
        private final RectF newBounds = new RectF();
        /**
         * The part of the glass that is in the window, relative to the glass.
         */
        private final RectF shown = new RectF();
        private WeakReference<View> videoRef = new WeakReference<>(null);
        private int copies;

        VideoBehind(View glass) {
            this.glass = glass;
        }

        /**
         * Called before each frame. Draws the glass again if another video is behind the glass, or if it moved.
         */
        void update() {
            try {
                View video = glass.isShown() && GlassPlayerControlsPatch.getShownAlpha(255, glass, null) > 0
                        && updateShownPart()
                        ? VideoSurfaces.findLargestSurface(glass.getRootView(), this::getAreaBehind)
                        : null;
                if (video == null) {
                    newBounds.setEmpty();
                } else {
                    VideoCopy.getVideoRect(glass, video, matrix, newBounds);
                    // The video changes while the view is not drawn again.
                    VideoCopy.PAGE.keepCopying(this, video);
                }
                if (video != videoRef.get() || !newBounds.equals(bounds)) {
                    videoRef = new WeakReference<>(video);
                    bounds.set(newBounds);
                    glass.invalidate();
                }
            } catch (Exception ex) {
                Logger.printException(() -> "Page glass video failure", ex);
            }
        }

        /**
         * @return If any of the glass is in the window.
         */
        private boolean updateShownPart() {
            VideoCopy.getVideoRect(glass, glass.getRootView(), matrix, shown);
            return shown.intersect(0, 0, glass.getWidth(), glass.getHeight());
        }

        /**
         * A video beside the window is not seen through the glass, such as the video of a hidden miniplayer behind
         * its tab. Copying it would draw the glass again and again for nothing.
         *
         * @return How much of the glass that is in the window is over the video.
         */
        private long getAreaBehind(View video) {
            VideoCopy.getVideoRect(glass, video, matrix, newBounds);
            return newBounds.intersect(shown)
                    ? (long) Math.ceil(newBounds.width() * newBounds.height()) : 0;
        }

        @Override
        public void drawSurface(Canvas canvas, View surfaceView) {
            if (surfaceView != videoRef.get()) return;

            Bitmap copy = VideoCopy.PAGE.get(this, surfaceView);
            if (copy != null) {
                canvas.drawBitmap(copy, null,
                        new Rect(0, 0, surfaceView.getWidth(), surfaceView.getHeight()), paint);
            }
        }

        @Override
        public int stateHash() {
            return 31 * bounds.hashCode() + copies;
        }

        @Override
        public void onVideoCopied() {
            copies++;
            glass.invalidate();
        }
    }
}
