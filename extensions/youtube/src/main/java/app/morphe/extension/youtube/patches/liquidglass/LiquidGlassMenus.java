/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.liquidglass;

import android.graphics.Canvas;
import android.graphics.RecordingCanvas;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;

import androidx.annotation.RequiresApi;

import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.glassmenus.GlassMenusPatch;
import app.morphe.extension.shared.ui.glass.GlassBackdrop;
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
    private static final long APP_SNAPSHOT_INTERVAL_MS = 220L;

    private static final class MenuCache {
        final LiquidGlassEngine.Surface surface = new LiquidGlassEngine.Surface("LiquidGlassMenu");
        Object snapshotNode; // RenderNode on API 33+
        int appW;
        int appH;
        int snapW;
        int snapH;
        int pageBg;
        float frostPx = Float.NaN;
        long lastCaptureMs;
        boolean hasSnapshot;
        boolean appDirty = true;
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

    /**
     * Fullscreen video and Shorts play on a SurfaceView behind the window, which cannot be captured
     * into a canvas; capturing the view tree there leaves only ghosted player overlay buttons.
     */
    private static boolean isOverVideoPlayer() {
        if (ShortsPlayerState.isOpen()) {
            return true;
        }
        PlayerType type = PlayerType.getCurrent();
        return type == PlayerType.WATCH_WHILE_FULLSCREEN
                || type == PlayerType.WATCH_WHILE_SLIDING_MAXIMIZED_FULLSCREEN;
    }

    @Override
    public boolean isActive() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && LiquidGlassSettings.isMenusActive();
    }

    @Override
    public boolean useSystemBlur(View menu) {
        return isOverVideoPlayer();
    }

    @Override
    public boolean onAppDraw(View menu) {
        if (isOverVideoPlayer()) {
            // Live system blur updates directly in Hardware Composer; never jitter the sheet on video frames.
            return false;
        }
        MenuCache cache = CACHES.get(menu);
        if (cache == null) {
            return true;
        }
        cache.appDirty = true;
        return SystemClock.uptimeMillis() - cache.lastCaptureMs >= APP_SNAPSHOT_INTERVAL_MS;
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

            final float density = menu.getResources().getDisplayMetrics().density;
            final boolean overVideo = isOverVideoPlayer();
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
            PARAMS.glossScale = LiquidGlassSettings.glossPercent / 100f * 0.85f;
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

            if (overVideo) {
                // Over fullscreen/Shorts video, skip capturing overlay buttons; pair live window blur
                // (when available) with a clean dark liquid glass surface so there is zero ghosting or jitter.
                boolean hasSysBlur = GlassMenusPatch.isUsingSystemBlur(menu);
                PARAMS.tintColor = 0xFF0E1118;
                PARAMS.tintAlpha = hasSysBlur
                        ? LiquidGlassEngine.clamp(0.46f + baseTint * 0.20f, 0.44f, 0.62f)
                        : LiquidGlassEngine.clamp(0.84f + baseTint * 0.10f, 0.82f, 0.92f);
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
            PARAMS.tintAlpha = LiquidGlassEngine.clamp(baseTint + (isDark ? 0.14f : 0.18f), 0.16f, 0.72f);
            PARAMS.dimAmount = LiquidGlassEngine.clamp(dimAmount, 0f, MAX_DIM_AMOUNT);

            final int pageBackground = LiquidGlassEngine.resolvePageBackground();
            boolean snapshotUpdated = Api33.updateAppSnapshot(cache, app, pageBackground, frostPx);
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

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private static final class Api33 {
        static boolean updateAppSnapshot(MenuCache cache, View app, int pageBg, float frostPx) {
            final int appW = app.getWidth();
            final int appH = app.getHeight();
            if (appW <= 0 || appH <= 0) {
                cache.hasSnapshot = false;
                return false;
            }
            final int snapW = Math.max(1, Math.round(appW * SNAPSHOT_SCALE));
            final int snapH = Math.max(1, Math.round(appH * SNAPSHOT_SCALE));
            long now = SystemClock.uptimeMillis();
            boolean sizeChanged = appW != cache.appW || appH != cache.appH
                    || snapW != cache.snapW || snapH != cache.snapH;
            boolean styleChanged = pageBg != cache.pageBg
                    || Float.isNaN(cache.frostPx) || Math.abs(frostPx - cache.frostPx) > 0.5f;
            boolean throttledRefresh = cache.appDirty && (now - cache.lastCaptureMs >= APP_SNAPSHOT_INTERVAL_MS);

            if (cache.hasSnapshot && cache.snapshotNode != null && !sizeChanged && !styleChanged && !throttledRefresh) {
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
                GlassBackdrop.drawWithoutSurfaceViews(recording, app);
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
