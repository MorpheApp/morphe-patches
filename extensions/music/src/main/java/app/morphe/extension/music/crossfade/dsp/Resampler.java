/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.dsp;

/** interleaved float to another rate so every track is analyzed at the same rate */
public final class Resampler {
    private static final int FILTER_SIZE = 32;
    private static final double CUTOFF = 0.97;
    private static final double KAISER_BETA = 9.0;

    public interface Sink {
        void write(float[] interleaved, int frames);
    }

    private final int channels, up, down, half;
    private final float[][] taps;
    private final Sink sink;
    private float[] input = new float[0];
    private int inputFrames;
    private long origin;
    private long nextOut;
    private float[] out = new float[0];

    public Resampler(int fromRate, int toRate, int channels, Sink sink) {
        this(fromRate, toRate, channels, 0, sink);
    }

    public Resampler(int fromRate, int toRate, int channels, long firstOutput, Sink sink) {
        int g = gcd(fromRate, toRate);
        this.up = toRate / g;
        this.down = fromRate / g;
        this.channels = channels;
        this.sink = sink;
        double factor = Math.min(1.0, (double) toRate / fromRate);
        this.half = half(fromRate, toRate);
        double cutoff = CUTOFF * factor;
        taps = new float[up][2 * half];
        double norm = bessel0(KAISER_BETA);
        for (int p = 0; p < up; p++) {
            double frac = (double) p / up;
            double sum = 0;
            double[] h = new double[2 * half];
            for (int k = 0; k < 2 * half; k++) {
                double x = k - half + 1 - frac;
                double w = x / half;
                double win = Math.abs(w) >= 1.0 ? 0.0 : bessel0(KAISER_BETA * Math.sqrt(1.0 - w * w)) / norm;
                double s = x == 0 ? 1.0 : Math.sin(Math.PI * cutoff * x) / (Math.PI * cutoff * x);
                h[k] = cutoff * s * win;
                sum += h[k];
            }
            for (int k = 0; k < 2 * half; k++) taps[p][k] = (float) (h[k] / sum);
        }
        nextOut = firstOutput;
        origin = reach(firstOutput, up, down, half);
        if (origin < 0) {
            ensure((int) -origin);
            inputFrames = (int) -origin;
        }
    }

    public static boolean needed(int fromRate, int toRate) {
        return fromRate != toRate;
    }

    public static long firstInput(int fromRate, int toRate, long firstOutput) {
        int g = gcd(fromRate, toRate);
        return Math.max(0, reach(firstOutput, toRate / g, fromRate / g, half(fromRate, toRate)));
    }

    private static long reach(long output, int up, int down, int half) {
        return output * down / up - half + 1;
    }

    private static int half(int fromRate, int toRate) {
        double factor = Math.min(1.0, (double) toRate / fromRate);
        return (int) Math.ceil(FILTER_SIZE / factor / 2.0);
    }

    public void feed(float[] samples, int offset, int frames) {
        ensure(inputFrames + frames);
        System.arraycopy(samples, offset, input, inputFrames * channels, frames * channels);
        inputFrames += frames;
        drain(false);
    }

    public void finish() {
        float[] silence = new float[half * channels];
        ensure(inputFrames + half);
        System.arraycopy(silence, 0, input, inputFrames * channels, silence.length);
        long end = origin + inputFrames;
        inputFrames += half;
        drain(true, end);
    }

    private void drain(boolean last) {
        drain(last, Long.MAX_VALUE);
    }

    private void drain(boolean last, long realEnd) {
        int count = 0;
        long lastIn = origin + inputFrames - 1 - half; // highest i whose taps are all there
        if (out.length < 4096 * channels) out = new float[4096 * channels];
        while (true) {
            long pos = nextOut * down;
            long i = pos / up;
            if (i > lastIn) break;
            if (last && pos >= realEnd * up) break;
            int p = (int) (pos - i * up);
            int base = (int) (i - half + 1 - origin);
            float[] h = taps[p];
            if (channels == 2) {
                double left = 0, right = 0;
                for (int k = 0, at = base * 2; k < h.length; k++, at += 2) {
                    float tap = h[k];
                    left += tap * input[at];
                    right += tap * input[at + 1];
                }
                out[count * 2] = (float) left;
                out[count * 2 + 1] = (float) right;
            } else for (int c = 0; c < channels; c++) {
                double acc = 0;
                int at = base * channels + c;
                for (int k = 0; k < h.length; k++, at += channels) acc += h[k] * input[at];
                out[count * channels + c] = (float) acc;
            }
            nextOut++;
            if (++count == 4096) {
                sink.write(out, count);
                count = 0;
            }
        }
        if (count > 0) sink.write(out, count);
        // keep what the next outputs still reach back to
        long keepFrom = nextOut * down / up - half + 1;
        int drop = (int) Math.max(0, Math.min(inputFrames, keepFrom - origin));
        if (drop > 0) {
            System.arraycopy(input, drop * channels, input, 0, (inputFrames - drop) * channels);
            inputFrames -= drop;
            origin += drop;
        }
    }

    private void ensure(int frames) {
        if (input.length < frames * channels) {
            float[] grown = new float[Math.max(frames * channels, input.length * 2)];
            System.arraycopy(input, 0, grown, 0, inputFrames * channels);
            input = grown;
        }
    }

    private static double bessel0(double x) {
        double sum = 1, term = 1;
        for (int k = 1; k < 50; k++) {
            term *= (x / (2 * k)) * (x / (2 * k));
            sum += term;
            if (term < 1e-12 * sum) break;
        }
        return sum;
    }

    private static int gcd(int a, int b) {
        return b == 0 ? a : gcd(b, a % b);
    }
}
