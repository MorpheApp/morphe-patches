/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7062
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

/**
 * Measures how loud each pitch is in a window of samples.
 * Not thread safe, since the buffers are used again for each window.
 */
final class SpectrogramAnalyzer {
    /** Levels are stored as half dB steps above this one, so they fit in a byte. */
    private static final int LOWEST_DB = -120;
    private static final int STEPS_PER_DB = 2;
    private static final int HIGHEST_LEVEL = 255;
    /** Added to the power of a sound, since silence has no logarithm. It is as loud as the lowest level. */
    private static final double SILENCE_POWER = 1e-12;

    /** Samples in a window, a power of two. */
    final int size;
    private final float[] window;
    private final float[] cosines;
    private final float[] sines;
    private final float[] real;
    private final float[] imaginary;

    SpectrogramAnalyzer(int size) {
        this.size = size;
        window = new float[size];
        real = new float[size];
        imaginary = new float[size];
        for (int i = 0; i < size; i++) {
            window[i] = (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * i / (size - 1)));
        }

        final int half = size / 2;
        cosines = new float[half];
        sines = new float[half];
        for (int i = 0; i < half; i++) {
            final double angle = -2 * Math.PI * i / size;
            cosines[i] = (float) Math.cos(angle);
            sines[i] = (float) Math.sin(angle);
        }
    }

    /**
     * @param samples Ring buffer with one window of samples.
     * @param oldest  Index of the oldest sample.
     * @return Level of each pitch, from low to high. See {@link #toDb}.
     */
    byte[] analyze(float[] samples, int oldest) {
        for (int i = 0; i < size; i++) {
            real[i] = samples[(oldest + i) & (size - 1)] * window[i];
            imaginary[i] = 0;
        }
        transform();

        byte[] levels = new byte[size / 2];
        // The window halves the amplitude, and the other half of the result mirrors this half.
        final double scale = 4.0 / size;
        for (int i = 0; i < levels.length; i++) {
            final double power = ((double) real[i] * real[i] + (double) imaginary[i] * imaginary[i]) * scale * scale;
            final double db = 10 * Math.log10(power + SILENCE_POWER);
            final long level = Math.round((db - LOWEST_DB) * STEPS_PER_DB);
            levels[i] = (byte) Math.max(0, Math.min(HIGHEST_LEVEL, level));
        }
        return levels;
    }

    /**
     * @param level Level from {@link #analyze}, as an unsigned value.
     * @return dB, where 0 is a tone at full volume.
     */
    static float toDb(int level) {
        return (float) level / STEPS_PER_DB + LOWEST_DB;
    }

    /**
     * Fast Fourier transform of {@link #real} and {@link #imaginary}, in place.
     */
    private void transform() {
        for (int i = 1, j = 0; i < size; i++) {
            int bit = size >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j |= bit;
            if (i < j) {
                // The imaginary part is still all zero.
                final float swapped = real[i];
                real[i] = real[j];
                real[j] = swapped;
            }
        }

        for (int half = 1; half < size; half <<= 1) {
            final int step = size / (2 * half);
            for (int start = 0; start < size; start += 2 * half) {
                for (int i = 0; i < half; i++) {
                    final float cosine = cosines[i * step];
                    final float sine = sines[i * step];
                    final int low = start + i;
                    final int high = low + half;
                    final float highReal = real[high] * cosine - imaginary[high] * sine;
                    final float highImaginary = real[high] * sine + imaginary[high] * cosine;
                    real[high] = real[low] - highReal;
                    imaginary[high] = imaginary[low] - highImaginary;
                    real[low] += highReal;
                    imaginary[low] += highImaginary;
                }
            }
        }
    }
}
