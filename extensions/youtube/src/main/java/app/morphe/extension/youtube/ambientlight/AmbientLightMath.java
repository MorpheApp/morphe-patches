/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4576
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.ambientlight;

import androidx.annotation.Nullable;

import java.util.Arrays;

/**
 * Pixel work for the ambient light. The picture is small ARGB int arrays. The light is
 * 3 floats per pixel in linear light, because 8 bit values and gamma blending make a smooth
 * glow blotchy and muddy.
 */
final class AmbientLightMath {
    private AmbientLightMath() {
    }

    private static final float SATURATION = 1.25f;
    /** Blur radius next to the picture, as a divisor of the width of the light. */
    private static final int SHARP_BLUR_WIDTH_DIVISOR = 32;
    /** Blur radius far from the picture, as a divisor of the width of the light. */
    private static final int SOFT_BLUR_WIDTH_DIVISOR = 10;
    /** Distance at which only the soft light is left, in picture heights. */
    private static final float SOFT_DISTANCE = 0.9f;
    /** The same distance with all of the blur the user can choose. */
    private static final float BLURRED_SOFT_DISTANCE = 0.15f;
    /** Factor for the blur radius next to the picture with all of that blur. */
    private static final float BLURRED_SHARP_BLUR = 4f;
    /** Distance at which only the column averages are left with all of that blur, in picture heights. */
    private static final float BLURRED_FAR_DISTANCE = 0.3f;
    private static final int BLUR_PASSES = 3;
    /** Share of the page color at the bottom of the screen. */
    private static final float BOTTOM_PAGE_COLOR = 0.25f;
    /** Linear page luminance below which dark-page highlight roll-off applies. */
    static final float DARK_PAGE_MAX_LUMA = 0.25f;
    /** Linear luminance where soft highlight compression begins on dark pages (untouched below). */
    static final float HIGHLIGHT_KNEE = 0.35f;
    /** Asymptotic headroom above {@link #HIGHLIGHT_KNEE}, approaching 0.70 linear on pure white. */
    static final float HIGHLIGHT_HEADROOM = 0.35f;
    private static final float[] LINEAR = new float[256];
    // Reused between frames. The light is only computed on one thread.
    private static float[] nearRows = new float[0];
    private static float[] farRows = new float[0];
    private static float[] nearSoftBasis = new float[0];
    private static float[] farSoftBasis = new float[0];
    private static float[] nearSharpBasis = new float[0];
    private static float[] farSharpBasis = new float[0];
    private static float[] weightedNearRows = new float[0];
    private static float[] weightedFarRows = new float[0];
    private static float[] basisTransposed = new float[0];
    private static float[] basisWorkA = new float[0];
    private static float[] basisWorkB = new float[0];
    private static float[] renderColumnDistance = new float[0];
    private static float[] renderColumnSoftness = new float[0];
    private static int[] renderNearLeft = new int[0];
    private static float[] renderNearWeight = new float[0];
    private static int[] renderFarLeft = new int[0];
    private static float[] renderFarWeight = new float[0];
    private static int cachedColV0 = Integer.MIN_VALUE;
    private static int cachedColV2 = Integer.MIN_VALUE;
    private static int cachedColWinW = -1;
    private static int cachedColWidth = -1;
    private static int cachedColNearW = -1;
    private static int cachedColFarW = -1;
    private static float cachedColFarDist = -1f;
    private static float cachedMaxColDist;
    private static float[] blurColumnSums = new float[0];
    private static float[] blurRowScratchA = new float[0];
    private static float[] blurRowScratchB = new float[0];
    private static float[] softColumnDistance = new float[0];
    private static float[] softColumnWeight = new float[0];
    private static float cachedSoftPic0 = Float.NaN;
    private static float cachedSoftPic2 = Float.NaN;
    private static float cachedSoftDist = Float.NaN;
    private static int cachedSoftWidth = -1;
    private static float[] sameRowColors = new float[0];
    private static float[] sameRowGrays = new float[0];
    private static float[] rowGraysScratch = new float[0];
    private static int[] farAccumR = new int[0];
    private static int[] farAccumG = new int[0];
    private static int[] farAccumB = new int[0];
    private static final int[] readabilityBins = new int[64];
    /** Exact 64-bin sqrt(gray) lookup: floor(sqrt(g)*64) == floor(sqrt(floor(g*4096))). */
    private static final byte[] SQRT_BINS = new byte[4096];
    /** Power-of-two (8192) float-bit sqrt lookup covering [0, ~32.0] with branch-free bitwise clamping. */
    private static final int SQRT_LUT_BASE = 0x6400;
    private static final int SQRT_LUT_MASK = 0x1FFF;
    private static final int SQRT_LUT_ONE_RAW = 0x7F00;
    private static final float[] SQRT_LUT = new float[SQRT_LUT_MASK + 1];
    /** Direct half-float sqrt lookup paired with {@link #SQRT_LUT}. */
    private static final short[] SQRT_HALF_LUT = new short[SQRT_LUT_MASK + 1];
    /** Cells of the light this far inside the picture are behind it, and only show while the player moves. */
    private static final float HIDDEN_MARGIN = 2f;
    private static final short HALF_ONE = 0x3C00;
    private static final int SMALLEST_NORMAL_HALF_BITS = 0x38800000;
    private static final int HALF_MANTISSA_SHIFT = 13;
    private static final int HALF_ROUNDING = 1 << (HALF_MANTISSA_SHIFT - 1);
    private static final int HALF_EXPONENT_OFFSET = 112 << 10;

    /** The level a converted capture has, for each level of a capture that is not converted. */
    private static final float[] CONVERTED = new float[256];
    /** The level without the conversion, for each level of a converted capture. */
    private static final int[] NOT_CONVERTED = new int[256];
    /** A conversion changes the mean level by this share of what is expected, more or less. */
    private static final float MIN_CONVERSION_SHARE = 0.5f;
    private static final float MAX_CONVERSION_SHARE = 1.6f;
    /** Mean channel difference (out of 255) that the conversion may leave unexplained. */
    private static final float MAX_CONVERSION_RESIDUAL = 3f;
    /** Share of the difference between two captures that the conversion may leave unexplained. */
    private static final float MAX_CONVERSION_RESIDUAL_SHARE = 0.3f;
    private static final int[] refChannelCounts = new int[256];
    private static final int[] picChannelCounts = new int[256];
    private static int[] downsampleLeft = new int[0];
    private static int[] downsampleRight = new int[0];

    static {
        for (int i = 0; i < LINEAR.length; i++) {
            final float value = i / 255f;
            LINEAR[i] = value * value;
            // The BT.709 curve of the video to linear light, and that to the sRGB curve.
            final double light = value < 0.081 ? value / 4.5 : Math.pow((value + 0.099) / 1.099, 1 / 0.45);
            CONVERTED[i] = (float) (255 * (light <= 0.0031308 ? 12.92 * light : 1.055 * Math.pow(light, 1 / 2.4) - 0.055));
        }
        for (int level = 0, plain = 0; level < NOT_CONVERTED.length; level++) {
            while (plain < 255 && CONVERTED[plain + 1] <= level) plain++;
            NOT_CONVERTED[level] = plain < 255 && CONVERTED[plain + 1] - level < level - CONVERTED[plain] ? plain + 1 : plain;
        }
        for (int b = 0; b < 64; b++) {
            final int from = b * b;
            final int to = Math.min(SQRT_BINS.length, (b + 1) * (b + 1));
            for (int i = from; i < to; i++) SQRT_BINS[i] = (byte) b;
        }
        SQRT_LUT[0] = 0f;
        SQRT_HALF_LUT[0] = 0;
        for (int i = 1; i <= SQRT_LUT_MASK; i++) {
            final int raw = SQRT_LUT_BASE + i;
            if (raw >= SQRT_LUT_ONE_RAW) {
                SQRT_LUT[i] = 1f;
                SQRT_HALF_LUT[i] = HALF_ONE;
            } else {
                final float root = (float) Math.sqrt(Float.intBitsToFloat(raw << 15));
                SQRT_LUT[i] = root;
                SQRT_HALF_LUT[i] = encodeHalf(root);
            }
        }
    }

    /** The page colors of the app itself, which a theme color replaces. */
    static final int APP_DARK_PAGE_COLOR = 0xFF0F0F0F;
    static final int APP_LIGHT_PAGE_COLOR = 0xFFFFFFFF;
    /** Colors of the hue of the page within this luma of the page color are the page background. */
    private static final int PAGE_LUMA_TOLERANCE = 6;
    /** Colors of the hue of the page this far from the page color are not a raised surface. */
    private static final int MAX_RAISED_LUMA_DIFFERENCE = 56;
    private static final int MAX_RAISED_ALPHA = 96;
    /** White text stays readable if the light is at most this bright. */
    private static final float DARK_PAGE_MAX_BRIGHTNESS = 0.5f;
    /** Black text stays readable if the light is at least this bright. */
    private static final float LIGHT_PAGE_MIN_BRIGHTNESS = 0.6f;
    /** A few bright spots must not darken the whole page. */
    private static final int READABILITY_PERCENTILE = 85;
    private static final int BRIGHTNESS_BINS = 64;
    private static final int MAX_NEUTRAL_CHROMA = 12;
    private static final int MIN_OPAQUE_ALPHA = 0xF0;
    private static final int BAR_MAX_LUMA = 18;
    /** Share of a line that can be bright in a bar, for noise and logos. */
    private static final int BAR_NOISE_PERCENT = 4;
    private static final int MAX_BAR_ASYMMETRY_PERCENT = 3;

    /**
     * Area average, because readbacks are scaled with few samples and sparkle between frames.
     */
    static void downsample(int[] source, int sourceWidth, int[] bounds,
                           int[] target, int targetWidth, int targetHeight) {
        final int regionLeft = bounds[0];
        final int regionTop = bounds[1];
        final int regionWidth = bounds[2] - regionLeft;
        final int regionHeight = bounds[3] - regionTop;
        // Fast path for exact 2x2 area average (standard 96x54 -> 48x27 readback without black bars), using SWAR.
        if (regionWidth == targetWidth * 2 && regionHeight == targetHeight * 2) {
            int dst = 0;
            for (int y = 0; y < targetHeight; y++) {
                int row0 = (regionTop + y * 2) * sourceWidth + regionLeft;
                int row1 = row0 + sourceWidth;
                for (int x = 0; x < targetWidth; x++) {
                    final int c00 = source[row0];
                    final int c01 = source[row0 + 1];
                    final int c10 = source[row1];
                    final int c11 = source[row1 + 1];
                    final int rb = (((c00 & 0x00FF00FF) + (c01 & 0x00FF00FF)
                            + (c10 & 0x00FF00FF) + (c11 & 0x00FF00FF)) >>> 2) & 0x00FF00FF;
                    final int g = (((c00 & 0x0000FF00) + (c01 & 0x0000FF00)
                            + (c10 & 0x0000FF00) + (c11 & 0x0000FF00)) >>> 2) & 0x0000FF00;
                    target[dst++] = 0xFF000000 | rb | g;
                    row0 += 2;
                    row1 += 2;
                }
            }
            return;
        }
        // Fast path for 1:1 horizontal columns (standard 48x27 -> 48x2 far column averages).
        if (regionWidth == targetWidth) {
            for (int y = 0; y < targetHeight; y++) {
                final int top = regionTop + y * regionHeight / targetHeight;
                final int bottom = Math.max(top + 1, regionTop + (y + 1) * regionHeight / targetHeight);
                final int count = bottom - top;
                final int dstBase = y * targetWidth;
                for (int x = 0; x < targetWidth; x++) {
                    int red = 0;
                    int green = 0;
                    int blue = 0;
                    int idx = top * sourceWidth + regionLeft + x;
                    for (int row = top; row < bottom; row++) {
                        final int color = source[idx];
                        red += (color >>> 16) & 0xFF;
                        green += (color >>> 8) & 0xFF;
                        blue += color & 0xFF;
                        idx += sourceWidth;
                    }
                    target[dstBase + x] = 0xFF000000 | (red / count) << 16
                            | (green / count) << 8 | (blue / count);
                }
            }
            return;
        }
        if (downsampleLeft.length < targetWidth) {
            downsampleLeft = new int[targetWidth];
            downsampleRight = new int[targetWidth];
        }
        final int[] xLeft = downsampleLeft;
        final int[] xRight = downsampleRight;
        for (int x = 0; x < targetWidth; x++) {
            final int left = regionLeft + x * regionWidth / targetWidth;
            xLeft[x] = left;
            xRight[x] = Math.max(left + 1, regionLeft + (x + 1) * regionWidth / targetWidth);
        }
        for (int y = 0; y < targetHeight; y++) {
            final int top = regionTop + y * regionHeight / targetHeight;
            final int bottom = Math.max(top + 1, regionTop + (y + 1) * regionHeight / targetHeight);
            final int rows = bottom - top;
            final int dstBase = y * targetWidth;
            for (int x = 0; x < targetWidth; x++) {
                final int left = xLeft[x];
                final int right = xRight[x];
                int red = 0;
                int green = 0;
                int blue = 0;
                for (int row = top; row < bottom; row++) {
                    final int rowBase = row * sourceWidth;
                    for (int column = left; column < right; column++) {
                        final int color = source[rowBase + column];
                        red += (color >>> 16) & 0xFF;
                        green += (color >>> 8) & 0xFF;
                        blue += color & 0xFF;
                    }
                }
                final int count = rows * (right - left);
                target[dstBase + x] = 0xFF000000 | (red / count) << 16
                        | (green / count) << 8 | (blue / count);
            }
        }
    }

    /**
     * Finds the part of a frame that is not black.
     *
     * @return Left, top, right and bottom of it, or null for an all dark frame.
     */
    @Nullable
    static int[] pictureBounds(int[] pixels, int width, int height) {
        int top = 0;
        while (top < height && isDarkLine(pixels, top * width, 1, width)) top++;
        if (top == height) return null;

        int bottom = height;
        while (isDarkLine(pixels, (bottom - 1) * width, 1, width)) bottom--;
        int left = 0;
        while (isDarkLine(pixels, left + top * width, width, bottom - top)) left++;
        int right = width;
        while (isDarkLine(pixels, right - 1 + top * width, width, bottom - top)) right--;
        return new int[]{left, top, right, bottom};
    }

    /**
     * Black bars are the same on both sides. A bar on only one side, as with subtitles in the
     * other bar, counts as no bars, so that nothing is ever painted over the subtitles.
     */
    static int[] withoutOneSidedBars(int[] bounds, int width, int height) {
        final int left = bounds[0];
        final int top = bounds[1];
        final int right = bounds[2];
        final int bottom = bounds[3];
        final int verticalSlack = Math.max(1, height * MAX_BAR_ASYMMETRY_PERCENT / 100);
        final int horizontalSlack = Math.max(1, width * MAX_BAR_ASYMMETRY_PERCENT / 100);
        final boolean vertical = Math.abs(top - (height - bottom)) <= verticalSlack && top >= verticalSlack;
        final boolean horizontal = Math.abs(left - (width - right)) <= horizontalSlack && left >= horizontalSlack;
        return new int[]{horizontal ? left : 0, vertical ? top : 0,
                horizontal ? right : width, vertical ? bottom : height};
    }

    private static boolean isDarkLine(int[] pixels, int offset, int step, int count) {
        final int allowedBright = count * BAR_NOISE_PERCENT / 100;
        int bright = 0;
        for (int i = 0; i < count; i++) {
            if (luma(pixels[offset + i * step]) > BAR_MAX_LUMA && ++bright > allowedBright) return false;
        }
        return true;
    }

    /**
     * @return If the picture is black all over.
     */
    static boolean isBlack(int[] picture) {
        for (int color : picture) {
            if (luma(color) > BAR_MAX_LUMA) return false;
        }
        return true;
    }

    /**
     * @return The mean absolute difference per color channel.
     */
    static int difference(int[] first, int[] second) {
        long total = 0;
        for (int i = 0; i < first.length; i++) {
            final int a = first[i];
            final int b = second[i];
            total += Math.abs(((a >> 16) & 0xFF) - ((b >> 16) & 0xFF))
                    + Math.abs(((a >> 8) & 0xFF) - ((b >> 8) & 0xFF))
                    + Math.abs((a & 0xFF) - (b & 0xFF));
        }
        return (int) (total / (3L * first.length));
    }

    /**
     * Some devices convert the BT.709 transfer curve of the video to sRGB in only some of the
     * captures, about every second one on a reported device. A converted capture is brighter,
     * mostly in the dark parts, and the light flickers if it follows both kinds.
     * The channels are compared sorted, so things that moved in the picture do not count.
     *
     * @return If {@code picture} is {@code reference} with the conversion.
     */
    static boolean isConverted(int[] reference, int[] picture) {
        final int length = reference.length;
        long referenceSum = 0;
        long pictureSum = 0;
        for (int i = 0; i < length; i++) {
            final int a = reference[i];
            final int b = picture[i];
            referenceSum += ((a >>> 16) & 0xFF) + ((a >>> 8) & 0xFF) + (a & 0xFF);
            pictureSum += ((b >>> 16) & 0xFF) + ((b >>> 8) & 0xFF) + (b & 0xFF);
        }
        final float invChannels = 1f / (3f * length);
        final float change = (pictureSum - referenceSum) * invChannels;
        // Since expected >= 1f is required, change < MIN_CONVERSION_SHARE * 1f immediately rejects
        // static, darkening, or normal-motion frames without 3*length LUT lookups.
        if (change < MIN_CONVERSION_SHARE) {
            return false;
        }

        final float[] conv = CONVERTED;
        float convertedSum = 0f;
        for (int i = 0; i < length; i++) {
            final int a = reference[i];
            convertedSum += conv[(a >>> 16) & 0xFF] + conv[(a >>> 8) & 0xFF] + conv[a & 0xFF];
        }
        final float expected = (convertedSum - referenceSum) * invChannels;
        // Almost every capture stops here, so the channel matching below is rare.
        if (expected < 1f || change < MIN_CONVERSION_SHARE * expected || change > MAX_CONVERSION_SHARE * expected) {
            return false;
        }

        // O(N + 256) exact counting-histogram quantile comparison instead of O(N log N) Arrays.sort.
        final int[] refCounts = refChannelCounts;
        final int[] picCounts = picChannelCounts;
        float difference = 0f;
        float residual = 0f;
        for (int shift = 16; shift >= 0; shift -= 8) {
            Arrays.fill(refCounts, 0);
            Arrays.fill(picCounts, 0);
            for (int i = 0; i < length; i++) {
                refCounts[(reference[i] >>> shift) & 0xFF]++;
                picCounts[(picture[i] >>> shift) & 0xFF]++;
            }
            int rLevel = 0;
            int pLevel = 0;
            int rRem = refCounts[0];
            int pRem = picCounts[0];
            int remaining = length;
            while (remaining > 0) {
                while (rRem == 0) rRem = refCounts[++rLevel];
                while (pRem == 0) pRem = picCounts[++pLevel];
                final int take = Math.min(rRem, pRem);
                difference += take * Math.abs(pLevel - rLevel);
                residual += take * Math.abs(pLevel - conv[rLevel]);
                rRem -= take;
                pRem -= take;
                remaining -= take;
            }
        }
        residual *= invChannels;
        difference *= invChannels;
        return residual <= MAX_CONVERSION_RESIDUAL && residual <= MAX_CONVERSION_RESIDUAL_SHARE * difference;
    }

    /**
     * Takes the conversion out of a capture again, see {@link #isConverted}.
     */
    static void undoConversion(int[] picture) {
        for (int i = 0; i < picture.length; i++) {
            final int color = picture[i];
            picture[i] = 0xFF000000 | NOT_CONVERTED[(color >> 16) & 0xFF] << 16
                    | NOT_CONVERTED[(color >> 8) & 0xFF] << 8 | NOT_CONVERTED[color & 0xFF];
        }
    }

    /**
     * Moves {@code current} towards {@code target}. In floats, as a slow move in whole levels
     * stops short of its target.
     *
     * @param current 3 floats for each pixel, from 0 to 255.
     * @param keep    Share of the current color to keep, from 0 to 1.
     * @param colors  Gets the result as colors.
     */
    static void blend(float[] current, int[] target, float keep, int[] colors) {
        if (keep <= 0f) {
            for (int i = 0, j = 0; i < target.length; i++, j += 3) {
                final int color = target[i];
                current[j] = (color >>> 16) & 0xFF;
                current[j + 1] = (color >>> 8) & 0xFF;
                current[j + 2] = color & 0xFF;
                colors[i] = 0xFF000000 | (color & 0x00FFFFFF);
            }
            return;
        }
        for (int i = 0, j = 0; i < target.length; i++, j += 3) {
            final int color = target[i];
            final float red = (color >>> 16) & 0xFF;
            final float green = (color >>> 8) & 0xFF;
            final float blue = color & 0xFF;
            final float c0 = red + (current[j] - red) * keep;
            final float c1 = green + (current[j + 1] - green) * keep;
            final float c2 = blue + (current[j + 2] - blue) * keep;
            current[j] = c0;
            current[j + 1] = c1;
            current[j + 2] = c2;
            colors[i] = 0xFF000000 | ((int) (c0 + 0.5f)) << 16 | ((int) (c1 + 0.5f)) << 8 | ((int) (c2 + 0.5f));
        }
    }

    /**
     * Single-pass fused {@link #blend} + 2-row {@code far} vertical downsample + {@link #toLinear}
     * for both {@code near} and {@code far}, eliminating 4 extra passes over the 48x27 picture.
     */
    static void blendAndLinearize(float[] current, int[] target, float keep, int width, int height,
                                  int[] near, float[] nearLinear, int[] far, float[] farLinear) {
        if (farAccumR.length < width) {
            farAccumR = new int[width];
            farAccumG = new int[width];
            farAccumB = new int[width];
        }
        final int[] sumR = farAccumR;
        final int[] sumG = farAccumG;
        final int[] sumB = farAccumB;
        final float[] lin = LINEAR;
        final int splitRow = height / 2;
        final int topCount = Math.max(1, splitRow);
        final int botCount = Math.max(1, height - splitRow);

        Arrays.fill(sumR, 0, width, 0);
        Arrays.fill(sumG, 0, width, 0);
        Arrays.fill(sumB, 0, width, 0);
        int i = 0;
        int j = 0;
        for (int y = 0; y < height; y++) {
            if (keep <= 0f) {
                for (int x = 0; x < width; x++, i++, j += 3) {
                    final int color = target[i];
                    final int r = (color >>> 16) & 0xFF;
                    final int g = (color >>> 8) & 0xFF;
                    final int b = color & 0xFF;
                    current[j] = r;
                    current[j + 1] = g;
                    current[j + 2] = b;
                    near[i] = 0xFF000000 | (color & 0x00FFFFFF);
                    nearLinear[j] = lin[r];
                    nearLinear[j + 1] = lin[g];
                    nearLinear[j + 2] = lin[b];
                    sumR[x] += r;
                    sumG[x] += g;
                    sumB[x] += b;
                }
            } else {
                for (int x = 0; x < width; x++, i++, j += 3) {
                    final int color = target[i];
                    final float red = (color >>> 16) & 0xFF;
                    final float green = (color >>> 8) & 0xFF;
                    final float blue = color & 0xFF;
                    final float c0 = red + (current[j] - red) * keep;
                    final float c1 = green + (current[j + 1] - green) * keep;
                    final float c2 = blue + (current[j + 2] - blue) * keep;
                    current[j] = c0;
                    current[j + 1] = c1;
                    current[j + 2] = c2;
                    final int r = (int) (c0 + 0.5f);
                    final int g = (int) (c1 + 0.5f);
                    final int b = (int) (c2 + 0.5f);
                    near[i] = 0xFF000000 | (r << 16) | (g << 8) | b;
                    nearLinear[j] = lin[r];
                    nearLinear[j + 1] = lin[g];
                    nearLinear[j + 2] = lin[b];
                    sumR[x] += r;
                    sumG[x] += g;
                    sumB[x] += b;
                }
            }
            if (y == splitRow - 1) {
                for (int x = 0; x < width; x++) {
                    final int r = sumR[x] / topCount;
                    final int g = sumG[x] / topCount;
                    final int b = sumB[x] / topCount;
                    far[x] = 0xFF000000 | (r << 16) | (g << 8) | b;
                    final int fj = x * 3;
                    farLinear[fj] = lin[r];
                    farLinear[fj + 1] = lin[g];
                    farLinear[fj + 2] = lin[b];
                    sumR[x] = 0;
                    sumG[x] = 0;
                    sumB[x] = 0;
                }
            }
        }
        for (int x = 0; x < width; x++) {
            final int r = sumR[x] / botCount;
            final int g = sumG[x] / botCount;
            final int b = sumB[x] / botCount;
            far[width + x] = 0xFF000000 | (r << 16) | (g << 8) | b;
            final int fj = (width + x) * 3;
            farLinear[fj] = lin[r];
            farLinear[fj + 1] = lin[g];
            farLinear[fj + 2] = lin[b];
        }
    }

    /**
     * @param seconds The time after which about a third of a change of the picture is left.
     * @return Share of the light to keep after a time, for a light that follows the picture this slowly.
     */
    static float keptShare(long millis, float seconds) {
        return (float) Math.exp(-millis / (1000f * seconds));
    }

    private static float mix(float from, float to, float share) {
        return from + (to - from) * share;
    }

    /**
     * @param linear 3 floats for each pixel.
     */
    static void toLinear(int[] pixels, float[] linear) {
        for (int i = 0; i < pixels.length; i++) {
            final int color = pixels[i];
            linear[i * 3] = LINEAR[(color >> 16) & 0xFF];
            linear[i * 3 + 1] = LINEAR[(color >> 8) & 0xFF];
            linear[i * 3 + 2] = LINEAR[color & 0xFF];
        }
    }

    /**
     * Converts a single ARGB color to 3 linear floats without allocating a wrapper array.
     */
    static void toLinear(int color, float[] linear) {
        linear[0] = LINEAR[(color >> 16) & 0xFF];
        linear[1] = LINEAR[(color >> 8) & 0xFF];
        linear[2] = LINEAR[color & 0xFF];
    }

    /**
     * Paints the light of the picture over the window. A point takes the color of the nearest
     * point of the picture, and turns from {@code near} to the column averages in {@code far}
     * over one picture height, or over less with blur.
     *
     * @param video  left, top, right and bottom of the picture, in window coordinates.
     * @param blur   How much the user wants the shapes of the picture blurred, from 0 to 1.
     * @param out    3 floats for each pixel.
     */
    static void render(float[] near, int nearWidth, int nearHeight, float[] far, int farWidth, int farHeight,
                       int[] video, int windowWidth, int windowHeight, float blur,
                       float[] out, int outWidth, int outHeight) {
        final float videoWidth = Math.max(1, video[2] - video[0]);
        final float videoHeight = Math.max(1, video[3] - video[1]);
        final float farDistance = videoHeight * mix(1f, BLURRED_FAR_DISTANCE, blur);
        final float cellWidth = windowWidth / (float) outWidth;
        final float cellHeight = windowHeight / (float) outHeight;

        if (renderColumnDistance.length != outWidth) {
            renderColumnDistance = new float[outWidth];
            renderColumnSoftness = new float[outWidth];
            renderNearLeft = new int[outWidth];
            renderNearWeight = new float[outWidth];
            renderFarLeft = new int[outWidth];
            renderFarWeight = new float[outWidth];
        }
        final float[] columnDistance = renderColumnDistance;
        final float[] columnSoftness = renderColumnSoftness;
        final int[] nearLeft = renderNearLeft;
        final float[] nearWeight = renderNearWeight;
        final int[] farLeft = renderFarLeft;
        final float[] farWeight = renderFarWeight;
        cachedColWidth = -1;
        for (int column = 0; column < outWidth; column++) {
            final float x = (column + 0.5f) * cellWidth;
            final float u = clamp((x - video[0]) / videoWidth);
            final float dist = Math.max(Math.max(video[0] - x, x - video[2]), 0f);
            columnDistance[column] = dist;
            columnSoftness[column] = clamp(dist / farDistance);
            final float nearX = u * (nearWidth - 1);
            nearLeft[column] = Math.min((int) nearX, nearWidth - 2);
            nearWeight[column] = nearX - nearLeft[column];
            final float farX = u * (farWidth - 1);
            farLeft[column] = Math.min((int) farX, farWidth - 2);
            farWeight[column] = farX - farLeft[column];
        }
        nearRows = interpolateColumns(near, nearWidth, nearHeight, nearLeft, nearWeight, outWidth, nearRows);
        farRows = interpolateColumns(far, farWidth, farHeight, farLeft, farWeight, outWidth, farRows);

        final int rowLength = outWidth * 3;
        final float[] nearR = nearRows;
        final float[] farR = farRows;
        boolean sameRow = false;
        int index = 0;
        for (int row = 0; row < outHeight; row++) {
            final float y = (row + 0.5f) * cellHeight;
            final float v = clamp((y - video[1]) / videoHeight);
            final float verticalDistance = Math.max(Math.max(video[1] - y, y - video[3]), 0f);
            // Only the bottom column averages are left this far below the picture, so the rows are all the same.
            final boolean same = v >= 1f && verticalDistance >= farDistance;
            if (same && sameRow) {
                System.arraycopy(out, index - rowLength, out, index, rowLength);
                index += rowLength;
                continue;
            }
            sameRow = same;
            final float nearY = v * (nearHeight - 1);
            final int nearTop = Math.min((int) nearY, nearHeight - 2);
            final float nearRowWeight = nearY - nearTop;
            final float farY = v * (farHeight - 1);
            final int farTop = Math.min((int) farY, farHeight - 2);
            final float farRowWeight = farY - farTop;

            final float rowSoftness = clamp(verticalDistance / farDistance);
            int nearIndex = nearTop * rowLength;
            int farIndex = farTop * rowLength;
            for (int column = 0; column < outWidth; column++) {
                final float softness = verticalDistance >= columnDistance[column] ? rowSoftness : columnSoftness[column];
                if (softness <= 0f) {
                    final float nr0 = nearR[nearIndex];
                    final float nr1 = nearR[nearIndex + 1];
                    final float nr2 = nearR[nearIndex + 2];
                    out[index] = nr0 + (nearR[nearIndex + rowLength] - nr0) * nearRowWeight;
                    out[index + 1] = nr1 + (nearR[nearIndex + rowLength + 1] - nr1) * nearRowWeight;
                    out[index + 2] = nr2 + (nearR[nearIndex + rowLength + 2] - nr2) * nearRowWeight;
                } else if (softness >= 1f) {
                    final float fr0 = farR[farIndex];
                    final float fr1 = farR[farIndex + 1];
                    final float fr2 = farR[farIndex + 2];
                    out[index] = (fr0 + (farR[farIndex + rowLength] - fr0) * farRowWeight) * softness;
                    out[index + 1] = (fr1 + (farR[farIndex + rowLength + 1] - fr1) * farRowWeight) * softness;
                    out[index + 2] = (fr2 + (farR[farIndex + rowLength + 2] - fr2) * farRowWeight) * softness;
                } else {
                    final float nr0 = nearR[nearIndex];
                    final float v0 = nr0 + (nearR[nearIndex + rowLength] - nr0) * nearRowWeight;
                    final float fr0 = farR[farIndex];
                    out[index] = v0 + (fr0 + (farR[farIndex + rowLength] - fr0) * farRowWeight - v0) * softness;
                    final float nr1 = nearR[nearIndex + 1];
                    final float v1 = nr1 + (nearR[nearIndex + rowLength + 1] - nr1) * nearRowWeight;
                    final float fr1 = farR[farIndex + 1];
                    out[index + 1] = v1 + (fr1 + (farR[farIndex + rowLength + 1] - fr1) * farRowWeight - v1) * softness;
                    final float nr2 = nearR[nearIndex + 2];
                    final float v2 = nr2 + (nearR[nearIndex + rowLength + 2] - nr2) * nearRowWeight;
                    final float fr2 = farR[farIndex + 2];
                    out[index + 2] = v2 + (fr2 + (farR[farIndex + rowLength + 2] - fr2) * farRowWeight - v2) * softness;
                }
                index += 3;
                nearIndex += 3;
                farIndex += 3;
            }
        }
    }

    /**
     * @return Every row of {@code pixels} interpolated at the output columns, in {@code buffer} if it fits.
     */
    private static float[] interpolateColumns(float[] pixels, int width, int height, int[] left, float[] weight,
                                              int outWidth, float[] buffer) {
        final int length = height * outWidth * 3;
        float[] rows = buffer.length == length ? buffer : new float[length];
        int index = 0;
        for (int row = 0; row < height; row++) {
            final int rowBase = row * width;
            for (int column = 0; column < outWidth; column++) {
                final int position = (rowBase + left[column]) * 3;
                final float columnWeight = weight[column];
                final float a0 = pixels[position];
                final float a1 = pixels[position + 1];
                final float a2 = pixels[position + 2];
                rows[index] = a0 + (pixels[position + 3] - a0) * columnWeight;
                rows[index + 1] = a1 + (pixels[position + 4] - a1) * columnWeight;
                rows[index + 2] = a2 + (pixels[position + 5] - a2) * columnWeight;
                index += 3;
            }
        }
        return rows;
    }

    /**
     * Finishes the rendered light. It keeps the shapes of the picture next to the picture and
     * melts into a soft glow farther away, with a slight fall off towards the page color. With
     * blur the shapes are kept less, and the soft glow starts closer to the picture.
     *
     * @param soft    Working copy, as long as {@code light}.
     * @param scratch Working copy, as long as {@code light}.
     * @param picture Left, top, right and bottom of the picture, in light pixels.
     * @param pageColor Page color in linear light, 3 floats.
     * @param blur    How much the user wants the shapes of the picture blurred, from 0 to 1.
     */
    static void soften(float[] light, float[] soft, float[] scratch, int width, int height,
                       float[] picture, float[] pageColor, float blur) {
        final float softDistance = Math.max(1f, (picture[3] - picture[1]) * mix(SOFT_DISTANCE, BLURRED_SOFT_DISTANCE, blur));
        final int sharpRadius = Math.max(1, Math.round(width / (float) SHARP_BLUR_WIDTH_DIVISOR * mix(1f, BLURRED_SHARP_BLUR, blur)));
        final int softRadius = Math.max(2, width / SOFT_BLUR_WIDTH_DIVISOR);
        // Sharp light is never read once rowBlend >= 1 (centerY - picture[3] >= softDistance).
        final int sharpNeededRows = Math.min(height, (int) Math.ceil(picture[3] + softDistance) + 1);
        final int sharpRows = Math.min(height, sharpNeededRows + BLUR_PASSES * sharpRadius);
        // Every row is the same from farDistance below the picture on.
        final int uniformFrom = Math.min(height, (int) Math.ceil(picture[3]
                + (picture[3] - picture[1]) * mix(1f, BLURRED_FAR_DISTANCE, blur)) + 1);

        // Compute soft blur directly from light into soft without arraycopy, keeping only unique rows.
        final int softValidRows = blur(light, soft, scratch, width, height, height, softRadius, uniformFrom);
        // Blur sharp light in-place, trimming each vertical pass to the rows needed to produce sharpNeededRows.
        blur(light, light, scratch, width, sharpRows, sharpNeededRows, sharpRadius, Math.min(sharpRows, uniformFrom));

        final int hiddenFrom = hiddenFrom(picture);
        final int hiddenTo = hiddenTo(picture, width);
        final float rows = Math.max(1f, height - picture[3]);
        final float redPage = pageColor[0];
        final float greenPage = pageColor[1];
        final float bluePage = pageColor[2];
        final boolean darkPage = 0.2126f * redPage + 0.7152f * greenPage + 0.0722f * bluePage < DARK_PAGE_MAX_LUMA;
        if (softColumnDistance.length != width) {
            softColumnDistance = new float[width];
            softColumnWeight = new float[width];
            sameRowColors = new float[width * 3];
        }
        cachedSoftWidth = -1;
        // From here on the rows of the light and the rows of the soft light are all the same.
        final int sameFrom = Math.max(sharpNeededRows, softValidRows);
        final int rowLength = width * 3;
        final int lastSoftRowBase = (softValidRows - 1) * rowLength;
        boolean sameRow = false;
        for (int x = 0; x < width; x++) {
            final float centerX = x + 0.5f;
            softColumnDistance[x] = Math.max(Math.max(picture[0] - centerX, centerX - picture[2]), 0f);
            final float blend = clamp(softColumnDistance[x] / softDistance);
            softColumnWeight[x] = blend * blend * (3f - 2f * blend);
        }
        int index = 0;
        for (int y = 0; y < height; y++) {
            final boolean hiddenRow = hiddenFrom < hiddenTo && isHiddenRow(y, picture);
            final float centerY = y + 0.5f;
            final float verticalDistance = Math.max(Math.max(picture[1] - centerY, centerY - picture[3]), 0f);
            final float rowBlend = clamp(verticalDistance / softDistance);
            final float rowWeight = rowBlend * rowBlend * (3f - 2f * rowBlend);
            final float t = clamp((centerY - picture[3]) / rows);
            final float pageWeight = t * t * (3f - 2f * t) * BOTTOM_PAGE_COLOR;
            // Only the soft light is left in such a row, so it differs from the row above by the page color only.
            final boolean same = y >= sameFrom && rowBlend >= 1f;
            if (same && sameRow) {
                for (int i = 0; i < sameRowColors.length; i += 3) {
                    light[index] = sameRowColors[i] + (redPage - sameRowColors[i]) * pageWeight;
                    light[index + 1] = sameRowColors[i + 1] + (greenPage - sameRowColors[i + 1]) * pageWeight;
                    light[index + 2] = sameRowColors[i + 2] + (bluePage - sameRowColors[i + 2]) * pageWeight;
                    index += 3;
                }
                continue;
            }
            sameRow = same;
            int softIndex = y < softValidRows ? index : lastSoftRowBase;
            if (rowBlend >= 1f) {
                // Pure soft row: softWeight == 1 for every column, no need to read sharp light.
                for (int x = 0; x < width; x++) {
                    final float red = soft[softIndex];
                    final float green = soft[softIndex + 1];
                    final float blue = soft[softIndex + 2];
                    final float gray = 0.2126f * red + 0.7152f * green + 0.0722f * blue;
                    float saturatedRed = Math.max(0f, gray + (red - gray) * SATURATION);
                    float saturatedGreen = Math.max(0f, gray + (green - gray) * SATURATION);
                    float saturatedBlue = Math.max(0f, gray + (blue - gray) * SATURATION);
                    if (darkPage) {
                        final float luma = 0.2126f * saturatedRed + 0.7152f * saturatedGreen + 0.0722f * saturatedBlue;
                        if (luma > HIGHLIGHT_KNEE) {
                            final float excess = luma - HIGHLIGHT_KNEE;
                            final float scale = (HIGHLIGHT_KNEE
                                    + HIGHLIGHT_HEADROOM * excess / (excess + HIGHLIGHT_HEADROOM)) / luma;
                            saturatedRed *= scale;
                            saturatedGreen *= scale;
                            saturatedBlue *= scale;
                        }
                    }
                    if (same) {
                        sameRowColors[x * 3] = saturatedRed;
                        sameRowColors[x * 3 + 1] = saturatedGreen;
                        sameRowColors[x * 3 + 2] = saturatedBlue;
                    }
                    light[index] = saturatedRed + (redPage - saturatedRed) * pageWeight;
                    light[index + 1] = saturatedGreen + (greenPage - saturatedGreen) * pageWeight;
                    light[index + 2] = saturatedBlue + (bluePage - saturatedBlue) * pageWeight;
                    index += 3;
                    softIndex += 3;
                }
                continue;
            }
            for (int x = 0; x < width; x++) {
                if (hiddenRow && x == hiddenFrom) {
                    final int skip = (hiddenTo - hiddenFrom) * 3;
                    index += skip;
                    softIndex += skip;
                    x = hiddenTo - 1;
                    continue;
                }
                final float softWeight = verticalDistance >= softColumnDistance[x] ? rowWeight : softColumnWeight[x];
                final float red = light[index] + (soft[softIndex] - light[index]) * softWeight;
                final float green = light[index + 1] + (soft[softIndex + 1] - light[index + 1]) * softWeight;
                final float blue = light[index + 2] + (soft[softIndex + 2] - light[index + 2]) * softWeight;
                final float gray = 0.2126f * red + 0.7152f * green + 0.0722f * blue;
                float saturatedRed = Math.max(0f, gray + (red - gray) * SATURATION);
                float saturatedGreen = Math.max(0f, gray + (green - gray) * SATURATION);
                float saturatedBlue = Math.max(0f, gray + (blue - gray) * SATURATION);
                if (darkPage) {
                    final float luma = 0.2126f * saturatedRed + 0.7152f * saturatedGreen + 0.0722f * saturatedBlue;
                    if (luma > HIGHLIGHT_KNEE) {
                        final float excess = luma - HIGHLIGHT_KNEE;
                        final float scale = (HIGHLIGHT_KNEE
                                + HIGHLIGHT_HEADROOM * excess / (excess + HIGHLIGHT_HEADROOM)) / luma;
                        saturatedRed *= scale;
                        saturatedGreen *= scale;
                        saturatedBlue *= scale;
                    }
                }
                light[index] = saturatedRed + (redPage - saturatedRed) * pageWeight;
                light[index + 1] = saturatedGreen + (greenPage - saturatedGreen) * pageWeight;
                light[index + 2] = saturatedBlue + (bluePage - saturatedBlue) * pageWeight;
                index += 3;
                softIndex += 3;
            }
        }
    }

    /**
     * Exact commuted 3-pass separable box blur: {@code (H o V)^3 == H^3 o V^3}.
     *
     * @return Number of unique output rows written to {@code dst}.
     */
    private static int blur(float[] src, float[] dst, float[] scratch, int width, int height,
                            int neededOutRows, int radius, int uniformFrom) {
        final double w = 2 * radius + 1;
        final float finalScale = (float) (1.0 / (w * w * w * w * w * w));
        final int validInRows = Math.min(height, uniformFrom + 1);
        boxBlurHorizontal3Pass(src, scratch, width, radius, validInRows);

        final int outRows1 = Math.min(height, Math.min(neededOutRows + 2 * radius, uniformFrom + radius + 1));
        boxBlurVerticalUnscaled(scratch, dst, width, height, validInRows, radius, outRows1);

        final int outRows2 = Math.min(height, Math.min(neededOutRows + radius, uniformFrom + 2 * radius + 1));
        boxBlurVerticalUnscaled(dst, scratch, width, height, outRows1, radius, outRows2);

        final int outRows3 = Math.min(height, Math.min(neededOutRows, uniformFrom + 3 * radius + 1));
        boxBlurVerticalScaled(scratch, dst, width, height, outRows2, radius, outRows3, finalScale);
        return outRows3;
    }

    private static void boxBlurHorizontal3Pass(float[] in, float[] out, int width, int radius, int rows) {
        final int rowLength = width * 3;
        if (blurRowScratchA.length < rowLength) {
            blurRowScratchA = new float[rowLength];
            blurRowScratchB = new float[rowLength];
        }
        final float[] bufA = blurRowScratchA;
        final float[] bufB = blurRowScratchB;
        for (int row = 0; row < rows; row++) {
            final int base = row * rowLength;
            boxBlurHorizontalSingle(in, base, bufA, 0, width, radius);
            boxBlurHorizontalSingle(bufA, 0, bufB, 0, width, radius);
            boxBlurHorizontalSingle(bufB, 0, out, base, width, radius);
        }
    }

    private static void boxBlurHorizontalSingle(float[] in, int inBase, float[] out, int outBase,
                                                int width, int radius) {
        if (width <= 2 * radius + 1) {
            float red = 0f;
            float green = 0f;
            float blue = 0f;
            for (int i = -radius; i <= radius; i++) {
                final int pos = inBase + Math.max(0, Math.min(width - 1, i)) * 3;
                red += in[pos];
                green += in[pos + 1];
                blue += in[pos + 2];
            }
            for (int x = 0; x < width; x++) {
                final int pos = outBase + x * 3;
                out[pos] = red;
                out[pos + 1] = green;
                out[pos + 2] = blue;
                final int enter = inBase + (x + radius + 1 < width ? x + radius + 1 : width - 1) * 3;
                final int leave = inBase + (x > radius ? x - radius : 0) * 3;
                red += in[enter] - in[leave];
                green += in[enter + 1] - in[leave + 1];
                blue += in[enter + 2] - in[leave + 2];
            }
            return;
        }
        final int radiusStride = radius * 3;
        final int lastOffset = (width - 1) * 3;
        final float leftR = in[inBase];
        final float leftG = in[inBase + 1];
        final float leftB = in[inBase + 2];
        final int mult = radius + 1;
        float red = leftR * mult;
        float green = leftG * mult;
        float blue = leftB * mult;
        for (int i = 1; i <= radius; i++) {
            final int pos = inBase + i * 3;
            red += in[pos];
            green += in[pos + 1];
            blue += in[pos + 2];
        }
        int pos = outBase;
        int enter = inBase + radiusStride + 3;
        for (int x = 0; x <= radius; x++) {
            out[pos] = red;
            out[pos + 1] = green;
            out[pos + 2] = blue;
            red += in[enter] - leftR;
            green += in[enter + 1] - leftG;
            blue += in[enter + 2] - leftB;
            pos += 3;
            enter += 3;
        }
        int leave = inBase + 3;
        final int interiorEnd = width - radius - 1;
        for (int x = radius + 1; x < interiorEnd; x++) {
            out[pos] = red;
            out[pos + 1] = green;
            out[pos + 2] = blue;
            red += in[enter] - in[leave];
            green += in[enter + 1] - in[leave + 1];
            blue += in[enter + 2] - in[leave + 2];
            pos += 3;
            enter += 3;
            leave += 3;
        }
        final int rightBase = inBase + lastOffset;
        final float rightR = in[rightBase];
        final float rightG = in[rightBase + 1];
        final float rightB = in[rightBase + 2];
        for (int x = interiorEnd; x < width; x++) {
            out[pos] = red;
            out[pos + 1] = green;
            out[pos + 2] = blue;
            red += rightR - in[leave];
            green += rightG - in[leave + 1];
            blue += rightB - in[leave + 2];
            pos += 3;
            leave += 3;
        }
    }

    private static void boxBlurVerticalUnscaled(float[] in, float[] out, int width, int height, int validRows,
                                                int radius, int outputRows) {
        final int rowLength = width * 3;
        if (blurColumnSums.length < rowLength) {
            blurColumnSums = new float[rowLength];
        }
        final float[] sums = blurColumnSums;
        final int lastValid = validRows - 1;
        final float topMult = radius + 1;
        for (int c = 0; c < rowLength; c++) {
            sums[c] = in[c] * topMult;
        }
        for (int i = 1; i <= radius; i++) {
            final int src = Math.min(lastValid, i) * rowLength;
            for (int c = 0; c < rowLength; c++) {
                sums[c] += in[src + c];
            }
        }
        for (int row = 0; row < outputRows; row++) {
            final int outOff = row * rowLength;
            final int enterRow = Math.min(lastValid, Math.min(height - 1, row + radius + 1));
            final int leaveRow = Math.min(lastValid, row > radius ? row - radius : 0);
            if (enterRow == leaveRow) {
                System.arraycopy(sums, 0, out, outOff, rowLength);
            } else {
                final int enterOff = enterRow * rowLength;
                final int leaveOff = leaveRow * rowLength;
                for (int c = 0; c < rowLength; c++) {
                    final float s = sums[c];
                    out[outOff + c] = s;
                    sums[c] = s + (in[enterOff + c] - in[leaveOff + c]);
                }
            }
        }
    }

    /**
     * Vertical box blur running row-by-row over contiguous memory with combined scale factor.
     */
    private static void boxBlurVerticalScaled(float[] in, float[] out, int width, int height, int validRows,
                                              int radius, int outputRows, float scale) {
        final int rowLength = width * 3;
        if (blurColumnSums.length < rowLength) {
            blurColumnSums = new float[rowLength];
        }
        final float[] sums = blurColumnSums;
        final int lastValid = validRows - 1;
        final float topMult = radius + 1;
        for (int c = 0; c < rowLength; c++) {
            sums[c] = in[c] * topMult;
        }
        for (int i = 1; i <= radius; i++) {
            final int src = Math.min(lastValid, i) * rowLength;
            for (int c = 0; c < rowLength; c++) {
                sums[c] += in[src + c];
            }
        }
        for (int row = 0; row < outputRows; row++) {
            final int outOff = row * rowLength;
            final int enterRow = Math.min(lastValid, Math.min(height - 1, row + radius + 1));
            final int leaveRow = Math.min(lastValid, row > radius ? row - radius : 0);
            if (enterRow == leaveRow) {
                for (int c = 0; c < rowLength; c++) {
                    out[outOff + c] = sums[c] * scale;
                }
            } else {
                final int enterOff = enterRow * rowLength;
                final int leaveOff = leaveRow * rowLength;
                for (int c = 0; c < rowLength; c++) {
                    final float s = sums[c];
                    out[outOff + c] = s * scale;
                    sums[c] = s + (in[enterOff + c] - in[leaveOff + c]);
                }
            }
        }
    }

    /**
     * @return The first column of the cells behind the picture, too far in for scaling up the light to reach them.
     */
    private static int hiddenFrom(float[] picture) {
        return Math.max(0, (int) Math.ceil(picture[0] + HIDDEN_MARGIN));
    }

    private static int hiddenTo(float[] picture, int width) {
        return Math.min(width, (int) Math.ceil(picture[2] - HIDDEN_MARGIN));
    }

    private static boolean isHiddenRow(int y, float[] picture) {
        return y >= picture[1] + HIDDEN_MARGIN && y < picture[3] - HIDDEN_MARGIN;
    }

    /**
     * Writes the square root of the light into {@code encoded}. That is what an extended sRGB
     * bitmap expects. The cells behind the picture get the colors of the picture: when the
     * player moves, they are in view until the light is made for the new place.
     *
     * @return The largest change from {@code presented} of any of the cells that can be seen.
     */
    private static int sqrtLutKey(float value) {
        final int raw = ((Float.floatToRawIntBits(value) + (1 << 14)) >>> 15) - SQRT_LUT_BASE;
        final int pos = raw & ~(raw >> 31);
        return (pos | ((SQRT_LUT_MASK - pos) >> 31)) & SQRT_LUT_MASK;
    }

    static float encode(float[] light, float[] encoded, float[] presented, int width, int height, float[] picture) {
        final int hiddenFrom = hiddenFrom(picture);
        final int hiddenTo = hiddenTo(picture, width);
        final boolean hasHidden = hiddenFrom < hiddenTo;
        final int rowLength = width * 3;
        final float[] lut = SQRT_LUT;
        float largestChange = 0f;
        for (int y = 0; y < height; y++) {
            final int rowStart = y * rowLength;
            if (hasHidden && isHiddenRow(y, picture)) {
                final int hidStart = rowStart + hiddenFrom * 3;
                final int hidEnd = rowStart + hiddenTo * 3;
                final int rowEnd = rowStart + rowLength;
                largestChange = encodeSliceVisible(light, encoded, presented, lut, rowStart, hidStart, largestChange);
                for (int i = hidStart; i < hidEnd; i++) {
                    encoded[i] = lut[sqrtLutKey(light[i])];
                }
                largestChange = encodeSliceVisible(light, encoded, presented, lut, hidEnd, rowEnd, largestChange);
            } else {
                largestChange = encodeSliceVisible(light, encoded, presented, lut, rowStart, rowStart + rowLength, largestChange);
            }
        }
        return largestChange;
    }

    private static float encodeSliceVisible(float[] light, float[] encoded, float[] presented, float[] lut,
                                            int from, int to, float largestChange) {
        for (int i = from; i < to; i++) {
            final float v = lut[sqrtLutKey(light[i])];
            encoded[i] = v;
            final float d = Math.abs(v - presented[i]);
            if (d > largestChange) largestChange = d;
        }
        return largestChange;
    }

    /**
     * Fused encode + half-float conversion: computes sqrt-encoded floats, largest visible change,
     * and RGBA16F half-float output in a single pass over {@code light}.
     */
    static float encodeToHalfFloats(float[] light, float[] encoded, float[] presented, short[] halfFloats,
                                    int width, int height, float[] picture) {
        final int hiddenFrom = hiddenFrom(picture);
        final int hiddenTo = hiddenTo(picture, width);
        final boolean hasHidden = hiddenFrom < hiddenTo;
        final float[] lut = SQRT_LUT;
        final short[] halfLut = SQRT_HALF_LUT;
        float largestChange = 0f;
        for (int y = 0; y < height; y++) {
            final int pxBase = y * width;
            if (hasHidden && isHiddenRow(y, picture)) {
                largestChange = encodeHalfSliceVisible(light, encoded, presented, halfFloats, lut, halfLut,
                        pxBase, pxBase + hiddenFrom, largestChange);
                encodeHalfSliceHidden(light, encoded, halfFloats, lut, halfLut,
                        pxBase + hiddenFrom, pxBase + hiddenTo);
                largestChange = encodeHalfSliceVisible(light, encoded, presented, halfFloats, lut, halfLut,
                        pxBase + hiddenTo, pxBase + width, largestChange);
            } else {
                largestChange = encodeHalfSliceVisible(light, encoded, presented, halfFloats, lut, halfLut,
                        pxBase, pxBase + width, largestChange);
            }
        }
        return largestChange;
    }

    private static float encodeHalfSliceVisible(float[] light, float[] encoded, float[] presented, short[] halfFloats,
                                                float[] lut, short[] halfLut, int pxFrom, int pxTo, float largestChange) {
        int src = pxFrom * 3;
        int dst = pxFrom * 4;
        for (int px = pxFrom; px < pxTo; px++) {
            final int k0 = sqrtLutKey(light[src]);
            final int k1 = sqrtLutKey(light[src + 1]);
            final int k2 = sqrtLutKey(light[src + 2]);
            final float v0 = lut[k0];
            final float v1 = lut[k1];
            final float v2 = lut[k2];
            encoded[src] = v0;
            encoded[src + 1] = v1;
            encoded[src + 2] = v2;
            halfFloats[dst] = halfLut[k0];
            halfFloats[dst + 1] = halfLut[k1];
            halfFloats[dst + 2] = halfLut[k2];
            final float d0 = Math.abs(v0 - presented[src]);
            if (d0 > largestChange) largestChange = d0;
            final float d1 = Math.abs(v1 - presented[src + 1]);
            if (d1 > largestChange) largestChange = d1;
            final float d2 = Math.abs(v2 - presented[src + 2]);
            if (d2 > largestChange) largestChange = d2;
            src += 3;
            dst += 4;
        }
        return largestChange;
    }

    private static void encodeHalfSliceHidden(float[] light, float[] encoded, short[] halfFloats,
                                              float[] lut, short[] halfLut, int pxFrom, int pxTo) {
        int src = pxFrom * 3;
        int dst = pxFrom * 4;
        for (int px = pxFrom; px < pxTo; px++) {
            final int k0 = sqrtLutKey(light[src]);
            final int k1 = sqrtLutKey(light[src + 1]);
            final int k2 = sqrtLutKey(light[src + 2]);
            encoded[src] = lut[k0];
            encoded[src + 1] = lut[k1];
            encoded[src + 2] = lut[k2];
            halfFloats[dst] = halfLut[k0];
            halfFloats[dst + 1] = halfLut[k1];
            halfFloats[dst + 2] = halfLut[k2];
            src += 3;
            dst += 4;
        }
    }

    /**
     * Cache-resident streaming pipeline fusing {@link #render}, {@link #soften},
     * {@link #readabilityCover}, and direct RGBA16F half-float encoding + early-exit visibility detection.
     *
     * @param forceVisible     True when the layout changed so visibility comparison can be skipped completely.
     * @param minVisibleChange Minimum sRGB step (e.g. {@code 0.4f / 255f}) that counts as a visible change.
     * @param outCover         {@code outCover[0]} receives {@code wantedCover} when {@code needCover} is true.
     * @return True if {@code forceVisible} is true or any visible pixel changed by at least {@code minVisibleChange}.
     */
    static boolean computeLight(float[] near, int nearWidth, int nearHeight,
                                float[] far, int farWidth, int farHeight,
                                int[] video, int windowWidth, int windowHeight,
                                float[] picture, float[] pageColor, float blur,
                                float[] lightWork, float[] softWork, float[] scratchWork,
                                short[] halfFloats, short[] presentedHalfFloats,
                                int width, int height,
                                boolean forceVisible, float minVisibleChange,
                                boolean needCover, int coverFirstRow, int coverPlayerTop,
                                int coverPlayerLeft, int coverPlayerRight, boolean darkPageCover,
                                float[] outCover) {
        final float videoWidth = Math.max(1, video[2] - video[0]);
        final float videoHeight = Math.max(1, video[3] - video[1]);
        final float farDistance = videoHeight * mix(1f, BLURRED_FAR_DISTANCE, blur);
        final float cellWidth = windowWidth / (float) width;
        final float cellHeight = windowHeight / (float) height;

        final float maxColDist = prepareRenderColumns(near, nearWidth, nearHeight, far, farWidth, farHeight,
                video, videoWidth, windowWidth, farDistance, cellWidth, width);

        final float softDistance = Math.max(1f, (picture[3] - picture[1]) * mix(SOFT_DISTANCE, BLURRED_SOFT_DISTANCE, blur));
        final int sharpRadius = Math.max(1, Math.round(width / (float) SHARP_BLUR_WIDTH_DIVISOR * mix(1f, BLURRED_SHARP_BLUR, blur)));
        final int softRadius = Math.max(2, width / SOFT_BLUR_WIDTH_DIVISOR);
        final int sharpNeededRows = Math.min(height, (int) Math.ceil(picture[3] + softDistance) + 1);
        final int sharpRows = Math.min(height, sharpNeededRows + BLUR_PASSES * sharpRadius);
        final int uniformFrom = Math.min(height, (int) Math.ceil(picture[3]
                + (picture[3] - picture[1]) * mix(1f, BLURRED_FAR_DISTANCE, blur)) + 1);
        final int validInRows = Math.min(height, uniformFrom + 1);
        final int sharpUniform = Math.min(sharpRows, uniformFrom);
        final int sharpValidIn = Math.min(sharpRows, sharpUniform + 1);
        final boolean fullHeightVideo = video[1] <= 0 && video[3] >= windowHeight;

        final int softValidRows;
        if ((maxColDist == 0f || fullHeightVideo) && width > 2 * Math.max(softRadius, sharpRadius) + 1) {
            final float[] nBasisIn;
            final float[] fBasisIn;
            if (maxColDist == 0f) {
                nBasisIn = nearRows;
                fBasisIn = farRows;
            } else {
                preweightBasisColumns(nearRows, nearHeight, farRows, farHeight, renderColumnSoftness, width);
                nBasisIn = weightedNearRows;
                fBasisIn = weightedFarRows;
            }
            blurBasisHorizontalSimd(nBasisIn, nearHeight, fBasisIn, farHeight, width, softRadius, sharpRadius);
            softValidRows = combineBothAndBlurVertical(nearSoftBasis, farSoftBasis, nearSharpBasis, farSharpBasis,
                    nearHeight, farHeight, video, videoHeight, farDistance, cellHeight, maxColDist > 0f,
                    lightWork, softWork, scratchWork, width, height, validInRows, uniformFrom, softRadius,
                    sharpRows, sharpNeededRows, sharpUniform, sharpValidIn, sharpRadius);
        } else if (validInRows >= 8 && width > 2 * Math.max(softRadius, sharpRadius) + 1) {
            renderRows(nearRows, nearHeight, farRows, farHeight, video, videoHeight, farDistance,
                    cellHeight, renderColumnDistance, renderColumnSoftness, lightWork, width, validInRows);
            softValidRows = blurBothFromSharedTranspose(lightWork, softWork, scratchWork,
                    width, height, validInRows, uniformFrom, softRadius,
                    sharpRows, sharpNeededRows, sharpUniform, sharpValidIn, sharpRadius);
        } else {
            renderRows(nearRows, nearHeight, farRows, farHeight, video, videoHeight, farDistance,
                    cellHeight, renderColumnDistance, renderColumnSoftness, lightWork, width, validInRows);
            softValidRows = blur(lightWork, softWork, scratchWork, width, height, height, softRadius, uniformFrom);
            blur(lightWork, lightWork, scratchWork, width, sharpRows, sharpNeededRows, sharpRadius, sharpUniform);
        }

        return streamSoftenCoverAndEncode(lightWork, softWork, softValidRows, sharpNeededRows,
                picture, pageColor, softDistance, halfFloats, presentedHalfFloats, width, height,
                forceVisible, minVisibleChange,
                needCover, coverFirstRow, coverPlayerTop, coverPlayerLeft, coverPlayerRight, darkPageCover, outCover);
    }

    private static float prepareRenderColumns(float[] near, int nearWidth, int nearHeight,
                                              float[] far, int farWidth, int farHeight,
                                              int[] video, float videoWidth, int windowWidth,
                                              float farDistance, float cellWidth, int width) {
        if (renderColumnDistance.length != width || video[0] != cachedColV0 || video[2] != cachedColV2
                || windowWidth != cachedColWinW || width != cachedColWidth
                || nearWidth != cachedColNearW || farWidth != cachedColFarW || farDistance != cachedColFarDist) {
            if (renderColumnDistance.length != width) {
                renderColumnDistance = new float[width];
                renderColumnSoftness = new float[width];
                renderNearLeft = new int[width];
                renderNearWeight = new float[width];
                renderFarLeft = new int[width];
                renderFarWeight = new float[width];
            }
            final float[] columnDistance = renderColumnDistance;
            final float[] columnSoftness = renderColumnSoftness;
            final int[] nearLeft = renderNearLeft;
            final float[] nearWeight = renderNearWeight;
            final int[] farLeft = renderFarLeft;
            final float[] farWeight = renderFarWeight;
            float maxColDist = 0f;
            for (int column = 0; column < width; column++) {
                final float x = (column + 0.5f) * cellWidth;
                final float u = clamp((x - video[0]) / videoWidth);
                final float dist = Math.max(Math.max(video[0] - x, x - video[2]), 0f);
                columnDistance[column] = dist;
                if (dist > maxColDist) maxColDist = dist;
                columnSoftness[column] = clamp(dist / farDistance);
                final float nearX = u * (nearWidth - 1);
                nearLeft[column] = Math.min((int) nearX, nearWidth - 2);
                nearWeight[column] = nearX - nearLeft[column];
                final float farX = u * (farWidth - 1);
                farLeft[column] = Math.min((int) farX, farWidth - 2);
                farWeight[column] = farX - farLeft[column];
            }
            cachedColV0 = video[0];
            cachedColV2 = video[2];
            cachedColWinW = windowWidth;
            cachedColWidth = width;
            cachedColNearW = nearWidth;
            cachedColFarW = farWidth;
            cachedColFarDist = farDistance;
            cachedMaxColDist = maxColDist;
        }
        nearRows = interpolateColumns(near, nearWidth, nearHeight, renderNearLeft, renderNearWeight, width, nearRows);
        farRows = interpolateColumns(far, farWidth, farHeight, renderFarLeft, renderFarWeight, width, farRows);
        return cachedMaxColDist;
    }

    private static void preweightBasisColumns(float[] nearR, int nearHeight, float[] farR, int farHeight,
                                              float[] colSoftness, int width) {
        final int rowLen = width * 3;
        final int nLen = nearHeight * rowLen;
        final int fLen = farHeight * rowLen;
        if (weightedNearRows.length != nLen) weightedNearRows = new float[nLen];
        if (weightedFarRows.length != fLen) weightedFarRows = new float[fLen];
        for (int y = 0; y < nearHeight; y++) {
            int idx = y * rowLen;
            for (int x = 0; x < width; x++, idx += 3) {
                final float keep = 1f - colSoftness[x];
                weightedNearRows[idx] = nearR[idx] * keep;
                weightedNearRows[idx + 1] = nearR[idx + 1] * keep;
                weightedNearRows[idx + 2] = nearR[idx + 2] * keep;
            }
        }
        for (int y = 0; y < farHeight; y++) {
            int idx = y * rowLen;
            for (int x = 0; x < width; x++, idx += 3) {
                final float s = colSoftness[x];
                weightedFarRows[idx] = farR[idx] * s;
                weightedFarRows[idx + 1] = farR[idx + 1] * s;
                weightedFarRows[idx + 2] = farR[idx + 2] * s;
            }
        }
    }

    private static int blurBothFromSharedTranspose(float[] lightWork, float[] softWork, float[] scratchWork,
                                                   int width, int height, int validInRows, int uniformFrom, int softRadius,
                                                   int sharpRows, int sharpNeededRows, int sharpUniform, int sharpValidIn, int sharpRadius) {
        final int rowLength = width * 3;
        final int paddedRows = (validInRows + 7) & ~7;
        final int tRowLen = paddedRows * 3;
        final int tCap = width * tRowLen;
        if (basisTransposed.length < tCap) {
            basisTransposed = new float[tCap];
            basisWorkA = new float[tCap];
            basisWorkB = new float[tCap];
        }
        final float[] tSrc = basisTransposed;
        final float[] tA = basisWorkA;
        final float[] tB = basisWorkB;
        for (int y = 0; y < validInRows; y++) {
            int s = y * rowLength;
            int d = y * 3;
            for (int x = 0; x < width; x++) {
                tSrc[d] = lightWork[s];
                tSrc[d + 1] = lightWork[s + 1];
                tSrc[d + 2] = lightWork[s + 2];
                s += 3;
                d += tRowLen;
            }
        }

        boxBlurVerticalUnscaled(tSrc, tA, paddedRows, width, width, softRadius, width);
        boxBlurVerticalUnscaled(tA, tB, paddedRows, width, width, softRadius, width);
        boxBlurVerticalUnscaled(tB, tA, paddedRows, width, width, softRadius, width);
        for (int y = 0; y < validInRows; y++) {
            int s = y * 3;
            int d = y * rowLength;
            for (int x = 0; x < width; x++) {
                scratchWork[d] = tA[s];
                scratchWork[d + 1] = tA[s + 1];
                scratchWork[d + 2] = tA[s + 2];
                s += tRowLen;
                d += 3;
            }
        }
        final int softValidRows = blurVertical3PassStripped(scratchWork, softWork, lightWork, width, height,
                height, softRadius, uniformFrom, validInRows);

        boxBlurVerticalUnscaled(tSrc, tA, paddedRows, width, width, sharpRadius, width);
        boxBlurVerticalUnscaled(tA, tB, paddedRows, width, width, sharpRadius, width);
        boxBlurVerticalUnscaled(tB, tA, paddedRows, width, width, sharpRadius, width);
        for (int y = 0; y < sharpValidIn; y++) {
            int s = y * 3;
            int d = y * rowLength;
            for (int x = 0; x < width; x++) {
                scratchWork[d] = tA[s];
                scratchWork[d + 1] = tA[s + 1];
                scratchWork[d + 2] = tA[s + 2];
                s += tRowLen;
                d += 3;
            }
        }
        blurVertical3PassStripped(scratchWork, lightWork, scratchWork, width, sharpRows,
                sharpNeededRows, sharpRadius, sharpUniform, sharpValidIn);
        return softValidRows;
    }

    private static void blurBasisHorizontalSimd(float[] nearR, int nearHeight, float[] farR, int farHeight,
                                                int width, int softRadius, int sharpRadius) {
        final int rowLength = width * 3;
        final int nearLen = nearHeight * rowLength;
        final int farLen = farHeight * rowLength;
        if (nearSoftBasis.length != nearLen) {
            nearSoftBasis = new float[nearLen];
            nearSharpBasis = new float[nearLen];
        }
        if (farSoftBasis.length != farLen) {
            farSoftBasis = new float[farLen];
            farSharpBasis = new float[farLen];
        }
        final int basisRows = nearHeight + farHeight;
        final int paddedRows = (basisRows + 7) & ~7;
        final int tRowLen = paddedRows * 3;
        final int tCap = width * tRowLen;
        if (basisTransposed.length < tCap) {
            basisTransposed = new float[tCap];
            basisWorkA = new float[tCap];
            basisWorkB = new float[tCap];
        }
        final float[] tSrc = basisTransposed;
        final float[] tA = basisWorkA;
        final float[] tB = basisWorkB;

        for (int y = 0; y < nearHeight; y++) {
            int s = y * rowLength;
            int d = y * 3;
            for (int x = 0; x < width; x++) {
                tSrc[d] = nearR[s];
                tSrc[d + 1] = nearR[s + 1];
                tSrc[d + 2] = nearR[s + 2];
                s += 3;
                d += tRowLen;
            }
        }
        for (int y = 0; y < farHeight; y++) {
            int s = y * rowLength;
            int d = (nearHeight + y) * 3;
            for (int x = 0; x < width; x++) {
                tSrc[d] = farR[s];
                tSrc[d + 1] = farR[s + 1];
                tSrc[d + 2] = farR[s + 2];
                s += 3;
                d += tRowLen;
            }
        }

        boxBlurVerticalUnscaled(tSrc, tA, paddedRows, width, width, softRadius, width);
        boxBlurVerticalUnscaled(tA, tB, paddedRows, width, width, softRadius, width);
        boxBlurVerticalUnscaled(tB, tA, paddedRows, width, width, softRadius, width);
        untransposeBasis(tA, nearSoftBasis, nearHeight, farSoftBasis, farHeight, width, tRowLen);

        if (sharpRadius == softRadius) {
            System.arraycopy(nearSoftBasis, 0, nearSharpBasis, 0, nearLen);
            System.arraycopy(farSoftBasis, 0, farSharpBasis, 0, farLen);
        } else {
            boxBlurVerticalUnscaled(tSrc, tA, paddedRows, width, width, sharpRadius, width);
            boxBlurVerticalUnscaled(tA, tB, paddedRows, width, width, sharpRadius, width);
            boxBlurVerticalUnscaled(tB, tA, basisRows < paddedRows ? paddedRows : basisRows, width, width, sharpRadius, width);
            untransposeBasis(tA, nearSharpBasis, nearHeight, farSharpBasis, farHeight, width, tRowLen);
        }
    }

    private static void untransposeBasis(float[] tIn, float[] nearOut, int nearHeight,
                                         float[] farOut, int farHeight, int width, int tRowLen) {
        final int rowLength = width * 3;
        for (int y = 0; y < nearHeight; y++) {
            int s = y * 3;
            int d = y * rowLength;
            for (int x = 0; x < width; x++) {
                nearOut[d] = tIn[s];
                nearOut[d + 1] = tIn[s + 1];
                nearOut[d + 2] = tIn[s + 2];
                s += tRowLen;
                d += 3;
            }
        }
        for (int y = 0; y < farHeight; y++) {
            int s = (nearHeight + y) * 3;
            int d = y * rowLength;
            for (int x = 0; x < width; x++) {
                farOut[d] = tIn[s];
                farOut[d + 1] = tIn[s + 1];
                farOut[d + 2] = tIn[s + 2];
                s += tRowLen;
                d += 3;
            }
        }
    }

    /**
     * Combines both {@code soft} and {@code sharp} vertical rows in a single shared row-parameter pass,
     * then runs L1-cache-stripped 3-pass vertical blurs.
     */
    private static int combineBothAndBlurVertical(float[] nearSoft, float[] farSoft,
                                                  float[] nearSharp, float[] farSharp,
                                                  int nearHeight, int farHeight,
                                                  int[] video, float videoHeight, float farDistance, float cellHeight,
                                                  boolean preweightedSum,
                                                  float[] lightWork, float[] softWork, float[] scratchWork,
                                                  int width, int height, int validInRows, int uniformFrom, int softRadius,
                                                  int sharpRows, int sharpNeededRows, int sharpUniform, int sharpValidIn, int sharpRadius) {
        final int rowLength = width * 3;
        // Combine soft into scratchWork and sharp into softWork (temporary) in one shared loop.
        for (int row = 0; row < validInRows; row++) {
            final float y = (row + 0.5f) * cellHeight;
            float v = (y - video[1]) / videoHeight;
            v = v < 0f ? 0f : (v > 1f ? 1f : v);
            final float nearY = v * (nearHeight - 1);
            final int nearTop = Math.min((int) nearY, nearHeight - 2);
            final float nearRowWeight = nearY - nearTop;
            final float farY = v * (farHeight - 1);
            final int farTop = Math.min((int) farY, farHeight - 2);
            final float farRowWeight = farY - farTop;
            final int nBase = nearTop * rowLength;
            final int fBase = farTop * rowLength;
            final int outBase = row * rowLength;
            if (preweightedSum) {
                final float nw0 = 1f - nearRowWeight;
                final float fw0 = 1f - farRowWeight;
                for (int c = 0; c < rowLength; c++) {
                    scratchWork[outBase + c] = nw0 * nearSoft[nBase + c] + nearRowWeight * nearSoft[nBase + rowLength + c]
                            + fw0 * farSoft[fBase + c] + farRowWeight * farSoft[fBase + rowLength + c];
                }
                if (row < sharpValidIn) {
                    for (int c = 0; c < rowLength; c++) {
                        softWork[outBase + c] = nw0 * nearSharp[nBase + c] + nearRowWeight * nearSharp[nBase + rowLength + c]
                                + fw0 * farSharp[fBase + c] + farRowWeight * farSharp[fBase + rowLength + c];
                    }
                }
            } else {
                final float dTop = video[1] - y;
                final float dBot = y - video[3];
                final float verticalDistance = dTop > 0f ? dTop : (dBot > 0f ? dBot : 0f);
                float rowSoftness = verticalDistance / farDistance;
                rowSoftness = rowSoftness < 0f ? 0f : (rowSoftness > 1f ? 1f : rowSoftness);
                combineBasisRow(nearSoft, farSoft, nBase, fBase, rowLength,
                        nearRowWeight, farRowWeight, rowSoftness, scratchWork, outBase);
                if (row < sharpValidIn) {
                    combineBasisRow(nearSharp, farSharp, nBase, fBase, rowLength,
                            nearRowWeight, farRowWeight, rowSoftness, softWork, outBase);
                }
            }
        }
        // Blur sharp first from softWork -> lightWork (using lightWork/softWork without touching scratchWork!).
        // Copy sharpValidIn from softWork into lightWork? Even better: blurVertical3PassStripped reads softWork,
        // uses lightWork as pass1/pass3 dst and softWork as pass2 temp!
        blurVertical3PassStripped(softWork, lightWork, softWork, width, sharpRows,
                sharpNeededRows, sharpRadius, sharpUniform, sharpValidIn);
        // Now softWork is completely free! Blur soft from scratchWork -> softWork using scratchWork as pass2 temp!
        return blurVertical3PassStripped(scratchWork, softWork, scratchWork, width, height,
                height, softRadius, uniformFrom, validInRows);
    }

    /**
     * Runs 3-pass vertical box blur in 64-float (256-byte = 8 AVX2 vectors) L1-resident column strips
     * so all 3 vertical passes stay 100% hot in L1d cache without L2 writeback/reload stalls.
     */
    private static int blurVertical3PassStripped(float[] src, float[] dst, float[] temp,
                                                 int width, int height, int neededOutRows,
                                                 int radius, int uniformFrom, int validInRows) {
        final double w = 2 * radius + 1;
        final float finalScale = (float) (1.0 / (w * w * w * w * w * w));
        final int outRows1 = Math.min(height, Math.min(neededOutRows + 2 * radius, uniformFrom + radius + 1));
        final int outRows2 = Math.min(height, Math.min(neededOutRows + radius, uniformFrom + 2 * radius + 1));
        final int outRows3 = Math.min(height, Math.min(neededOutRows, uniformFrom + 3 * radius + 1));
        final int rowLength = width * 3;
        if (blurColumnSums.length < 64) {
            blurColumnSums = new float[64];
        }
        final int stripWidth = 64;
        for (int cStart = 0; cStart < rowLength; cStart += stripWidth) {
            final int cLen = Math.min(stripWidth, rowLength - cStart);
            boxBlurVerticalStripUnscaled(src, dst, rowLength, cStart, cLen, validInRows, radius, outRows1);
            boxBlurVerticalStripUnscaled(dst, temp, rowLength, cStart, cLen, outRows1, radius, outRows2);
            boxBlurVerticalStripScaled(temp, dst, rowLength, cStart, cLen, outRows2, radius, outRows3, finalScale);
        }
        return outRows3;
    }

    private static void boxBlurVerticalStripUnscaled(float[] in, float[] out, int rowLength, int cStart, int cLen,
                                                     int validRows, int radius, int outputRows) {
        final float[] sums = blurColumnSums;
        final int lastValid = validRows - 1;
        final float topMult = radius + 1;
        for (int c = 0; c < cLen; c++) {
            sums[c] = in[cStart + c] * topMult;
        }
        for (int i = 1; i <= radius; i++) {
            final int src = (i < lastValid ? i : lastValid) * rowLength + cStart;
            for (int c = 0; c < cLen; c++) {
                sums[c] += in[src + c];
            }
        }
        for (int row = 0; row < outputRows; row++) {
            final int outOff = row * rowLength + cStart;
            final int enterRow = row + radius + 1 < lastValid ? row + radius + 1 : lastValid;
            final int leaveRow = row > radius ? (row - radius < lastValid ? row - radius : lastValid) : 0;
            if (enterRow == leaveRow) {
                System.arraycopy(sums, 0, out, outOff, cLen);
            } else {
                final int enterOff = enterRow * rowLength + cStart;
                final int leaveOff = leaveRow * rowLength + cStart;
                for (int c = 0; c < cLen; c++) {
                    final float s = sums[c];
                    out[outOff + c] = s;
                    sums[c] = s + (in[enterOff + c] - in[leaveOff + c]);
                }
            }
        }
    }

    private static void boxBlurVerticalStripScaled(float[] in, float[] out, int rowLength, int cStart, int cLen,
                                                   int validRows, int radius, int outputRows, float scale) {
        final float[] sums = blurColumnSums;
        final int lastValid = validRows - 1;
        final float topMult = radius + 1;
        for (int c = 0; c < cLen; c++) {
            sums[c] = in[cStart + c] * topMult;
        }
        for (int i = 1; i <= radius; i++) {
            final int src = (i < lastValid ? i : lastValid) * rowLength + cStart;
            for (int c = 0; c < cLen; c++) {
                sums[c] += in[src + c];
            }
        }
        for (int row = 0; row < outputRows; row++) {
            final int outOff = row * rowLength + cStart;
            final int enterRow = row + radius + 1 < lastValid ? row + radius + 1 : lastValid;
            final int leaveRow = row > radius ? (row - radius < lastValid ? row - radius : lastValid) : 0;
            if (enterRow == leaveRow) {
                for (int c = 0; c < cLen; c++) {
                    out[outOff + c] = sums[c] * scale;
                }
            } else {
                final int enterOff = enterRow * rowLength + cStart;
                final int leaveOff = leaveRow * rowLength + cStart;
                for (int c = 0; c < cLen; c++) {
                    final float s = sums[c];
                    out[outOff + c] = s * scale;
                    sums[c] = s + (in[enterOff + c] - in[leaveOff + c]);
                }
            }
        }
    }

    private static boolean streamSoftenCoverAndEncode(float[] sharpLight, float[] softLight, int softValidRows,
                                                      int sharpNeededRows, float[] picture, float[] pageColor,
                                                      float softDistance, short[] halfFloats, short[] presentedHalf,
                                                      int width, int height,
                                                      boolean forceVisible, float minVisibleChange,
                                                      boolean needCover, int coverFirstRow, int coverPlayerTop,
                                                      int coverPlayerLeft, int coverPlayerRight,
                                                      boolean darkPageCover, float[] outCover) {
        final int hiddenFrom = hiddenFrom(picture);
        final int hiddenTo = hiddenTo(picture, width);
        final boolean hasHidden = hiddenFrom < hiddenTo;
        final float rows = Math.max(1f, height - picture[3]);
        final float redPage = pageColor[0];
        final float greenPage = pageColor[1];
        final float bluePage = pageColor[2];
        final float pageGray = 0.2126f * redPage + 0.7152f * greenPage + 0.0722f * bluePage;
        final boolean darkPage = pageGray < DARK_PAGE_MAX_LUMA;
        final int rowLength = width * 3;
        if (softColumnDistance.length != width || rowGraysScratch.length != width
                || picture[0] != cachedSoftPic0 || picture[2] != cachedSoftPic2
                || softDistance != cachedSoftDist || width != cachedSoftWidth) {
            if (softColumnDistance.length != width || rowGraysScratch.length != width) {
                softColumnDistance = new float[width];
                softColumnWeight = new float[width];
                sameRowColors = new float[rowLength];
                sameRowGrays = new float[width];
                rowGraysScratch = new float[width];
            }
            for (int x = 0; x < width; x++) {
                final float centerX = x + 0.5f;
                softColumnDistance[x] = Math.max(Math.max(picture[0] - centerX, centerX - picture[2]), 0f);
                final float blend = clamp(softColumnDistance[x] / softDistance);
                softColumnWeight[x] = blend * blend * (3f - 2f * blend);
            }
            cachedSoftPic0 = picture[0];
            cachedSoftPic2 = picture[2];
            cachedSoftDist = softDistance;
            cachedSoftWidth = width;
        }
        final float[] sColDist = softColumnDistance;
        final float[] sColWeight = softColumnWeight;

        final int[] bins = readabilityBins;
        int coverCount = 0;
        final int coverStartY = Math.max(0, Math.min(coverPlayerTop, coverFirstRow));
        if (needCover) {
            Arrays.fill(bins, 0);
        }

        final int sameFrom = Math.max(sharpNeededRows, softValidRows);
        final int lastSoftRowBase = (softValidRows - 1) * rowLength;
        boolean visible = forceVisible;
        int firstSameRow = -1;

        for (int y = 0; y < height; y++) {
            final float centerY = y + 0.5f;
            final float dTop = picture[1] - centerY;
            final float dBot = centerY - picture[3];
            final float verticalDistance = dTop > 0f ? dTop : (dBot > 0f ? dBot : 0f);
            float rowBlend = verticalDistance / softDistance;
            rowBlend = rowBlend < 0f ? 0f : (rowBlend > 1f ? 1f : rowBlend);
            float t = (centerY - picture[3]) / rows;
            t = t < 0f ? 0f : (t > 1f ? 1f : t);
            final float pageWeight = t * t * (3f - 2f * t) * BOTTOM_PAGE_COLOR;
            final boolean same = y >= sameFrom && rowBlend >= 1f;
            final boolean countRowAll = needCover && y >= coverFirstRow;
            final boolean countRowSides = needCover && !countRowAll && y >= coverStartY;
            final int srcRow = y * rowLength;
            final int dstRow = y * width * 4;

            if (same && firstSameRow >= 0) {
                visible = encodeSameTailBlock(y, height, picture[3], rows,
                        redPage, greenPage, bluePage, pageGray, rowLength, width,
                        halfFloats, presentedHalf, visible, minVisibleChange,
                        needCover, coverFirstRow, coverStartY, coverPlayerLeft, coverPlayerRight, bins);
                if (needCover) {
                    for (int ty = y; ty < height; ty++) {
                        if (ty >= coverFirstRow) {
                            coverCount += width;
                        } else if (ty >= coverStartY) {
                            coverCount += width - Math.max(0, Math.min(width, coverPlayerRight) - Math.max(0, coverPlayerLeft));
                        }
                    }
                }
                break;
            }

            final int softRow = y < softValidRows ? srcRow : lastSoftRowBase;
            final boolean wantRowGrays = same || countRowAll || countRowSides;
            if (rowBlend >= 1f) {
                encodePureSoftRowFast(softLight, softRow, width, darkPage, same, wantRowGrays,
                        redPage, greenPage, bluePage, pageWeight, halfFloats, dstRow);
                if (!visible) {
                    visible = rowHasVisibleChange(halfFloats, presentedHalf, dstRow, 0, width, minVisibleChange);
                }
                if (same) {
                    firstSameRow = y;
                }
                if (countRowAll) {
                    accumSameCoverAll(same ? sameRowGrays : rowGraysScratch, pageGray, pageWeight, width, bins);
                    coverCount += width;
                } else if (countRowSides) {
                    coverCount += accumSameCoverSides(same ? sameRowGrays : rowGraysScratch, pageGray, pageWeight, width,
                            coverPlayerLeft, coverPlayerRight, bins);
                }
                continue;
            }

            final boolean hiddenRow = hasHidden && isHiddenRow(y, picture);
            final float rowWeight = rowBlend * rowBlend * (3f - 2f * rowBlend);
            encodeMixedRowFast(sharpLight, softLight, srcRow, softRow, width,
                    verticalDistance, rowWeight, sColDist, sColWeight,
                    hiddenRow, hiddenFrom, hiddenTo, darkPage, wantRowGrays,
                    redPage, greenPage, bluePage, pageWeight, halfFloats, dstRow);
            if (!visible) {
                if (hiddenRow) {
                    visible = rowHasVisibleChange(halfFloats, presentedHalf, dstRow, 0, hiddenFrom, minVisibleChange)
                            || rowHasVisibleChange(halfFloats, presentedHalf, dstRow, hiddenTo, width, minVisibleChange);
                } else {
                    visible = rowHasVisibleChange(halfFloats, presentedHalf, dstRow, 0, width, minVisibleChange);
                }
            }
            if (countRowAll) {
                accumMixedRowCoverAll(rowGraysScratch, pageGray, pageWeight, hiddenRow, hiddenFrom, hiddenTo, width, bins);
                coverCount += width;
            } else if (countRowSides) {
                coverCount += accumMixedRowCoverSides(rowGraysScratch, pageGray, pageWeight,
                        hiddenRow, hiddenFrom, hiddenTo, width, coverPlayerLeft, coverPlayerRight, bins);
            }
        }

        if (needCover) {
            if (coverCount == 0) {
                outCover[0] = 0f;
            } else {
                final int target = (darkPageCover ? READABILITY_PERCENTILE : 100 - READABILITY_PERCENTILE) * coverCount / 100;
                int bin = 0;
                for (int seen = bins[0]; seen <= target && bin < BRIGHTNESS_BINS - 1; seen += bins[bin]) bin++;
                final float brightness = (bin + 0.5f) / BRIGHTNESS_BINS;
                outCover[0] = darkPageCover
                        ? Math.max(0f, 1f - DARK_PAGE_MAX_BRIGHTNESS / brightness)
                        : Math.max(0f, 1f - (1f - LIGHT_PAGE_MIN_BRIGHTNESS) / (1f - brightness));
            }
        }
        return visible;
    }

    private static boolean rowHasVisibleChange(short[] halfFloats, short[] presentedHalf,
                                               int dstRow, int xFrom, int xTo, float minVisibleChange) {
        int d = dstRow + xFrom * 4;
        for (int x = xFrom; x < xTo; x++, d += 4) {
            final short h0 = halfFloats[d];
            final short p0 = presentedHalf[d];
            if (h0 != p0 && halfDiff(h0, p0) >= minVisibleChange) return true;
            final short h1 = halfFloats[d + 1];
            final short p1 = presentedHalf[d + 1];
            if (h1 != p1 && halfDiff(h1, p1) >= minVisibleChange) return true;
            final short h2 = halfFloats[d + 2];
            final short p2 = presentedHalf[d + 2];
            if (h2 != p2 && halfDiff(h2, p2) >= minVisibleChange) return true;
        }
        return false;
    }

    private static boolean encodeSameTailBlock(int startY, int height, float pictureBottom, float rows,
                                               float redPage, float greenPage, float bluePage, float pageGray,
                                               int rowLength, int width,
                                               short[] halfFloats, short[] presentedHalf,
                                               boolean visible, float minVisibleChange,
                                               boolean needCover, int coverFirstRow, int coverStartY,
                                               int coverPlayerLeft, int coverPlayerRight, int[] bins) {
        for (int y = startY; y < height; y++) {
            float t = (y + 0.5f - pictureBottom) / rows;
            t = t < 0f ? 0f : (t > 1f ? 1f : t);
            final float pw = t * t * (3f - 2f * t) * BOTTOM_PAGE_COLOR;
            if (needCover) {
                if (y >= coverFirstRow) {
                    accumSameCoverAll(sameRowGrays, pageGray, pw, width, bins);
                } else if (y >= coverStartY) {
                    accumSameCoverSides(sameRowGrays, pageGray, pw, width, coverPlayerLeft, coverPlayerRight, bins);
                }
            }
            final int dstRow = y * width * 4;
            encodeSameRowExactFast(sameRowColors, redPage, greenPage, bluePage, pw, rowLength, halfFloats, dstRow);
            if (!visible) {
                visible = rowHasVisibleChange(halfFloats, presentedHalf, dstRow, 0, width, minVisibleChange);
            }
        }
        return visible;
    }

    private static void encodeSameRowExactFast(float[] sameColors, float redPage, float greenPage, float bluePage,
                                               float pageWeight, int rowLength, short[] halfFloats, int dst) {
        final short[] halfLut = SQRT_HALF_LUT;
        for (int i = 0; i < rowLength; i += 3, dst += 4) {
            final float rOut = sameColors[i] + (redPage - sameColors[i]) * pageWeight;
            final float gOut = sameColors[i + 1] + (greenPage - sameColors[i + 1]) * pageWeight;
            final float bOut = sameColors[i + 2] + (bluePage - sameColors[i + 2]) * pageWeight;
            halfFloats[dst] = halfLut[sqrtLutKey(rOut)];
            halfFloats[dst + 1] = halfLut[sqrtLutKey(gOut)];
            halfFloats[dst + 2] = halfLut[sqrtLutKey(bOut)];
        }
    }

    private static void accumSameCoverAll(float[] grays, float pageGray, float pageWeight, int width, int[] bins) {
        final byte[] sqrtBins = SQRT_BINS;
        for (int x = 0; x < width; x++) {
            final float g = grays[x] + (pageGray - grays[x]) * pageWeight;
            final int scaled = (int) (g * 4096f);
            bins[scaled <= 0 ? 0 : (scaled >= 4096 ? BRIGHTNESS_BINS - 1 : sqrtBins[scaled])]++;
        }
    }

    private static int accumSameCoverSides(float[] grays, float pageGray, float pageWeight, int width,
                                           int playerLeft, int playerRight, int[] bins) {
        final byte[] sqrtBins = SQRT_BINS;
        int added = 0;
        for (int x = 0; x < width; x++) {
            if (x >= playerLeft && x < playerRight) {
                x = playerRight - 1;
                continue;
            }
            final float g = grays[x] + (pageGray - grays[x]) * pageWeight;
            final int scaled = (int) (g * 4096f);
            bins[scaled <= 0 ? 0 : (scaled >= 4096 ? BRIGHTNESS_BINS - 1 : sqrtBins[scaled])]++;
            added++;
        }
        return added;
    }

    private static void accumMixedRowCoverAll(float[] sGrays, float pageGray, float pageWeight,
                                              boolean hiddenRow, int hiddenFrom, int hiddenTo, int width, int[] bins) {
        final byte[] sqrtBins = SQRT_BINS;
        for (int x = 0; x < width; x++) {
            final float g = hiddenRow && x >= hiddenFrom && x < hiddenTo
                    ? sGrays[x]
                    : sGrays[x] + (pageGray - sGrays[x]) * pageWeight;
            final int scaled = (int) (g * 4096f);
            bins[scaled <= 0 ? 0 : (scaled >= 4096 ? BRIGHTNESS_BINS - 1 : sqrtBins[scaled])]++;
        }
    }

    private static int accumMixedRowCoverSides(float[] sGrays, float pageGray, float pageWeight,
                                               boolean hiddenRow, int hiddenFrom, int hiddenTo, int width,
                                               int playerLeft, int playerRight, int[] bins) {
        final byte[] sqrtBins = SQRT_BINS;
        int added = 0;
        for (int x = 0; x < width; x++) {
            if (x >= playerLeft && x < playerRight) {
                x = playerRight - 1;
                continue;
            }
            final float g = hiddenRow && x >= hiddenFrom && x < hiddenTo
                    ? sGrays[x]
                    : sGrays[x] + (pageGray - sGrays[x]) * pageWeight;
            final int scaled = (int) (g * 4096f);
            bins[scaled <= 0 ? 0 : (scaled >= 4096 ? BRIGHTNESS_BINS - 1 : sqrtBins[scaled])]++;
            added++;
        }
        return added;
    }

    private static float halfDiff(short hNew, short hOld) {
        final int a = hNew & 0xFFFF;
        final int b = hOld & 0xFFFF;
        final float va = a == 0 ? 0f : Float.intBitsToFloat((a + HALF_EXPONENT_OFFSET) << HALF_MANTISSA_SHIFT);
        final float vb = b == 0 ? 0f : Float.intBitsToFloat((b + HALF_EXPONENT_OFFSET) << HALF_MANTISSA_SHIFT);
        return Math.abs(va - vb);
    }

    private static void encodePureSoftRowFast(float[] softWork, int softIndex, int width,
                                              boolean darkPage, boolean saveSame, boolean saveGrays,
                                              float redPage, float greenPage, float bluePage, float pageWeight,
                                              short[] halfFloats, int dst) {
        final short[] halfLut = SQRT_HALF_LUT;
        final float[] sameColors = sameRowColors;
        final float[] graysOut = saveSame ? sameRowGrays : rowGraysScratch;
        for (int x = 0; x < width; x++) {
            final float red = softWork[softIndex];
            final float green = softWork[softIndex + 1];
            final float blue = softWork[softIndex + 2];
            final float negQGray = -0.25f * (0.2126f * red + 0.7152f * green + 0.0722f * blue);
            final float tR = red * SATURATION + negQGray;
            final float tG = green * SATURATION + negQGray;
            final float tB = blue * SATURATION + negQGray;
            float sR = tR > 0f ? tR : 0f;
            float sG = tG > 0f ? tG : 0f;
            float sB = tB > 0f ? tB : 0f;
            if (darkPage) {
                float sGray = 0.2126f * sR + 0.7152f * sG + 0.0722f * sB;
                if (sGray > HIGHLIGHT_KNEE) {
                    final float excess = sGray - HIGHLIGHT_KNEE;
                    final float scale = (HIGHLIGHT_KNEE
                            + HIGHLIGHT_HEADROOM * excess / (excess + HIGHLIGHT_HEADROOM)) / sGray;
                    sR *= scale;
                    sG *= scale;
                    sB *= scale;
                    sGray *= scale;
                }
                if (saveGrays) graysOut[x] = sGray;
            } else if (saveGrays) {
                graysOut[x] = 0.2126f * sR + 0.7152f * sG + 0.0722f * sB;
            }
            if (saveSame) {
                final int ci = x * 3;
                sameColors[ci] = sR;
                sameColors[ci + 1] = sG;
                sameColors[ci + 2] = sB;
            }
            final float rOut = sR + (redPage - sR) * pageWeight;
            final float gOut = sG + (greenPage - sG) * pageWeight;
            final float bOut = sB + (bluePage - sB) * pageWeight;
            halfFloats[dst] = halfLut[sqrtLutKey(rOut)];
            halfFloats[dst + 1] = halfLut[sqrtLutKey(gOut)];
            halfFloats[dst + 2] = halfLut[sqrtLutKey(bOut)];
            dst += 4;
            softIndex += 3;
        }
    }

    private static void encodeMixedRowFast(float[] sharpWork, float[] softWork, int src, int softIndex, int width,
                                           float verticalDistance, float rowWeight, float[] sColDist, float[] sColWeight,
                                           boolean hiddenRow, int hiddenFrom, int hiddenTo,
                                           boolean darkPage, boolean saveGrays,
                                           float redPage, float greenPage, float bluePage, float pageWeight,
                                           short[] halfFloats, int dst) {
        final short[] halfLut = SQRT_HALF_LUT;
        final float[] graysOut = rowGraysScratch;
        for (int x = 0; x < width; x++) {
            if (hiddenRow && x == hiddenFrom) {
                for (int hx = hiddenFrom; hx < hiddenTo; hx++) {
                    final float hr = sharpWork[src] > 0f ? sharpWork[src] : 0f;
                    final float hg = sharpWork[src + 1] > 0f ? sharpWork[src + 1] : 0f;
                    final float hb = sharpWork[src + 2] > 0f ? sharpWork[src + 2] : 0f;
                    halfFloats[dst] = halfLut[sqrtLutKey(hr)];
                    halfFloats[dst + 1] = halfLut[sqrtLutKey(hg)];
                    halfFloats[dst + 2] = halfLut[sqrtLutKey(hb)];
                    if (saveGrays) graysOut[hx] = 0.2126f * hr + 0.7152f * hg + 0.0722f * hb;
                    src += 3;
                    dst += 4;
                    softIndex += 3;
                }
                x = hiddenTo - 1;
                continue;
            }
            final float softWeight = verticalDistance >= sColDist[x] ? rowWeight : sColWeight[x];
            final float lR = sharpWork[src];
            final float lG = sharpWork[src + 1];
            final float lB = sharpWork[src + 2];
            final float red = lR + (softWork[softIndex] - lR) * softWeight;
            final float green = lG + (softWork[softIndex + 1] - lG) * softWeight;
            final float blue = lB + (softWork[softIndex + 2] - lB) * softWeight;
            final float negQGray = -0.25f * (0.2126f * red + 0.7152f * green + 0.0722f * blue);
            final float tR = red * SATURATION + negQGray;
            final float tG = green * SATURATION + negQGray;
            final float tB = blue * SATURATION + negQGray;
            float sR = tR > 0f ? tR : 0f;
            float sG = tG > 0f ? tG : 0f;
            float sB = tB > 0f ? tB : 0f;
            if (darkPage) {
                float sGray = 0.2126f * sR + 0.7152f * sG + 0.0722f * sB;
                if (sGray > HIGHLIGHT_KNEE) {
                    final float excess = sGray - HIGHLIGHT_KNEE;
                    final float scale = (HIGHLIGHT_KNEE
                            + HIGHLIGHT_HEADROOM * excess / (excess + HIGHLIGHT_HEADROOM)) / sGray;
                    sR *= scale;
                    sG *= scale;
                    sB *= scale;
                    sGray *= scale;
                }
                if (saveGrays) graysOut[x] = sGray;
            } else if (saveGrays) {
                graysOut[x] = 0.2126f * sR + 0.7152f * sG + 0.0722f * sB;
            }
            final float rOut = sR + (redPage - sR) * pageWeight;
            final float gOut = sG + (greenPage - sG) * pageWeight;
            final float bOut = sB + (bluePage - sB) * pageWeight;
            halfFloats[dst] = halfLut[sqrtLutKey(rOut)];
            halfFloats[dst + 1] = halfLut[sqrtLutKey(gOut)];
            halfFloats[dst + 2] = halfLut[sqrtLutKey(bOut)];
            src += 3;
            dst += 4;
            softIndex += 3;
        }
    }

    private static void combineBasisRow(float[] nearBasis, float[] farBasis, int nBase, int fBase, int rowLength,
                                        float nearRowWeight, float farRowWeight, float rowSoftness,
                                        float[] out, int outBase) {
        if (rowSoftness <= 0f) {
            for (int c = 0; c < rowLength; c++) {
                final float n0 = nearBasis[nBase + c];
                out[outBase + c] = n0 + (nearBasis[nBase + rowLength + c] - n0) * nearRowWeight;
            }
        } else if (rowSoftness >= 1f) {
            for (int c = 0; c < rowLength; c++) {
                final float f0 = farBasis[fBase + c];
                out[outBase + c] = f0 + (farBasis[fBase + rowLength + c] - f0) * farRowWeight;
            }
        } else {
            final float keepNear = 1f - rowSoftness;
            final float a0 = keepNear * (1f - nearRowWeight);
            final float a1 = keepNear * nearRowWeight;
            final float b0 = rowSoftness * (1f - farRowWeight);
            final float b1 = rowSoftness * farRowWeight;
            for (int c = 0; c < rowLength; c++) {
                out[outBase + c] = a0 * nearBasis[nBase + c]
                        + a1 * nearBasis[nBase + rowLength + c]
                        + b0 * farBasis[fBase + c]
                        + b1 * farBasis[fBase + rowLength + c];
            }
        }
    }

    private static void renderRows(float[] nearR, int nearHeight, float[] farR, int farHeight,
                                   int[] video, float videoHeight, float farDistance, float cellHeight,
                                   float[] columnDistance, float[] columnSoftness,
                                   float[] out, int outWidth, int rowCount) {
        final int rowLength = outWidth * 3;
        boolean sameRow = false;
        int index = 0;
        for (int row = 0; row < rowCount; row++) {
            final float y = (row + 0.5f) * cellHeight;
            final float v = clamp((y - video[1]) / videoHeight);
            final float verticalDistance = Math.max(Math.max(video[1] - y, y - video[3]), 0f);
            final boolean same = v >= 1f && verticalDistance >= farDistance;
            if (same && sameRow) {
                System.arraycopy(out, index - rowLength, out, index, rowLength);
                index += rowLength;
                continue;
            }
            sameRow = same;
            final float nearY = v * (nearHeight - 1);
            final int nearTop = Math.min((int) nearY, nearHeight - 2);
            final float nearRowWeight = nearY - nearTop;
            final float farY = v * (farHeight - 1);
            final int farTop = Math.min((int) farY, farHeight - 2);
            final float farRowWeight = farY - farTop;

            final float rowSoftness = clamp(verticalDistance / farDistance);
            int nearIndex = nearTop * rowLength;
            int farIndex = farTop * rowLength;
            for (int column = 0; column < outWidth; column++) {
                final float softness = verticalDistance >= columnDistance[column] ? rowSoftness : columnSoftness[column];
                if (softness <= 0f) {
                    final float nr0 = nearR[nearIndex];
                    final float nr1 = nearR[nearIndex + 1];
                    final float nr2 = nearR[nearIndex + 2];
                    out[index] = nr0 + (nearR[nearIndex + rowLength] - nr0) * nearRowWeight;
                    out[index + 1] = nr1 + (nearR[nearIndex + rowLength + 1] - nr1) * nearRowWeight;
                    out[index + 2] = nr2 + (nearR[nearIndex + rowLength + 2] - nr2) * nearRowWeight;
                } else if (softness >= 1f) {
                    final float fr0 = farR[farIndex];
                    final float fr1 = farR[farIndex + 1];
                    final float fr2 = farR[farIndex + 2];
                    out[index] = fr0 + (farR[farIndex + rowLength] - fr0) * farRowWeight;
                    out[index + 1] = fr1 + (farR[farIndex + rowLength + 1] - fr1) * farRowWeight;
                    out[index + 2] = fr2 + (farR[farIndex + rowLength + 2] - fr2) * farRowWeight;
                } else {
                    final float nr0 = nearR[nearIndex];
                    final float v0 = nr0 + (nearR[nearIndex + rowLength] - nr0) * nearRowWeight;
                    final float fr0 = farR[farIndex];
                    out[index] = v0 + (fr0 + (farR[farIndex + rowLength] - fr0) * farRowWeight - v0) * softness;
                    final float nr1 = nearR[nearIndex + 1];
                    final float v1 = nr1 + (nearR[nearIndex + rowLength + 1] - nr1) * nearRowWeight;
                    final float fr1 = farR[farIndex + 1];
                    out[index + 1] = v1 + (fr1 + (farR[farIndex + rowLength + 1] - fr1) * farRowWeight - v1) * softness;
                    final float nr2 = nearR[nearIndex + 2];
                    final float v2 = nr2 + (nearR[nearIndex + rowLength + 2] - nr2) * nearRowWeight;
                    final float fr2 = farR[farIndex + 2];
                    out[index + 2] = v2 + (fr2 + (farR[farIndex + rowLength + 2] - fr2) * farRowWeight - v2) * softness;
                }
                index += 3;
                nearIndex += 3;
                farIndex += 3;
            }
        }
    }

    /**
     * Writes the cells as half floats. Alpha is left alone: {@link #fillAlpha} sets it once.
     */
    static void toHalfFloats(float[] encoded, short[] halfFloats) {
        for (int source = 0, target = 0; source < encoded.length; source += 3, target += 4) {
            halfFloats[target] = encodeHalf(encoded[source]);
            halfFloats[target + 1] = encodeHalf(encoded[source + 1]);
            halfFloats[target + 2] = encodeHalf(encoded[source + 2]);
        }
    }

    static void fillAlpha(short[] halfFloats) {
        for (int i = 3; i < halfFloats.length; i += 4) halfFloats[i] = HALF_ONE;
    }

    /**
     * @param value From 0 to 1.
     */
    static short encodeHalf(float value) {
        final int bits = Float.floatToRawIntBits(value);
        if (bits < SMALLEST_NORMAL_HALF_BITS) return 0;
        return (short) (((bits + HALF_ROUNDING) >> HALF_MANTISSA_SHIFT) - HALF_EXPONENT_OFFSET);
    }

    /**
     * How much of the page color has to cover the light so that the text of the page stays
     * readable. It is zero unless the light is too bright for white text on a dark page,
     * or too dark for black text on a light page.
     *
     * @param firstRow    The first row of {@code light} that is below the picture.
     * @param playerTop   The first row of the player. From there on the page is next to the
     *                    player too, where it has a second column, as on a tablet.
     * @param playerLeft  The first column of the player.
     * @param playerRight The first column after the player.
     * @return The opacity of the cover, from 0 to 1.
     */
    static float readabilityCover(float[] light, int width, int height, int firstRow,
                                  int playerTop, int playerLeft, int playerRight, boolean darkPage) {
        final int[] bins = readabilityBins;
        Arrays.fill(bins, 0);
        int count = 0;
        final byte[] sqrtBins = SQRT_BINS;
        final int startY = Math.max(0, Math.min(playerTop, firstRow));
        for (int y = startY; y < height; y++) {
            final int rowBase = y * width;
            if (y < firstRow) {
                for (int x = 0; x < width; x++) {
                    if (x >= playerLeft && x < playerRight) {
                        x = playerRight - 1;
                        continue;
                    }
                    final int off = (rowBase + x) * 3;
                    final float gray = 0.2126f * light[off] + 0.7152f * light[off + 1] + 0.0722f * light[off + 2];
                    final int scaled = (int) (gray * 4096f);
                    bins[scaled <= 0 ? 0 : (scaled >= 4096 ? BRIGHTNESS_BINS - 1 : sqrtBins[scaled])]++;
                    count++;
                }
            } else {
                int off = rowBase * 3;
                final int rowEnd = off + width * 3;
                for (; off < rowEnd; off += 3) {
                    final float gray = 0.2126f * light[off] + 0.7152f * light[off + 1] + 0.0722f * light[off + 2];
                    final int scaled = (int) (gray * 4096f);
                    bins[scaled <= 0 ? 0 : (scaled >= 4096 ? BRIGHTNESS_BINS - 1 : sqrtBins[scaled])]++;
                }
                count += width;
            }
        }
        if (count == 0) return 0f;

        final int target = (darkPage ? READABILITY_PERCENTILE : 100 - READABILITY_PERCENTILE) * count / 100;
        int bin = 0;
        for (int seen = bins[0]; seen <= target && bin < BRIGHTNESS_BINS - 1; seen += bins[bin]) bin++;
        final float brightness = (bin + 0.5f) / BRIGHTNESS_BINS;

        return darkPage
                ? Math.max(0f, 1f - DARK_PAGE_MAX_BRIGHTNESS / brightness)
                : Math.max(0f, 1f - (1f - LIGHT_PAGE_MIN_BRIGHTNESS) / (1f - brightness));
    }

    /**
     * The cover that keeps the text readable under a weaker light. A weaker light is closer to
     * the page color already, so it needs less of the cover, and none if the text is readable
     * without it.
     *
     * @param cover    The cover of the full light, from {@link #readabilityCover}.
     * @param strength The share of the light that is shown, above 0 and up to 1.
     * @return The opacity of the cover, from 0 to 1.
     */
    static float coverAtStrength(float cover, float strength) {
        return Math.max(0f, 1f - (1f - cover) / strength);
    }

    private static float clamp(float value) {
        return Math.max(0f, Math.min(1f, value));
    }

    static int luma(int color) {
        return (((color >> 16) & 0xFF) * 299 + ((color >> 8) & 0xFF) * 587
                + (color & 0xFF) * 114) / 1000;
    }

    private static int chroma(int red, int green, int blue) {
        return Math.max(red, Math.max(green, blue)) - Math.min(red, Math.min(green, blue));
    }

    /**
     * What a background color becomes on the see-through watch page. The page color turns
     * transparent, a slightly raised surface such as a card turns into a translucent veil,
     * and everything else keeps its color.
     * <p>
     * The app draws much of the page with its own colors, which a theme replaces only after
     * they were given here. The page can also have the color of a theme, and then a color of
     * the same hue, lighter or darker, is the page or a surface on it.
     *
     * @param appPageColor The page color of the app itself in the theme it shows, which a
     *                     theme color can replace with a color of any brightness.
     */
    static int seeThroughColor(int color, int pageColor, int appPageColor) {
        final int onAppPage = seeThroughColorOn(color, appPageColor);
        return onAppPage != color || pageColor == appPageColor ? onAppPage : seeThroughColorOn(color, pageColor);
    }

    private static int seeThroughColorOn(int color, int pageColor) {
        if ((color >>> 24) < MIN_OPAQUE_ALPHA) return color;

        final int red = (color >> 16) & 0xFF;
        final int green = (color >> 8) & 0xFF;
        final int blue = color & 0xFF;
        final int difference = luma(color) - luma(pageColor);
        final boolean darkPage = luma(pageColor) < 128;
        // Pure black on a dark page and pure white on a light page are page too.
        if (chroma(red, green, blue) <= MAX_NEUTRAL_CHROMA && darkPage == (difference < 0)) return 0;
        if (chroma(red - ((pageColor >> 16) & 0xFF), green - ((pageColor >> 8) & 0xFF),
                blue - (pageColor & 0xFF)) > MAX_NEUTRAL_CHROMA) return color;

        if (Math.abs(difference) <= PAGE_LUMA_TOLERANCE || darkPage == (difference < 0)) return 0;
        if (Math.abs(difference) > MAX_RAISED_LUMA_DIFFERENCE) return color;

        final int alpha = Math.min(MAX_RAISED_ALPHA, Math.abs(difference) * 2 + 8);
        return alpha << 24 | (darkPage ? 0xFFFFFF : 0x000000);
    }
}
