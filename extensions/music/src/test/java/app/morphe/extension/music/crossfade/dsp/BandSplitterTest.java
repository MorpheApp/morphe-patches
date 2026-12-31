/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.dsp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class BandSplitterTest {

    private static final int N = 1 << 15;
    private static final double SR = 48000;

    private static double[][] impulseResponses() {
        BandSplitter splitter = new BandSplitter(1, SR, 180, 3200);
        double[][] bands = new double[3][N];
        double[] out = new double[3];
        for (int i = 0; i < N; i++) {
            splitter.split(0, i == 0 ? 1.0 : 0.0, out);
            for (int b = 0; b < 3; b++) bands[b][i] = out[b];
        }
        return bands;
    }

    private static double[] magnitudeDb(double[] x) {
        double[] re = x.clone();
        double[] im = new double[N];
        new Fft(N).transform(re, im);
        double[] db = new double[N / 2];
        for (int k = 0; k < N / 2; k++) db[k] = 20 * Math.log10(Math.hypot(re[k], im[k]) + 1e-15);
        return db;
    }

    @Test
    public void bandsSumToFlatMagnitude() {
        double[][] bands = impulseResponses();
        double[] sum = new double[N];
        for (int i = 0; i < N; i++) sum[i] = bands[0][i] + bands[1][i] + bands[2][i];
        double[] db = magnitudeDb(sum);
        for (int k = 1; k < N / 2; k++) {
            double hz = k * SR / N;
            if (hz < 20 || hz > 20000) continue;
            assertEquals("sum not flat at " + hz + " Hz", 0.0, db[k], 0.05);
        }
    }

    @Test
    public void bandsSeparate() {
        double[][] bands = impulseResponses();
        double[] low = magnitudeDb(bands[0]);
        double[] mid = magnitudeDb(bands[1]);
        double[] high = magnitudeDb(bands[2]);
        int at60 = (int) Math.round(60 * N / SR);
        int at1k = (int) Math.round(1000 * N / SR);
        int at10k = (int) Math.round(10000 * N / SR);
        assertTrue(low[at60] > -1 && mid[at60] < -20 && high[at60] < -60);
        assertTrue(mid[at1k] > -1 && low[at1k] < -40 && high[at1k] < -20);
        assertTrue(high[at10k] > -1 && mid[at10k] < -20 && low[at10k] < -60);
    }
}
