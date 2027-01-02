/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.dsp;

/** 3 band linkwitz riley crossover (24 dB/oct) */
public final class BandSplitter {

    public static final int LOW = 0;
    public static final int MID = 1;
    public static final int HIGH = 2;
    public static final int BAND_COUNT = 3;

    private final Biquad lowLp1, lowLp2, lowHp1, lowHp2;
    private final Biquad highLp1, highLp2, highHp1, highHp2;
    private final Biquad lowAllPass;

    public BandSplitter(int channels, double sampleRate, double lowCrossoverHz, double highCrossoverHz) {
        if (highCrossoverHz <= lowCrossoverHz) {
            throw new IllegalArgumentException("highCrossoverHz must be above lowCrossoverHz");
        }
        double q = Biquad.BUTTERWORTH_Q;
        lowLp1 = Biquad.lowPass(channels, sampleRate, lowCrossoverHz, q);
        lowLp2 = Biquad.lowPass(channels, sampleRate, lowCrossoverHz, q);
        lowHp1 = Biquad.highPass(channels, sampleRate, lowCrossoverHz, q);
        lowHp2 = Biquad.highPass(channels, sampleRate, lowCrossoverHz, q);
        highLp1 = Biquad.lowPass(channels, sampleRate, highCrossoverHz, q);
        highLp2 = Biquad.lowPass(channels, sampleRate, highCrossoverHz, q);
        highHp1 = Biquad.highPass(channels, sampleRate, highCrossoverHz, q);
        highHp2 = Biquad.highPass(channels, sampleRate, highCrossoverHz, q);
        lowAllPass = Biquad.allPass(channels, sampleRate, highCrossoverHz, q);
    }

    public void split(int channel, double x, double[] out) {
        double low = lowLp2.process(channel, lowLp1.process(channel, x));
        double rest = lowHp2.process(channel, lowHp1.process(channel, x));
        out[MID] = highLp2.process(channel, highLp1.process(channel, rest));
        out[HIGH] = highHp2.process(channel, highHp1.process(channel, rest));
        out[LOW] = lowAllPass.process(channel, low);
    }

    public void reset() {
        lowLp1.reset();
        lowLp2.reset();
        lowHp1.reset();
        lowHp2.reset();
        highLp1.reset();
        highLp2.reset();
        highHp1.reset();
        highHp2.reset();
        lowAllPass.reset();
    }
}
