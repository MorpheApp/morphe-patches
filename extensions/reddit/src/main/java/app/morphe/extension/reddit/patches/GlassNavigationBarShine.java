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

import java.util.Random;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;

/**
 * Shine and grain of the glass shapes: a glow inside the top, a shade inside the bottom,
 * a rim of light that is brightest at two opposite corners, and fine noise.
 */
final class GlassNavigationBarShine {

    private static final int SHINE_PERCENT = GlassNavigationBarPatch.GLASS_ENABLED
            ? SeekBarPreference.clampToRange(Settings.GLASS_NAVIGATION_BAR_SHINE)
            : 0;
    private static final int GRAIN_PERCENT = GlassNavigationBarPatch.GLASS_ENABLED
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
    private static final Shader TOP_GLOW_DARK = createVerticalGradient(0, 0.5f,
            whiteWithAlpha(TOP_GLOW_ALPHA_DARK), 0x00FFFFFF);
    private static final Shader TOP_GLOW_LIGHT = createVerticalGradient(0, 0.5f,
            whiteWithAlpha(TOP_GLOW_ALPHA_LIGHT), 0x00FFFFFF);
    private static final Shader BOTTOM_SHADE_DARK = createVerticalGradient(0.6f, 1,
            0, blackWithAlpha(BOTTOM_SHADE_ALPHA_DARK));
    private static final Shader BOTTOM_SHADE_LIGHT = createVerticalGradient(0.6f, 1,
            0, blackWithAlpha(BOTTOM_SHADE_ALPHA_LIGHT));
    private static final Shader RIM_DARK = createRimGradient(RIM_START_ALPHA_DARK, RIM_END_ALPHA_DARK);
    private static final Shader RIM_LIGHT = createRimGradient(RIM_START_ALPHA_LIGHT, RIM_END_ALPHA_LIGHT);

    private static final Paint FILL_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint RIM_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint GRAIN_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);

    private static final Path CLIP_PATH = new Path();
    private static final Matrix SHADER_MATRIX = new Matrix();

    static {
        RIM_PAINT.setStyle(Paint.Style.STROKE);
        RIM_PAINT.setStrokeWidth((RIM_BASE_WIDTH_DP + RIM_EXTRA_WIDTH_DP * SHINE_PERCENT / 100)
                * getDensity());

        if (GRAIN_ENABLED) {
            final int[] pixels = new int[GRAIN_SIZE * GRAIN_SIZE];
            final Random random = new Random(GRAIN_SEED);
            for (int i = 0; i < pixels.length; i++) {
                pixels[i] = random.nextBoolean() ? 0xFFFFFFFF : 0xFF000000;
            }
            final Bitmap bitmap = Bitmap.createBitmap(pixels, GRAIN_SIZE, GRAIN_SIZE, Bitmap.Config.ARGB_8888);
            GRAIN_PAINT.setShader(new BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
            GRAIN_PAINT.setAlpha(Math.round(GRAIN_MAX_ALPHA * GRAIN_PERCENT / 100 * 255));
        }
    }

    private GlassNavigationBarShine() {
    }

    /**
     * @param alpha Alpha at a shine of 100%.
     */
    private static int whiteWithAlpha(float alpha) {
        return (Math.round(alpha * SHINE_PERCENT / 100 * 255) << 24) | WHITE_RGB;
    }

    /**
     * @param alpha Alpha at a shine of 100%.
     */
    private static int blackWithAlpha(float alpha) {
        return Math.round(alpha * SHINE_PERCENT / 100 * 255) << 24;
    }

    private static Shader createVerticalGradient(float startY, float endY, int startColor, int endColor) {
        return new LinearGradient(0, startY, 0, endY, startColor, endColor, Shader.TileMode.CLAMP);
    }

    /**
     * Diagonal from the top left to the bottom right, with no light in the middle.
     */
    private static Shader createRimGradient(float startAlpha, float endAlpha) {
        return new LinearGradient(
                0, 0, 1, 1,
                new int[]{whiteWithAlpha(startAlpha), 0x00FFFFFF, whiteWithAlpha(endAlpha)},
                RIM_POSITIONS,
                Shader.TileMode.CLAMP
        );
    }

    /**
     * Draws the grain and the glow and shade inside a glass shape.
     */
    static void drawSurface(Canvas canvas, float left, float top, float width, float height,
                            float radius, boolean dark) {
        if ((!GRAIN_ENABLED && !SHINE_ENABLED) || width <= 0 || height <= 0) {
            return;
        }

        CLIP_PATH.rewind();
        CLIP_PATH.addRoundRect(left, top, left + width, top + height,
                radius, radius, Path.Direction.CW);

        final int saveCount = canvas.save();
        canvas.clipPath(CLIP_PATH);
        if (GRAIN_ENABLED) {
            canvas.drawRect(left, top, left + width, top + height, GRAIN_PAINT);
        }
        if (SHINE_ENABLED) {
            fillGradient(canvas, dark ? TOP_GLOW_DARK : TOP_GLOW_LIGHT, left, top, width, height);
            fillGradient(canvas, dark ? BOTTOM_SHADE_DARK : BOTTOM_SHADE_LIGHT, left, top, width, height);
        }
        canvas.restoreToCount(saveCount);
    }

    /**
     * Draws the rim of light inside the edge of a glass shape.
     */
    static void drawRim(Canvas canvas, float left, float top, float width, float height,
                        float radius, boolean dark) {
        final float inset = RIM_PAINT.getStrokeWidth() / 2;
        if (!SHINE_ENABLED || width <= 2 * inset || height <= 2 * inset) {
            return;
        }

        setGradient(RIM_PAINT, dark ? RIM_DARK : RIM_LIGHT, left, top, width, height);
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
