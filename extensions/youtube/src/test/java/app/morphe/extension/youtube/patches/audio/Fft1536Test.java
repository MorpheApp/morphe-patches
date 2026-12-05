/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.audio;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Random;

public class Fft1536Test {
    private static final int N = Fft1536.WINDOW_SIZE;
    private static final int FREQ_SIZE = Fft1536.FREQ_SIZE;

    @Test
    public void impulseForwardAndInverse() {
        Fft1536 fft = new Fft1536();
        float[] input = new float[N];
        input[0] = 1.0f;
        float[] re = new float[FREQ_SIZE];
        float[] im = new float[FREQ_SIZE];
        float[] out = new float[N];

        fft.forward(input, re, im);
        for (int k = 0; k < FREQ_SIZE; k++) {
            assertEquals(1.0f, re[k], 1e-5f);
            assertEquals(0.0f, im[k], 1e-5f);
        }

        fft.inverse(re, im, out);
        assertEquals(1.0f, out[0], 1e-5f);
        for (int i = 1; i < N; i++) {
            assertEquals(0.0f, out[i], 1e-5f);
        }
    }

    @Test
    public void cosineRoundTripAcrossLowAndUpperSubbands() {
        Fft1536 fft = new Fft1536();
        int[] testBins = {23, 541};
        for (int targetBin : testBins) {
            float[] input = new float[N];
            for (int n = 0; n < N; n++) {
                input[n] = (float) Math.cos(2.0 * Math.PI * targetBin * n / N);
            }

            float[] re = new float[FREQ_SIZE];
            float[] im = new float[FREQ_SIZE];
            float[] out = new float[N];
            fft.forward(input, re, im);

            assertEquals(0.5f * N, re[targetBin], 2e-2f);
            assertEquals(0.0f, im[targetBin], 2e-2f);
            for (int k = 0; k < FREQ_SIZE; k++) {
                if (k != targetBin) {
                    assertTrue("Unexpected energy at bin " + k, Math.hypot(re[k], im[k]) < 2e-2);
                }
            }

            fft.inverse(re, im, out);
            for (int n = 0; n < N; n++) {
                assertEquals(input[n], out[n], 1e-4f);
            }
        }
    }

    @Test
    public void broadbandSignalRoundTrip() {
        Fft1536 fft = new Fft1536();
        Random rng = new Random(12345L);
        float[] input = new float[N];
        for (int n = 0; n < N; n++) {
            input[n] = rng.nextFloat() * 2.0f - 1.0f;
        }

        float[] re = new float[FREQ_SIZE];
        float[] im = new float[FREQ_SIZE];
        float[] out = new float[N];
        fft.forward(input, re, im);
        fft.inverse(re, im, out);

        double maxErr = 0.0;
        for (int n = 0; n < N; n++) {
            assertTrue(Float.isFinite(out[n]));
            maxErr = Math.max(maxErr, Math.abs(input[n] - out[n]));
        }
        assertTrue("Max FFT roundtrip error too large: " + maxErr, maxErr < 1e-4);
    }
}
