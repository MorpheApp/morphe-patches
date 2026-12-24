/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.liquidglass;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;

import androidx.annotation.ColorInt;

import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassEngine.Backdrop;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassEngine.Params;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassEngine.Style;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassEngine.Surface;

/**
 * Draws the glass thumbnail badges (duration, views, likes and watch later) and the buttons of the player and of
 * the miniplayer as liquid glass, with refraction near the edges and a rim, in place of the blur.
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
     * The tint of a button, in parts of the setting. The background of the app already darkens it.
     */
    private static final float BUTTON_TINT_SHARE = 0.42f;

    /**
     * The glass of each badge and button.
     */
    private static final Map<Object, Surface> SURFACES = new WeakHashMap<>();
    private static final Params PARAMS = new Params();
    private static final Rect AREA = new Rect();
    private static final RectF WIDE_BOUNDS = new RectF();
    private static final RectF WIDE_OWNER_BOUNDS = new RectF();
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
     * Sets the bounds of the glass of a badge. The left and the right corners of the glass are the same, so the glass of
     * a badge joined with another badge at a side continues beyond that side, and must be clipped to the badge.
     *
     * @return The largest corner radius of the badge.
     */
    private static float setGlassBounds(RectF glass, RectF bounds, float[] radii) {
        final float left = radii[0];
        final float right = radii[2];
        glass.set(bounds);
        if (left > right) {
            glass.right += left;
        } else if (right > left) {
            glass.left -= right;
        }
        return Math.max(left, right);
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
            final float radius = setGlassBounds(WIDE_BOUNDS, bounds, radii);
            setGlassBounds(WIDE_OWNER_BOUNDS, ownerBounds, radii);
            PARAMS.getArea(WIDE_OWNER_BOUNDS, density, AREA);
            if (!AREA.intersect(sourceRect)) return false;
            AREA.offset(-Math.round(originX), -Math.round(originY));

            PARAMS.topRadius = radius;
            PARAMS.bottomRadius = radius;
            PARAMS.isDark = true;
            PARAMS.badgeMode = true;
            PARAMS.tintColor = TINT;
            // The white text of the badge stays easy to read over bright thumbnails.
            PARAMS.tintAlpha = LiquidGlassEngine.clamp(
                    0.18f + LiquidGlassSettings.tintOpacityPercent / 100f * 0.42f, 0.16f, 0.54f);
            PARAMS.alphaMul = alpha / 255f;

            final int saveCount = canvas.save();
            if (radii[0] != radii[2]) {
                canvas.clipRect(bounds);
            }
            final boolean drawn = getSurface(key).render(canvas, WIDE_BOUNDS, AREA, density, PARAMS, backdrop -> {
                backdrop.translate(-originX, -originY);
                thumbnail.draw(backdrop);
            });
            canvas.restoreToCount(saveCount);
            return drawn;
        } catch (Exception ex) {
            Logger.printException(() -> "drawBadge failure", ex);
            return false;
        }
    }

    private static Surface getSurface(Object key) {
        Surface surface = SURFACES.get(key);
        if (surface == null) {
            surface = new Surface();
            SURFACES.put(key, surface);
        }
        return surface;
    }

    /**
     * Draws the glass of a button over the video.
     *
     * @param key    The button, which keeps its own glass.
     * @param bounds The button, relative to the canvas.
     * @param radii  The corner radii of the button, as of {@link android.graphics.Path#addRoundRect}.
     * @param tint   The color the glass is tinted with, or transparent.
     * @param video  Draws the video on a canvas that starts where the canvas starts, with the background of the button.
     * @return If the glass was drawn.
     */
    public static boolean drawButton(Object key, Canvas canvas, RectF bounds, float[] radii, @ColorInt int tint,
                                     int alpha, float density, Backdrop video) {
        // The left and the right corners of the glass are the same.
        if (radii[0] != radii[2] || radii[4] != radii[6]) return false;

        PARAMS.setLook(Style.BUTTON, bounds.height(), density);
        PARAMS.frostPx = MIN_BLUR_DP * density;
        PARAMS.getArea(bounds, density, AREA);
        PARAMS.topRadius = radii[0];
        PARAMS.bottomRadius = radii[4];
        PARAMS.isDark = true;
        final boolean tinted = Color.alpha(tint) > 0;
        PARAMS.tintColor = tinted ? tint : TINT;
        PARAMS.tintAlpha = tinted ? Color.alpha(tint) / 255f
                : LiquidGlassSettings.tintOpacityPercent / 100f * BUTTON_TINT_SHARE;
        PARAMS.alphaMul = alpha / 255f;
        return getSurface(key).render(canvas, bounds, AREA, density, PARAMS, video);
    }

    /**
     * Draws the highlight at the top and the rim over a button whose glass the shader does not draw.
     */
    public static void drawButtonFinish(Canvas canvas, RectF bounds, float radius, @ColorInt int tint, int alpha,
                                        float density) {
        final float opacity = alpha / 255f;
        if (Color.alpha(tint) > 0) {
            TINT_PAINT.setColor(LiquidGlassEngine.withAlpha(tint, Color.alpha(tint) / 255f * opacity));
            canvas.drawRoundRect(bounds, radius, radius, TINT_PAINT);
        }
        LiquidGlassEngine.drawFinish(canvas, bounds, radius, true, false,
                LiquidGlassSettings.glossPercent / 100f * Style.BUTTON.gloss(), 1, opacity, density);
    }

    /**
     * Draws the tint, the highlight at the top and the rim over a badge whose background is already drawn,
     * such as the window blur over the video of the inline player. The canvas is clipped to the badge.
     */
    public static void drawBadgeFinish(Canvas canvas, RectF bounds, float[] radii, int alpha, float density) {
        setGlassBounds(WIDE_BOUNDS, bounds, radii);
        final float radius = bounds.height() * FINISH_CORNERS;
        final float opacity = alpha / 255f;
        TINT_PAINT.setColor(LiquidGlassEngine.withAlpha(TINT, FINISH_TINT_ALPHA * opacity));
        canvas.drawRoundRect(WIDE_BOUNDS, radius, radius, TINT_PAINT);
        LiquidGlassEngine.drawFinish(canvas, WIDE_BOUNDS, radius, true, true,
                LiquidGlassSettings.glossPercent / 100f * Style.BADGE.gloss(), 1, opacity, density);
    }
}
