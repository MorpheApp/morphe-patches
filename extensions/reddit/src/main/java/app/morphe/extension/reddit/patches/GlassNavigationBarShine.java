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
import app.morphe.extension.shared.settings.preference.SeekBarPreference;

/**
 * Shine and grain of the glass shapes: a glow inside the top, a shade inside the bottom,
 * a rim of light that is brightest at two opposite corners, and fine noise.
 */
final class GlassNavigationBarShine {

    static final int SHINE_PERCENT = GlassNavigationBarPatch.GLASS_ENABLED
            ? SeekBarPreference.clampToRange(Settings.GLASS_NAVIGATION_BAR_SHINE)
            : 0;
    static final int GRAIN_PERCENT = GlassNavigationBarPatch.GLASS_ENABLED
            ? SeekBarPreference.clampToRange(Settings.GLASS_NAVIGATION_BAR_GRAIN)
            : 0;

    static final boolean SHINE_ENABLED = SHINE_PERCENT > 0;
    private static final boolean GRAIN_ENABLED = GRAIN_PERCENT > 0;

    /**
     * Size of the repeated noise tile, in pixels.
     */
    private static final int GRAIN_SIZE = 64;
    /**
     * Fixed seed, so the noise is the same every time.
     */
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

    private static final int WHITE_RGB = 0xFFFFFF;

    /**
     * The gradients are made for a unit square, and are scaled to each shape.
     */
    private static final class ShineShaders {
        final int shinePercent;
        final float rimStrokeWidth;
        final Shader topGlowDark;
        final Shader topGlowLight;
        final Shader bottomShadeDark;
        final Shader bottomShadeLight;
        final Shader rimDark;
        final Shader rimLight;

        ShineShaders(int shinePercent) {
            this.shinePercent = shinePercent;
            this.rimStrokeWidth = (RIM_BASE_WIDTH_DP + RIM_EXTRA_WIDTH_DP * shinePercent / 100) * getDensity();
            this.topGlowDark = createVerticalGradient(0, 0.5f,
                    whiteWithAlpha(TOP_GLOW_ALPHA_DARK, shinePercent), 0x00FFFFFF);
            this.topGlowLight = createVerticalGradient(0, 0.5f,
                    whiteWithAlpha(TOP_GLOW_ALPHA_LIGHT, shinePercent), 0x00FFFFFF);
            this.bottomShadeDark = createVerticalGradient(0.6f, 1,
                    0, blackWithAlpha(BOTTOM_SHADE_ALPHA_DARK, shinePercent));
            this.bottomShadeLight = createVerticalGradient(0.6f, 1,
                    0, blackWithAlpha(BOTTOM_SHADE_ALPHA_LIGHT, shinePercent));
            this.rimDark = createRimGradient(RIM_START_ALPHA_DARK, RIM_END_ALPHA_DARK, shinePercent);
            this.rimLight = createRimGradient(RIM_START_ALPHA_LIGHT, RIM_END_ALPHA_LIGHT, shinePercent);
        }
    }

    @Nullable
    private static final ShineShaders DEFAULT_SHADERS = SHINE_ENABLED ? new ShineShaders(SHINE_PERCENT) : null;
    @Nullable
    private static ShineShaders cachedShaders = DEFAULT_SHADERS;
    private static boolean grainShaderReady;

    private static final Paint FILL_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint RIM_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint GRAIN_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);

    private static final Path CLIP_PATH = new Path();
    private static final Matrix SHADER_MATRIX = new Matrix();

    static {
        RIM_PAINT.setStyle(Paint.Style.STROKE);
        if (DEFAULT_SHADERS != null) {
            RIM_PAINT.setStrokeWidth(DEFAULT_SHADERS.rimStrokeWidth);
        }
        if (GRAIN_ENABLED) {
            ensureGrainShader();
            GRAIN_PAINT.setAlpha(Math.round(GRAIN_MAX_ALPHA * GRAIN_PERCENT / 100 * 255));
        }
    }

    private GlassNavigationBarShine() {
    }

    private static void ensureGrainShader() {
        if (grainShaderReady) {
            return;
        }
        final int[] pixels = new int[GRAIN_SIZE * GRAIN_SIZE];
        final Random random = new Random(GRAIN_SEED);
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = random.nextBoolean() ? 0xFFFFFFFF : 0xFF000000;
        }
        final Bitmap bitmap = Bitmap.createBitmap(pixels, GRAIN_SIZE, GRAIN_SIZE, Bitmap.Config.ARGB_8888);
        GRAIN_PAINT.setShader(new BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
        grainShaderReady = true;
    }

    private static ShineShaders getShaders(int shinePercent) {
        if (DEFAULT_SHADERS != null && DEFAULT_SHADERS.shinePercent == shinePercent) {
            return DEFAULT_SHADERS;
        }
        if (cachedShaders != null && cachedShaders.shinePercent == shinePercent) {
            return cachedShaders;
        }
        cachedShaders = new ShineShaders(shinePercent);
        return cachedShaders;
    }

    /**
     * @param alpha Alpha at a shine of 100%.
     */
    private static int whiteWithAlpha(float alpha, int shinePercent) {
        return (Math.round(alpha * shinePercent / 100 * 255) << 24) | WHITE_RGB;
    }

    /**
     * @param alpha Alpha at a shine of 100%.
     */
    private static int blackWithAlpha(float alpha, int shinePercent) {
        return Math.round(alpha * shinePercent / 100 * 255) << 24;
    }

    private static Shader createVerticalGradient(float startY, float endY, int startColor, int endColor) {
        return new LinearGradient(0, startY, 0, endY, startColor, endColor, Shader.TileMode.CLAMP);
    }

    /**
     * Diagonal from the top left to the bottom right, with no light in the middle.
     */
    private static Shader createRimGradient(float startAlpha, float endAlpha, int shinePercent) {
        return new LinearGradient(
                0, 0, 1, 1,
                new int[]{
                        whiteWithAlpha(startAlpha, shinePercent),
                        0x00FFFFFF,
                        whiteWithAlpha(endAlpha, shinePercent)
                },
                RIM_POSITIONS,
                Shader.TileMode.CLAMP
        );
    }

    /**
     * Draws the grain and the glow and shade inside a glass shape.
     */
    static void drawSurface(Canvas canvas, float left, float top, float width, float height,
                            float radius, boolean dark) {
        drawSurface(canvas, left, top, width, height, radius, dark, SHINE_PERCENT, GRAIN_PERCENT);
    }

    static void drawSurface(Canvas canvas, float left, float top, float width, float height,
                            float radius, boolean dark, int shinePercent, int grainPercent) {
        if ((grainPercent <= 0 && shinePercent <= 0) || width <= 0 || height <= 0) {
            return;
        }

        CLIP_PATH.rewind();
        CLIP_PATH.addRoundRect(left, top, left + width, top + height,
                radius, radius, Path.Direction.CW);

        final int saveCount = canvas.save();
        canvas.clipPath(CLIP_PATH);
        if (grainPercent > 0) {
            ensureGrainShader();
            GRAIN_PAINT.setAlpha(Math.round(GRAIN_MAX_ALPHA * grainPercent / 100 * 255));
            canvas.drawRect(left, top, left + width, top + height, GRAIN_PAINT);
        }
        if (shinePercent > 0) {
            ShineShaders shaders = getShaders(shinePercent);
            fillGradient(canvas, dark ? shaders.topGlowDark : shaders.topGlowLight, left, top, width, height);
            fillGradient(canvas, dark ? shaders.bottomShadeDark : shaders.bottomShadeLight, left, top, width, height);
        }
        canvas.restoreToCount(saveCount);
    }

    /**
     * Draws the rim of light inside the edge of a glass shape.
     */
    static void drawRim(Canvas canvas, float left, float top, float width, float height,
                        float radius, boolean dark) {
        drawRim(canvas, left, top, width, height, radius, dark, SHINE_PERCENT);
    }

    static void drawRim(Canvas canvas, float left, float top, float width, float height,
                        float radius, boolean dark, int shinePercent) {
        if (shinePercent <= 0) {
            return;
        }
        ShineShaders shaders = getShaders(shinePercent);
        RIM_PAINT.setStrokeWidth(shaders.rimStrokeWidth);
        final float inset = shaders.rimStrokeWidth / 2;
        if (width <= 2 * inset || height <= 2 * inset) {
            return;
        }

        setGradient(RIM_PAINT, dark ? shaders.rimDark : shaders.rimLight, left, top, width, height);
        final float rimRadius = Math.max(0, radius - inset);
        canvas.drawRoundRect(left + inset, top + inset, left + width - inset, top + height - inset,
                rimRadius, rimRadius, RIM_PAINT);
    }

    private static void fillGradient(Canvas canvas, Shader shader, float left, float top,
                                     float width, float height) {
        setGradient(FILL_PAINT, shader, left, top, width, height);
        canvas.drawRect(left, top, left + width, top + height, FILL_PAINT);
    }

    /**
     * Sets a unit square gradient to a paint, scaled to a shape.
     */
    private static void setGradient(Paint paint, Shader shader, float left, float top,
                                    float width, float height) {
        SHADER_MATRIX.setScale(width, height);
        SHADER_MATRIX.postTranslate(left, top);
        shader.setLocalMatrix(SHADER_MATRIX);
        paint.setShader(shader);
    }
}
