/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.dsp;

import java.util.Arrays;

/** 2nd order iir (rbj cookbook), transposed df ii, state per channel */
public final class Biquad {

    public static final double BUTTERWORTH_Q = Math.sqrt(0.5);

    private double b0, b1, b2, a1, a2;
    private final double[] z1;
    private final double[] z2;

    public Biquad(int channels) {
        z1 = new double[channels];
        z2 = new double[channels];
        b0 = 1.0;
    }

    public static Biquad lowPass(int channels, double sampleRate, double frequency, double q) {
        double cos = Math.cos(omega(sampleRate, frequency));
        return new Biquad(channels).set(sampleRate, frequency, q, (1.0 - cos) / 2.0, 1.0 - cos, (1.0 - cos) / 2.0);
    }

    public static Biquad highPass(int channels, double sampleRate, double frequency, double q) {
        Biquad f = new Biquad(channels);
        f.setHighPass(sampleRate, frequency, q);
        return f;
    }

    public static Biquad allPass(int channels, double sampleRate, double frequency, double q) {
        double w0 = omega(sampleRate, frequency), alpha = Math.sin(w0) / (2.0 * q);
        return new Biquad(channels).set(sampleRate, frequency, q, 1.0 - alpha, -2.0 * Math.cos(w0), 1.0 + alpha);
    }

    public void setHighPass(double sampleRate, double frequency, double q) {
        double cos = Math.cos(omega(sampleRate, frequency));
        set(sampleRate, frequency, q, (1.0 + cos) / 2.0, -(1.0 + cos), (1.0 + cos) / 2.0);
    }

    private static double omega(double sampleRate, double frequency) {
        double f = Math.max(1.0, Math.min(frequency, sampleRate * 0.49));
        return 2.0 * Math.PI * f / sampleRate;
    }

    private Biquad set(double sampleRate, double frequency, double q, double nb0, double nb1, double nb2) {
        double w0 = omega(sampleRate, frequency), alpha = Math.sin(w0) / (2.0 * q), na0 = 1.0 + alpha;
        b0 = nb0 / na0;
        b1 = nb1 / na0;
        b2 = nb2 / na0;
        a1 = -2.0 * Math.cos(w0) / na0;
        a2 = (1.0 - alpha) / na0;
        return this;
    }

    public double process(int channel, double x) {
        double y = b0 * x + z1[channel];
        z1[channel] = b1 * x - a1 * y + z2[channel];
        z2[channel] = b2 * x - a2 * y;
        return y;
    }

    public void reset() {
        Arrays.fill(z1, 0.0);
        Arrays.fill(z2, 0.0);
    }
}
