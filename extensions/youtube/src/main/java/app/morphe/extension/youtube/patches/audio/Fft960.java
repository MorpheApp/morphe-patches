/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.audio;

/**
 * Fixed-size 960-point mixed-radix FFT (960 = 15 * 64) matching the normalization of
 * RNNoise's opus_fft: forward transform scales by 1/960, and inverse transform expects a
 * half-spectrum of 481 complex bins and restores the original amplitude.
 * <p>
 * All scratch buffers are preallocated per instance so frame processing allocates nothing.
 */
final class Fft960 {

    static final int WINDOW_SIZE = 960;
    static final int FREQ_SIZE = WINDOW_SIZE / 2 + 1;

    private static final int N1 = 15;
    private static final int N2 = 64;
    private static final float INV_WINDOW_SIZE = 1.0f / WINDOW_SIZE;

    // Precomputed twiddle tables shared across all instances.
    private static final float[] W15_RE = new float[N1 * N1];
    private static final float[] W15_IM = new float[N1 * N1];
    private static final float[] TWIDDLE_RE = new float[WINDOW_SIZE];
    private static final float[] TWIDDLE_IM = new float[WINDOW_SIZE];
    private static final float[] FFT64_RE = new float[N2 / 2];
    private static final float[] FFT64_IM = new float[N2 / 2];
    private static final int[] BITREV64 = new int[N2];

    static {
        for (int k = 0; k < N1; k++) {
            for (int n = 0; n < N1; n++) {
                final double angle = -2.0 * Math.PI * k * n / N1;
                W15_RE[k * N1 + n] = (float) Math.cos(angle);
                W15_IM[k * N1 + n] = (float) Math.sin(angle);
            }
        }
        for (int n2 = 0; n2 < N2; n2++) {
            for (int k1 = 0; k1 < N1; k1++) {
                final double angle = -2.0 * Math.PI * n2 * k1 / WINDOW_SIZE;
                final int idx = n2 * N1 + k1;
                TWIDDLE_RE[idx] = (float) Math.cos(angle);
                TWIDDLE_IM[idx] = (float) Math.sin(angle);
            }
        }
        for (int k = 0; k < N2 / 2; k++) {
            final double angle = -2.0 * Math.PI * k / N2;
            FFT64_RE[k] = (float) Math.cos(angle);
            FFT64_IM[k] = (float) Math.sin(angle);
        }
        for (int i = 0; i < N2; i++) {
            int rev = 0;
            int v = i;
            for (int b = 0; b < 6; b++) {
                rev = (rev << 1) | (v & 1);
                v >>>= 1;
            }
            BITREV64[i] = rev;
        }
    }

    private final float[] inRe = new float[WINDOW_SIZE];
    private final float[] inIm = new float[WINDOW_SIZE];
    private final float[] stageRe = new float[WINDOW_SIZE];
    private final float[] stageIm = new float[WINDOW_SIZE];
    private final float[] outFullRe = new float[WINDOW_SIZE];
    private final float[] outFullIm = new float[WINDOW_SIZE];
    private final float[] colRe = new float[N2];
    private final float[] colIm = new float[N2];

    /**
     * Forward real-to-half-complex FFT, scaled by 1 / 960 to match opus_fft.
     */
    void forward(float[] realIn, float[] outRe, float[] outIm) {
        for (int i = 0; i < WINDOW_SIZE; i++) {
            inRe[i] = realIn[i] * INV_WINDOW_SIZE;
            inIm[i] = 0.0f;
        }
        fftComplex();
        System.arraycopy(outFullRe, 0, outRe, 0, FREQ_SIZE);
        System.arraycopy(outFullIm, 0, outIm, 0, FREQ_SIZE);
    }

    /**
     * Inverse half-complex-to-real FFT matching RNNoise's inverse_transform.
     */
    void inverse(float[] specRe, float[] specIm, float[] realOut) {
        for (int i = 0; i < FREQ_SIZE; i++) {
            inRe[i] = specRe[i];
            inIm[i] = specIm[i];
        }
        for (int i = FREQ_SIZE; i < WINDOW_SIZE; i++) {
            final int mirror = WINDOW_SIZE - i;
            inRe[i] = specRe[mirror];
            inIm[i] = -specIm[mirror];
        }
        fftComplex();
        realOut[0] = outFullRe[0];
        for (int i = 1; i < WINDOW_SIZE; i++) {
            realOut[i] = outFullRe[WINDOW_SIZE - i];
        }
    }

    /**
     * Unscaled 960-point complex DFT: X[k] = sum_n x[n] * exp(-2*pi*i*k*n/960).
     * Decomposed as n = n1 * 64 + n2 (0 <= n1 < 15, 0 <= n2 < 64) and k = k1 + 15 * k2.
     */
    private void fftComplex() {
        // Stage 1: 64 independent 15-point DFTs along n1, multiplied by twiddle W_960^(n2 * k1).
        for (int n2 = 0; n2 < N2; n2++) {
            final int twBase = n2 * N1;
            for (int k1 = 0; k1 < N1; k1++) {
                final int wBase = k1 * N1;
                float sumRe = 0.0f;
                float sumIm = 0.0f;
                for (int n1 = 0; n1 < N1; n1++) {
                    final int src = n1 * N2 + n2;
                    final float xr = inRe[src];
                    final float xi = inIm[src];
                    final float wr = W15_RE[wBase + n1];
                    final float wi = W15_IM[wBase + n1];
                    sumRe += xr * wr - xi * wi;
                    sumIm += xr * wi + xi * wr;
                }
                final float tr = TWIDDLE_RE[twBase + k1];
                final float ti = TWIDDLE_IM[twBase + k1];
                stageRe[twBase + k1] = sumRe * tr - sumIm * ti;
                stageIm[twBase + k1] = sumRe * ti + sumIm * tr;
            }
        }

        // Stage 2: 15 independent 64-point radix-2 FFTs along n2.
        for (int k1 = 0; k1 < N1; k1++) {
            for (int n2 = 0; n2 < N2; n2++) {
                final int rev = BITREV64[n2];
                final int src = n2 * N1 + k1;
                colRe[rev] = stageRe[src];
                colIm[rev] = stageIm[src];
            }

            for (int size = 2; size <= N2; size <<= 1) {
                final int half = size >>> 1;
                final int step = N2 / size;
                for (int start = 0; start < N2; start += size) {
                    int twIdx = 0;
                    for (int j = 0; j < half; j++) {
                        final int even = start + j;
                        final int odd = even + half;
                        final float wr = FFT64_RE[twIdx];
                        final float wi = FFT64_IM[twIdx];
                        final float or = colRe[odd];
                        final float oi = colIm[odd];
                        final float tr = or * wr - oi * wi;
                        final float ti = or * wi + oi * wr;
                        final float er = colRe[even];
                        final float ei = colIm[even];
                        colRe[even] = er + tr;
                        colIm[even] = ei + ti;
                        colRe[odd] = er - tr;
                        colIm[odd] = ei - ti;
                        twIdx += step;
                    }
                }
            }

            for (int k2 = 0; k2 < N2; k2++) {
                final int dst = k1 + N1 * k2;
                outFullRe[dst] = colRe[k2];
                outFullIm[dst] = colIm[k2];
            }
        }
    }
}
