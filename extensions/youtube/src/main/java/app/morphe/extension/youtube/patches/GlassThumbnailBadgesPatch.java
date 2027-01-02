/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6239
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RecordingCanvas;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.ChecksSdkIntAtLeast;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import java.util.function.Function;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.patches.ElementHostsPatch;
import app.morphe.extension.shared.patches.LithoHostsPatch;
import app.morphe.extension.shared.patches.RenderNextElementsPatch;
import app.morphe.extension.shared.patches.glassmenus.BlurRegion;
import app.morphe.extension.shared.ui.TranslucentDrawable;
import app.morphe.extension.shared.ui.ViewParents;
import app.morphe.extension.shared.ui.glass.GlassStyle;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlassEngine;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassBadges;
import app.morphe.extension.youtube.patches.utils.FeedVideoCardsPatch;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.GlassFinish;
import app.morphe.extension.youtube.shared.LithoMountedDrawables;

/**
 * Draws the badges on the thumbnails of feed videos as frosted glass, like the glass navigation bar and menus:
 * the duration of the app, and the view count, the like count and the Watch later button of the patches.
 * <p>
 * A badge is drawn on the overlay of its card, over the thumbnail. The part of the thumbnail behind the badge is
 * drawn again into a blurred render node, which only refers to the drawing of the thumbnail. It is clipped to
 * the shape of the badge, with a light tint and a rim. When the thumbnail is drawn again, such as when its
 * image is loaded, the card is drawn again too, see {@link RedrawWatcher}.
 * <p>
 * While the card plays its video in the feed, the video is a surface below the window, which shows through
 * the thumbnail. The window blur of Android then blurs the video behind the badge, as behind the glass menus.
 * <p>
 * The duration badge of the app is drawn by Litho below the overlay. It is covered with the glass, and its text
 * and icons are drawn again over the glass, without its dark background, see {@link DurationGlass}.
 */
@SuppressWarnings("unused")
public final class GlassThumbnailBadgesPatch {

    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.S)
    public static final boolean ENABLED = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            && isPatchIncluded() && GlassStyle.isShown(Settings.FEED_GLASS_BADGES);

    /** Corner radius of the badges, relative to their height. */
    private static final float CORNER_RADIUS_OF_HEIGHT = 0.3f;
    private static final float BLUR_RADIUS_DP = 8;
    /** Darkens the blurred thumbnail, so the white texts can be read over a bright thumbnail. */
    private static final int TINT_COLOR = 0x4D000000;
    /** Shown over the glass of the badge of a live video, which stays red. */
    private static final int LIVE_COLOR = 0x99FF0033;
    /** Text and icons of the labels are drawn if they are brighter than about 1 - 1 / contrast. */
    private static final float LABEL_CONTRAST = 1.7f;
    /** Shown over the glass of a pressed button. */
    public static final int PRESSED_COLOR = 0x40000000;
    /** The thumbnail behind a badge is at least this many times as large. */
    private static final int MIN_IMAGE_SIZE_OF_BADGE = 2;
    /** An image is smaller than another image if it is less than this part of its size, as images are rounded. */
    private static final float SMALLER_IMAGE_SIZE = 0.98f;
    /** Depth of the views of a card that are searched for the duration badge. */
    private static final int MAX_DURATION_SEARCH_DEPTH = 10;
    /** The parts of the duration badge are at most this many times as large as its estimated size. */
    private static final int MAX_BADGE_PART_OF_ESTIMATE = 2;
    /** Space around the estimated duration badge where its parts are looked for. */
    private static final int BADGE_PART_SLOP_DP = 4;

    /**
     * The blurred thumbnail is slightly more vivid and darker, which looks like tinted glass.
     */
    private static final ColorMatrixColorFilter BLUR_COLORS;

    /**
     * Draws a white text or icon on a dark background as white, with the background clear,
     * so only the text and the icons of the duration badge are drawn over the glass.
     * The brightness of the color becomes its alpha.
     */
    private static final ColorMatrixColorFilter WHITE_CONTENT_COLORS = new ColorMatrixColorFilter(new float[]{
            0, 0, 0, 0, 255,
            0, 0, 0, 0, 255,
            0, 0, 0, 0, 255,
            0.299f, 0.587f, 0.114f, 0, 0
    });

    /**
     * The same for the badges that are not a duration, whose background can have a color, such as the red one
     * of a live video. Colors that are not bright are clear.
     */
    private static final ColorMatrixColorFilter WHITE_LABEL_COLORS = new ColorMatrixColorFilter(new float[]{
            0, 0, 0, 0, 255,
            0, 0, 0, 0, 255,
            0, 0, 0, 0, 255,
            0.299f * LABEL_CONTRAST, 0.587f * LABEL_CONTRAST, 0.114f * LABEL_CONTRAST, 0, 255 * (1 - LABEL_CONTRAST)
    });

    static {
        ColorMatrix colors = new ColorMatrix();
        colors.setSaturation(1.3f);
        colors.postConcat(new ColorMatrix(new float[]{
                0.9f, 0, 0, 0, 0,
                0, 0.9f, 0, 0, 0,
                0, 0, 0.9f, 0, 0,
                0, 0, 0, 1, 0
        }));
        BLUR_COLORS = new ColorMatrixColorFilter(colors);
    }

    /**
     * Android 12.0 can keep showing the old blurred content after a node is recorded again,
     * until the node is given a new render effect.
     */
    private static final boolean RENEW_BLUR_AFTER_RECORDING = Build.VERSION.SDK_INT == Build.VERSION_CODES.S;

    /** How many copies of views are being drawn for the glass. Used only on the main thread. */
    private static int drawingCopies;

    /** Views whose redraws draw the cards again. Used only on the main thread. */
    private static final Map<View, RedrawWatcher> watchers = new WeakHashMap<>();

    /**
     * Root hosts of the cards, and thumbnails of the compact videos, whose duration badge is glass.
     * The glass is kept by the overlay of the view, and refers to views inside it, so it is not kept here.
     * Used only on the main thread.
     */
    private static final Map<View, WeakReference<DurationGlass>> durationGlasses = new WeakHashMap<>();

    /** The parts of the duration badge of each card that were logged last. Used only on the main thread. */
    private static final Map<View, String> loggedBadges = new WeakHashMap<>();

    /** The surface of the inline player, the last one found. */
    private static WeakReference<SurfaceView> inlineSurfaceRef = new WeakReference<>(null);
    /** Used only on the main thread, see {@link #isOverSurfaceView(View, RectF)}. */
    private static final int[] surfaceLocation = new int[2];

    /** The badge of the inline player that is hidden below a glass duration badge, and the card of the glass. */
    private static WeakReference<View> hiddenPlayerBadgeRef = new WeakReference<>(null);
    private static WeakReference<View> playerBadgeCardRef = new WeakReference<>(null);

    private GlassThumbnailBadgesPatch() {
    }

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * @return The corner radius of a badge of the given height: less round than a pill with the glass.
     */
    public static float getCornerRadius(float height) {
        return ENABLED ? height * CORNER_RADIUS_OF_HEIGHT : height / 2;
    }

    /**
     * Rounds the corners of a badge that is not drawn as glass, such as while the thumbnail is not loaded:
     * a pill, as the duration badge of the app is then. The corners that are not rounded stay so.
     */
    public static void roundWithoutGlass(float[] radii, float height) {
        for (int i = 0; i < radii.length; i++) {
            if (radii[i] > 0) {
                radii[i] = height / 2;
            }
        }
    }

    /**
     * @return If a copy of a view is being drawn for the glass. The badges then draw nothing,
     *         so a badge on the overlay of a thumbnail is not drawn into the glass behind it.
     */
    public static boolean isDrawingCopy() {
        return drawingCopies > 0;
    }

    /**
     * @return The card for the log, with how it is drawn and if it plays its video.
     */
    private static String describeCard(View owner) {
        return Integer.toHexString(System.identityHashCode(owner))
                + (RenderNextElementsPatch.isRenderNextView(owner) ? " RenderNext"
                : LithoHostsPatch.isLithoHost(owner) ? " Litho" : " view")
                + (owner instanceof ViewGroup host && ElementHostsPatch.isElementHost(host)
                ? " " + FeedVideoCardsPatch.describeInlinePlayback(host) : "");
    }

    private static void drawCopy(Canvas canvas, View view) {
        drawingCopies++;
        try {
            view.draw(canvas);
        } finally {
            drawingCopies--;
        }
    }

    /**
     * @return If the view is inside the ancestor and shown up to it. Only up to the ancestor, which is being drawn:
     *         a page that slides out, as the home feed while a channel opened from it slides in, is hidden but
     *         still drawn.
     */
    private static boolean isShownIn(View view, View ancestor) {
        for (View current = view; current != ancestor; current = ViewParents.parentOf(current)) {
            if (current == null || current.getVisibility() != View.VISIBLE) {
                return false;
            }
        }
        return true;
    }

    /**
     * Sets the rect to the view, relative to an ancestor, or to itself.
     * Includes the translation of the views up to the ancestor, such as of a video swiped to be removed
     * from a playlist, so the glass moves with the thumbnail.
     *
     * @return If a view up to the ancestor is translated.
     */
    private static boolean getRectIn(View ancestor, View view, Rect rect) {
        rect.set(0, 0, view.getWidth(), view.getHeight());
        if (view != ancestor && ancestor instanceof ViewGroup group) {
            // Fails if the view is not inside the ancestor, so each parent below is a view.
            group.offsetDescendantRectToMyCoords(view, rect);
            float translationX = 0;
            float translationY = 0;
            for (View current = view; current != ancestor; current = (View) current.getParent()) {
                translationX += current.getTranslationX();
                translationY += current.getTranslationY();
            }
            rect.offset(Math.round(translationX), Math.round(translationY));
            return translationX != 0 || translationY != 0;
        }
        return false;
    }

    /**
     * Draws the card again when a view inside it is drawn again, such as the thumbnail when its image is loaded,
     * so the glass drawn on the card shows the view as it is now. The card itself does not draw the views inside it
     * again, so the card is drawn again only once.
     *
     * @return The watcher of the view, or null if the view is the owner.
     */
    @Nullable
    private static RedrawWatcher watch(View view, View owner) {
        if (view == owner) {
            // The glass is on the overlay of the view, which is drawn with it.
            return null;
        }
        RedrawWatcher watcher = watchers.get(view);
        if (watcher == null) {
            watcher = new RedrawWatcher(view);
            watchers.put(view, watcher);
            view.getOverlay().add(watcher);
        }
        watcher.owners.add(owner);
        return watcher;
    }

    /**
     * Drawn with a view, on its overlay, and draws nothing.
     */
    private static final class RedrawWatcher extends Drawable {
        private final WeakReference<View> viewRef;
        /** The views drawn again with the view. */
        final Set<View> owners = Collections.newSetFromMap(new WeakHashMap<>());
        /** How many times the view was drawn, not counting the copies drawn for the glass. */
        int redraws;

        RedrawWatcher(View view) {
            viewRef = new WeakReference<>(view);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            if (isDrawingCopy()) {
                return;
            }
            redraws++;
            View view = viewRef.get();
            if (view == null) {
                return;
            }
            for (View owner : owners) {
                // A view of a pool of Litho can be in another card now. The badge of the inline player is not in the card.
                View playerBadge = hiddenPlayerBadgeRef.get();
                if (owner != null && owner.isAttachedToWindow() && (ViewParents.isInside(view, owner)
                        || (playerBadge != null && ViewParents.isInside(view, playerBadge)
                        && owner == playerBadgeCardRef.get()))) {
                    owner.postInvalidateOnAnimation();
                }
            }
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
        }

        @Deprecated
        @Override
        public int getOpacity() {
            return PixelFormat.TRANSPARENT;
        }
    }

    // region inline player

    /**
     * @param badge The badge, relative to the view.
     * @return If the badge is over the surface of a video, which is below the window, such as the inline player.
     *         A video drawn by the window itself is not blurred by the window blur.
     */
    private static boolean isOverSurfaceView(View view, RectF badge) {
        int[] location = surfaceLocation;
        view.getLocationInWindow(location);
        final int x = location[0] + Math.round(badge.centerX());
        final int y = location[1] + Math.round(badge.centerY());
        SurfaceView surface = inlineSurfaceRef.get();
        if (surface != null && covers(surface, x, y, location)) {
            return true;
        }
        surface = findSurfaceView(view.getRootView(), x, y, location);
        inlineSurfaceRef = new WeakReference<>(surface);
        return surface != null;
    }

    private static boolean covers(SurfaceView surface, int x, int y, int[] location) {
        if (!surface.isAttachedToWindow() || !surface.isShown()) {
            return false;
        }
        surface.getLocationInWindow(location);
        return x >= location[0] && x < location[0] + surface.getWidth()
                && y >= location[1] && y < location[1] + surface.getHeight();
    }

    @Nullable
    private static SurfaceView findSurfaceView(View view, int x, int y, int[] location) {
        if (view instanceof SurfaceView surface) {
            return covers(surface, x, y, location) ? surface : null;
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View child = group.getChildAt(i);
                if (child.getVisibility() != View.VISIBLE) {
                    continue;
                }
                SurfaceView surface = findSurfaceView(child, x, y, location);
                if (surface != null) {
                    return surface;
                }
            }
        }
        return null;
    }

    // endregion

    /**
     * The glass of one badge.
     */
    public static final class Glass implements GlassPlayerControlsPatch.VideoCopy.User {
        private final Paint tintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final GlassFinish finish = new GlassFinish();
        private final Paint clearPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final Rect sourceRect = new Rect();
        private final Rect area = new Rect();
        private final Rect candidateRect = new Rect();
        private final RectF ownerBounds = new RectF();
        /** Where the view of the source starts, relative to the owner. */
        private final Rect sourceViewRect = new Rect();
        /** The view that shows the thumbnail. */
        private WeakReference<View> sourceRef = new WeakReference<>(null);
        /** The image of the thumbnail that RenderNext draws on the view, or null if the view is an image view. */
        private WeakReference<Object> sourceUnitRef = new WeakReference<>(null);
        /** The size of the image of the thumbnail, in pixels. */
        private int sourceArea;
        /**
         * The views behind the badge that show no image, found by the last search of the source: a thumbnail
         * that is not loaded yet, or a view that stays empty, such as the one below the thumbnail of a Short.
         */
        private final List<View> emptySources = new ArrayList<>();
        @Nullable
        private RenderNode node;
        /** The watcher of the source the node was recorded from, or null to record the node again. */
        @Nullable
        private RedrawWatcher recordedWatcher;
        /** The redraws of the source when the node was recorded, see {@link RedrawWatcher#redraws}. */
        private int recordedRedraws;
        /** The image of RenderNext the node was recorded from, or null if it was an image view. */
        @Nullable
        private WeakReference<Object> recordedUnitRef;
        /** Where the view of the source started in the node, and the size of the node, when it was recorded. */
        private int recordedOffsetX;
        private int recordedOffsetY;
        private int recordedWidth;
        private int recordedHeight;
        /** If the last glass was drawn over the video of the inline player. */
        boolean drewOverVideo;
        /** If the last glass was drawn over the video as liquid glass, with a copy of the video. */
        private boolean drewVideoCopy;
        /** Where the video is, relative to the owner. */
        private final RectF videoRect = new RectF();
        private final Matrix videoMatrix = new Matrix();
        /** The window blur behind the badge, while the card plays its video. Null until needed. */
        @Nullable
        private Drawable windowBlur;
        /** The view the window blur was last drawn on, and how opaque without the fade of the views it is drawn in. */
        private WeakReference<View> blurOwnerRef = new WeakReference<>(null);
        private int blurAlpha;
        /** How opaque the window blur is shown. */
        private int shownBlurAlpha;
        /** If the card plays its video, and the last glass was drawn over the thumbnail as the video was not shown yet. */
        private boolean waitsForVideo;
        /** If the video could not be copied yet, such as before its first frame. */
        private boolean waitsForVideoCopy;
        /** Why the last glass was, or was not, drawn. Logged when it changes. */
        private String result = "";
        private String loggedResult = "";
        @Nullable
        private ViewTreeObserver blurObserver;
        /**
         * Unlike what is drawn on the canvas, the window blur is not faded with the views it is drawn in, such as
         * when the app fades the thumbnail out while the video plays. The blur would stay without its badge.
         * The card is also not drawn again when the video is shown, some time after it starts to play.
         */
        private final ViewTreeObserver.OnPreDrawListener blurListener = () -> {
            try {
                View owner = blurOwnerRef.get();
                Drawable blur = windowBlur;
                if (waitsForVideo && owner != null && owner.isAttachedToWindow()) {
                    if (isOverSurfaceView(owner, ownerBounds)) {
                        waitsForVideo = false;
                        owner.invalidate();
                    }
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                        && (drewVideoCopy || waitsForVideoCopy) && owner != null && owner.isAttachedToWindow()) {
                    View video = inlineSurfaceRef.get();
                    if (video != null && owner.isShown()) {
                        // The video changes, but the card is not drawn again.
                        GlassPlayerControlsPatch.VideoCopy.FEED.keepCopying(this, video);
                    }
                    if (waitsForVideoCopy && blur == null) {
                        // Drawn again once the video is copied.
                        return true;
                    }
                    final int shownAlpha = owner.isShown()
                            ? GlassPlayerControlsPatch.getShownAlpha(blurAlpha, owner, null) : 0;
                    if (shownAlpha != shownBlurAlpha) {
                        shownBlurAlpha = shownAlpha;
                        if (blur != null) {
                            // The window blur is shown until the video is copied.
                            blur.setAlpha(shownAlpha);
                        }
                        owner.invalidate();
                    }
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                        && owner != null && owner.isAttachedToWindow() && blur != null) {
                    final int shownAlpha = owner.isShown()
                            ? GlassPlayerControlsPatch.getShownAlpha(blurAlpha, owner, null) : 0;
                    if (shownAlpha != shownBlurAlpha) {
                        shownBlurAlpha = shownAlpha;
                        blur.setAlpha(shownAlpha);
                        owner.invalidate();
                    }
                } else {
                    clearBlur();
                    ViewTreeObserver observer = blurObserver;
                    blurObserver = null;
                    if (observer != null && observer.isAlive()) {
                        observer.removeOnPreDrawListener(this.blurListener);
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "blurListener failure", ex);
            }
            return true;
        };

        public Glass() {
            tintPaint.setColor(TINT_COLOR);
            clearPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        }

        /**
         * Draws the glass, in place of the dark background of a badge. The content of the badge is drawn over it.
         *
         * @param owner   The view whose overlay the badge is drawn on.
         * @param bounds  The badge, relative to the canvas.
         * @param radii   The corner radii of the badge, as of {@link Path#addRoundRect(RectF, float[], Path.Direction)}.
         * @param originX Where the canvas starts, relative to the owner, such as when it is moved to a group of badges.
         * @param alpha   How opaque the glass is, such as while the badge fades in.
         * @return If the glass was drawn. If not, the badge draws its dark background.
         */
        public boolean draw(Canvas canvas, View owner, RectF bounds, float[] radii,
                            float originX, float originY, int alpha) {
            return draw(canvas, owner, bounds, radii, originX, originY, alpha, false);
        }

        /**
         * @param cover If what the app drew within the bounds is hidden first, such as a badge of the app.
         */
        private boolean draw(Canvas canvas, View owner, RectF bounds, float[] radii,
                             float originX, float originY, int alpha, boolean cover) {
            drewOverVideo = false;
            drewVideoCopy = false;
            waitsForVideo = false;
            waitsForVideoCopy = false;
            final boolean drawn = drawGlass(canvas, owner, bounds, radii, originX, originY, alpha, cover);
            if (Logger.isDebugEnabled() && !result.equals(loggedResult)) {
                loggedResult = result;
                Logger.printDebug(() -> "Glass " + (drawn ? "drawn: " : "NOT drawn: ") + result
                        + ", liquid: " + LiquidGlassBadges.isActive(canvas) + ", badge: " + ownerBounds.toShortString()
                        + ", card: " + describeCard(owner) + (drawn ? "" : ", images: " + describeImages(owner)));
            }
            if (!drewOverVideo) {
                clearBlur();
            }
            return drawn;
        }

        /**
         * Removes the window blur, once the badge is not drawn over the video.
         */
        void clearBlur() {
            Drawable blur = windowBlur;
            if (blur != null) {
                blur.setAlpha(0);
                windowBlur = null;
            }
            shownBlurAlpha = 0;
        }

        /**
         * Must be called when the badge is no longer drawn, such as when it is removed from the overlay of the card.
         * Nothing else removes the window blur while the card is shown, and it would stay without its badge.
         */
        void onBadgeRemoved() {
            drewOverVideo = false;
            drewVideoCopy = false;
            waitsForVideo = false;
            waitsForVideoCopy = false;
            clearBlur();
        }

        private boolean drawGlass(Canvas canvas, View owner, RectF bounds, float[] radii,
                                  float originX, float originY, int alpha, boolean cover) {
            if (!ENABLED || !canvas.isHardwareAccelerated() || alpha <= 0) {
                return false;
            }
            String videoResult = "";
            try {
                ownerBounds.set(bounds);
                ownerBounds.offset(originX, originY);
                path.reset();
                path.addRoundRect(bounds, radii, Path.Direction.CW);
                final float density = owner.getResources().getDisplayMetrics().density;

                // While the inline player starts, its video is not shown yet, and the thumbnail is.
                if (owner instanceof ViewGroup host && ElementHostsPatch.isElementHost(host)
                        && FeedVideoCardsPatch.isCardPlayingInline(host)) {
                    if (drawOverVideo(canvas, owner, bounds, radii, alpha, cover, density)) {
                        return true;
                    }
                    videoResult = result + ", ";
                }

                View source = findSource(owner, ownerBounds);
                final boolean pending = !emptySources.isEmpty();
                for (View empty : emptySources) {
                    // The thumbnail does not draw the card again when its image is loaded.
                    watch(empty, owner);
                }
                emptySources.clear();
                if (source == null) {
                    result = videoResult + (pending ? "thumbnail not loaded" : "thumbnail not found");
                    return false;
                }
                Object sourceUnit = sourceUnitRef.get();
                getSourceRect(owner, source, sourceUnit, sourceRect);

                if (cover) {
                    // The thumbnail is the same as below, so only what the app drew over it is gone.
                    final int saveCount = canvas.save();
                    if (waitsForVideoCopy) {
                        // The video shows beside the corners of the badge, not the thumbnail.
                        canvas.clipPath(path);
                    } else {
                        canvas.clipRect(bounds);
                    }
                    canvas.translate(sourceViewRect.left - originX, sourceViewRect.top - originY);
                    drawSource(canvas, source, sourceUnit);
                    canvas.restoreToCount(saveCount);
                }
                RedrawWatcher watcher = watch(source, owner);
                result = videoResult + "over the thumbnail " + sourceRect.toShortString();
                return drawBackdrop(canvas, bounds, radii, originX, originY, alpha, density, true, recording -> {
                    recording.translate(sourceViewRect.left, sourceViewRect.top);
                    drawSource(recording, source, sourceUnit);
                }, blurRadius -> record(source, sourceUnit, watcher, blurRadius));
            } catch (Exception ex) {
                result = videoResult + "exception";
                Logger.printException(() -> "draw failure", ex);
                return false;
            }
        }

        /**
         * Draws the glass of the selected effect. What is behind the badge is found before, in the same way for both
         * effects, so a badge that one of them is drawn for is also drawn with the other.
         * Only one of them is ever drawn: if the liquid glass cannot be drawn, the badge is not blurred.
         *
         * @param clipToSource If what is behind the badge is only drawn within the {@link #sourceRect}.
         * @param backdrop     Draws what is behind the badge on a canvas that starts where the owner starts.
         * @param blurredNode  Creates the node of the {@link #area} with what is behind the badge, for the blur radius.
         */
        @RequiresApi(Build.VERSION_CODES.S)
        private boolean drawBackdrop(Canvas canvas, RectF bounds, float[] radii, float originX, float originY,
                                     int alpha, float density, boolean clipToSource, LiquidGlassEngine.Backdrop backdrop,
                                     Function<Float, RenderNode> blurredNode) {
            if (LiquidGlassBadges.isActive(canvas)) {
                if (LiquidGlassBadges.drawBadge(this, canvas, bounds, radii, ownerBounds, sourceRect,
                        originX, originY, alpha, density, backdrop)) {
                    result = "liquid glass " + result;
                    return true;
                }
                result = "liquid glass failed, " + result;
                return false;
            }
            final float blurRadius = BLUR_RADIUS_DP * density;
            // The blur near the edges of the badge also uses what is around it.
            final int margin = Math.round(blurRadius * 2);
            ownerBounds.roundOut(area);
            area.inset(-margin, -margin);
            if (clipToSource && !area.intersect(sourceRect)) {
                result = "badge outside, " + result;
                return false;
            }
            RenderNode blurred = blurredNode.apply(blurRadius);
            final int saveCount = canvas.save();
            drawBlurred(canvas, blurred, bounds, radii, originX, originY, alpha, density);
            canvas.restoreToCount(saveCount);
            result = "blur " + result;
            return true;
        }

        /**
         * Draws the blurred node of the {@link #area} with the finish of the glass, and leaves the canvas clipped to
         * the badge.
         */
        @RequiresApi(Build.VERSION_CODES.S)
        private void drawBlurred(Canvas canvas, RenderNode blurred, RectF bounds, float[] radii,
                                 float originX, float originY, int alpha, float density) {
            canvas.clipPath(path);
            canvas.translate(area.left - originX, area.top - originY);
            blurred.setAlpha(alpha / 255f);
            canvas.drawRenderNode(blurred);
            canvas.translate(originX - area.left, originY - area.top);
            drawFinish(canvas, bounds, radii, alpha, density);
        }

        @Override
        public void onVideoCopied() {
            View owner = blurOwnerRef.get();
            if (owner != null && owner.isAttachedToWindow()) {
                owner.invalidate();
            }
        }

        /**
         * Draws the glass over the video of the inline player with a copy of the video, for the liquid glass,
         * and for the blurred glass if the window blur is not available, such as in the power saving mode.
         *
         * @return If the glass was drawn, which it is not until the video is copied.
         */
        @RequiresApi(Build.VERSION_CODES.S)
        private boolean drawVideoCopy(Canvas canvas, View owner, RectF bounds, float[] radii, int alpha,
                                      boolean clear, float density) {
            View video = inlineSurfaceRef.get();
            if (video == null) {
                result = "no surface of the video";
                return false;
            }
            addBlurListener(owner);
            Bitmap copy = GlassPlayerControlsPatch.VideoCopy.FEED.get(this, video);
            if (copy == null) {
                waitsForVideoCopy = true;
                result = "video not copied yet";
                return false;
            }
            GlassPlayerControlsPatch.VideoCopy.getVideoRect(owner, video, videoMatrix, videoRect);
            videoRect.roundOut(sourceRect);
            if (clear) {
                canvas.drawPath(path, clearPaint);
            }
            final float originX = ownerBounds.left - bounds.left;
            final float originY = ownerBounds.top - bounds.top;
            // The node no longer has the thumbnail.
            recordedWatcher = null;
            LiquidGlassEngine.Backdrop paintCopy = recording ->
                    GlassPlayerControlsPatch.VideoCopy.paint(recording, copy, videoRect);
            result = "over a copy of the video";
            // The copy goes on with its edges beside the video, so it is not clipped.
            if (!drawBackdrop(canvas, bounds, radii, originX, originY, alpha, density, false, paintCopy,
                    blurRadius -> recordNode(area.width(), area.height(), blurRadius, recording -> {
                        recording.translate(-area.left, -area.top);
                        paintCopy.draw(recording);
                    }))) {
                return false;
            }
            clearBlur();
            blurAlpha = alpha;
            shownBlurAlpha = GlassPlayerControlsPatch.getShownAlpha(alpha, owner, null);
            drewVideoCopy = true;
            drewOverVideo = true;
            return true;
        }

        /**
         * Draws the glass over the video of the inline player, with a copy of the video or with the window blur.
         * The liquid glass is only drawn with a copy of the video, never with the window blur. Until the video is
         * copied, it is drawn over the thumbnail.
         *
         * @param clear If what the app drew within the badge is cleared first, so the video shows there.
         */
        @RequiresApi(Build.VERSION_CODES.S)
        private boolean drawOverVideo(Canvas canvas, View owner, RectF bounds, float[] radii, int alpha,
                                      boolean clear, float density) {
            if (!isOverSurfaceView(owner, ownerBounds)) {
                waitsForVideo = true;
                addBlurListener(owner);
                result = "video not shown yet";
                return false;
            }
            if (LiquidGlassBadges.isActive(canvas)) {
                return drawVideoCopy(canvas, owner, bounds, radii, alpha, clear, density);
            }
            return drawWindowBlur(canvas, owner, bounds, radii, alpha, clear, density)
                    || drawVideoCopy(canvas, owner, bounds, radii, alpha, clear, density);
        }

        /**
         * Draws the glass over the video of the inline player with the window blur.
         *
         * @return If the glass was drawn, which it is not if the system does not blur behind the window.
         */
        @RequiresApi(Build.VERSION_CODES.S)
        private boolean drawWindowBlur(Canvas canvas, View owner, RectF bounds, float[] radii, int alpha,
                                       boolean clear, float density) {
            if (!BlurRegion.isWindowBlurEnabled(owner)) {
                result = "window blur is off";
                return false;
            }
            final int shownAlpha = GlassPlayerControlsPatch.getShownAlpha(alpha, owner, null);
            if (shownBlurAlpha == 0 && shownAlpha > 0) {
                // Some devices do not show a window blur again once it was faded out.
                clearBlur();
            }
            Drawable blur = windowBlur;
            if (blur == null) {
                blur = BlurRegion.create(owner, BLUR_RADIUS_DP);
                if (blur == null) {
                    result = "no window blur";
                    return false;
                }
                windowBlur = blur;
            }
            if (clear) {
                canvas.drawPath(path, clearPaint);
            }
            BlurRegion.draw(canvas, blur, bounds, radii, shownAlpha);
            blurAlpha = alpha;
            shownBlurAlpha = shownAlpha;
            addBlurListener(owner);

            final int saveCount = canvas.save();
            canvas.clipPath(path);
            drawFinish(canvas, bounds, radii, alpha, density);
            canvas.restoreToCount(saveCount);
            result = "window blur over the video";
            drewOverVideo = true;
            return true;
        }

        private void addBlurListener(View owner) {
            blurOwnerRef = new WeakReference<>(owner);
            ViewTreeObserver observer = blurObserver;
            if (observer == null || !observer.isAlive()) {
                observer = owner.getViewTreeObserver();
                observer.addOnPreDrawListener(blurListener);
                blurObserver = observer;
            }
        }

        /**
         * Sets the rect to the thumbnail, relative to the owner, and {@link #sourceViewRect} to its view.
         */
        private void getSourceRect(View owner, View source, @Nullable Object unit, Rect rect) {
            getRectIn(owner, source, sourceViewRect);
            if (unit == null) {
                rect.set(sourceViewRect);
            } else {
                rect.set(RenderNextElementsPatch.getBounds(source, unit));
                rect.offset(sourceViewRect.left, sourceViewRect.top);
            }
        }

        /**
         * Draws a copy of the thumbnail, on a canvas that starts where its view starts.
         */
        private static void drawSource(Canvas canvas, View source, @Nullable Object unit) {
            if (unit == null) {
                drawCopy(canvas, source);
                return;
            }
            // Only the image, not what the view draws over it, such as the duration badge.
            drawingCopies++;
            try {
                RenderNextElementsPatch.drawUnit(unit, canvas);
            } finally {
                drawingCopies--;
            }
        }

        /**
         * @param watcher The watcher of the source, or null if the source is the owner.
         * @return The node with the thumbnail behind the badge, which blurs it.
         */
        @RequiresApi(Build.VERSION_CODES.S)
        private RenderNode record(View source, @Nullable Object unit, @Nullable RedrawWatcher watcher,
                                  float blurRadius) {
            final int width = area.width();
            final int height = area.height();
            final int offsetX = sourceViewRect.left - area.left;
            final int offsetY = sourceViewRect.top - area.top;
            RenderNode blurred = node;
            // The thumbnail is blurred again whenever the node is recorded again, so the node is kept
            // while the source was not drawn again, such as when the card is drawn again for a badge.
            // A source is drawn again whenever what it shows changes. Its watcher is drawn with it,
            // unless it was removed from the overlay. Without a watcher the source is the owner,
            // which can show another thumbnail whenever it draws the glass.
            if (blurred != null && blurred.hasDisplayList() && watcher != null && watcher == recordedWatcher
                    && watcher.getCallback() != null && watcher.redraws == recordedRedraws
                    && (unit == null ? recordedUnitRef == null
                    : recordedUnitRef != null && recordedUnitRef.get() == unit)
                    && offsetX == recordedOffsetX && offsetY == recordedOffsetY
                    && width == recordedWidth && height == recordedHeight) {
                return blurred;
            }
            blurred = recordNode(width, height, blurRadius, recording -> {
                recording.translate(offsetX, offsetY);
                drawSource(recording, source, unit);
            });
            recordedWatcher = watcher;
            recordedRedraws = watcher != null ? watcher.redraws : 0;
            recordedUnitRef = unit != null ? new WeakReference<>(unit) : null;
            recordedOffsetX = offsetX;
            recordedOffsetY = offsetY;
            recordedWidth = width;
            recordedHeight = height;
            return blurred;
        }

        /**
         * Records the node again, which blurs what is drawn.
         */
        @RequiresApi(Build.VERSION_CODES.S)
        private RenderNode recordNode(int width, int height, float blurRadius, Consumer<Canvas> content) {
            RenderNode blurred = node;
            if (blurred == null) {
                blurred = new RenderNode("GlassThumbnailBadge");
                node = blurred;
                setRenderEffect(blurred, blurRadius);
            }
            blurred.setPosition(0, 0, width, height);
            RecordingCanvas recording = blurred.beginRecording(width, height);
            try {
                content.accept(recording);
            } finally {
                blurred.endRecording();
            }
            if (RENEW_BLUR_AFTER_RECORDING) {
                setRenderEffect(blurred, blurRadius);
            }
            return blurred;
        }

        @RequiresApi(Build.VERSION_CODES.S)
        private static void setRenderEffect(RenderNode node, float blurRadius) {
            node.setRenderEffect(RenderEffect.createChainEffect(
                    RenderEffect.createColorFilterEffect(BLUR_COLORS),
                    RenderEffect.createBlurEffect(blurRadius, blurRadius, Shader.TileMode.CLAMP)));
        }

        /**
         * Draws the tint, the sheen at the top and the rim, inside the badge the canvas is clipped to.
         */
        private void drawFinish(Canvas canvas, RectF bounds, float[] radii, int alpha, float density) {
            tintPaint.setAlpha(Color.alpha(TINT_COLOR) * alpha / 255);
            canvas.drawPath(path, tintPaint);
            finish.draw(canvas, path, bounds, alpha, density);
        }

        /**
         * @return The images of the card for the log, in the order {@link #findSource(View, RectF)} chooses from them.
         */
        private String describeImages(View owner) {
            StringBuilder description = new StringBuilder();
            Rect rect = new Rect();
            ArrayDeque<View> views = new ArrayDeque<>();
            views.add(owner);
            View view;
            while ((view = views.poll()) != null) {
                final boolean shown = isShownIn(view, owner);
                List<Object> images = new ArrayList<>();
                if (view instanceof ImageView) {
                    images.add(view);
                }
                for (RenderNextElementsPatch.DrawnImage image : RenderNextElementsPatch.getDrawnImages(view)) {
                    images.add(image.unit());
                }
                for (Object image : images) {
                    getSourceRect(owner, view, image == view ? null : image, rect);
                    Drawable drawable = image instanceof ImageView imageView ? imageView.getDrawable()
                            : image instanceof RenderNextElementsPatch.ImagePaintUnitInterface unit
                            ? unit.patch_getDrawable() : null;
                    description.append('[').append(rect.toShortString()).append(' ')
                            .append(drawable == null ? "empty" : drawable.getClass().getName())
                            .append(" alpha: ").append(view.getAlpha()).append(" shown: ").append(shown).append(']');
                }
                List<View> children = FeedVideoCardsPatch.getCardChildren(view);
                for (int i = children.size() - 1; i >= 0; i--) {
                    views.addFirst(children.get(i));
                }
            }
            return description.toString();
        }

        /**
         * @param badge The badge, relative to the owner.
         * @return The thumbnail the badge is drawn on, or null if not found.
         */
        @Nullable
        private View findSource(View owner, RectF badge) {
            // Searched for each drawing, as the views and the images of a card are reused for other images of a card.
            sourceRef.clear();
            sourceUnitRef.clear();
            sourceArea = Integer.MAX_VALUE;
            emptySources.clear();
            // In the order they are drawn.
            ArrayDeque<View> views = new ArrayDeque<>();
            views.add(owner);
            View view;
            while ((view = views.poll()) != null) {
                if (view instanceof ImageView image) {
                    findSource(owner, image, null, image.getWidth() * image.getHeight(), badge);
                }
                // RenderNext draws the thumbnail as an image of the view.
                for (RenderNextElementsPatch.DrawnImage image : RenderNextElementsPatch.getDrawnImages(view)) {
                    findSource(owner, view, image.unit(), image.bounds().width() * image.bounds().height(), badge);
                }
                List<View> children = FeedVideoCardsPatch.getCardChildren(view);
                for (int i = children.size() - 1; i >= 0; i--) {
                    views.addFirst(children.get(i));
                }
            }
            return sourceRef.get();
        }

        /**
         * Uses the image as the source if it is smaller than the images drawn below it, as a background can be as
         * large as the card. A gradient can be drawn over the whole thumbnail, such as of a Short. It's not
         * used once the thumbnail below it is loaded. A view without an image does not hide the images over it.
         */
        private void findSource(View owner, View view, @Nullable Object unit, int imageArea, RectF badge) {
            if (imageArea < sourceArea * SMALLER_IMAGE_SIZE
                    && (unit != null ? isSource(owner, view, unit, badge) : isSource(owner, (ImageView) view, badge))) {
                sourceRef = new WeakReference<>(view);
                sourceUnitRef = new WeakReference<>(unit);
                sourceArea = imageArea;
            }
        }

        private boolean isSource(View owner, View view, Object unit, RectF badge) {
            if (!RenderNextElementsPatch.isDrawnBy(view, unit)
                    || !(unit instanceof RenderNextElementsPatch.ImagePaintUnitInterface image)
                    || isSourceHidden(owner, view)) {
                return false;
            }
            getSourceRect(owner, view, unit, candidateRect);
            if (isOtherRect(badge)) {
                return false;
            }
            if (image.patch_getDrawable() == null) {
                emptySources.add(view);
                return false;
            }
            return true;
        }

        private boolean isSource(View owner, ImageView image, RectF badge) {
            if (isSourceHidden(owner, image)) {
                return false;
            }
            getRectIn(owner, image, candidateRect);
            if (isOtherRect(badge)) {
                return false;
            }
            if (image.getDrawable() == null) {
                emptySources.add(image);
                return false;
            }
            return true;
        }

        /**
         * @return If the view is not shown. A view under a video that is not copied yet still counts as shown:
         *         the app fades the thumbnail out while the video plays, and nothing else is known of what is
         *         behind the badge.
         */
        private boolean isSourceHidden(View owner, View view) {
            return !waitsForVideoCopy && (view.getAlpha() <= 0 || !isShownIn(view, owner));
        }

        /**
         * @return If the candidate is not the image behind the badge.
         */
        private boolean isOtherRect(RectF badge) {
            // Only as wide as the badge, as a badge with a long text can be wider than half of a small
            // thumbnail, such as of the rows of a playlist. The images of a badge are only as tall as it.
            return !candidateRect.contains(Math.round(badge.centerX()), Math.round(badge.centerY()))
                    || candidateRect.width() < badge.width()
                    || candidateRect.height() < badge.height() * MIN_IMAGE_SIZE_OF_BADGE;
        }
    }

    // region duration

    /**
     * Injection point.
     * Called when the root host of a card is laid out, see {@link FeedVideoCardsPatch}.
     */
    public static void onRootLaidOut(ViewGroup root) {
        if (!ENABLED) {
            return;
        }
        try {
            DurationBadge badge = findDurationBadge(root, root, 0, false);
            if (badge == null) {
                // The labels are found by the elements. Most cards show a duration, and do not wait for them.
                FeedVideoCardsPatch.awaitElementAnalyses();
                badge = findDurationBadge(root, root, 0, true);
            }
            // The parts of a card that is partly shown are drawn, and no longer drawn, one by one while it scrolls.
            // In a horizontal list these can be the music note and the text of a badge, so a found badge is
            // searched again.
            FeedVideoCardsPatch.scheduleScrollCheck(root);
            if (badge != null) {
                List<BadgePart> backgrounds = findBadgeBackgrounds(root, badge);
                badge = new DurationBadge(badge.host, badge.rect, badge.drawables, badge.icons, badge.units,
                        backgrounds, findBadgeContents(root, badge.host, backgrounds));
            }
            setDurationBadge(root, badge);
            if (Logger.isDebugEnabled()) {
                String parts = badge == null ? "none" : badge.describe();
                String loggedParts = loggedBadges.put(root, parts);
                if (!parts.equals(loggedParts) && (badge != null || loggedParts != null)) {
                    Logger.printDebug(() -> "Duration badge: " + parts + ", card: " + describeCard(root));
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onRootLaidOut failure", ex);
        }
    }

    /**
     * Injection point.
     * Called when the thumbnail of a compact video is laid out, which is not drawn by Litho,
     * such as a video of the watch history, see {@link FeedVideoCardsPatch}.
     *
     * @param duration The duration badge of the thumbnail, a text view with a dark background, or null if not found.
     */
    public static void onCompactVideoLaidOut(View thumbnail, @Nullable View duration) {
        if (!ENABLED) {
            return;
        }
        try {
            DurationBadge badge = null;
            if (duration != null && isShownIn(duration, thumbnail)
                    && DurationGlass.showsDuration(duration, true)) {
                // The view is only as large as the badge.
                badge = new DurationBadge(duration, new Rect(0, 0, duration.getWidth(), duration.getHeight()),
                        null, Collections.emptyList(), null);
            }
            setDurationBadge(thumbnail, badge);
        } catch (Exception ex) {
            Logger.printException(() -> "onCompactVideoLaidOut failure", ex);
        }
    }

    /**
     * @param owner The view whose overlay draws the glass of the badge.
     * @param badge The duration badge inside the owner, or null if it shows none.
     */
    private static void setDurationBadge(View owner, @Nullable DurationBadge badge) {
        WeakReference<DurationGlass> glassRef = durationGlasses.get(owner);
        DurationGlass glass = glassRef != null ? glassRef.get() : null;
        if (badge == null) {
            if (glass != null) {
                owner.getOverlay().remove(glass);
                durationGlasses.remove(owner);
                glass.glass.onBadgeRemoved();
                showPlayerBadge(owner);
            }
            return;
        }
        if (glass == null) {
            glass = new DurationGlass();
            durationGlasses.put(owner, new WeakReference<>(glass));
            owner.getOverlay().add(glass);
        }
        glass.setBadge(owner, badge);
    }

    /**
     * The duration badge of a card.
     *
     * @param host      The view that draws the badge: a host, or the text view of a compact video.
     * @param rect      The badge, relative to the host, when it was found. While the card plays its video,
     *                  the badge shows the time left, so its width changes, see {@link #getBadgeRect(Rect, Rect)}.
     * @param drawables The drawables of the badge, such as its background and its text, or null if the host draws
     *                  only the badge.
     * @param icons     The icons of the badge, such as the music note of a music video.
     * @param units     The paint units of the badge that RenderNext draws on the host, such as its background,
     *                  its icons and its text, or null if the host is not a RenderNext view.
     * @param backgrounds The background of the badge, if other views of the card draw it,
     *                    see {@link #findBadgeBackgrounds(ViewGroup, DurationBadge)}.
     * @param contents  What other views of the card draw on these backgrounds, such as the music note
     *                  of a music video, see {@link #findBadgeContents(ViewGroup, View, List)}.
     */
    private record DurationBadge(View host, Rect rect, @Nullable List<Drawable> drawables,
                                 List<View> icons, @Nullable List<Object> units,
                                 List<BadgePart> backgrounds, List<BadgePart> contents) {

        DurationBadge(View host, Rect rect, @Nullable List<Drawable> drawables,
                      List<View> icons, @Nullable List<Object> units) {
            this(host, rect, drawables, icons, units, Collections.emptyList(), Collections.emptyList());
        }

        /**
         * @return The parts of the badge for the log.
         */
        String describe() {
            return findDurationText(host) + " " + rect.toShortString() + ", drawables: "
                    + (drawables == null ? "whole host" : drawables.size()) + ", icons: " + icons.size()
                    + ", units: " + (units == null ? "none" : units.size())
                    + ", backgrounds: " + backgrounds.size() + ", contents: " + contents.size();
        }

        /**
         * Sets the rect to where the badge is now, relative to the host.
         */
        void getBadgeRect(Rect out, Rect iconRect) {
            if (units != null) {
                out.setEmpty();
                for (Object unit : units) {
                    out.union(RenderNextElementsPatch.getBounds(host, unit));
                }
                return;
            }
            if (drawables == null) {
                out.set(0, 0, host.getWidth(), host.getHeight());
                return;
            }
            out.setEmpty();
            for (Drawable drawable : drawables) {
                out.union(drawable.getBounds());
            }
            for (View icon : icons) {
                getRectIn(host, icon, iconRect);
                out.union(iconRect);
            }
        }
    }

    /**
     * A part of a duration badge that another view of the card draws than the view of the text,
     * such as its background.
     *
     * @param view The view that draws the part.
     * @param part A Litho drawable mounted on the view, a RenderNext paint unit of the view, or the view itself
     *             if it is an image.
     */
    private record BadgePart(View view, Object part) {

        /**
         * @return Where the part is drawn, relative to its view.
         */
        Rect getBounds() {
            if (part == view) {
                return new Rect(0, 0, view.getWidth(), view.getHeight());
            }
            return part instanceof Drawable drawable
                    ? drawable.getBounds()
                    : RenderNextElementsPatch.getBounds(view, part);
        }

        /**
         * @return If the view still draws the part.
         */
        boolean isDrawn() {
            return part == view || (part instanceof Drawable drawable
                    ? drawable.getCallback() == view
                    : RenderNextElementsPatch.isDrawnBy(view, part));
        }

        void draw(Canvas canvas) {
            if (part == view) {
                drawCopy(canvas, view);
            } else if (part instanceof Drawable drawable) {
                drawable.draw(canvas);
            } else {
                RenderNextElementsPatch.drawUnit(part, canvas);
            }
        }
    }

    /**
     * Some layouts draw the text of the duration in a view of its own, and its dark background in another view,
     * such as a view of the card that holds it. The glass also covers that background, which shows around
     * the glass otherwise.
     *
     * @return The parts that other views of the card draw around the badge, at most a few times as large.
     */
    private static List<BadgePart> findBadgeBackgrounds(ViewGroup root, DurationBadge badge) {
        Rect badgeRect = new Rect();
        Rect rect = new Rect();
        badge.getBadgeRect(badgeRect, rect);
        if (badgeRect.isEmpty()) {
            return Collections.emptyList();
        }
        getRectIn(root, badge.host, rect);
        badgeRect.offset(rect.left, rect.top);
        final int maxHeight = badgeRect.height() * MAX_BADGE_PART_OF_ESTIMATE;
        // The background can also be below an icon beside the text, such as the music note of a music video,
        // and is then more than twice as wide as a short text such as "3:28". The icon is about as wide as
        // the badge is high (https://github.com/MorpheApp/morphe-patches/issues/6603).
        final int maxWidth = badgeRect.width() * MAX_BADGE_PART_OF_ESTIMATE + maxHeight;
        final boolean findDrawables = canFindDrawables(badge.host);

        List<BadgePart> backgrounds = new ArrayList<>();
        Rect viewRect = new Rect();
        ArrayDeque<View> views = new ArrayDeque<>();
        views.add(root);
        View view;
        // The queue holds no nulls, so poll() is null only once it is empty.
        while ((view = views.poll()) != null) {
            getRectIn(root, view, viewRect);
            // A view that draws the background holds the whole badge, as all views it is inside.
            if (!viewRect.contains(badgeRect)) {
                continue;
            }
            if (view != badge.host) {
                for (Object part : getDrawnParts(view, findDrawables)) {
                    if (part instanceof RenderNextElementsPatch.TextPaintUnitInterface
                            || RenderNextElementsPatch.isEmptyBackground(part)) {
                        continue;
                    }
                    BadgePart background = new BadgePart(view, part);
                    rect.set(background.getBounds());
                    rect.offset(viewRect.left, viewRect.top);
                    if (rect.contains(badgeRect) && rect.width() <= maxWidth && rect.height() <= maxHeight) {
                        backgrounds.add(background);
                    }
                }
            }
            views.addAll(FeedVideoCardsPatch.getCardChildren(view));
        }
        return backgrounds;
    }

    /**
     * @return If the fields of Litho to its drawables can be found: on a host that draws some, as the host of the text.
     */
    private static boolean canFindDrawables(View host) {
        return LithoHostsPatch.isLithoHost(host) && !LithoMountedDrawables.find((ViewGroup) host).isEmpty();
    }

    /**
     * @return The Litho drawables mounted on the view, or the paint units RenderNext draws on it.
     */
    private static List<?> getDrawnParts(View view, boolean findDrawables) {
        if (LithoHostsPatch.isLithoHost(view)) {
            return findDrawables ? LithoMountedDrawables.find((ViewGroup) view) : Collections.emptyList();
        }
        return RenderNextElementsPatch.getDrawnUnits(view);
    }

    /**
     * The glass also covers what other views draw on the backgrounds of {@link #findBadgeBackgrounds},
     * such as the music note of a music video, so it is drawn again over the glass, as the text.
     *
     * @param host The view that draws the text of the badge.
     */
    private static List<BadgePart> findBadgeContents(ViewGroup root, View host, List<BadgePart> backgrounds) {
        if (backgrounds.isEmpty()) {
            return Collections.emptyList();
        }
        Rect badgeRect = new Rect();
        Rect viewRect = new Rect();
        Rect rect = new Rect();
        for (BadgePart background : backgrounds) {
            getRectIn(root, background.view, viewRect);
            rect.set(background.getBounds());
            rect.offset(viewRect.left, viewRect.top);
            badgeRect.union(rect);
        }
        final boolean findDrawables = canFindDrawables(host);

        List<BadgePart> contents = new ArrayList<>();
        ArrayDeque<View> views = new ArrayDeque<>();
        views.add(root);
        View view;
        // The queue holds no nulls, so poll() is null only once it is empty.
        while ((view = views.poll()) != null) {
            getRectIn(root, view, viewRect);
            if (view == host || !Rect.intersects(viewRect, badgeRect)) {
                continue;
            }
            if (view instanceof ImageView) {
                if (badgeRect.contains(viewRect)) {
                    contents.add(new BadgePart(view, view));
                }
                continue;
            }
            for (Object part : getDrawnParts(view, findDrawables)) {
                BadgePart content = new BadgePart(view, part);
                if (RenderNextElementsPatch.isEmptyBackground(part) || backgrounds.contains(content)) {
                    continue;
                }
                rect.set(content.getBounds());
                rect.offset(viewRect.left, viewRect.top);
                if (!rect.isEmpty() && badgeRect.contains(rect)) {
                    contents.add(content);
                }
            }
            views.addAll(FeedVideoCardsPatch.getCardChildren(view));
        }
        return contents;
    }

    /**
     * The app can show other badges between the duration badge and the edge of the thumbnail, such as the icon of
     * a video that does not play in the feed.
     *
     * @param duration  The duration badge, relative to the root.
     * @param thumbnail The thumbnail, relative to the root.
     * @return The badge that is the closest to the edge of the thumbnail on the side of the duration: the duration badge,
     *         or what the card draws beside it in its row. Relative to the root.
     */
    static Rect findOutermostBadge(ViewGroup root, Rect duration, Rect thumbnail, boolean rtl) {
        List<View> cardViews = new ArrayList<>();
        cardViews.add(root);
        boolean findDrawables = false;
        // The list grows while the children are added.
        for (int i = 0; i < cardViews.size(); i++) {
            View view = cardViews.get(i);
            if (!findDrawables) {
                String text = findDurationText(view);
                findDrawables = text != null && FeedVideoCardsPatch.isDurationText(text) && canFindDrawables(view);
            }
            cardViews.addAll(FeedVideoCardsPatch.getCardChildren(view));
        }

        Rect outermost = duration;
        Rect viewRect = new Rect();
        for (View view : cardViews) {
            if (!isShownIn(view, root)) {
                continue;
            }
            getRectIn(root, view, viewRect);
            List<Object> parts = new ArrayList<>(getDrawnParts(view, findDrawables));
            if (view instanceof ImageView || view.getBackground() != null) {
                parts.add(view);
            }
            for (Object part : parts) {
                if (RenderNextElementsPatch.isEmptyBackground(part)) {
                    continue;
                }
                Rect rect = new Rect(new BadgePart(view, part).getBounds());
                rect.offset(viewRect.left, viewRect.top);
                if (!rect.isEmpty() && thumbnail.contains(rect)
                        && rect.height() <= duration.height() * MAX_BADGE_PART_OF_ESTIMATE
                        && rect.centerY() >= duration.top && rect.centerY() <= duration.bottom
                        && (rtl ? rect.right <= duration.left && rect.left < outermost.left
                        : rect.left >= duration.right && rect.right > outermost.right)) {
                    outermost = rect;
                }
            }
        }
        return outermost;
    }

    /**
     * @param labels If the badge can also be a label that is shown in place of the duration, such as of a Short.
     *               Other labels can be shown beside the duration, so they are searched only if there is no duration.
     */
    @Nullable
    private static DurationBadge findDurationBadge(ViewGroup root, View view, int depth, boolean labels) {
        ElementHostsPatch.DrawnText drawnText = findDrawnDurationText(view);
        if (drawnText != null) {
            String text = drawnText.text().toString().trim();
            // The label of a badge is also drawn elsewhere, such as the title of the Shorts shelf.
            boolean onThumbnail = FeedVideoCardsPatch.isDurationText(text);
            if (!onThumbnail && labels) {
                Rect viewRect = new Rect();
                getRectIn(root, view, viewRect);
                Rect badgeRect = ElementHostsPatch.getTextBackgroundBounds(view, drawnText);
                badgeRect.offset(viewRect.left, viewRect.top);
                onThumbnail = FeedVideoCardsPatch.isThumbnailBadge(root, badgeRect)
                        // The Litho host of a whole small thumbnail, such as of a playlist, draws the badge.
                        || (LithoHostsPatch.isLithoHost(view) && FeedVideoCardsPatch.isThumbnailBadge(root,
                        estimateBadgeInHost(view, viewRect, text)));
            }
            DurationBadge badge = null;
            if (onThumbnail && !LithoHostsPatch.isLithoHost(view)) {
                badge = createPaintUnitBadge(view);
            } else if (onThumbnail && view instanceof ViewGroup host) {
                badge = createDurationBadge(root, host, text);
            }
            if (badge != null) {
                return badge;
            }
        }
        if (depth < MAX_DURATION_SEARCH_DEPTH) {
            for (View child : FeedVideoCardsPatch.getCardChildren(view)) {
                DurationBadge badge = findDurationBadge(root, child, depth + 1, labels);
                if (badge != null) {
                    return badge;
                }
            }
        }
        return null;
    }

    @Nullable
    private static String findDurationText(View host) {
        ElementHostsPatch.DrawnText text = findDrawnDurationText(host);
        return text == null ? null : text.text().toString().trim();
    }

    @Nullable
    private static ElementHostsPatch.DrawnText findDrawnDurationText(View host) {
        ElementHostsPatch.DrawnText label = null;
        for (ElementHostsPatch.DrawnText text : ElementHostsPatch.getDrawnTexts(host)) {
            String item = text.text().toString().trim();
            if (FeedVideoCardsPatch.isDurationText(item)) {
                return text;
            }
            if (label == null && FeedVideoCardsPatch.getBadgeLabel(item) != null) {
                label = text;
            }
        }
        return label;
    }

    /**
     * Where the parts of a badge are.
     */
    private record BadgeArea(Rect search, int maxWidth, int maxHeight) {

        /**
         * @param estimate Where the badge is about, relative to the host.
         */
        static BadgeArea around(View host, Rect estimate) {
            Rect search = new Rect(estimate);
            final int slop = Math.round(BADGE_PART_SLOP_DP * host.getResources().getDisplayMetrics().density);
            search.inset(-slop, -slop);
            return new BadgeArea(search, estimate.width() * MAX_BADGE_PART_OF_ESTIMATE,
                    estimate.height() * MAX_BADGE_PART_OF_ESTIMATE);
        }

        boolean isPart(Rect bounds) {
            return Rect.intersects(bounds, search) && bounds.width() <= maxWidth && bounds.height() <= maxHeight;
        }
    }

    /**
     * RenderNext draws the badge with paint units of the view: its background, its icons and its text,
     * which are inside the background.
     *
     * @return The badge, or null if the view is not a RenderNext view that draws a duration.
     */
    @Nullable
    private static DurationBadge createPaintUnitBadge(View host) {
        ElementHostsPatch.DrawnText text = findDrawnDurationText(host);
        if (text == null) {
            return null;
        }
        Rect background = ElementHostsPatch.getTextBackgroundBounds(host, text);
        BadgeArea area = BadgeArea.around(host, background);

        Rect badge = new Rect();
        List<Object> units = new ArrayList<>();
        for (Object unit : RenderNextElementsPatch.getDrawnUnits(host)) {
            Rect bounds = RenderNextElementsPatch.getBounds(host, unit);
            if (!bounds.isEmpty() && !RenderNextElementsPatch.isEmptyBackground(unit) && area.isPart(bounds)) {
                units.add(unit);
                badge.union(bounds);
            }
        }
        if (units.isEmpty()) {
            return null;
        }
        return new DurationBadge(host, badge, null, Collections.emptyList(), units);
    }

    /**
     * @param hostRect The host, relative to the root host.
     * @return Where the badge is about, relative to the root host, if the host is the whole thumbnail.
     */
    private static Rect estimateBadgeInHost(View host, Rect hostRect, String text) {
        Rect estimate = FeedViewCountPatch.estimateDurationBadge(host,
                new Rect(0, 0, host.getWidth(), host.getHeight()), text);
        estimate.offset(hostRect.left, hostRect.top);
        return estimate;
    }

    @Nullable
    private static DurationBadge createDurationBadge(ViewGroup root, ViewGroup host, String text) {
        Rect hostRect = new Rect();
        getRectIn(root, host, hostRect);
        Rect image = host != root ? FeedVideoCardsPatch.findBadgeImage(root, hostRect) : null;
        if (image != null && hostRect.width() * MIN_IMAGE_SIZE_OF_BADGE <= image.width()) {
            // A host only as large as the badge.
            return new DurationBadge(host, new Rect(0, 0, host.getWidth(), host.getHeight()), null,
                    Collections.emptyList(), null);
        }

        // The host of the whole thumbnail draws the badge, with drawables of its own. They are found near where
        // the badge is estimated to be.
        Rect thumbnail = FeedViewCountPatch.findThumbnailFrame(root).thumbnail();
        if (thumbnail == null) {
            // Such as of a mix, which is below the edges of the videos behind it.
            thumbnail = FeedVideoCardsPatch.findBadgeImage(root, estimateBadgeInHost(host, hostRect, text));
        }
        if (thumbnail == null) {
            return null;
        }
        thumbnail = new Rect(thumbnail);
        thumbnail.offset(-hostRect.left, -hostRect.top);
        if (!thumbnail.intersect(0, 0, host.getWidth(), host.getHeight())) {
            return null;
        }
        Rect estimate = FeedViewCountPatch.estimateDurationBadge(host, thumbnail, text);
        BadgeArea area = BadgeArea.around(host, estimate);

        Rect badge = new Rect();
        List<Drawable> drawables = new ArrayList<>();
        for (Drawable drawable : LithoMountedDrawables.find(host)) {
            Rect bounds = drawable.getBounds();
            if (!bounds.isEmpty() && area.isPart(bounds)) {
                drawables.add(drawable);
                badge.union(bounds);
            }
        }
        if (drawables.isEmpty()) {
            return null;
        }
        List<View> icons = new ArrayList<>();
        Rect iconRect = new Rect();
        for (int i = 0, count = host.getChildCount(); i < count; i++) {
            View child = host.getChildAt(i);
            if (!(child instanceof ImageView) || child.getVisibility() != View.VISIBLE) {
                continue;
            }
            getRectIn(host, child, iconRect);
            if (area.isPart(iconRect)) {
                icons.add(child);
                badge.union(iconRect);
            }
        }
        return new DurationBadge(host, badge, drawables, icons, null);
    }

    /**
     * Shows the badge of the inline player again, once the card that hid it draws no glass over it.
     */
    private static void showPlayerBadge(View root) {
        View card = playerBadgeCardRef.get();
        if (card != null && card != root) {
            return;
        }
        View hidden = hiddenPlayerBadgeRef.get();
        hiddenPlayerBadgeRef.clear();
        playerBadgeCardRef.clear();
        if (hidden != null) {
            hidden.setAlpha(1);
        }
    }

    /**
     * Draws the duration badge of the app as glass, on the overlay of the root host of the card,
     * or of the thumbnail of a compact video.
     */
    private static final class DurationGlass extends TranslucentDrawable {
        private final Glass glass = new Glass();
        private final Paint contentPaint = new Paint();
        private final Paint labelPaint = new Paint();
        private final Paint livePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float[] radii = new float[8];
        private final Rect hostRect = new Rect();
        private final Rect iconRect = new Rect();
        private final Rect badgeRect = new Rect();
        private final RectF rectF = new RectF();
        private final Rect candidate = new Rect();
        private final int[] location = new int[2];
        private final int[] rootLocation = new int[2];
        private WeakReference<View> rootRef = new WeakReference<>(null);
        private WeakReference<View> playerBadgeRef = new WeakReference<>(null);
        /** The view of the badge of the player that draws the time left. */
        private WeakReference<View> playerTimeRef = new WeakReference<>(null);
        @Nullable
        private DurationBadge badge;
        /** If a part of the badge was no longer drawn the last time, and the card is searched again. */
        private boolean lostBadge;
        /**
         * If the badge is a label, and the video of the card is shown without a badge of the player with the same
         * label. The badge of the player can have another text, such as of a live video, so the badges are left
         * to the app.
         */
        private boolean labelOfPlayingVideo;
        /** The host where the glass was drawn last, relative to the root host. */
        private final Rect drawnHostRect = new Rect();
        private final Rect movedHostRect = new Rect();
        /**
         * The observer of the window, while the host is translated, such as while a video is swiped to be removed
         * from a playlist. Only the translation of the host changes, which does not draw the root host and its overlay
         * again, so the root host is drawn again when the host moved.
         * RenderNext does not draw the root host when a view inside it starts to move,
         * so the observer is kept while the glass shows a badge drawn by RenderNext.
         */
        @Nullable
        private ViewTreeObserver translationObserver;
        private final ViewTreeObserver.OnPreDrawListener translationListener = () -> {
            try {
                View root = rootRef.get();
                DurationBadge shown = badge;
                boolean translated = false;
                if (root != null && shown != null && root.isAttachedToWindow() && ViewParents.isInside(shown.host, root)) {
                    translated = getRectIn(root, shown.host, movedHostRect);
                    if (!translated && shown.units != null) {
                        WeakReference<DurationGlass> glassRef = durationGlasses.get(root);
                        translated = glassRef != null && glassRef.get() == this;
                    }
                    if (!movedHostRect.equals(drawnHostRect)) {
                        // Stays until the host is drawn where it is not translated.
                        translated = true;
                        root.invalidate();
                    }
                    if (labelOfPlayingVideo) {
                        // Stays until the glass is drawn again.
                        translated = true;
                        // The player can show its badge later than the video.
                        if (!isPlayingInline(root)
                                || findPlayerBadge(root, rectF, findDurationText(shown.host)) != null) {
                            root.invalidate();
                        }
                    }
                }
                ViewTreeObserver observer = translationObserver;
                if (!translated && observer != null) {
                    translationObserver = null;
                    if (observer.isAlive()) {
                        observer.removeOnPreDrawListener(this.translationListener);
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "translationListener failure", ex);
            }
            return true;
        };

        DurationGlass() {
            contentPaint.setColorFilter(WHITE_CONTENT_COLORS);
            labelPaint.setColorFilter(WHITE_LABEL_COLORS);
            livePaint.setColor(LIVE_COLOR);
        }

        /**
         * Hides the badge of the inline player that shows the time left, as the glass of the card shows the time.
         */
        private void hidePlayerBadge(View root, @Nullable View found) {
            View hidden = hiddenPlayerBadgeRef.get();
            if (hidden != null && hidden != found) {
                hidden.setAlpha(1);
            }
            hiddenPlayerBadgeRef = new WeakReference<>(found);
            playerBadgeCardRef = new WeakReference<>(found != null ? root : null);
            if (found != null && found.getAlpha() > 0) {
                found.setAlpha(0);
            }
        }

        /**
         * Finds the badge of the inline player that shows the time left, or the label of the card,
         * at the place of the badge of the card.
         *
         * @param badge The badge of the card, relative to the root host.
         * @param label The label the badge of the player must show, or null for the time left.
         * @return The badge of the player, or null if not found.
         */
        @Nullable
        private View findPlayerBadge(View root, RectF badge, @Nullable String label) {
            root.getLocationInWindow(rootLocation);
            View cached = playerBadgeRef.get();
            // The view of the badge is used again for the next videos, which can have another label.
            if (cached != null && isPlayerBadge(root, cached, badge)
                    && (label == null || showsLabel(playerTimeRef.get(), label))) {
                return cached;
            }
            View found = findPlayerBadge(root, root.getRootView(), badge, label);
            playerBadgeRef = new WeakReference<>(found);
            return found;
        }

        @Nullable
        private View findPlayerBadge(View root, View view, RectF badge, @Nullable String label) {
            if (view == root || view.getVisibility() != View.VISIBLE
                    // The cards of the list, which are not the player.
                    || (label != null && ElementHostsPatch.isElementHost(view))) {
                return null;
            }
            if (label == null ? showsDuration(view, false) : showsLabel(view, label)) {
                // The badge is the text with the background of its parent, if the parent is not larger than a badge.
                View badgeView = view;
                while (badgeView.getParent() instanceof View parent && parent != root
                        && isBadgeSized(parent, badge)) {
                    badgeView = parent;
                }
                if (!isPlayerBadge(root, badgeView, badge)) {
                    return null;
                }
                playerTimeRef = new WeakReference<>(view);
                return badgeView;
            }
            if (view instanceof ViewGroup group) {
                for (int i = 0, count = group.getChildCount(); i < count; i++) {
                    View found = findPlayerBadge(root, group.getChildAt(i), badge, label);
                    if (found != null) {
                        return found;
                    }
                }
            }
            return null;
        }

        /**
         * @param labels If the view can also show a label in place of the duration, such as of a Short.
         */
        private static boolean showsDuration(View view, boolean labels) {
            String text = null;
            if (view instanceof TextView textView) {
                CharSequence chars = textView.getText();
                if (chars != null) {
                    text = chars.toString().trim();
                }
            } else if (ElementHostsPatch.isElementHost(view)) {
                text = findDurationText(view);
            }
            return text != null && (FeedVideoCardsPatch.isDurationText(text)
                    || (labels && FeedVideoCardsPatch.getBadgeLabel(text) != null));
        }

        private static boolean showsLabel(@Nullable View view, String label) {
            return view instanceof TextView textView && textView.getText() != null
                    && label.equalsIgnoreCase(textView.getText().toString().trim());
        }

        private static boolean isPlayingInline(View root) {
            return root instanceof ViewGroup card && ElementHostsPatch.isElementHost(card)
                    && FeedVideoCardsPatch.isCardPlayingInline(card);
        }

        private static boolean isBadgeSized(View view, RectF badge) {
            return view.getWidth() <= badge.width() * MAX_BADGE_PART_OF_ESTIMATE
                    && view.getHeight() <= badge.height() * MAX_BADGE_PART_OF_ESTIMATE;
        }

        /**
         * @param badge The badge of the card, relative to the root host, which {@link #rootLocation} is the location of.
         * @return If the view is a badge of the player over the badge of the card.
         */
        private boolean isPlayerBadge(View root, View view, RectF badge) {
            if (!view.isAttachedToWindow() || !view.isShown() || ViewParents.isInside(view, root) || !isBadgeSized(view, badge)) {
                return false;
            }
            view.getLocationInWindow(location);
            candidate.set(location[0] - rootLocation[0], location[1] - rootLocation[1], 0, 0);
            candidate.right = candidate.left + view.getWidth();
            candidate.bottom = candidate.top + view.getHeight();
            final int slop = Math.round(BADGE_PART_SLOP_DP * view.getResources().getDisplayMetrics().density);
            return badge.intersects(candidate.left - slop, candidate.top - slop,
                    candidate.right + slop, candidate.bottom + slop);
        }

        void setBadge(View root, DurationBadge newBadge) {
            rootRef = new WeakReference<>(root);
            badge = newBadge;
            // The text of the badge can change, such as when the card shows another video.
            watch(newBadge.host, root);
            getRectIn(root, newBadge.host, hostRect);
            Rect bounds = new Rect(newBadge.rect);
            bounds.offset(hostRect.left, hostRect.top);
            for (BadgePart background : newBadge.backgrounds) {
                watch(background.view, root);
                unionBackground(root, background, bounds);
            }
            for (BadgePart content : newBadge.contents) {
                watch(content.view, root);
            }
            setBounds(bounds);
            invalidateSelf();
        }

        /**
         * @return If the host still shows the badge, as when it was found.
         */
        private boolean isShown(View root, DurationBadge shown) {
            View host = shown.host;
            if (!isShownIn(host, root) || !showsDuration(host, true)) {
                return false;
            }
            if (shown.units != null) {
                for (Object unit : shown.units) {
                    if (!RenderNextElementsPatch.isDrawnBy(host, unit)) {
                        return false;
                    }
                }
            }
            if (shown.drawables != null) {
                for (Drawable drawable : shown.drawables) {
                    if (drawable.getCallback() != host) {
                        return false;
                    }
                }
            }
            for (View icon : shown.icons) {
                if (icon.getParent() != host || !isShownIn(icon, host)) {
                    return false;
                }
            }
            return isShown(root, shown.backgrounds) && isShown(root, shown.contents);
        }

        private static boolean isShown(View root, List<BadgePart> parts) {
            for (BadgePart part : parts) {
                if (!isShownIn(part.view, root) || !part.isDrawn()) {
                    return false;
                }
            }
            return true;
        }

        /**
         * Adds a background of the badge to the rect, relative to the root host.
         */
        private void unionBackground(View root, BadgePart background, Rect rect) {
            getRectIn(root, background.view, iconRect);
            Rect bounds = background.getBounds();
            rect.union(bounds.left + iconRect.left, bounds.top + iconRect.top,
                    bounds.right + iconRect.left, bounds.bottom + iconRect.top);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            if (isDrawingCopy()) {
                return;
            }
            View root = rootRef.get();
            DurationBadge shown = badge;
            if (root == null || shown == null || !isShown(root, shown)) {
                labelOfPlayingVideo = false;
                if (root != null && !isPlayingInline(root)) {
                    showPlayerBadge(root);
                }
                glass.clearBlur();
                if (!lostBadge && root instanceof ViewGroup card && shown != null
                        && ElementHostsPatch.isElementHost(card)) {
                    // A part of the badge is no longer drawn, or is drawn by another view now. Searched again only once,
                    // as the card is drawn many times without the badge while its video plays.
                    lostBadge = true;
                    FeedVideoCardsPatch.scheduleRetry(card);
                    Logger.printDebug(() -> "Glass NOT drawn: a part of the badge is no longer drawn: "
                            + shown.describe() + ", card: " + describeCard(card));
                }
                return;
            }
            lostBadge = false;
            View host = shown.host;
            String text = findDurationText(host);
            Boolean live = text == null ? null : FeedVideoCardsPatch.getBadgeLabel(text);
            final boolean translated = getRectIn(root, host, hostRect);
            shown.getBadgeRect(badgeRect, iconRect);
            final boolean empty = badgeRect.isEmpty();
            badgeRect.offset(hostRect.left, hostRect.top);
            for (BadgePart background : shown.backgrounds) {
                unionBackground(root, background, badgeRect);
            }
            rectF.set(badgeRect);
            View playerLabel = null;
            labelOfPlayingVideo = false;
            // Until the video is shown, the glass is over the thumbnail.
            if (live != null && isPlayingInline(root) && isOverSurfaceView(root, rectF)) {
                playerLabel = findPlayerBadge(root, rectF, text);
                labelOfPlayingVideo = playerLabel == null;
            }
            if ((translated || shown.units != null || labelOfPlayingVideo)
                    && translationObserver == null) {
                ViewTreeObserver observer = root.getViewTreeObserver();
                if (observer.isAlive()) {
                    translationObserver = observer;
                    observer.addOnPreDrawListener(translationListener);
                }
            }
            drawnHostRect.set(hostRect);
            if (labelOfPlayingVideo) {
                glass.clearBlur();
                showPlayerBadge(root);
                return;
            }
            if (empty) {
                glass.clearBlur();
                return;
            }
            View shownPlayerTime = live == null && glass.drewOverVideo && hiddenPlayerBadgeRef.get() != null
                    && playerBadgeCardRef.get() == root ? playerTimeRef.get() : null;
            if (shownPlayerTime != null) {
                // The time left can be wider than the duration, such as with the music note of a music video.
                // The badge grows away from the edge of the thumbnail it is at.
                final float extraWidth = shownPlayerTime.getWidth() - rectF.width();
                if (extraWidth > 0) {
                    if (rectF.centerX() > root.getWidth() / 2f) {
                        rectF.left -= extraWidth;
                    } else {
                        rectF.right += extraWidth;
                    }
                }
            }
            final float radius = getCornerRadius(rectF.height());
            Arrays.fill(radii, radius);
            if (!glass.draw(canvas, root, rectF, radii, 0, 0, 255, true)) {
                showPlayerBadge(root);
                return;
            }
            View playerTime = null;
            // While the app fades the card out, the player shows its own badge.
            if (glass.drewOverVideo && glass.shownBlurAlpha > 0) {
                View playerBadge = live == null ? findPlayerBadge(root, rectF, null) : playerLabel;
                hidePlayerBadge(root, playerBadge);
                if (playerBadge != null) {
                    if (live == null) {
                        playerTime = playerTimeRef.get();
                    } else {
                        // The badge of the card shows the same label. Drawn again if the label of the player changes.
                        watch(playerTimeRef.get(), root);
                    }
                }
            } else {
                showPlayerBadge(root);
            }
            if (Boolean.TRUE.equals(live)) {
                canvas.drawRoundRect(rectF, radius, radius, livePaint);
            }
            final int saveCount = canvas.saveLayer(rectF, live == null ? contentPaint : labelPaint);
            if (playerTime != null) {
                if (playerTime != shownPlayerTime && playerTime.getWidth() > rectF.width()) {
                    // The glass is as wide as the time left once it is drawn again.
                    root.postInvalidateOnAnimation();
                }
                // The badge of the card keeps the duration, and the badge of the player shows the time left.
                watch(playerTime, root);
                canvas.translate(rectF.centerX() - playerTime.getWidth() / 2f,
                        rectF.centerY() - playerTime.getHeight() / 2f);
                drawCopy(canvas, playerTime);
                canvas.restoreToCount(saveCount);
                return;
            }
            for (BadgePart content : shown.contents) {
                getRectIn(root, content.view, iconRect);
                final int contentSaveCount = canvas.save();
                canvas.translate(iconRect.left, iconRect.top);
                content.draw(canvas);
                canvas.restoreToCount(contentSaveCount);
            }
            canvas.translate(hostRect.left, hostRect.top);
            if (shown.units != null) {
                for (Object unit : shown.units) {
                    RenderNextElementsPatch.drawUnit(unit, canvas);
                }
            } else if (shown.drawables == null) {
                drawCopy(canvas, host);
            } else {
                for (Drawable drawable : shown.drawables) {
                    drawable.draw(canvas);
                }
                for (View icon : shown.icons) {
                    getRectIn(host, icon, iconRect);
                    final int iconSaveCount = canvas.save();
                    canvas.translate(iconRect.left, iconRect.top);
                    drawCopy(canvas, icon);
                    canvas.restoreToCount(iconSaveCount);
                }
            }
            canvas.restoreToCount(saveCount);
        }
    }

    // endregion
}
