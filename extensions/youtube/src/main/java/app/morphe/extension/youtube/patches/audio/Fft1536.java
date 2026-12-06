/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.audio;

/**
 * Fixed-size 1536-point mixed-radix FFT (1536 = 3 * 512) matching PyTorch's unnormalized real
 * STFT convention: forward transform is unscaled and produces 769 one-sided complex bins, and
 * inverse transform reconstructs the 1536-sample real frame scaled by 1/1536.
 * <p>
 * All scratch buffers are preallocated per instance so frame processing allocates nothing.
 */
final class Fft1536 {
    static final int WINDOW_SIZE = 1536;
    static final int FREQ_SIZE = WINDOW_SIZE / 2 + 1;

    private static final int RADIX_3 = 3;
    private static final int LOG2_N2 = 9;
    private static final int N2 = 1 << LOG2_N2; // 512
    private static final float INV_WINDOW_SIZE = 1.0f / WINDOW_SIZE;
    private static final float COS_2PI_3 = -0.5f;
    private static final float SIN_2PI_3 = 0.8660254037844386f;

    private static final int[] BITREV512 = new int[N2];
    private static final float[] FFT512_RE = new float[N2 / 2];
    private static final float[] FFT512_IM = new float[N2 / 2];
    private static final float[] TW1_RE = new float[N2];
    private static final float[] TW1_IM = new float[N2];
    private static final float[] TW2_RE = new float[N2];
    private static final float[] TW2_IM = new float[N2];

    static {
        for (int i = 0; i < N2; i++) {
            int rev = 0;
            int v = i;
            for (int b = 0; b < LOG2_N2; b++) {
                rev = (rev << 1) | (v & 1);
                v >>= 1;
            }
            BITREV512[i] = rev;
        }
        for (int k = 0; k < N2 / 2; k++) {
            final double angle = -2.0 * Math.PI * k / N2;
            FFT512_RE[k] = (float) Math.cos(angle);
            FFT512_IM[k] = (float) Math.sin(angle);
        }
        for (int k = 0; k < N2; k++) {
            final double angle1 = -2.0 * Math.PI * k / WINDOW_SIZE;
            final double angle2 = -4.0 * Math.PI * k / WINDOW_SIZE;
            TW1_RE[k] = (float) Math.cos(angle1);
            TW1_IM[k] = (float) Math.sin(angle1);
            TW2_RE[k] = (float) Math.cos(angle2);
            TW2_IM[k] = (float) Math.sin(angle2);
        }
    }

    private final float[] y0Re = new float[N2];
    private final float[] y0Im = new float[N2];
    private final float[] y1Re = new float[N2];
    private final float[] y1Im = new float[N2];
    private final float[] y2Re = new float[N2];
    private final float[] y2Im = new float[N2];
    private final float[] fullRe = new float[WINDOW_SIZE];
    private final float[] fullIm = new float[WINDOW_SIZE];

    /**
     * Computes the unscaled forward real FFT of {@code timeIn} (1536 samples) into {@code outRe}
     * and {@code outIm} (769 bins).
     */
    void forward(float[] timeIn, float[] outRe, float[] outIm) {
        for (int m = 0; m < N2; m++) {
            final int rev = BITREV512[m];
            final int base = RADIX_3 * rev;
            y0Re[m] = timeIn[base];
            y0Im[m] = 0.0f;
            y1Re[m] = timeIn[base + 1];
            y1Im[m] = 0.0f;
            y2Re[m] = timeIn[base + 2];
            y2Im[m] = 0.0f;
        }

        fft512InPlace(y0Re, y0Im);
        fft512InPlace(y1Re, y1Im);
        fft512InPlace(y2Re, y2Im);

        for (int k = 0; k < N2; k++) {
            final float a0r = y0Re[k];
            final float a0i = y0Im[k];

            final float y1r = y1Re[k];
            final float y1i = y1Im[k];
            final float w1r = TW1_RE[k];
            final float w1i = TW1_IM[k];
            final float z1r = y1r * w1r - y1i * w1i;
            final float z1i = y1r * w1i + y1i * w1r;

            final float y2r = y2Re[k];
            final float y2i = y2Im[k];
            final float w2r = TW2_RE[k];
            final float w2i = TW2_IM[k];
            final float z2r = y2r * w2r - y2i * w2i;
            final float z2i = y2r * w2i + y2i * w2r;

            final float sumR = z1r + z2r;
            final float sumI = z1i + z2i;
            outRe[k] = a0r + sumR;
            outIm[k] = a0i + sumI;

            if (k <= WINDOW_SIZE / 2 - N2) {
                final float diffR = z1r - z2r;
                final float diffI = z1i - z2i;
                outRe[N2 + k] = a0r + COS_2PI_3 * sumR + SIN_2PI_3 * diffI;
                outIm[N2 + k] = a0i + COS_2PI_3 * sumI - SIN_2PI_3 * diffR;
            }
        }
    }

    /**
     * Computes the 1/1536-scaled inverse real FFT from conjugate-symmetric bins {@code inRe} and
     * {@code inIm} (769 bins) into {@code timeOut} (1536 samples).
     */
    void inverse(float[] inRe, float[] inIm, float[] timeOut) {
        fullRe[0] = inRe[0];
        fullIm[0] = 0.0f;
        final int half = WINDOW_SIZE / 2;
        fullRe[half] = inRe[half];
        fullIm[half] = 0.0f;
        for (int k = 1; k < half; k++) {
            final float r = inRe[k];
            final float im = inIm[k];
            // Store conjugated spectrum X* so forward DFT yields N * x[n].
            fullRe[k] = r;
            fullIm[k] = -im;
            fullRe[WINDOW_SIZE - k] = r;
            fullIm[WINDOW_SIZE - k] = im;
        }

        for (int m = 0; m < N2; m++) {
            final int rev = BITREV512[m];
            final int base = RADIX_3 * rev;
            y0Re[m] = fullRe[base];
            y0Im[m] = fullIm[base];
            y1Re[m] = fullRe[base + 1];
            y1Im[m] = fullIm[base + 1];
            y2Re[m] = fullRe[base + 2];
            y2Im[m] = fullIm[base + 2];
        }

        fft512InPlace(y0Re, y0Im);
        fft512InPlace(y1Re, y1Im);
        fft512InPlace(y2Re, y2Im);

        for (int k = 0; k < N2; k++) {
            final float a0r = y0Re[k];
            final float a0i = y0Im[k];

            final float y1r = y1Re[k];
            final float y1i = y1Im[k];
            final float w1r = TW1_RE[k];
            final float w1i = TW1_IM[k];
            final float z1r = y1r * w1r - y1i * w1i;
            final float z1i = y1r * w1i + y1i * w1r;

            final float y2r = y2Re[k];
            final float y2i = y2Im[k];
            final float w2r = TW2_RE[k];
            final float w2i = TW2_IM[k];
            final float z2r = y2r * w2r - y2i * w2i;
            final float z2i = y2r * w2i + y2i * w2r;

            final float sumR = z1r + z2r;
            final float diffI = z1i - z2i;

            timeOut[k] = (a0r + sumR) * INV_WINDOW_SIZE;
            timeOut[N2 + k] = (a0r + COS_2PI_3 * sumR + SIN_2PI_3 * diffI) * INV_WINDOW_SIZE;
            timeOut[(RADIX_3 - 1) * N2 + k] =
                    (a0r + COS_2PI_3 * sumR - SIN_2PI_3 * diffI) * INV_WINDOW_SIZE;
        }
    }

    private static void fft512InPlace(float[] re, float[] im) {
        for (int len = 2; len <= N2; len <<= 1) {
            final int halfLen = len >> 1;
            final int step = N2 / len;
            for (int i = 0; i < N2; i += len) {
                int twIdx = 0;
                for (int j = 0; j < halfLen; j++) {
                    final int u = i + j;
                    final int v = u + halfLen;
                    final float wr = FFT512_RE[twIdx];
                    final float wi = FFT512_IM[twIdx];
                    twIdx += step;

                    final float vr = re[v];
                    final float vi = im[v];
                    final float tr = vr * wr - vi * wi;
                    final float ti = vr * wi + vi * wr;

                    final float ur = re[u];
                    final float ui = im[u];
                    re[u] = ur + tr;
                    im[u] = ui + ti;
                    re[v] = ur - tr;
                    im[v] = ui - ti;
                }
            }
        }
    }
}
