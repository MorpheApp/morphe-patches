/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.audio;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Random;

public class Fft960Test {
    private static final int N = Fft960.WINDOW_SIZE;
    private static final int FREQ_SIZE = Fft960.FREQ_SIZE;

    @Test
    public void impulseForwardAndInverse() {
        Fft960 fft = new Fft960();
        float[] input = new float[N];
        input[0] = 1.0f;
        float[] re = new float[FREQ_SIZE];
        float[] im = new float[FREQ_SIZE];
        float[] out = new float[N];

        fft.forward(input, re, im);
        final float expectedScale = 1.0f / N;
        for (int k = 0; k < FREQ_SIZE; k++) {
            assertEquals(expectedScale, re[k], 1e-6f);
            assertEquals(0.0f, im[k], 1e-6f);
        }

        fft.inverse(re, im, out);
        assertEquals(1.0f, out[0], 1e-5f);
        for (int i = 1; i < N; i++) {
            assertEquals(0.0f, out[i], 1e-5f);
        }
    }

    @Test
    public void cosineRoundTripAndBinPeak() {
        Fft960 fft = new Fft960();
        final int targetBin = 17;
        float[] input = new float[N];
        for (int n = 0; n < N; n++) {
            input[n] = (float) Math.cos(2.0 * Math.PI * targetBin * n / N);
        }

        float[] re = new float[FREQ_SIZE];
        float[] im = new float[FREQ_SIZE];
        float[] out = new float[N];
        fft.forward(input, re, im);

        assertEquals(0.5f, re[targetBin], 1e-5f);
        assertEquals(0.0f, im[targetBin], 1e-5f);
        for (int k = 0; k < FREQ_SIZE; k++) {
            if (k != targetBin) {
                assertTrue("Unexpected energy at bin " + k, Math.hypot(re[k], im[k]) < 1e-5);
            }
        }

        fft.inverse(re, im, out);
        for (int n = 0; n < N; n++) {
            assertEquals(input[n], out[n], 1e-4f);
        }
    }

    @Test
    public void broadbandSignalRoundTrip() {
        Fft960 fft = new Fft960();
        Random rng = new Random(12345L);
        float[] input = new float[N];
        for (int n = 0; n < N; n++) {
            input[n] = (rng.nextFloat() * 2.0f - 1.0f) * 16000.0f;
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
        assertTrue("Max FFT roundtrip error too large: " + maxErr, maxErr < 0.05);
    }
}
