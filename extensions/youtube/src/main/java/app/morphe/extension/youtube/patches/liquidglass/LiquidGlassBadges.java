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

import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassEngine.Backdrop;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassEngine.Params;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassEngine.Style;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassEngine.Surface;

/**
 * Draws the glass thumbnail badges (duration, views, likes and watch later) as liquid glass,
 * with refraction near the edges and a rim, in place of the blur.
 */
public final class LiquidGlassBadges {

    private static final int TINT = 0xFF0B0E14;
    private static final float FINISH_TINT_ALPHA = 0.36f;
    /**
     * The corners of a badge over a video, in parts of its height.
     */
    private static final float FINISH_CORNERS = 0.3f;
    /**
     * The blur of a badge, in parts of the setting and in dp.
     */
    private static final float BLUR_SHARE = 0.9f;
    private static final float MIN_BLUR_DP = 0.8f;
    private static final float MAX_BLUR_DP = 8;

    /**
     * The glass of each badge.
     */
    private static final Map<Object, Surface> SURFACES = new WeakHashMap<>();
    private static final Params PARAMS = new Params();
    private static final Rect AREA = new Rect();
    private static final Paint TINT_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);

    private LiquidGlassBadges() {
    }

    /**
     * @return If the badges are drawn as liquid glass.
     */
    public static boolean isActive(Canvas canvas) {
        return LiquidGlassEngine.SUPPORTED && canvas.isHardwareAccelerated() && LiquidGlassSettings.isBadgesActive();
    }

    /**
     * Draws the glass of a badge.
     *
     * @param key         The badge, which keeps its own glass.
     * @param bounds      The badge, relative to the canvas.
     * @param radii       The corner radii of the badge, as of {@link android.graphics.Path#addRoundRect}.
     * @param ownerBounds The badge, relative to the owner view.
     * @param sourceRect  The thumbnail, relative to the owner view.
     * @param originX     Where the canvas starts, relative to the owner view.
     * @param thumbnail   Draws the thumbnail on a canvas that starts where the owner view starts.
     * @return If the glass was drawn.
     */
    public static boolean drawBadge(Object key, Canvas canvas, RectF bounds, float[] radii, RectF ownerBounds,
                                    Rect sourceRect, float originX, float originY, int alpha, float density,
                                    Backdrop thumbnail) {
        try {
            PARAMS.setLook(Style.BADGE, bounds.height(), density);
            PARAMS.frostPx = LiquidGlassEngine.clamp(LiquidGlassSettings.blurDp * BLUR_SHARE,
                    MIN_BLUR_DP, MAX_BLUR_DP) * density;
            PARAMS.getArea(ownerBounds, density, AREA);
            if (!AREA.intersect(sourceRect)) return false;
            AREA.offset(-Math.round(originX), -Math.round(originY));

            PARAMS.topRadius = radii[0];
            PARAMS.bottomRadius = radii[4];
            PARAMS.isDark = true;
            PARAMS.badgeMode = true;
            PARAMS.tintColor = TINT;
            // The white text of the badge stays easy to read over bright thumbnails.
            PARAMS.tintAlpha = LiquidGlassEngine.clamp(
                    0.18f + LiquidGlassSettings.tintOpacityPercent / 100f * 0.42f, 0.16f, 0.54f);
            PARAMS.alphaMul = alpha / 255f;

            Surface surface = SURFACES.get(key);
            if (surface == null) {
                surface = new Surface();
                SURFACES.put(key, surface);
            }
            return surface.render(canvas, bounds, AREA, density, PARAMS, backdrop -> {
                backdrop.translate(-originX, -originY);
                thumbnail.draw(backdrop);
            });
        } catch (Exception ex) {
            Logger.printException(() -> "drawBadge failure", ex);
            return false;
        }
    }

    /**
     * Draws the tint, the highlight at the top and the rim over a badge whose background is already drawn,
     * such as the window blur over the video of the inline player.
     */
    public static void drawBadgeFinish(Canvas canvas, RectF bounds, int alpha, float density) {
        final float radius = bounds.height() * FINISH_CORNERS;
        final float opacity = alpha / 255f;
        TINT_PAINT.setColor(LiquidGlassEngine.withAlpha(TINT, FINISH_TINT_ALPHA * opacity));
        canvas.drawRoundRect(bounds, radius, radius, TINT_PAINT);
        LiquidGlassEngine.drawFinish(canvas, bounds, radius, true, true,
                LiquidGlassSettings.glossPercent / 100f * Style.BADGE.gloss(), 1, opacity, density);
    }
}
