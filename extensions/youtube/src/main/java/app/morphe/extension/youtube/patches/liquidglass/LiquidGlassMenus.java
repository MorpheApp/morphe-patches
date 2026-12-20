/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.liquidglass;

import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Build;
import android.view.View;

import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.glassmenus.GlassMenusPatch;
import app.morphe.extension.shared.ui.glass.GlassBackdrop;

/**
 * Draws the glass menus (bottom sheets, popup menus, dialogs and the sheets of Morphe)
 * as liquid glass, in place of the blur behind them.
 */
@SuppressWarnings("unused")
public final class LiquidGlassMenus implements GlassMenusPatch.BackdropRenderer {

    private static final float DEFAULT_CORNER_RADIUS_DP = 20f;
    private static final float MAX_DIM_AMOUNT = 0.65f;

    private static final Map<View, LiquidGlassEngine.Surface> SURFACES = new WeakHashMap<>();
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
        for (View menu : ACTIVE_MENUS.keySet()) {
            menu.post(menu::invalidate);
        }
    }

    @Override
    public boolean isActive() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && LiquidGlassSettings.isMenusActive();
    }

    @Override
    public boolean drawBackdrop(Canvas canvas, Rect bounds, View menu, View app, int appOffsetX, int appOffsetY,
                                float dimAmount, float cornerRadius, boolean roundTop, boolean roundBottom) {
        if (bounds.isEmpty() || !canvas.isHardwareAccelerated()) {
            return false;
        }

        try {
            ACTIVE_MENUS.put(menu, Boolean.TRUE);

            final float density = menu.getResources().getDisplayMetrics().density;
            final boolean isDark = Utils.isDarkModeEnabled();
            final float radius = cornerRadius > 0f ? cornerRadius : DEFAULT_CORNER_RADIUS_DP * density;

            // Menus have dense small text, so the glass is a little softer and more tinted.
            final float refractionScale = LiquidGlassSettings.refractionPercent / 100f;
            final float dispersionScale = LiquidGlassSettings.dispersionPercent / 100f;
            final float frostPx = Math.min(18f * density, (LiquidGlassSettings.blurDp + 2.5f) * density);
            final float shiftPx = (refractionScale <= 0.001f ? 0f : (3f + 12f * refractionScale)) * density;
            final float bandPx = Math.min(bounds.height() * 0.30f, (18f + 10f * refractionScale) * density);
            final float dispPx = 2.6f * dispersionScale * density;

            final int pad = (int) Math.ceil(shiftPx + dispPx + frostPx + 4f * density);
            final int nodeLeft = bounds.left - pad;
            final int nodeTop = bounds.top - pad;
            final int nodeW = bounds.width() + 2 * pad;
            final int nodeH = bounds.height() + 2 * pad;

            SCRATCH_RECT.set(bounds);
            PARAMS.topRadius = roundTop ? radius : 0f;
            PARAMS.bottomRadius = roundBottom ? radius : 0f;
            PARAMS.dockedBottom = !roundBottom;
            PARAMS.isDark = isDark;
            PARAMS.overDarkOverlay = false;
            PARAMS.badgeMode = false;
            PARAMS.tintColor = isDark ? 0xFF151922 : 0xFFF7FAFF;
            final float baseTint = LiquidGlassSettings.tintOpacityPercent / 100f;
            PARAMS.tintAlpha = LiquidGlassEngine.clamp(baseTint + (isDark ? 0.14f : 0.18f), 0.16f, 0.72f);
            PARAMS.refractionScale = refractionScale;
            PARAMS.dispersionScale = dispersionScale;
            PARAMS.frostPx = frostPx;
            PARAMS.glossScale = LiquidGlassSettings.glossPercent / 100f * 0.85f;
            PARAMS.rimScale = 1f;
            PARAMS.vibrance = LiquidGlassSettings.vibrancePercent / 100f;
            PARAMS.shiftPx = shiftPx;
            PARAMS.bandPx = bandPx;
            PARAMS.dispPx = dispPx;
            PARAMS.shadowAlpha = 0f;
            PARAMS.shadowBlurPx = 0f;
            PARAMS.shadowOffsetY = 0f;
            PARAMS.dimAmount = LiquidGlassEngine.clamp(dimAmount, 0f, MAX_DIM_AMOUNT);
            PARAMS.alphaMul = 1f;
            PARAMS.indicator = null;

            LiquidGlassEngine.Surface surface = SURFACES.get(menu);
            if (surface == null) {
                surface = new LiquidGlassEngine.Surface("LiquidGlassMenu");
                SURFACES.put(menu, surface);
            }

            final int pageBackground = LiquidGlassEngine.resolvePageBackground();
            final int save = canvas.save();
            try {
                canvas.clipRect(bounds);
                return surface.render(canvas, SCRATCH_RECT, nodeLeft, nodeTop, nodeW, nodeH, density, PARAMS,
                        recording -> {
                            recording.drawColor(pageBackground);
                            recording.translate(appOffsetX - nodeLeft, appOffsetY - nodeTop);
                            GlassBackdrop.drawWithoutSurfaceViews(recording, app);
                            return true;
                        });
            } finally {
                canvas.restoreToCount(save);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "drawBackdrop failure", ex);
            return false;
        }
    }
}
