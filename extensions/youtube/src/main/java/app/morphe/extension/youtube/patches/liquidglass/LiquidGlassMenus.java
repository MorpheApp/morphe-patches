/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.liquidglass;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RecordingCanvas;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.os.SystemClock;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.glassmenus.GlassMenusPatch;
import app.morphe.extension.shared.ui.glass.GlassBackdrop;
import app.morphe.extension.youtube.ambientlight.LightSurface;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.ShortsPlayerState;

/**
 * Draws the glass menus (bottom sheets, popup menus, dialogs and the sheets of Morphe)
 * as liquid glass, in place of the blur behind them.
 */
@SuppressWarnings("unused")
public final class LiquidGlassMenus implements GlassMenusPatch.BackdropRenderer {

    private static final float DEFAULT_CORNER_RADIUS_DP = 20f;
    private static final float MAX_DIM_AMOUNT = 0.65f;
    private static final float SNAPSHOT_SCALE = 0.5f;
    private static final long APP_SNAPSHOT_INTERVAL_MS = 380L;
    private static final long OPEN_SETTLE_MS = 480L;
    private static final long VIDEO_COPY_INTERVAL_MS = 450L;
    private static final int VIDEO_COPY_MAX_DIM = 280;

    private static final Paint VIDEO_PAINT = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private static final int[] APP_LOC = new int[2];
    private static final int[] SV_LOC = new int[2];

    private static volatile Handler videoCopyHandler;

    private static Handler getVideoCopyHandler() {
        Handler h = videoCopyHandler;
        if (h == null) {
            synchronized (LiquidGlassMenus.class) {
                h = videoCopyHandler;
                if (h == null) {
                    HandlerThread thread = new HandlerThread("LiquidGlassVideoCopy", Process.THREAD_PRIORITY_BACKGROUND);
                    thread.start();
                    h = new Handler(thread.getLooper());
                    videoCopyHandler = h;
                }
            }
        }
        return h;
    }

    private static final class MenuCache {
        final LiquidGlassEngine.Surface surface = new LiquidGlassEngine.Surface("LiquidGlassMenu");
        Object snapshotNode; // RenderNode on API 33+
        int appW;
        int appH;
        int snapW;
        int snapH;
        int pageBg;
        float frostPx = Float.NaN;
        long openMs = SystemClock.uptimeMillis();
        long lastCaptureMs;
        int lastAppOffsetY = Integer.MIN_VALUE;
        boolean hasSnapshot;
        boolean appDirty = true;

        // Async PixelCopy frame for playing SurfaceViews (Shorts, Fullscreen, Watch player).
        volatile Bitmap videoBitmap;
        final Rect videoBoundsInApp = new Rect();
        volatile boolean hasVideoBitmap;
        volatile boolean videoCopyInFlight;
        volatile boolean videoCopyBlocked;
        long lastVideoCopyMs;
    }

    private static final Map<View, MenuCache> CACHES = new WeakHashMap<>();
    private static final RectF SCRATCH_RECT = new RectF();
    private static final LiquidGlassEngine.Params PARAMS = new LiquidGlassEngine.Params();

    /**
     * The menus drawn since the settings last changed, drawn again when they change.
     */
    private static final Map<View, Boolean> ACTIVE_MENUS = new WeakHashMap<>();

    private LiquidGlassMenus() {
    }

    /**
     * Injection point. Called when the main activity is created.
     */
    public static void initialize() {
        GlassMenusPatch.setBackdropRenderer(new LiquidGlassMenus());
    }

    static void invalidateActive() {
        for (MenuCache cache : CACHES.values()) {
            cache.appDirty = true;
        }
        for (View menu : ACTIVE_MENUS.keySet()) {
            menu.post(menu::invalidate);
        }
    }

    public static void onAmbientLightUpdated() {
        Utils.runOnMainThreadNowOrLater(LiquidGlassMenus::invalidateActive);
    }

    /**
     * Fullscreen video and Shorts play on a SurfaceView behind the window; when PixelCopy can sample
     * a video frame we render the real blurred/refracted video behind the sheet, falling back cleanly
     * to system window blur when PixelCopy is blocked (e.g. DRM).
     */
    private static boolean isOverVideoPlayer() {
        if (ShortsPlayerState.isOpen()) {
            return true;
        }
        PlayerType type = PlayerType.getCurrent();
        return type == PlayerType.WATCH_WHILE_FULLSCREEN
                || type == PlayerType.WATCH_WHILE_SLIDING_MAXIMIZED_FULLSCREEN;
    }

    private static boolean isVideoVisible() {
        if (isOverVideoPlayer()) {
            return true;
        }
        return PlayerType.getCurrent() == PlayerType.WATCH_WHILE_MAXIMIZED;
    }

    @Override
    public boolean isActive() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && LiquidGlassSettings.isMenusActive();
    }

    @Override
    public boolean useSystemBlur(View menu) {
        if (!isOverVideoPlayer()) {
            return false;
        }
        MenuCache cache = CACHES.get(menu);
        return cache == null || !cache.hasVideoBitmap;
    }

    @Override
    public boolean onAppDraw(View menu) {
        if (isOverVideoPlayer()) {
            // Never stall or jitter sheets on live video frames; video snapshot updates async at a safe cadence.
            return false;
        }
        MenuCache cache = CACHES.get(menu);
        if (cache == null) {
            return true;
        }
        long now = SystemClock.uptimeMillis();
        // Keep the initial snapshot stable while the bottom sheet slides in so animation stays smooth.
        if (cache.hasSnapshot && (now - cache.openMs < OPEN_SETTLE_MS)) {
            return false;
        }
        cache.appDirty = true;
        return now - cache.lastCaptureMs >= APP_SNAPSHOT_INTERVAL_MS;
    }

    @Override
    public boolean drawBackdrop(Canvas canvas, Rect bounds, View menu, View app, int appOffsetX, int appOffsetY,
                                float dimAmount, float cornerRadius, boolean roundTop, boolean roundBottom) {
        if (bounds.isEmpty() || !canvas.isHardwareAccelerated()) {
            return false;
        }

        try {
            ACTIVE_MENUS.put(menu, Boolean.TRUE);
            MenuCache cache = CACHES.get(menu);
            if (cache == null) {
                cache = new MenuCache();
                CACHES.put(menu, cache);
            }

            long now = SystemClock.uptimeMillis();
            boolean isSlidingOpen = (now - cache.openMs < OPEN_SETTLE_MS)
                    || (cache.lastAppOffsetY != Integer.MIN_VALUE && Math.abs(appOffsetY - cache.lastAppOffsetY) > 1);
            cache.lastAppOffsetY = appOffsetY;

            final float density = menu.getResources().getDisplayMetrics().density;
            final boolean overVideo = isOverVideoPlayer();
            final boolean videoVisible = overVideo || isVideoVisible();
            final boolean isDark = overVideo || Utils.isDarkModeEnabled();
            final float radius = cornerRadius > 0f ? cornerRadius : DEFAULT_CORNER_RADIUS_DP * density;

            // Menus have dense small text, so the glass is a little softer and more tinted.
            final float refractionScale = LiquidGlassSettings.refractionPercent / 100f;
            final float dispersionScale = LiquidGlassSettings.dispersionPercent / 100f;
            final float frostPx = Math.min(18f * density, (LiquidGlassSettings.blurDp + 2.5f) * density);
            final float shiftPx = (refractionScale <= 0.001f ? 0f : (3f + 12f * refractionScale)) * density;
            final float bandPx = Math.min(bounds.height() * 0.30f, (18f + 10f * refractionScale) * density);
            final float dispPx = 2.6f * dispersionScale * density;

            final int pad = (int) Math.ceil(shiftPx + dispPx + 4f * density);
            final int nodeLeft = bounds.left - pad;
            final int nodeTop = bounds.top - pad;
            final int nodeW = bounds.width() + 2 * pad;
            final int nodeH = bounds.height() + 2 * pad;

            final float glossScale = LiquidGlassSettings.glossPercent / 100f * 0.90f;
            final float baseTint = LiquidGlassSettings.tintOpacityPercent / 100f;
            SCRATCH_RECT.set(bounds);
            PARAMS.topRadius = roundTop ? radius : 0f;
            PARAMS.bottomRadius = roundBottom ? radius : 0f;
            PARAMS.dockedBottom = !roundBottom;
            PARAMS.isDark = isDark;
            PARAMS.overDarkOverlay = overVideo;
            PARAMS.badgeMode = false;
            PARAMS.refractionScale = refractionScale;
            PARAMS.dispersionScale = dispersionScale;
            // Blur is already baked once into the downscaled snapshot node, so the shader skips re-blurring per frame.
            PARAMS.frostPx = 0f;
            PARAMS.glossScale = glossScale;
            PARAMS.rimScale = 1f;
            PARAMS.vibrance = LiquidGlassSettings.vibrancePercent / 100f;
            PARAMS.shiftPx = shiftPx;
            PARAMS.bandPx = bandPx;
            PARAMS.dispPx = dispPx;
            PARAMS.shadowAlpha = 0f;
            PARAMS.shadowBlurPx = 0f;
            PARAMS.shadowOffsetY = 0f;
            PARAMS.alphaMul = 1f;
            PARAMS.indicator = null;
            PARAMS.touchGlow = 0f;

            if (videoVisible && !cache.videoCopyBlocked) {
                maybeCaptureVideoSurface(cache, menu, app, now, isSlidingOpen);
            }

            if (overVideo && !cache.hasVideoBitmap) {
                // While waiting for the first async PixelCopy frame (or on DRM streams), pair OS window blur
                // with luminous Apple dark-glass gloss & crisp specular highlights.
                boolean hasSysBlur = GlassMenusPatch.isUsingSystemBlur(menu);
                PARAMS.tintColor = 0xFF101520;
                PARAMS.tintAlpha = hasSysBlur
                        ? LiquidGlassEngine.clamp(0.24f + baseTint * 0.22f, 0.22f, 0.42f)
                        : LiquidGlassEngine.clamp(0.72f + baseTint * 0.16f, 0.68f, 0.86f);
                PARAMS.glossScale = Math.max(glossScale, 0.82f);
                PARAMS.rimScale = 1.12f;
                PARAMS.dimAmount = 0f;

                final int save = canvas.save();
                try {
                    canvas.clipRect(bounds);
                    return cache.surface.renderShared(
                            canvas, SCRATCH_RECT, nodeLeft, nodeTop, nodeW, nodeH, density, PARAMS,
                            null, 0f, 0f, 1f, 1f, false, false
                    );
                } finally {
                    canvas.restoreToCount(save);
                }
            }

            PARAMS.tintColor = isDark ? 0xFF151922 : 0xFFF7FAFF;
            PARAMS.tintAlpha = LiquidGlassEngine.clamp(
                    baseTint + (overVideo ? 0.14f : (isDark ? 0.14f : 0.18f)),
                    0.16f, 0.72f);
            PARAMS.dimAmount = overVideo
                    ? Math.min(0.18f, LiquidGlassEngine.clamp(dimAmount, 0f, MAX_DIM_AMOUNT))
                    : LiquidGlassEngine.clamp(dimAmount, 0f, MAX_DIM_AMOUNT);

            final int pageBackground = overVideo ? 0xFF0A0D12 : LiquidGlassEngine.resolvePageBackground();
            boolean snapshotUpdated = Api33.updateAppSnapshot(
                    cache, app, pageBackground, frostPx, overVideo, isSlidingOpen, now);
            float scaleX = cache.snapW > 0 ? (float) cache.appW / cache.snapW : 1f;
            float scaleY = cache.snapH > 0 ? (float) cache.appH / cache.snapH : 1f;

            final int save = canvas.save();
            try {
                canvas.clipRect(bounds);
                return cache.surface.renderShared(
                        canvas, SCRATCH_RECT, nodeLeft, nodeTop, nodeW, nodeH, density, PARAMS,
                        cache.snapshotNode,
                        appOffsetX - nodeLeft, appOffsetY - nodeTop,
                        scaleX, scaleY,
                        cache.hasSnapshot, snapshotUpdated
                );
            } finally {
                canvas.restoreToCount(save);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "drawBackdrop failure", ex);
            return false;
        }
    }

    private static void maybeCaptureVideoSurface(MenuCache cache, View menu, View app, long now, boolean isSlidingOpen) {
        if (cache.videoCopyInFlight) {
            return;
        }
        // Capture frame 0 immediately on open; afterwards wait until slide settles.
        if (cache.hasVideoBitmap && (isSlidingOpen || now - cache.lastVideoCopyMs < VIDEO_COPY_INTERVAL_MS)) {
            return;
        }
        SurfaceView sv = findLargestVideoSurface(app);
        if (sv == null || sv.getWidth() <= 0 || sv.getHeight() <= 0 || !sv.getHolder().getSurface().isValid()) {
            return;
        }
        app.getLocationInWindow(APP_LOC);
        sv.getLocationInWindow(SV_LOC);
        final int svLeft = SV_LOC[0] - APP_LOC[0];
        final int svTop = SV_LOC[1] - APP_LOC[1];
        final int svW = sv.getWidth();
        final int svH = sv.getHeight();
        cache.videoBoundsInApp.set(svLeft, svTop, svLeft + svW, svTop + svH);

        final int maxDim = Math.max(svW, svH);
        final float downScale = maxDim > VIDEO_COPY_MAX_DIM ? (float) VIDEO_COPY_MAX_DIM / maxDim : 1f;
        final int bw = Math.max(2, Math.round(svW * downScale));
        final int bh = Math.max(2, Math.round(svH * downScale));

        Bitmap bmp = cache.videoBitmap;
        if (bmp == null || bmp.isRecycled() || bmp.getWidth() != bw || bmp.getHeight() != bh) {
            bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
        }

        cache.videoCopyInFlight = true;
        cache.lastVideoCopyMs = now;
        final Bitmap targetBmp = bmp;
        final WeakReference<View> menuRef = new WeakReference<>(menu);
        final WeakReference<MenuCache> cacheRef = new WeakReference<>(cache);
        try {
            PixelCopy.request(sv, targetBmp, result -> {
                MenuCache c = cacheRef.get();
                if (c == null) {
                    return;
                }
                if (result == PixelCopy.SUCCESS) {
                    c.videoBitmap = targetBmp;
                    c.hasVideoBitmap = true;
                    c.appDirty = true;
                    View m = menuRef.get();
                    if (m != null && m.isAttachedToWindow()) {
                        m.postInvalidateOnAnimation();
                    }
                } else if (!c.hasVideoBitmap) {
                    c.videoCopyBlocked = true;
                }
                c.videoCopyInFlight = false;
            }, getVideoCopyHandler());
        } catch (IllegalArgumentException ex) {
            cache.videoCopyInFlight = false;
            cache.videoCopyBlocked = true;
        }
    }

    @Nullable
    private static SurfaceView findLargestVideoSurface(View root) {
        if (!(root instanceof ViewGroup)) {
            return (root instanceof SurfaceView sv && !(sv instanceof LightSurface)) ? sv : null;
        }
        return findLargestVideoSurface((ViewGroup) root, null, 0);
    }

    @Nullable
    private static SurfaceView findLargestVideoSurface(ViewGroup group, @Nullable SurfaceView best, int bestArea) {
        for (int i = 0, n = group.getChildCount(); i < n; i++) {
            View child = group.getChildAt(i);
            if (!child.isShown() || child.getWidth() <= 0 || child.getHeight() <= 0) {
                continue;
            }
            if (child instanceof SurfaceView sv && !(sv instanceof LightSurface)) {
                int area = sv.getWidth() * sv.getHeight();
                if (area > bestArea) {
                    best = sv;
                    bestArea = area;
                }
            } else if (child instanceof ViewGroup childGroup) {
                SurfaceView cand = findLargestVideoSurface(childGroup, best, bestArea);
                if (cand != null && cand != best) {
                    best = cand;
                    bestArea = cand.getWidth() * cand.getHeight();
                }
            }
        }
        return best;
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private static final class Api33 {
        static boolean updateAppSnapshot(MenuCache cache, View app, int pageBg, float frostPx,
                                         boolean overVideo, boolean isSlidingOpen, long now) {
            final int appW = app.getWidth();
            final int appH = app.getHeight();
            if (appW <= 0 || appH <= 0) {
                cache.hasSnapshot = false;
                return false;
            }
            final int snapW = Math.max(1, Math.round(appW * SNAPSHOT_SCALE));
            final int snapH = Math.max(1, Math.round(appH * SNAPSHOT_SCALE));
            boolean sizeChanged = appW != cache.appW || appH != cache.appH
                    || snapW != cache.snapW || snapH != cache.snapH;
            boolean styleChanged = pageBg != cache.pageBg
                    || Float.isNaN(cache.frostPx) || Math.abs(frostPx - cache.frostPx) > 0.5f;
            boolean throttledRefresh = cache.appDirty && !isSlidingOpen
                    && (now - cache.lastCaptureMs >= APP_SNAPSHOT_INTERVAL_MS);
            boolean firstVideoFrameReady = cache.hasVideoBitmap && cache.appDirty;

            if (cache.hasSnapshot && cache.snapshotNode != null && !sizeChanged && !styleChanged
                    && !throttledRefresh && !firstVideoFrameReady) {
                return false;
            }

            RenderNode node = (RenderNode) cache.snapshotNode;
            boolean nodeCreated = node == null;
            if (nodeCreated) {
                node = new RenderNode("LiquidGlassMenuSnapshot");
                node.setClipToBounds(true);
                cache.snapshotNode = node;
            }
            if (nodeCreated || styleChanged) {
                float scaledFrost = frostPx * SNAPSHOT_SCALE;
                node.setRenderEffect(scaledFrost > 0.35f
                        ? RenderEffect.createBlurEffect(scaledFrost, scaledFrost, Shader.TileMode.CLAMP)
                        : null);
            }

            node.setPosition(0, 0, snapW, snapH);
            RecordingCanvas recording = node.beginRecording(snapW, snapH);
            try {
                recording.drawColor(pageBg);
                recording.scale((float) snapW / appW, (float) snapH / appH);
                Bitmap videoBmp = cache.videoBitmap;
                if (cache.hasVideoBitmap && videoBmp != null && !videoBmp.isRecycled()
                        && !cache.videoBoundsInApp.isEmpty()) {
                    recording.drawBitmap(videoBmp, null, cache.videoBoundsInApp, VIDEO_PAINT);
                }
                if (!overVideo) {
                    GlassBackdrop.drawWithoutSurfaceViews(recording, app);
                }
                cache.hasSnapshot = true;
            } catch (Exception ex) {
                Logger.printException(() -> "Liquid glass menu snapshot failed", ex);
                cache.hasSnapshot = false;
            } finally {
                node.endRecording();
            }
            cache.appW = appW;
            cache.appH = appH;
            cache.snapW = snapW;
            cache.snapH = snapH;
            cache.pageBg = pageBg;
            cache.frostPx = frostPx;
            cache.appDirty = false;
            cache.lastCaptureMs = now;
            return true;
        }
    }
}
