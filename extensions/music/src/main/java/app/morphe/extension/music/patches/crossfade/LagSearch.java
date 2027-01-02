/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import app.morphe.extension.music.crossfade.dsp.Fft;

/** narrows down the lag between two copies of the same audio, trying every lag is too slow with the screen off */
final class LagSearch {

    // way above the fft error
    private static final double ERROR = 1e-9;

    private LagSearch() {
    }

    // lags that can match best, the best one is always in there with a few neighbours
    static boolean[] candidates(float[] a, float[] b, int n, int lags) {
        int length = n + lags - 1, size = Integer.highestOneBit(Math.max(1, length - 1)) << 1;
        double[] re = new double[size], im = new double[size];
        double ea = 0, all = 0, eb = 0;
        for (int i = 0; i < n; i++) {
            re[i] = a[i];
            ea += (double) a[i] * a[i];
            eb += (double) b[i] * b[i];
        }
        for (int i = 0; i < length; i++) {
            im[i] = b[i];
            all += (double) b[i] * b[i];
        }
        correlate(re, im, new Fft(size));

        double[] most = new double[lags];
        double best = Double.NEGATIVE_INFINITY;
        for (int lag = 0; lag < lags; lag++) {
            if (lag > 0) eb += (double) b[lag + n - 1] * b[lag + n - 1] - (double) b[lag - 1] * b[lag - 1];
            double match = eb > 0 && ea > 0 ? re[lag] / Math.sqrt(ea * eb) : 0;
            double error = eb > 0 && ea > 0 ? ERROR * Math.sqrt(all / eb) : Double.POSITIVE_INFINITY;
            most[lag] = match + error;
            best = Math.max(best, match - error);
        }
        boolean[] can = new boolean[lags];
        for (int lag = 0; lag < lags; lag++) can[lag] = !(most[lag] < best);
        return can;
    }

    // sums of a[i] * b[i + lag] by lag, a in re and b in im through one transform
    private static void correlate(double[] re, double[] im, Fft fft) {
        int size = re.length;
        fft.transform(re, im);
        double[] outRe = new double[size], outIm = new double[size];
        for (int k = 0; k < size; k++) {
            int m = (size - k) & (size - 1);
            double aRe = (re[k] + re[m]) / 2, aIm = (im[k] - im[m]) / 2;
            double bRe = (im[k] + im[m]) / 2, bIm = (re[m] - re[k]) / 2;
            // conj(A) * B, conjugated so the same transform goes back
            outRe[k] = aRe * bRe + aIm * bIm;
            outIm[k] = -(aRe * bIm - aIm * bRe);
        }
        fft.transform(outRe, outIm);
        for (int k = 0; k < size; k++) re[k] = outRe[k] / size;
    }
}
