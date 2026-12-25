/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7062
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

/** Turns samples into dB columns, kept in a ring buffer. */
final class SpectrogramAnalyzer {
    static final int COLUMNS = 6000;
    static final byte[][] history = new byte[COLUMNS][];
    static final long[] times = new long[COLUMNS];
    static volatile int count;
    static volatile int rate;
    static volatile int fftSize = 4096;
    static volatile int hop = 512;
    static volatile boolean enabled;

    private static float[] ring = new float[4096];
    private static int position, pending;
    private static double clock;
    static volatile long latest;

    /** Sets when the next sample will be heard. */
    static synchronized void begin(double heardAt) {
        clock = heardAt;
    }

    /** After a seek or stop, removes columns of audio that will never play. */
    static synchronized void dropUnheard() {
        long now = System.currentTimeMillis();
        while (count > 0 && times[(count - 1) % COLUMNS] > now) count--;
        latest = count > 0 ? times[(count - 1) % COLUMNS] : 0;
        pending = 0;
        java.util.Arrays.fill(ring, 0);
    }

    /** Stops all analysis and frees the picture. */
    static synchronized void stop() {
        enabled = false;
        count = 0;
        latest = 0;
        pending = 0;
        java.util.Arrays.fill(ring, 0);
        java.util.Arrays.fill(history, null);
    }

    static synchronized void add(float sample, int sampleRate) {
        if (!enabled) return;
        if (ring.length != fftSize) {
            ring = new float[fftSize];
            position = 0;
        }
        rate = sampleRate;
        clock += 1000.0 / sampleRate;
        ring[position] = sample;
        position = (position + 1) % ring.length;
        if (++pending < hop) return;
        pending = 0;

        int n = ring.length;
        float[] re = new float[n], im = new float[n];
        for (int i = 0; i < n; i++) {
            double window = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / (n - 1));
            re[i] = (float) (ring[(position + i) % n] * window);
        }
        fft(re, im);
        byte[] db = new byte[n / 2]; // half dB steps above -120 dB
        for (int i = 0; i < n / 2; i++) {
            double magnitude = Math.hypot(re[i], im[i]) * 4 / n;
            double level = (20 * Math.log10(magnitude + 1e-9) + 120) * 2;
            db[i] = (byte) Math.max(0, Math.min(255, level));
        }
        int slot = count % COLUMNS;
        history[slot] = db;
        times[slot] = (long) clock;
        latest = (long) clock;
        count++;
    }

    private static void fft(float[] re, float[] im) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j |= bit;
            if (i < j) {
                float t = re[i];
                re[i] = re[j];
                re[j] = t;
            }
        }
        for (int size = 2; size <= n; size <<= 1) {
            double angle = -2 * Math.PI / size;
            float stepRe = (float) Math.cos(angle), stepIm = (float) Math.sin(angle);
            for (int start = 0; start < n; start += size) {
                float wr = 1, wi = 0;
                for (int k = start; k < start + size / 2; k++) {
                    int m = k + size / 2;
                    float xr = re[m] * wr - im[m] * wi, xi = re[m] * wi + im[m] * wr;
                    re[m] = re[k] - xr;
                    im[m] = im[k] - xi;
                    re[k] += xr;
                    im[k] += xi;
                    float next = wr * stepRe - wi * stepIm;
                    wi = wr * stepIm + wi * stepRe;
                    wr = next;
                }
            }
        }
    }
}
