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
    private static float[] renderColumnDistance = new float[0];
    private static float[] renderColumnSoftness = new float[0];
    private static int[] renderNearLeft = new int[0];
    private static float[] renderNearWeight = new float[0];
    private static int[] renderFarLeft = new int[0];
    private static float[] renderFarWeight = new float[0];
    private static float[] blurColumnSums = new float[0];
    private static float[] softColumnDistance = new float[0];
    private static float[] softColumnWeight = new float[0];
    private static float[] sameRowColors = new float[0];
    /** Exact 64-bin sqrt(gray) lookup: floor(sqrt(g)*64) == floor(sqrt(floor(g*4096))). */
    private static final byte[] SQRT_BINS = new byte[4096];
    /** Float-bit sqrt lookup for x in [2^-20, 1.0] keyed by (floatToRawIntBits(x) >>> 15) - 0x6D00. */
    private static final int SQRT_LUT_BASE = 0x6D00;
    private static final int SQRT_LUT_SIZE = 0x7F00 - SQRT_LUT_BASE;
    private static final float[] SQRT_LUT = new float[SQRT_LUT_SIZE + 1];
    /** Direct half-float sqrt lookup paired with {@link #SQRT_LUT} for fused encode + half-float output. */
    private static final short[] SQRT_HALF_LUT = new short[SQRT_LUT_SIZE + 1];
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
    private static int[] referenceChannel = new int[0];
    private static int[] pictureChannel = new int[0];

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
        for (int i = 0; i < SQRT_LUT_SIZE; i++) {
            final float sample = Float.intBitsToFloat((SQRT_LUT_BASE + i) << 15);
            final float root = (float) Math.sqrt(sample);
            SQRT_LUT[i] = root;
            SQRT_HALF_LUT[i] = encodeHalf(root);
        }
        SQRT_LUT[SQRT_LUT_SIZE] = 1f;
        SQRT_HALF_LUT[SQRT_LUT_SIZE] = HALF_ONE;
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
        // Fast path for exact 2x2 area average (standard 96x54 -> 48x27 readback without black bars).
        if (regionWidth == targetWidth * 2 && regionHeight == targetHeight * 2) {
            int dst = 0;
            for (int y = 0; y < targetHeight; y++) {
                final int row0 = (regionTop + y * 2) * sourceWidth + regionLeft;
                final int row1 = row0 + sourceWidth;
                for (int x = 0; x < targetWidth; x++) {
                    final int off = x * 2;
                    final int c00 = source[row0 + off];
                    final int c01 = source[row0 + off + 1];
                    final int c10 = source[row1 + off];
                    final int c11 = source[row1 + off + 1];
                    final int red = (((c00 >> 16) & 0xFF) + ((c01 >> 16) & 0xFF)
                            + ((c10 >> 16) & 0xFF) + ((c11 >> 16) & 0xFF)) >> 2;
                    final int green = (((c00 >> 8) & 0xFF) + ((c01 >> 8) & 0xFF)
                            + ((c10 >> 8) & 0xFF) + ((c11 >> 8) & 0xFF)) >> 2;
                    final int blue = ((c00 & 0xFF) + (c01 & 0xFF) + (c10 & 0xFF) + (c11 & 0xFF)) >> 2;
                    target[dst++] = 0xFF000000 | red << 16 | green << 8 | blue;
                }
            }
            return;
        }
        for (int y = 0; y < targetHeight; y++) {
            final int top = regionTop + y * regionHeight / targetHeight;
            final int bottom = Math.max(top + 1, regionTop + (y + 1) * regionHeight / targetHeight);
            for (int x = 0; x < targetWidth; x++) {
                final int left = regionLeft + x * regionWidth / targetWidth;
                final int right = Math.max(left + 1, regionLeft + (x + 1) * regionWidth / targetWidth);
                int red = 0;
                int green = 0;
                int blue = 0;
                for (int row = top; row < bottom; row++) {
                    final int rowBase = row * sourceWidth;
                    for (int column = left; column < right; column++) {
                        final int color = source[rowBase + column];
                        red += (color >> 16) & 0xFF;
                        green += (color >> 8) & 0xFF;
                        blue += color & 0xFF;
                    }
                }
                final int count = (bottom - top) * (right - left);
                target[y * targetWidth + x] = 0xFF000000 | (red / count) << 16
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
        float convertedSum = 0f;
        for (int i = 0; i < length; i++) {
            final int a = reference[i];
            final int b = picture[i];
            final int red = (a >> 16) & 0xFF;
            final int green = (a >> 8) & 0xFF;
            final int blue = a & 0xFF;
            referenceSum += red + green + blue;
            convertedSum += CONVERTED[red] + CONVERTED[green] + CONVERTED[blue];
            pictureSum += ((b >> 16) & 0xFF) + ((b >> 8) & 0xFF) + (b & 0xFF);
        }
        final float expected = (convertedSum - referenceSum) / (3f * length);
        final float change = (pictureSum - referenceSum) / (3f * length);
        // Almost every capture stops here, so the sorting below is rare.
        if (expected < 1f || change < MIN_CONVERSION_SHARE * expected || change > MAX_CONVERSION_SHARE * expected) {
            return false;
        }

        if (referenceChannel.length != length) {
            referenceChannel = new int[length];
            pictureChannel = new int[length];
        }
        float difference = 0f;
        float residual = 0f;
        for (int shift = 16; shift >= 0; shift -= 8) {
            for (int i = 0; i < length; i++) {
                referenceChannel[i] = (reference[i] >> shift) & 0xFF;
                pictureChannel[i] = (picture[i] >> shift) & 0xFF;
            }
            Arrays.sort(referenceChannel);
            Arrays.sort(pictureChannel);
            for (int i = 0; i < length; i++) {
                difference += Math.abs(pictureChannel[i] - referenceChannel[i]);
                residual += Math.abs(pictureChannel[i] - CONVERTED[referenceChannel[i]]);
            }
        }
        residual /= 3f * length;
        difference /= 3f * length;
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
        for (int i = 0; i < target.length; i++) {
            final int color = target[i];
            final float red = (color >> 16) & 0xFF;
            final float green = (color >> 8) & 0xFF;
            final float blue = color & 0xFF;
            current[i * 3] = red + (current[i * 3] - red) * keep;
            current[i * 3 + 1] = green + (current[i * 3 + 1] - green) * keep;
            current[i * 3 + 2] = blue + (current[i * 3 + 2] - blue) * keep;
            colors[i] = 0xFF000000 | Math.round(current[i * 3]) << 16 | Math.round(current[i * 3 + 1]) << 8
                    | Math.round(current[i * 3 + 2]);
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
        // Only the soft light is used this far below the picture.
        final int sharpRows = Math.min(height, (int) Math.ceil(picture[3] + softDistance) + BLUR_PASSES * sharpRadius + 1);
        // Every row is the same from farDistance below the picture on.
        final int uniformFrom = Math.min(height, (int) Math.ceil(picture[3]
                + (picture[3] - picture[1]) * mix(1f, BLURRED_FAR_DISTANCE, blur)) + 1);

        // Copy only the rows blur(soft) reads; rows past uniformFrom are identical to uniformFrom.
        System.arraycopy(light, 0, soft, 0, Math.min(light.length, (uniformFrom + 1) * width * 3));
        blur(light, scratch, width, sharpRows, sharpRadius, sharpRows);
        blur(soft, scratch, width, height, softRadius, uniformFrom);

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
        // From here on the rows of the light and the rows of the soft light are all the same.
        final int sameFrom = Math.max(sharpRows, uniformFrom + BLUR_PASSES * softRadius);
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
            if (rowBlend >= 1f) {
                // Pure soft row: softWeight == 1 for every column, no need to read sharp light.
                for (int x = 0; x < width; x++) {
                    final float red = soft[index];
                    final float green = soft[index + 1];
                    final float blue = soft[index + 2];
                    final float gray = 0.2126f * red + 0.7152f * green + 0.0722f * blue;
                    float saturatedRed = Math.max(0f, gray + (red - gray) * SATURATION);
                    float saturatedGreen = Math.max(0f, gray + (green - gray) * SATURATION);
                    float saturatedBlue = Math.max(0f, gray + (blue - gray) * SATURATION);
                    if (darkPage) {
                        final float luma = 0.2126f * saturatedRed + 0.7152f * saturatedGreen + 0.0722f * saturatedBlue;
                        if (luma > HIGHLIGHT_KNEE) {
                            final float excess = luma - HIGHLIGHT_KNEE;
                            final float compressed = HIGHLIGHT_KNEE
                                    + HIGHLIGHT_HEADROOM * excess / (excess + HIGHLIGHT_HEADROOM);
                            final float scale = compressed / luma;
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
                }
                continue;
            }
            for (int x = 0; x < width; x++) {
                if (hiddenRow && x == hiddenFrom) {
                    index += (hiddenTo - hiddenFrom) * 3;
                    x = hiddenTo - 1;
                    continue;
                }
                final float softWeight = verticalDistance >= softColumnDistance[x] ? rowWeight : softColumnWeight[x];
                final float red = light[index] + (soft[index] - light[index]) * softWeight;
                final float green = light[index + 1] + (soft[index + 1] - light[index + 1]) * softWeight;
                final float blue = light[index + 2] + (soft[index + 2] - light[index + 2]) * softWeight;
                final float gray = 0.2126f * red + 0.7152f * green + 0.0722f * blue;
                float saturatedRed = Math.max(0f, gray + (red - gray) * SATURATION);
                float saturatedGreen = Math.max(0f, gray + (green - gray) * SATURATION);
                float saturatedBlue = Math.max(0f, gray + (blue - gray) * SATURATION);
                if (darkPage) {
                    final float luma = 0.2126f * saturatedRed + 0.7152f * saturatedGreen + 0.0722f * saturatedBlue;
                    if (luma > HIGHLIGHT_KNEE) {
                        final float excess = luma - HIGHLIGHT_KNEE;
                        final float compressed = HIGHLIGHT_KNEE
                                + HIGHLIGHT_HEADROOM * excess / (excess + HIGHLIGHT_HEADROOM);
                        final float scale = compressed / luma;
                        saturatedRed *= scale;
                        saturatedGreen *= scale;
                        saturatedBlue *= scale;
                    }
                }
                light[index] = saturatedRed + (redPage - saturatedRed) * pageWeight;
                light[index + 1] = saturatedGreen + (greenPage - saturatedGreen) * pageWeight;
                light[index + 2] = saturatedBlue + (bluePage - saturatedBlue) * pageWeight;
                index += 3;
            }
        }
    }

    /**
     * Exact 3-pass separable box blur. Defers all normalization multiplications to a single scale
     * on the final vertical pass (5/6 fewer float multiplications with < 1e-6 precision impact).
     */
    private static void blur(float[] pixels, float[] scratch, int width, int height, int radius, int uniformFrom) {
        final double w = 2 * radius + 1;
        final float finalScale = (float) (1.0 / (w * w * w * w * w * w));
        int uniform = uniformFrom;
        int outputRows = height;
        for (int pass = 0; pass < BLUR_PASSES; pass++) {
            final int validRows = Math.min(height, uniform + 1);
            boxBlurHorizontalUnscaled(pixels, scratch, width, radius, validRows);
            uniform += radius;
            outputRows = Math.min(height, uniform + 1);
            if (pass == BLUR_PASSES - 1) {
                boxBlurVerticalScaled(scratch, pixels, width, height, validRows, radius, outputRows, finalScale);
            } else {
                boxBlurVerticalUnscaled(scratch, pixels, width, height, validRows, radius, outputRows);
            }
        }
        copyLastRow(pixels, width, height, outputRows);
    }

    private static void boxBlurVerticalUnscaled(float[] in, float[] out, int width, int height, int validRows,
                                                int radius, int outputRows) {
        final int rowLength = width * 3;
        if (blurColumnSums.length != rowLength) {
            blurColumnSums = new float[rowLength];
        }
        final float[] sums = blurColumnSums;
        Arrays.fill(sums, 0f);
        final int lastValid = validRows - 1;
        for (int i = -radius; i <= radius; i++) {
            final int clamped = Math.max(0, Math.min(lastValid, i));
            final int src = clamped * rowLength;
            for (int c = 0; c < rowLength; c++) {
                sums[c] += in[src + c];
            }
        }
        for (int row = 0; row < outputRows; row++) {
            final int outOff = row * rowLength;
            final int enterRow = Math.min(lastValid, Math.min(height - 1, row + radius + 1));
            final int leaveRow = Math.min(lastValid, row > radius ? row - radius : 0);
            final int enterOff = enterRow * rowLength;
            final int leaveOff = leaveRow * rowLength;
            if (enterOff == leaveOff) {
                System.arraycopy(sums, 0, out, outOff, rowLength);
            } else {
                int c = 0;
                final int limit = rowLength - 3;
                for (; c < limit; c += 4) {
                    final float s0 = sums[c];
                    final float s1 = sums[c + 1];
                    final float s2 = sums[c + 2];
                    final float s3 = sums[c + 3];
                    out[outOff + c] = s0;
                    out[outOff + c + 1] = s1;
                    out[outOff + c + 2] = s2;
                    out[outOff + c + 3] = s3;
                    sums[c] = s0 + (in[enterOff + c] - in[leaveOff + c]);
                    sums[c + 1] = s1 + (in[enterOff + c + 1] - in[leaveOff + c + 1]);
                    sums[c + 2] = s2 + (in[enterOff + c + 2] - in[leaveOff + c + 2]);
                    sums[c + 3] = s3 + (in[enterOff + c + 3] - in[leaveOff + c + 3]);
                }
                for (; c < rowLength; c++) {
                    final float s = sums[c];
                    out[outOff + c] = s;
                    sums[c] = s + (in[enterOff + c] - in[leaveOff + c]);
                }
            }
        }
    }

    private static void copyLastRow(float[] pixels, int width, int height, int outputRows) {
        final int rowLength = width * 3;
        final int source = (outputRows - 1) * rowLength;
        for (int row = outputRows; row < height; row++) {
            System.arraycopy(pixels, source, pixels, row * rowLength, rowLength);
        }
    }

    /**
     * Horizontal box blur without per-pixel scaling (caller folds scale into vertical pass).
     */
    private static void boxBlurHorizontalUnscaled(float[] in, float[] out, int width, int radius, int outputRows) {
        final int rowLength = width * 3;
        final int radiusStride = radius * 3;
        final int lastOffset = (width - 1) * 3;
        final boolean wide = width > 2 * radius + 1;
        for (int row = 0; row < outputRows; row++) {
            final int base = row * rowLength;
            float red = 0f;
            float green = 0f;
            float blue = 0f;
            for (int i = -radius; i <= radius; i++) {
                final int pos = base + Math.max(0, Math.min(width - 1, i)) * 3;
                red += in[pos];
                green += in[pos + 1];
                blue += in[pos + 2];
            }
            if (!wide) {
                for (int x = 0; x < width; x++) {
                    final int pos = base + x * 3;
                    out[pos] = red;
                    out[pos + 1] = green;
                    out[pos + 2] = blue;
                    final int enter = base + (x + radius + 1 < width ? x + radius + 1 : width - 1) * 3;
                    final int leave = base + (x > radius ? x - radius : 0) * 3;
                    red += in[enter] - in[leave];
                    green += in[enter + 1] - in[leave + 1];
                    blue += in[enter + 2] - in[leave + 2];
                }
                continue;
            }
            int pos = base;
            int enter = base + radiusStride + 3;
            final float leftR = in[base];
            final float leftG = in[base + 1];
            final float leftB = in[base + 2];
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
            int leave = base + 3;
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
            final int rightBase = base + lastOffset;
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
    }

    /**
     * Vertical box blur running row-by-row over contiguous memory with combined scale factor.
     */
    private static void boxBlurVerticalScaled(float[] in, float[] out, int width, int height, int validRows,
                                              int radius, int outputRows, float scale) {
        final int rowLength = width * 3;
        if (blurColumnSums.length != rowLength) {
            blurColumnSums = new float[rowLength];
        }
        final float[] sums = blurColumnSums;
        Arrays.fill(sums, 0f);
        final int lastValid = validRows - 1;
        for (int i = -radius; i <= radius; i++) {
            final int clamped = Math.max(0, Math.min(lastValid, i));
            final int src = clamped * rowLength;
            for (int c = 0; c < rowLength; c++) {
                sums[c] += in[src + c];
            }
        }
        for (int row = 0; row < outputRows; row++) {
            final int outOff = row * rowLength;
            final int enterRow = Math.min(lastValid, Math.min(height - 1, row + radius + 1));
            final int leaveRow = Math.min(lastValid, row > radius ? row - radius : 0);
            final int enterOff = enterRow * rowLength;
            final int leaveOff = leaveRow * rowLength;
            if (enterOff == leaveOff) {
                for (int c = 0; c < rowLength; c++) {
                    out[outOff + c] = sums[c] * scale;
                }
            } else {
                int c = 0;
                final int limit = rowLength - 3;
                for (; c < limit; c += 4) {
                    final float s0 = sums[c];
                    final float s1 = sums[c + 1];
                    final float s2 = sums[c + 2];
                    final float s3 = sums[c + 3];
                    out[outOff + c] = s0 * scale;
                    out[outOff + c + 1] = s1 * scale;
                    out[outOff + c + 2] = s2 * scale;
                    out[outOff + c + 3] = s3 * scale;
                    sums[c] = s0 + (in[enterOff + c] - in[leaveOff + c]);
                    sums[c + 1] = s1 + (in[enterOff + c + 1] - in[leaveOff + c + 1]);
                    sums[c + 2] = s2 + (in[enterOff + c + 2] - in[leaveOff + c + 2]);
                    sums[c + 3] = s3 + (in[enterOff + c + 3] - in[leaveOff + c + 3]);
                }
                for (; c < rowLength; c++) {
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
                for (int i = rowStart; i < hidStart; i++) {
                    final int key = ((Float.floatToRawIntBits(light[i]) + (1 << 14)) >>> 15) - SQRT_LUT_BASE;
                    final float v = key <= 0 ? 0f : (key >= SQRT_LUT_SIZE ? 1f : lut[key]);
                    encoded[i] = v;
                    final float d = Math.abs(v - presented[i]);
                    if (d > largestChange) largestChange = d;
                }
                for (int i = hidStart; i < hidEnd; i++) {
                    final int key = ((Float.floatToRawIntBits(light[i]) + (1 << 14)) >>> 15) - SQRT_LUT_BASE;
                    encoded[i] = key <= 0 ? 0f : (key >= SQRT_LUT_SIZE ? 1f : lut[key]);
                }
                for (int i = hidEnd; i < rowEnd; i++) {
                    final int key = ((Float.floatToRawIntBits(light[i]) + (1 << 14)) >>> 15) - SQRT_LUT_BASE;
                    final float v = key <= 0 ? 0f : (key >= SQRT_LUT_SIZE ? 1f : lut[key]);
                    encoded[i] = v;
                    final float d = Math.abs(v - presented[i]);
                    if (d > largestChange) largestChange = d;
                }
            } else {
                final int rowEnd = rowStart + rowLength;
                for (int i = rowStart; i < rowEnd; i++) {
                    final int key = ((Float.floatToRawIntBits(light[i]) + (1 << 14)) >>> 15) - SQRT_LUT_BASE;
                    final float v = key <= 0 ? 0f : (key >= SQRT_LUT_SIZE ? 1f : lut[key]);
                    encoded[i] = v;
                    final float d = Math.abs(v - presented[i]);
                    if (d > largestChange) largestChange = d;
                }
            }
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
        int src = 0;
        int dst = 0;
        for (int y = 0; y < height; y++) {
            final boolean hiddenRow = hasHidden && isHiddenRow(y, picture);
            for (int x = 0; x < width; x++) {
                final int k0 = ((Float.floatToRawIntBits(light[src]) + (1 << 14)) >>> 15) - SQRT_LUT_BASE;
                final int k1 = ((Float.floatToRawIntBits(light[src + 1]) + (1 << 14)) >>> 15) - SQRT_LUT_BASE;
                final int k2 = ((Float.floatToRawIntBits(light[src + 2]) + (1 << 14)) >>> 15) - SQRT_LUT_BASE;
                final float v0 = k0 <= 0 ? 0f : (k0 >= SQRT_LUT_SIZE ? 1f : lut[k0]);
                final float v1 = k1 <= 0 ? 0f : (k1 >= SQRT_LUT_SIZE ? 1f : lut[k1]);
                final float v2 = k2 <= 0 ? 0f : (k2 >= SQRT_LUT_SIZE ? 1f : lut[k2]);
                encoded[src] = v0;
                encoded[src + 1] = v1;
                encoded[src + 2] = v2;
                halfFloats[dst] = k0 <= 0 ? 0 : (k0 >= SQRT_LUT_SIZE ? HALF_ONE : halfLut[k0]);
                halfFloats[dst + 1] = k1 <= 0 ? 0 : (k1 >= SQRT_LUT_SIZE ? HALF_ONE : halfLut[k1]);
                halfFloats[dst + 2] = k2 <= 0 ? 0 : (k2 >= SQRT_LUT_SIZE ? HALF_ONE : halfLut[k2]);
                if (!hiddenRow || x < hiddenFrom || x >= hiddenTo) {
                    final float d0 = Math.abs(v0 - presented[src]);
                    if (d0 > largestChange) largestChange = d0;
                    final float d1 = Math.abs(v1 - presented[src + 1]);
                    if (d1 > largestChange) largestChange = d1;
                    final float d2 = Math.abs(v2 - presented[src + 2]);
                    if (d2 > largestChange) largestChange = d2;
                }
                src += 3;
                dst += 4;
            }
        }
        return largestChange;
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
        int[] bins = new int[BRIGHTNESS_BINS];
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
