/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.dsp;

/** in place iterative radix 2 complex fft, precomputed twiddles */
public final class Fft {

    private static final int SHORT_STAGE = 16;

    private final int size;
    private final int[] bitReverse;
    // twiddles per stage in butterfly order, stage len at offset len/2 minus 1
    private final double[] stageCos;
    private final double[] stageSin;

    public Fft(int size) {
        if (Integer.bitCount(size) != 1) throw new IllegalArgumentException("size must be a power of two");
        this.size = size;
        int bits = Integer.numberOfTrailingZeros(size);
        bitReverse = new int[size];
        for (int i = 0; i < size; i++) {
            bitReverse[i] = Integer.reverse(i) >>> (32 - bits);
        }
        double[] cos = new double[size / 2], sin = new double[size / 2];
        for (int i = 0; i < size / 2; i++) {
            cos[i] = Math.cos(-2.0 * Math.PI * i / size);
            sin[i] = Math.sin(-2.0 * Math.PI * i / size);
        }
        stageCos = new double[Math.max(1, size - 1)];
        stageSin = new double[Math.max(1, size - 1)];
        for (int len = 2; len <= size; len <<= 1) {
            int half = len >> 1, step = size / len;
            for (int k = 0; k < half; k++) {
                stageCos[half - 1 + k] = cos[k * step];
                stageSin[half - 1 + k] = sin[k * step];
            }
        }
    }

    /** Periodic Hann window. */
    public static double[] hann(int size) {
        double[] window = new double[size];
        for (int i = 0; i < size; i++) window[i] = 0.5 - 0.5 * Math.cos(2.0 * Math.PI * i / size);
        return window;
    }

    public void transform(double[] re, double[] im) {
        for (int i = 0; i < size; i++) {
            int j = bitReverse[i];
            if (j > i) {
                double t = re[i]; re[i] = re[j]; re[j] = t;
                t = im[i]; im[i] = im[j]; im[j] = t;
            }
        }
        // butterflies of a stage touch disjoint pairs so order doesnt matter and two stages can go as one pass
        int len = 2;
        for (; len <= SHORT_STAGE && 2 * len <= size; len <<= 2) twoStages(re, im, len);
        for (; len <= size; len <<= 1) {
            int half = len >> 1;
            int offset = half - 1;
            for (int start = 0; start < size; start += len) {
                for (int k = 0; k < half; k++) {
                    double wr = stageCos[offset + k], wi = stageSin[offset + k];
                    int a = start + k, b = a + half;
                    double xr = re[b] * wr - im[b] * wi;
                    double xi = re[b] * wi + im[b] * wr;
                    re[b] = re[a] - xr;
                    im[b] = im[a] - xi;
                    re[a] += xr;
                    im[a] += xi;
                }
            }
        }
    }

    private void twoStages(double[] re, double[] im, int len) {
        int half = len >> 1, first = half - 1, second = len - 1;
        for (int k = 0; k < half; k++) {
            double wr = stageCos[first + k], wi = stageSin[first + k];
            double ur = stageCos[second + k], ui = stageSin[second + k];
            double vr = stageCos[second + k + half], vi = stageSin[second + k + half];
            for (int a = k; a < size; a += 2 * len) {
                int b = a + half, c = b + half, d = c + half;
                double ar = re[a], ai = im[a], br = re[b], bi = im[b];
                double cr = re[c], ci = im[c], dr = re[d], di = im[d];
                double xr = br * wr - bi * wi, xi = br * wi + bi * wr;
                double yr = dr * wr - di * wi, yi = dr * wi + di * wr;
                br = ar - xr;
                bi = ai - xi;
                ar += xr;
                ai += xi;
                dr = cr - yr;
                di = ci - yi;
                cr += yr;
                ci += yi;
                xr = cr * ur - ci * ui;
                xi = cr * ui + ci * ur;
                yr = dr * vr - di * vi;
                yi = dr * vi + di * vr;
                re[a] = ar + xr;
                im[a] = ai + xi;
                re[c] = ar - xr;
                im[c] = ai - xi;
                re[b] = br + yr;
                im[b] = bi + yi;
                re[d] = br - yr;
                im[d] = bi - yi;
            }
        }
    }
}
