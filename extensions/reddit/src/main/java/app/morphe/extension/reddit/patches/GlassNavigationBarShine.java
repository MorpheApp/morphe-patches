/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5907
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.reddit.utils.ComposeUtils.getDensity;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;

import androidx.annotation.Nullable;

import java.util.Random;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;

/**
 * Surface shine, bottom shade, diagonal rim and acrylic grain of the glass shapes.
 */
final class GlassNavigationBarShine {

    private static final int SHINE_PERCENT = GlassNavigationBarPatch.GLASS_ENABLED
            ? SeekBarPreference.clampToRange(Settings.GLASS_NAVIGATION_BAR_SHINE)
            : 0;
    private static final int GRAIN_PERCENT = GlassNavigationBarPatch.GLASS_ENABLED
            ? SeekBarPreference.clampToRange(Settings.GLASS_NAVIGATION_BAR_GRAIN)
            : 0;

    private static final int GRAIN_SIZE = 64;
    private static final long GRAIN_SEED = 0x6C617373L;
    private static final float GRAIN_MAX_ALPHA = 0.06f;

    private static final float TOP_GLOW_ALPHA_DARK = 0.10f;
    private static final float TOP_GLOW_ALPHA_LIGHT = 0.22f;
    private static final float BOTTOM_SHADE_ALPHA_DARK = 0.18f;
    private static final float BOTTOM_SHADE_ALPHA_LIGHT = 0.08f;

    private static final float RIM_BASE_WIDTH_DP = 1f;
    private static final float RIM_EXTRA_WIDTH_DP = 0.5f;
    private static final float RIM_START_ALPHA_DARK = 0.55f;
    private static final float RIM_START_ALPHA_LIGHT = 0.85f;
    private static final float RIM_END_ALPHA_DARK = 0.25f;
    private static final float RIM_END_ALPHA_LIGHT = 0.40f;
    private static final float[] RIM_POSITIONS = {0f, 0.5f, 1f};

    private static final Path CLIP_PATH = new Path();
    private static final Matrix SHADER_MATRIX = new Matrix();

    @Nullable
    private static Paint grainPaint;

    @Nullable
    private static Paint topGlowPaint;
    @Nullable
    private static LinearGradient topGlowShader;
    private static int cachedGlowColor;

    @Nullable
    private static Paint bottomShadePaint;
    @Nullable
    private static LinearGradient bottomShadeShader;
    private static int cachedShadeColor;

    @Nullable
    private static Paint rimPaint;
    @Nullable
    private static LinearGradient rimShader;
    private static int cachedRimStart;
    private static int cachedRimEnd;

    private GlassNavigationBarShine() {
    }

    static boolean isShineEnabled() {
        return SHINE_PERCENT > 0;
    }

    /**
     * Draws grain and inner top/bottom lighting inside a glass shape.
     */
    static void drawSurface(Canvas canvas, float left, float top, float width, float height,
                            float radius, boolean dark) {
        if ((GRAIN_PERCENT == 0 && SHINE_PERCENT == 0) || width <= 0 || height <= 0) {
            return;
        }

        try {
            CLIP_PATH.rewind();
            CLIP_PATH.addRoundRect(left, top, left + width, top + height,
                    radius, radius, Path.Direction.CW);

            final int saveCount = canvas.save();
            try {
                canvas.clipPath(CLIP_PATH);
                if (GRAIN_PERCENT > 0) {
                    drawGrain(canvas, left, top, width, height);
                }
                if (SHINE_PERCENT > 0) {
                    drawInnerLight(canvas, left, top, width, height, dark);
                }
            } finally {
                canvas.restoreToCount(saveCount);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "drawSurface failure", ex);
        }
    }

    /**
     * Draws a diagonal light rim stroke inside a glass shape.
     */
    static void drawRim(Canvas canvas, float left, float top, float width, float height,
                        float radius, boolean dark) {
        if (SHINE_PERCENT == 0 || width <= 0 || height <= 0) {
            return;
        }

        try {
            final float shine = SHINE_PERCENT / 100f;
            final float strokeWidth = (RIM_BASE_WIDTH_DP + RIM_EXTRA_WIDTH_DP * shine) * getDensity();
            if (rimPaint == null) {
                rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                rimPaint.setStyle(Paint.Style.STROKE);
            }
            rimPaint.setStrokeWidth(strokeWidth);

            final int startColor = (Math.round((dark ? RIM_START_ALPHA_DARK : RIM_START_ALPHA_LIGHT) * shine * 255f) << 24)
                    | 0xFFFFFF;
            final int endColor = (Math.round((dark ? RIM_END_ALPHA_DARK : RIM_END_ALPHA_LIGHT) * shine * 255f) << 24)
                    | 0xFFFFFF;
            if (rimShader == null || cachedRimStart != startColor || cachedRimEnd != endColor) {
                rimShader = new LinearGradient(
                        0f, 0f, 1f, 1f,
                        new int[] {startColor, 0x00FFFFFF, endColor},
                        RIM_POSITIONS,
                        Shader.TileMode.CLAMP
                );
                rimPaint.setShader(rimShader);
                cachedRimStart = startColor;
                cachedRimEnd = endColor;
            }

            SHADER_MATRIX.reset();
            SHADER_MATRIX.setScale(width, height);
            SHADER_MATRIX.postTranslate(left, top);
            rimShader.setLocalMatrix(SHADER_MATRIX);

            final float halfStroke = strokeWidth / 2f;
            final float rLeft = left + halfStroke;
            final float rTop = top + halfStroke;
            final float rRight = left + width - halfStroke;
            final float rBottom = top + height - halfStroke;
            if (rRight > rLeft && rBottom > rTop) {
                final float rRadius = Math.max(0f, radius - halfStroke);
                canvas.drawRoundRect(rLeft, rTop, rRight, rBottom, rRadius, rRadius, rimPaint);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "drawRim failure", ex);
        }
    }

    private static void drawGrain(Canvas canvas, float left, float top, float width, float height) {
        if (grainPaint == null) {
            int[] pixels = new int[GRAIN_SIZE * GRAIN_SIZE];
            Random rng = new Random(GRAIN_SEED);
            for (int i = 0; i < pixels.length; i++) {
                pixels[i] = rng.nextBoolean() ? 0xFFFFFFFF : 0xFF000000;
            }
            Bitmap bitmap = Bitmap.createBitmap(pixels, GRAIN_SIZE, GRAIN_SIZE, Bitmap.Config.ARGB_8888);
            grainPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            grainPaint.setStyle(Paint.Style.FILL);
            grainPaint.setShader(new BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
            grainPaint.setAlpha(Math.round(GRAIN_MAX_ALPHA * (GRAIN_PERCENT / 100f) * 255f));
        }

        canvas.drawRect(left, top, left + width, top + height, grainPaint);
    }

    private static void drawInnerLight(Canvas canvas, float left, float top, float width,
                                       float height, boolean dark) {
        final float shine = SHINE_PERCENT / 100f;
        SHADER_MATRIX.reset();
        SHADER_MATRIX.setScale(width, height);
        SHADER_MATRIX.postTranslate(left, top);

        final int topAlpha = Math.round((dark ? TOP_GLOW_ALPHA_DARK : TOP_GLOW_ALPHA_LIGHT) * shine * 255f);
        final int topColor = (topAlpha << 24) | 0xFFFFFF;
        if (topGlowPaint == null) {
            topGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            topGlowPaint.setStyle(Paint.Style.FILL);
        }
        if (topGlowShader == null || cachedGlowColor != topColor) {
            topGlowShader = new LinearGradient(0f, 0f, 0f, 0.5f, topColor, 0x00FFFFFF, Shader.TileMode.CLAMP);
            topGlowPaint.setShader(topGlowShader);
            cachedGlowColor = topColor;
        }
        topGlowShader.setLocalMatrix(SHADER_MATRIX);
        canvas.drawRect(left, top, left + width, top + height, topGlowPaint);

        final int bottomAlpha = Math.round((dark ? BOTTOM_SHADE_ALPHA_DARK : BOTTOM_SHADE_ALPHA_LIGHT) * shine * 255f);
        final int bottomColor = bottomAlpha << 24;
        if (bottomShadePaint == null) {
            bottomShadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            bottomShadePaint.setStyle(Paint.Style.FILL);
        }
        if (bottomShadeShader == null || cachedShadeColor != bottomColor) {
            bottomShadeShader = new LinearGradient(0f, 0.6f, 0f, 1f, 0x00000000, bottomColor, Shader.TileMode.CLAMP);
            bottomShadePaint.setShader(bottomShadeShader);
            cachedShadeColor = bottomColor;
        }
        bottomShadeShader.setLocalMatrix(SHADER_MATRIX);
        canvas.drawRect(left, top, left + width, top + height, bottomShadePaint);
    }
}
