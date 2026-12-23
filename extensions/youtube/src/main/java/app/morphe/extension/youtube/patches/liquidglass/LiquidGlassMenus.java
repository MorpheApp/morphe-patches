/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.liquidglass;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RecordingCanvas;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.os.Build;
import android.os.SystemClock;
import android.view.SurfaceView;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.glassmenus.GlassMenusPatch;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.glass.GlassBackdrop;
import app.morphe.extension.youtube.ambientlight.AmbientLightController;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassEngine.Params;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassEngine.Style;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassEngine.Surface;
import app.morphe.extension.youtube.patches.utils.BackgroundHandler;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.ShortsPlayerState;
import app.morphe.extension.youtube.shared.VideoSurfaces;

/**
 * Draws the glass menus (bottom sheets, popup menus, dialogs and the sheets of Morphe) as liquid glass, in place of
 * the blur behind them.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
public final class LiquidGlassMenus implements GlassMenusPatch.BackdropRenderer {

    /**
     * The size of the copy of the app behind a menu. The blur hides that it is small.
     */
    private static final float APP_SCALE = 0.5f;
    private static final int VIDEO_COPY_MAX_SIZE = 320;
    private static final float VIDEO_MIN_BLUR_DP = 6.5f;
    /**
     * How often what does not tell when it changes is copied again: the ambient light, and the controls over a video,
     * which would draw the menu again too often. Also how often the video is searched.
     */
    private static final long UPDATE_INTERVAL_MS = 450;
    /**
     * The least time between two copies of the video. A copy is only started after the last one was drawn, so a slow
     * device copies less often.
     */
    private static final long VIDEO_INTERVAL_MS = 33;
    /**
     * After this many copies that are all the same the video is paused, and is only copied with each update.
     */
    private static final int MAX_SAME_COPIES = 12;
    /**
     * After this many failed copies the video is not copied again, such as a video with DRM.
     */
    private static final int MAX_FAILED_COPIES = 3;

    private static final int PAGE_COLOR_OVER_VIDEO = 0xFF0A0D12;
    private static final int TINT_DARK = 0xFF151922;
    private static final int TINT_LIGHT = 0xFFF7FAFF;
    private static final int TINT_WITHOUT_COPY = 0xFF101520;
    /**
     * Added to the tint and the blur of the settings, as menus have small text.
     */
    private static final float ADDED_TINT_DARK = 0.10f;
    private static final float ADDED_TINT_LIGHT = 0.12f;
    private static final float ADDED_BLUR_DP = 2.5f;
    private static final float MAX_BLUR_DP = 18;
    private static final float MAX_DIM = 0.65f;
    private static final float MAX_DIM_OVER_VIDEO = 0.18f;

    private static final Params PARAMS = new Params();
    private static final RectF SHAPE = new RectF();
    private static final Rect AREA = new Rect();
    private static final Rect SCRATCH = new Rect();
    private static final Matrix MENU_TO_APP = new Matrix();
    private static final RectF BOUNDS_IN_APP = new RectF();
    private static final Paint VIDEO_PAINT = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private static final Paint CLEAR_PAINT = new Paint();

    static {
        CLEAR_PAINT.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
    }

    private static final BackgroundHandler WORKER = new BackgroundHandler("LiquidGlassMenus");

    /**
     * The open menus that were drawn. Removed when the menu is detached.
     */
    private static final Map<View, MenuGlass> OPEN_MENUS = new HashMap<>();

    private LiquidGlassMenus() {
    }

    /**
     * Injection point. Called when the main activity is created.
     */
    @SuppressWarnings("unused")
    public static void initialize() {
        if (LiquidGlassEngine.SUPPORTED) {
            GlassMenusPatch.setBackdropRenderer(new LiquidGlassMenus());
        }
    }

    /**
     * Draws the open menus again after the settings changed.
     */
    static void invalidateActive() {
        for (MenuGlass glass : OPEN_MENUS.values()) {
            glass.failedCopies = 0;
            glass.menu.invalidate();
        }
    }

    /**
     * @return If most of what is behind a menu is a video, which is always dark around it.
     */
    private static boolean isOverVideoPlayer() {
        if (ShortsPlayerState.isOpen()) return true;
        PlayerType type = PlayerType.getCurrent();
        return type == PlayerType.WATCH_WHILE_FULLSCREEN
                || type == PlayerType.WATCH_WHILE_SLIDING_MAXIMIZED_FULLSCREEN;
    }

    @Override
    public boolean isActive() {
        return LiquidGlassSettings.isMenusActive();
    }

    @Override
    public boolean useSystemBlur(View menu) {
        if (!isOverVideoPlayer()) return false;
        MenuGlass glass = OPEN_MENUS.get(menu);
        return glass == null || glass.shownVideo == null;
    }

    @Override
    public boolean onAppDraw(View menu) {
        MenuGlass glass = OPEN_MENUS.get(menu);
        // The menu is drawn again after the app was copied.
        if (glass != null) glass.onAppDraw();
        return false;
    }

    @Override
    public boolean drawBackdrop(Canvas canvas, Rect bounds, View menu, View app, Matrix appToMenu,
                                boolean systemBlurred, float dimAmount,
                                float cornerRadius, boolean roundTop, boolean roundBottom) {
        if (bounds.isEmpty() || !menu.isAttachedToWindow() || app.getWidth() <= 0 || app.getHeight() <= 0) {
            return false;
        }
        final int saveCount = canvas.save();
        try {
            MenuGlass glass = OPEN_MENUS.get(menu);
            if (glass == null) {
                glass = new MenuGlass(menu);
                OPEN_MENUS.put(menu, glass);
            }
            final boolean overVideo = isOverVideoPlayer();
            final boolean isDark = overVideo || Utils.isDarkModeEnabled();
            final float density = menu.getResources().getDisplayMetrics().density;
            final float tint = LiquidGlassSettings.tintOpacityPercent / 100f;

            PARAMS.setLook(Style.MENU, bounds.height(), density);
            PARAMS.topRadius = roundTop ? cornerRadius : 0;
            PARAMS.bottomRadius = roundBottom ? cornerRadius : 0;
            PARAMS.dockedBottom = !roundBottom;
            PARAMS.isDark = isDark;
            // The app is copied with the blur.
            PARAMS.frostPx = 0;
            final boolean showsApp = !systemBlurred && (!overVideo || glass.shownVideo != null);
            if (showsApp) {
                PARAMS.tintColor = isDark ? TINT_DARK : TINT_LIGHT;
                PARAMS.tintAlpha = LiquidGlassEngine.clamp(tint + (isDark ? ADDED_TINT_DARK : ADDED_TINT_LIGHT),
                        0.16f, 0.72f);
                PARAMS.dimAmount = LiquidGlassEngine.clamp(dimAmount, 0, overVideo ? MAX_DIM_OVER_VIDEO : MAX_DIM);
            } else {
                // Until the video is copied, or if it cannot be.
                PARAMS.tintColor = TINT_WITHOUT_COPY;
                PARAMS.tintAlpha = systemBlurred
                        ? LiquidGlassEngine.clamp(0.24f + tint * 0.22f, 0.22f, 0.42f)
                        : LiquidGlassEngine.clamp(0.72f + tint * 0.16f, 0.68f, 0.86f);
                PARAMS.glossScale = Math.max(PARAMS.glossScale, 0.82f);
                PARAMS.rimScale = 1.12f;
            }

            SHAPE.set(bounds);
            PARAMS.getArea(SHAPE, density, AREA);
            canvas.clipRect(bounds);
            return glass.draw(canvas, bounds, app, appToMenu, showsApp, density);
        } catch (Exception ex) {
            Logger.printException(() -> "drawBackdrop failure", ex);
            return false;
        } finally {
            canvas.restoreToCount(saveCount);
        }
    }

    /**
     * The glass of one menu while it is attached, with a small blurred copy of the app behind it.
     * <p>
     * The copy refers to the drawings of the views of the app. A view that has to be drawn again is drawn by whoever
     * draws it first, and only that window is then updated, so the app is only copied right after it was drawn itself.
     * A menu that only moves is drawn with the last copy.
     */
    private static final class MenuGlass implements View.OnAttachStateChangeListener, GlassBackdrop.SurfaceDrawer {
        final View menu;
        private final Surface surface = new Surface();
        private final RenderNode node = new RenderNode("LiquidGlassMenu");
        private final RenderNode blurredNode = new RenderNode("LiquidGlassMenuBlurred");
        private final Runnable recordRunnable = this::recordOutdated;
        private final Runnable updateRunnable = this::update;
        private final Runnable videoRunnable = this::copyVideoAgain;
        /**
         * The shown copy of the video, or nothing before the first one. Composited directly under {@link #node}
         * inside {@link #blurredNode} so updating a video frame always invalidates the blur cache on every Android version.
         */
        private final RenderNode videoNode = new RenderNode("LiquidGlassMenuVideo");
        private final Matrix videoToNode = new Matrix();
        private boolean hasVideoTransform;
        /**
         * If the node of the app draws the hole for the video surface.
         */
        private boolean videoNodeDrawn;
        private WeakReference<View> appRef = new WeakReference<>(null);
        private final Rect boundsInApp = new Rect();
        private boolean detached;

        private int recordedWidth;
        private int recordedHeight;
        private int recordedPageColor;
        private float recordedBlur = Float.NaN;
        /**
         * If the app was drawn since it was last copied, and if it must be copied again.
         */
        private boolean appDrawn;
        private boolean outdated;

        private WeakReference<View> videoRef = new WeakReference<>(null);
        private boolean videoSearched;
        /**
         * The last copy of the video, and the bitmap for the next one.
         */
        @Nullable
        Bitmap shownVideo;
        @Nullable
        private Bitmap nextVideo;
        @Nullable
        private Bitmap previousVideo;
        @Nullable
        private Bitmap spareVideo;
        /**
         * The copies of the video that are in the node of the video, and that were in it when the menu was last drawn.
         * Neither is written to or recycled, as they can still be drawn.
         */
        @Nullable
        private Bitmap recordedVideo;
        @Nullable
        private Bitmap drawnVideo;
        private boolean copying;
        private int copyWidth;
        private int copyHeight;
        private long lastCopyTime;
        private int sameCopies;
        /**
         * Counted for one video of one size, and starts again with each opened menu.
         */
        int failedCopies;

        MenuGlass(View menu) {
            this.menu = menu;
            menu.addOnAttachStateChangeListener(this);
            menu.post(updateRunnable);
        }

        @Override
        public void onViewAttachedToWindow(@NonNull View view) {
        }

        @Override
        public void onViewDetachedFromWindow(@NonNull View view) {
            detached = true;
            OPEN_MENUS.remove(menu);
            menu.removeOnAttachStateChangeListener(this);
            menu.removeCallbacks(recordRunnable);
            menu.removeCallbacks(updateRunnable);
            menu.removeCallbacks(videoRunnable);
            node.discardDisplayList();
            blurredNode.discardDisplayList();
            videoNode.discardDisplayList();
            // The shown copy can still be drawn by the last frame of the menu, so it is left to the garbage collector.
            recycleNextVideo();
        }

        /**
         * @param showsApp If the app is drawn behind the glass, and not only the tint and the highlights.
         */
        boolean draw(Canvas canvas, Rect bounds, View app, Matrix appToMenu, boolean showsApp, float density) {
            appRef = new WeakReference<>(app);
            if (appToMenu.invert(MENU_TO_APP)) {
                BOUNDS_IN_APP.set(bounds);
                MENU_TO_APP.mapRect(BOUNDS_IN_APP);
                BOUNDS_IN_APP.roundOut(boundsInApp);
            }
            if (shownVideo == null && failedCopies == 0) {
                // Not left to the next update, as the video would be missing while the menu opens.
                if (!videoSearched) findVideo(app);
                copyVideoBehind();
            }
            if (!showsApp) {
                drawnVideo = null;
                return surface.render(canvas, SHAPE, AREA, density, PARAMS, null);
            }

            if (!blurredNode.hasDisplayList() || !node.hasDisplayList()
                    || recordedWidth != app.getWidth() || recordedHeight != app.getHeight()
                    || recordedPageColor != pageColor() || recordedBlur != blurRadius()) {
                record(app);
            }
            if (drawnVideo != recordedVideo) {
                drawnVideo = recordedVideo;
                // The copy that was drawn before can be written to again.
                scheduleVideoCopy();
            }
            return surface.render(canvas, SHAPE, AREA, density, PARAMS, backdrop -> {
                backdrop.concat(appToMenu);
                backdrop.scale(1 / APP_SCALE, 1 / APP_SCALE);
                backdrop.drawRenderNode(blurredNode);
            });
        }

        private static int pageColor() {
            return isOverVideoPlayer() ? PAGE_COLOR_OVER_VIDEO : ThemeUtils.getAppBackgroundColor();
        }

        private float blurRadius() {
            float blurDp = LiquidGlassSettings.blurDp + ADDED_BLUR_DP;
            if (shownVideo != null) {
                blurDp = Math.max(blurDp, VIDEO_MIN_BLUR_DP);
            }
            return Math.min(MAX_BLUR_DP, blurDp) * APP_SCALE
                    * menu.getResources().getDisplayMetrics().density;
        }

        /**
         * Copies the window of the app.
         */
        private void record(View app) {
            outdated = false;
            appDrawn = false;
            recordedWidth = app.getWidth();
            recordedHeight = app.getHeight();
            recordedPageColor = pageColor();
            videoNodeDrawn = false;
            hasVideoTransform = false;
            recordedVideo = null;
            final int scaledW = (int) Math.ceil(recordedWidth * APP_SCALE);
            final int scaledH = (int) Math.ceil(recordedHeight * APP_SCALE);
            node.setPosition(0, 0, scaledW, scaledH);
            RecordingCanvas canvas = node.beginRecording();
            try {
                canvas.scale(APP_SCALE, APP_SCALE);
                // The window is cleared where a surface below it is shown, leaving a clean window for videoNode underneath.
                final int saveCount = canvas.saveLayer(0, 0, recordedWidth, recordedHeight, null);
                GlassBackdrop.drawLive(canvas, app, this);
                canvas.restoreToCount(saveCount);
            } finally {
                node.endRecording();
            }
            recordBlurred();
        }

        private void recordBlurred() {
            final int scaledW = (int) Math.ceil(recordedWidth * APP_SCALE);
            final int scaledH = (int) Math.ceil(recordedHeight * APP_SCALE);
            if (scaledW <= 0 || scaledH <= 0) return;

            final float blur = blurRadius();
            if (blur != recordedBlur) {
                recordedBlur = blur;
                blurredNode.setRenderEffect(RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP));
            }
            blurredNode.setPosition(0, 0, scaledW, scaledH);
            RecordingCanvas canvas = blurredNode.beginRecording();
            try {
                canvas.drawColor(recordedPageColor);
                if (!isOverVideoPlayer()) {
                    final int ambSave = canvas.save();
                    canvas.scale(APP_SCALE, APP_SCALE);
                    AmbientLightController.drawSurfaceLight(canvas);
                    canvas.restoreToCount(ambSave);
                }
                if (hasVideoTransform && videoNode.hasDisplayList()) {
                    final int vidSave = canvas.save();
                    canvas.concat(videoToNode);
                    canvas.drawRenderNode(videoNode);
                    canvas.restoreToCount(vidSave);
                }
                canvas.drawRenderNode(node);
            } finally {
                blurredNode.endRecording();
            }
        }

        @Override
        public void drawSurface(Canvas canvas, View surfaceView) {
            SCRATCH.set(0, 0, surfaceView.getWidth(), surfaceView.getHeight());
            canvas.drawRect(SCRATCH, CLEAR_PAINT);
            if (surfaceView == videoRef.get()) {
                canvas.getMatrix(videoToNode);
                hasVideoTransform = true;
                videoNode.setPosition(SCRATCH);
                recordVideo(shownVideo);
                videoNodeDrawn = true;
            }
        }

        private void recordVideo(@Nullable Bitmap video) {
            RecordingCanvas canvas = videoNode.beginRecording();
            try {
                SCRATCH.set(0, 0, videoNode.getWidth(), videoNode.getHeight());
                if (video != null) canvas.drawBitmap(video, null, SCRATCH, VIDEO_PAINT);
            } finally {
                videoNode.endRecording();
            }
            recordedVideo = video;
        }

        /**
         * Called before the app is drawn.
         */
        void onAppDraw() {
            appDrawn = true;
            // The controls over a video can change on every frame, so they are only copied with each update.
            if (!isOverVideoPlayer()) outdated = true;
            if (outdated) {
                menu.removeCallbacks(recordRunnable);
                menu.post(recordRunnable);
            }
        }

        private void recordOutdated() {
            try {
                View app = appRef.get();
                if (!outdated || detached || app == null || !app.isAttachedToWindow() || !isShown()) return;
                record(app);
                menu.invalidate();
            } catch (Exception ex) {
                Logger.printException(() -> "Could not copy the app behind the menu", ex);
            }
        }

        private void recordAgain() {
            outdated = true;
            View app = appRef.get();
            // Otherwise it is copied after it was drawn.
            if (app != null && !app.isDirty()) recordOutdated();
        }

        private boolean isShown() {
            return LiquidGlassSettings.isMenusActive() && menu.getWindowVisibility() == View.VISIBLE && menu.isShown();
        }

        private void update() {
            try {
                View app = appRef.get();
                if (app != null && app.isAttachedToWindow() && isShown()) {
                    final boolean overVideo = isOverVideoPlayer();
                    findVideo(app);
                    copyVideoBehind();
                    if (!overVideo) AmbientLightController.copySurfaceLight(this::recordAgain);
                    if (appDrawn || outdated) recordAgain();
                }
            } catch (Exception ex) {
                Logger.printException(() -> "Could not update the menu", ex);
            }
            menu.postDelayed(updateRunnable, UPDATE_INTERVAL_MS);
        }

        private static long visibleArea(View view) {
            return view.getGlobalVisibleRect(SCRATCH) ? (long) SCRATCH.width() * SCRATCH.height() : 0;
        }

        private void findVideo(View app) {
            videoSearched = true;
            View video = VideoSurfaces.findLargestSurface(app, MenuGlass::visibleArea);
            if (video != videoRef.get()) {
                videoRef = new WeakReference<>(video);
                // It draws the node where the last video is.
                videoNodeDrawn = false;
                failedCopies = 0;
                if (shownVideo != null) {
                    // Not a copy of another video.
                    recycleNextVideo();
                    nextVideo = shownVideo;
                    shownVideo = null;
                    recordAgain();
                }
            }
        }

        private void copyVideoBehind() {
            View video = videoRef.get();
            if (video != null && video.isAttachedToWindow() && (isOverVideoPlayer()
                    || (video.getGlobalVisibleRect(SCRATCH) && Rect.intersects(SCRATCH, boundsInApp)))) {
                copyVideo(video);
            }
        }

        private void scheduleVideoCopy() {
            // A texture view is copied on the main thread, so it is only copied with each update.
            if (!(videoRef.get() instanceof SurfaceView)) return;
            menu.removeCallbacks(videoRunnable);
            menu.postDelayed(videoRunnable,
                    Math.max(0, lastCopyTime + VIDEO_INTERVAL_MS - SystemClock.uptimeMillis()));
        }

        private void copyVideoAgain() {
            try {
                if (isShown()) copyVideoBehind();
            } catch (Exception ex) {
                Logger.printException(() -> "Could not copy the video again", ex);
            }
        }

        private boolean isNextVideoDrawn() {
            return nextVideo != null && (nextVideo == recordedVideo || nextVideo == drawnVideo);
        }

        private void recycleNextVideo() {
            // A bitmap that is being copied to or still held by a display list is left untouched.
            if (nextVideo != null && !copying && !isNextVideoDrawn()) {
                nextVideo.recycle();
            }
            nextVideo = null;
            if (previousVideo != null && previousVideo != recordedVideo && previousVideo != drawnVideo) {
                previousVideo.recycle();
            }
            previousVideo = null;
            if (spareVideo != null && spareVideo != recordedVideo && spareVideo != drawnVideo) {
                spareVideo.recycle();
            }
            spareVideo = null;
        }

        private void copyVideo(View video) {
            final float scale = Math.min(1, VIDEO_COPY_MAX_SIZE / (float) Math.max(video.getWidth(), video.getHeight()));
            final int width = Math.max(1, Math.round(video.getWidth() * scale));
            final int height = Math.max(1, Math.round(video.getHeight() * scale));
            if (width != copyWidth || height != copyHeight) {
                copyWidth = width;
                copyHeight = height;
                failedCopies = 0;
            }
            if (copying || failedCopies >= MAX_FAILED_COPIES) return;

            // Rotate through 3 buffers (shown -> previous -> spare) so PixelCopy never writes to a
            // bitmap that RenderThread is still rasterizing from the previous frame.
            Bitmap bitmap = null;
            if (spareVideo != null && !spareVideo.isRecycled()
                    && spareVideo != recordedVideo && spareVideo != drawnVideo) {
                bitmap = spareVideo;
                spareVideo = null;
            } else if (nextVideo != null && !nextVideo.isRecycled() && !isNextVideoDrawn()) {
                bitmap = nextVideo;
                nextVideo = null;
            }
            if (bitmap == null || bitmap.getWidth() != width || bitmap.getHeight() != height) {
                if (bitmap != null && !bitmap.isRecycled() && bitmap != recordedVideo && bitmap != drawnVideo) {
                    bitmap.recycle();
                }
                if (previousVideo != null && (previousVideo.getWidth() != width || previousVideo.getHeight() != height)
                        && previousVideo != recordedVideo && previousVideo != drawnVideo) {
                    previousVideo.recycle();
                    previousVideo = null;
                }
                bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            }
            nextVideo = bitmap;
            copying = true;
            lastCopyTime = SystemClock.uptimeMillis();
            Bitmap target = bitmap;
            VideoSurfaces.copy(video, target, WORKER.get(), copied -> onCopied(video, target, copied));
        }

        private void onCopied(View video, Bitmap bitmap, boolean copied) {
            copying = false;
            if (detached || bitmap != nextVideo) {
                bitmap.recycle();
                return;
            }
            nextVideo = null;
            if (!copied) {
                if (spareVideo == null && !bitmap.isRecycled()) {
                    spareVideo = bitmap;
                } else {
                    bitmap.recycle();
                }
                failedCopies++;
                Logger.printDebug(() -> "Could not copy the video behind the menu");
                return;
            }
            failedCopies = 0;
            if (video != videoRef.get()) {
                bitmap.recycle();
                return;
            }
            // Fast 8x8 sampled check on UI thread instead of comparing every pixel of the bitmap.
            if (shownVideo != null && isSameSampledFrame(bitmap, shownVideo)) {
                if (spareVideo == null) {
                    spareVideo = bitmap;
                } else {
                    bitmap.recycle();
                }
                if (sameCopies < MAX_SAME_COPIES) {
                    sameCopies++;
                    scheduleVideoCopy();
                }
                return;
            }
            sameCopies = 0;
            if (previousVideo != null && previousVideo != recordedVideo && previousVideo != drawnVideo) {
                if (spareVideo != null && spareVideo != recordedVideo && spareVideo != drawnVideo
                        && !spareVideo.isRecycled()) {
                    spareVideo.recycle();
                }
                spareVideo = previousVideo;
            }
            previousVideo = shownVideo;
            shownVideo = bitmap;
            if (videoNodeDrawn && hasVideoTransform && isShown()) {
                recordVideo(bitmap);
                recordBlurred();
                menu.invalidate();
            } else {
                recordAgain();
                if (previousVideo == null && isShown()) {
                    menu.invalidate();
                }
            }
        }

        private static boolean isSameSampledFrame(Bitmap a, Bitmap b) {
            final int w = a.getWidth();
            final int h = a.getHeight();
            if (w != b.getWidth() || h != b.getHeight() || w <= 0 || h <= 0) return false;
            final int stepX = Math.max(1, w / 8);
            final int stepY = Math.max(1, h / 8);
            for (int y = stepY / 2; y < h; y += stepY) {
                for (int x = stepX / 2; x < w; x += stepX) {
                    if (a.getPixel(x, y) != b.getPixel(x, y)) return false;
                }
            }
            return true;
        }
    }
}
