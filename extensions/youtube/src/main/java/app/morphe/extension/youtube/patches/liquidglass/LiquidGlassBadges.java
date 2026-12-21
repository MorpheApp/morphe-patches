/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.liquidglass;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Build;

import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ui.glass.GlassBackdrop;

/**
 * Draws the glass thumbnail badges (duration, views, likes and watch later) as liquid glass,
 * with refraction near the edges and a rim, in place of the blur.
 */
public final class LiquidGlassBadges {

    private static final int TINT_COLOR = 0xFF0B0E14;

    private static final Map<Object, LiquidGlassEngine.Surface> SURFACES = new WeakHashMap<>();
    private static final Rect AREA = new Rect();
    private static final LiquidGlassEngine.Params PARAMS = new LiquidGlassEngine.Params();
    private static final Paint FINISH_TINT = new Paint(Paint.ANTI_ALIAS_FLAG);

    private LiquidGlassBadges() {
    }

    /**
     * @return If the badges are drawn as liquid glass.
     */
    public static boolean isActive(Canvas canvas) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && canvas.isHardwareAccelerated()
                && !GlassBackdrop.isRecording() && LiquidGlassSettings.isBadgesActive();
    }

    /**
     * Draws the glass of a badge.
     *
     * @param key         The glass of the badge, which keeps its own shader.
     * @param bounds      The badge, relative to the canvas.
     * @param radii       The corner radii of the badge.
     * @param ownerBounds The badge, relative to the owner view.
     * @param sourceRect  The thumbnail, relative to the owner view.
     * @param originX     Where the canvas starts, relative to the owner view.
     * @param recorder    Draws the thumbnail on a canvas that starts where the owner view starts.
     * @return If the glass was drawn.
     */
    public static boolean drawBadge(Object key, Canvas canvas, RectF bounds, float[] radii, RectF ownerBounds,
                                    Rect sourceRect, float originX, float originY, int alpha, float density,
                                    LiquidGlassEngine.BackdropRecorder recorder) {
        try {
            final float refractionScale = LiquidGlassSettings.refractionPercent / 100f;
            final float dispersionScale = LiquidGlassSettings.dispersionPercent / 100f;
            final float frostPx = Math.min(8f * density,
                    Math.max(0.8f * density, LiquidGlassSettings.blurDp * 0.9f * density));
            final float shiftPx = (refractionScale <= 0.001f ? 0f : (1.5f + 5.5f * refractionScale)) * density;
            final float bandPx = Math.min(bounds.height() * 0.45f, (6f + 4f * refractionScale) * density);
            final float dispPx = 1.5f * dispersionScale * density;

            final int pad = (int) Math.ceil(shiftPx + dispPx + frostPx + 2f * density);
            AREA.set(
                    (int) Math.floor(ownerBounds.left) - pad,
                    (int) Math.floor(ownerBounds.top) - pad,
                    (int) Math.ceil(ownerBounds.right) + pad,
                    (int) Math.ceil(ownerBounds.bottom) + pad
            );
            if (!AREA.intersect(sourceRect)) {
                return false;
            }

            final float topRadius = radii.length > 0 ? radii[0] : bounds.height() * 0.35f;
            final float bottomRadius = radii.length > 4 ? radii[4] : topRadius;

            PARAMS.topRadius = topRadius;
            PARAMS.bottomRadius = bottomRadius;
            PARAMS.dockedBottom = false;
            PARAMS.isDark = true;
            PARAMS.overDarkOverlay = true;
            PARAMS.badgeMode = true;
            PARAMS.tintColor = TINT_COLOR;
            // The white text of the badge stays easy to read over bright thumbnails.
            PARAMS.tintAlpha = LiquidGlassEngine.clamp(
                    0.26f + (LiquidGlassSettings.tintOpacityPercent / 100f) * 0.42f, 0.24f, 0.56f);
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
            PARAMS.dimAmount = 0f;
            PARAMS.alphaMul = alpha / 255f;
            PARAMS.indicator = null;

            LiquidGlassEngine.Surface surface = SURFACES.get(key);
            if (surface == null) {
                surface = new LiquidGlassEngine.Surface("LiquidGlassBadge");
                SURFACES.put(key, surface);
            }

            final int areaLeft = AREA.left;
            final int areaTop = AREA.top;
            return surface.render(canvas, bounds,
                    Math.round(areaLeft - originX), Math.round(areaTop - originY),
                    AREA.width(), AREA.height(), density, PARAMS,
                    recording -> {
                        recording.translate(-areaLeft, -areaTop);
                        return recorder.record(recording);
                    });
        } catch (Exception ex) {
            Logger.printException(() -> "drawBadge failure", ex);
            return false;
        }
    }

    /**
     * Draws the tint, the sheen at the top and the rim over a badge whose background is already drawn,
     * such as the window blur over the video of the inline player.
     */
    public static void drawBadgeFinish(Canvas canvas, RectF bounds, int alpha, float density) {
        final float radius = bounds.height() * 0.3f;
        final float alphaScale = alpha / 255f;
        FINISH_TINT.setColor(LiquidGlassEngine.withAlpha(TINT_COLOR, 0.36f * alphaScale));
        canvas.drawRoundRect(bounds, radius, radius, FINISH_TINT);
        LiquidGlassEngine.drawGlassOverlayFinish(canvas, bounds, radius, radius, true, true,
                LiquidGlassSettings.glossPercent / 100f * 0.85f, 1f, alphaScale, density);
    }
}
