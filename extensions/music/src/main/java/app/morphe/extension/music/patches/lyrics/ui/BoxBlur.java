/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4208
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

/**
 * Separable box blur of opaque ARGB pixels. Three passes approximate a gaussian blur.
 * Meant for tiny buffers, where it is cheaper than any GPU blur available on the minimum SDK.
 */
final class BoxBlur {

    private static final int PASSES = 3;

    private BoxBlur() {
    }

    /**
     * @param temp Scratch buffer of the same size as {@code src}.
     * @param dst  Can be the same array as {@code src}.
     */
    static void blur(int[] src, int[] temp, int[] dst, int width, int height,
                     int radiusX, int radiusY) {
        int[] input = src;
        for (int pass = 0; pass < PASSES; pass++) {
            blurLines(input, temp, height, width, width, 1, radiusX);
            blurLines(temp, dst, width, 1, height, width, radiusY);
            input = dst;
        }
    }

    /**
     * Blurs every line of the pixels, which are the rows or the columns of the image.
     *
     * @param lineStride  Distance between the first pixels of two lines.
     * @param length      Number of pixels of a line.
     * @param pixelStride Distance between two pixels of a line.
     */
    private static void blurLines(int[] src, int[] dst, int lineCount, int lineStride,
                                  int length, int pixelStride, int radius) {
        final int div = 2 * radius + 1;
        for (int line = 0; line < lineCount; line++) {
            final int start = line * lineStride;
            final int first = src[start];
            int rSum = ((first >> 16) & 0xFF) * (radius + 1);
            int gSum = ((first >> 8) & 0xFF) * (radius + 1);
            int bSum = (first & 0xFF) * (radius + 1);

            for (int i = 1; i <= radius; i++) {
                final int p = src[start + Math.min(i, length - 1) * pixelStride];
                rSum += (p >> 16) & 0xFF;
                gSum += (p >> 8) & 0xFF;
                bSum += p & 0xFF;
            }

            for (int i = 0; i < length; i++) {
                dst[start + i * pixelStride] =
                        0xFF000000 | ((rSum / div) << 16) | ((gSum / div) << 8) | (bSum / div);

                final int pIn = src[start + Math.min(i + radius + 1, length - 1) * pixelStride];
                final int pOut = src[start + Math.max(i - radius, 0) * pixelStride];
                rSum += ((pIn >> 16) & 0xFF) - ((pOut >> 16) & 0xFF);
                gSum += ((pIn >> 8) & 0xFF) - ((pOut >> 8) & 0xFF);
                bSum += (pIn & 0xFF) - (pOut & 0xFF);
            }
        }
    }
}
