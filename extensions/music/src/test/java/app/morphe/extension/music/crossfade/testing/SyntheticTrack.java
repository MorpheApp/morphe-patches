/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.testing;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/** simple four on the floor tracks with known truth, tempo, downbeats, sections, silences, fade out, sung melody */
public final class SyntheticTrack {

    public static final int SAMPLE_RATE = 44100;
    public static final int CHANNELS = 2;

    public static final class Part {
        final int bars;
        final boolean kick, hats, bass, pad, vocal;
        final double level;
        boolean sweep, downsweep, impact;

        Part(int bars, boolean kick, boolean hats, boolean bass, boolean pad, boolean vocal, double level) {
            this.bars = bars;
            this.kick = kick;
            this.hats = hats;
            this.bass = bass;
            this.pad = pad;
            this.vocal = vocal;
            this.level = level;
        }
    }

    private double bpm = 120.0;
    private double rootHz = 55.0;
    private double leadingSilence = 0.0;
    private double trailingSilence = 0.0;
    private double fadeOutSeconds = 0.0;
    private long seed = 1;
    private boolean widePads;
    private final List<Part> parts = new ArrayList<>();

    public double firstDownbeat;
    public double musicEnd;
    public double fadeOutStart = Double.NaN;
    public final List<double[]> vocalSpans = new ArrayList<>();
    public final List<Double> partStarts = new ArrayList<>();

    public SyntheticTrack bpm(double bpm) { this.bpm = bpm; return this; }
    public SyntheticTrack root(double hz) { this.rootHz = hz; return this; }
    public SyntheticTrack leadingSilence(double s) { this.leadingSilence = s; return this; }
    public SyntheticTrack trailingSilence(double s) { this.trailingSilence = s; return this; }
    public SyntheticTrack fadeOut(double s) { this.fadeOutSeconds = s; return this; }
    public SyntheticTrack seed(long seed) { this.seed = seed; return this; }
    // pads spread across the stereo field like a mixed record, vocal stays centered
    public SyntheticTrack widePads() { this.widePads = true; return this; }

    public SyntheticTrack full(int bars, boolean vocal) {
        parts.add(new Part(bars, true, true, true, true, vocal, 1.0));
        return this;
    }

    public SyntheticTrack quiet(int bars) {
        parts.add(new Part(bars, false, true, false, true, false, 0.4));
        return this;
    }

    public SyntheticTrack part(int bars, boolean kick, boolean hats, boolean bass, boolean pad,
                               boolean vocal, double level) {
        parts.add(new Part(bars, kick, hats, bass, pad, vocal, level));
        return this;
    }

    // only a noise sweep rising into the next part, music dropped out
    public SyntheticTrack sweep(int bars) {
        Part p = new Part(bars, false, false, false, false, false, 1.0);
        p.sweep = true;
        parts.add(p);
        return this;
    }

    // beat gone, a filter closing on noise over the held pad into the next part
    public SyntheticTrack downsweep(int bars) {
        Part p = new Part(bars, false, false, false, true, false, 1.0);
        p.downsweep = true;
        parts.add(p);
        return this;
    }

    // a hit with a long sub boom on the first downbeat of the last part
    public SyntheticTrack impact() {
        parts.get(parts.size() - 1).impact = true;
        return this;
    }

    public double beatSeconds() {
        return 60.0 / bpm;
    }

    public double barSeconds() {
        return 4.0 * beatSeconds();
    }

    public float[] render() {
        int totalBars = 0;
        for (Part p : parts) totalBars += p.bars;
        double musicSeconds = totalBars * barSeconds();
        firstDownbeat = leadingSilence;
        musicEnd = leadingSilence + musicSeconds;
        double total = musicEnd + trailingSilence;
        int frames = (int) Math.ceil(total * SAMPLE_RATE);
        float[] out = new float[frames * CHANNELS];
        Random random = new Random(seed);
        double beat = beatSeconds();
        if (fadeOutSeconds > 0) fadeOutStart = musicEnd - fadeOutSeconds;

        double t0 = leadingSilence;
        vocalSpans.clear();
        partStarts.clear();
        for (Part p : parts) {
            partStarts.add(t0);
            if (p.sweep) addSweep(out, t0, p.bars * barSeconds(), random);
            if (p.downsweep) addDownsweep(out, t0, p.bars * barSeconds(), random);
            if (p.impact) addImpact(out, t0, random);
            int beats = p.bars * 4;
            for (int b = 0; b < beats; b++) {
                double bt = t0 + b * beat;
                boolean downbeat = b % 4 == 0;
                if (p.kick) addKick(out, bt, p.level * (downbeat ? 0.9 : 0.6));
                if (p.hats) addHat(out, bt + beat / 2.0, p.level * 0.12, random);
                if (p.bass) addTone(out, bt, beat * 0.9, rootHz * ((b / 8) % 2 == 0 ? 1.0 : 1.335), p.level * 0.25, 0.01);
            }
            for (int bar = 0; bar < p.bars; bar++) {
                double bt = t0 + bar * barSeconds();
                if (p.pad) {
                    double chord = rootHz * 4 * (bar % 4 < 2 ? 1.0 : 1.122);
                    for (double ratio : new double[]{1.0, 1.26, 1.498}) {
                        if (widePads) {
                            addWideTone(out, bt, barSeconds(), chord * ratio, p.level * 0.05, 0.2);
                        } else {
                            addTone(out, bt, barSeconds(), chord * ratio, p.level * 0.05, 0.2);
                        }
                    }
                }
                if (p.vocal && bar % 4 != 3) {
                    // sung line, three bars on, one bar breath
                    double start = bt + beat * 0.5;
                    double len = barSeconds() - beat;
                    addVibratoTone(out, start, len, rootHz * 8 * (bar % 2 == 0 ? 1.0 : 1.189), p.level * 0.08);
                    addVocalSpan(start, start + len);
                }
            }
            t0 += p.bars * barSeconds();
        }

        float peak = 0f;
        for (float v : out) peak = Math.max(peak, Math.abs(v));
        if (peak > 0f) {
            // about 3 dB under full scale like mastered music, safe from clipping when written
            float gain = 0.7f / peak;
            for (int i = 0; i < out.length; i++) out[i] *= gain;
        }

        if (fadeOutSeconds > 0) {
            for (int f = 0; f < frames; f++) {
                double t = (double) f / SAMPLE_RATE;
                if (t < fadeOutStart) continue;
                double g = t >= musicEnd ? 0.0 : Math.pow(1.0 - (t - fadeOutStart) / fadeOutSeconds, 2.0);
                out[f * 2] *= (float) g;
                out[f * 2 + 1] *= (float) g;
            }
        }
        return out;
    }

    private void addVocalSpan(double start, double end) {
        if (!vocalSpans.isEmpty()) {
            double[] last = vocalSpans.get(vocalSpans.size() - 1);
            if (start - last[1] < 0.05) {
                last[1] = end;
                return;
            }
        }
        vocalSpans.add(new double[]{start, end});
    }

    // synced lyrics for vocal spans, one lrc line per span
    public String toLrc() {
        StringBuilder sb = new StringBuilder();
        int i = 1;
        for (double[] span : vocalSpans) {
            sb.append(lrcTime(span[0])).append("Line ").append(i++).append('\n');
            sb.append(lrcTime(span[1])).append('\n');
        }
        return sb.toString();
    }

    private static String lrcTime(double t) {
        int m = (int) (t / 60);
        double s = t - m * 60;
        return String.format(Locale.US, "[%02d:%05.2f]", m, s);
    }

    private static void addKick(float[] out, double t, double gain) {
        int start = (int) Math.round(t * SAMPLE_RATE);
        int len = (int) (0.35 * SAMPLE_RATE);
        double phase = 0.0;
        for (int i = 0; i < len; i++) {
            int f = start + i;
            if (f * 2 + 1 >= out.length) break;
            double time = (double) i / SAMPLE_RATE;
            double freq = 50.0 + 90.0 * Math.exp(-time * 30.0);
            phase += 2 * Math.PI * freq / SAMPLE_RATE;
            double v = Math.sin(phase) * Math.exp(-time * 9.0) * gain;
            out[f * 2] += (float) v;
            out[f * 2 + 1] += (float) v;
        }
    }

    private static void addSweep(float[] out, double t, double len, Random random) {
        int start = (int) Math.round(t * SAMPLE_RATE);
        int n = (int) (len * SAMPLE_RATE);
        double prev = 0.0;
        for (int i = 0; i < n; i++) {
            int f = start + i;
            if (f * 2 + 1 >= out.length) break;
            double noise = random.nextDouble() * 2 - 1;
            double hp = noise - prev;
            prev = noise;
            double v = hp * (0.08 + 0.12 * i / n);
            out[f * 2] += (float) v;
            out[f * 2 + 1] += (float) v;
        }
    }

    // noise thru a 24 dB/oct lowpass like a synth filter, cutoff falls from 6 kHz to 150 Hz
    private static void addDownsweep(float[] out, double t, double len, Random random) {
        int start = (int) Math.round(t * SAMPLE_RATE);
        int n = (int) (len * SAMPLE_RATE);
        double[] y = new double[4];
        for (int i = 0; i < n; i++) {
            int f = start + i;
            if (f * 2 + 1 >= out.length) break;
            double cutoff = 6000.0 * Math.pow(150.0 / 6000.0, (double) i / n);
            double k = 1.0 - Math.exp(-2.0 * Math.PI * cutoff / SAMPLE_RATE);
            double x = random.nextDouble() * 2 - 1;
            for (int j = 0; j < y.length; j++) x = y[j] += k * (x - y[j]);
            double v = x * 0.6;
            out[f * 2] += (float) v;
            out[f * 2 + 1] += (float) v;
        }
    }

    private static void addImpact(float[] out, double t, Random random) {
        int start = (int) Math.round(t * SAMPLE_RATE);
        int len = (int) (3.0 * SAMPLE_RATE);
        double phase = 0.0;
        for (int i = 0; i < len; i++) {
            int f = start + i;
            if (f * 2 + 1 >= out.length) break;
            double time = (double) i / SAMPLE_RATE;
            double freq = 40.0 + 120.0 * Math.exp(-time * 20.0);
            phase += 2 * Math.PI * freq / SAMPLE_RATE;
            double v = Math.sin(phase) * Math.exp(-time * 2.5)
                    + (random.nextDouble() * 2 - 1) * 0.5 * Math.exp(-time * 40.0);
            out[f * 2] += (float) v;
            out[f * 2 + 1] += (float) v;
        }
    }

    private static void addHat(float[] out, double t, double gain, Random random) {
        int start = (int) Math.round(t * SAMPLE_RATE);
        int len = (int) (0.05 * SAMPLE_RATE);
        double prev = 0.0;
        for (int i = 0; i < len; i++) {
            int f = start + i;
            if (f * 2 + 1 >= out.length) break;
            double noise = random.nextDouble() * 2 - 1;
            double hp = noise - prev;
            prev = noise;
            double v = hp * Math.exp(-(double) i / SAMPLE_RATE * 80.0) * gain;
            out[f * 2] += (float) v;
            out[f * 2 + 1] += (float) (v * 0.8);
        }
    }

    private static void addTone(float[] out, double t, double len, double freq, double gain, double attack) {
        int start = (int) Math.round(t * SAMPLE_RATE);
        int n = (int) (len * SAMPLE_RATE);
        for (int i = 0; i < n; i++) {
            int f = start + i;
            if (f * 2 + 1 >= out.length) break;
            double time = (double) i / SAMPLE_RATE;
            double env = Math.min(1.0, time / Math.max(1e-3, attack)) * Math.min(1.0, (len - time) / 0.02);
            double v = Math.sin(2 * Math.PI * freq * time) * env * gain;
            out[f * 2] += (float) v;
            out[f * 2 + 1] += (float) v;
        }
    }

    // sine left, cosine right, as loud in the side channel as in the mid
    private static void addWideTone(float[] out, double t, double len, double freq, double gain, double attack) {
        int start = (int) Math.round(t * SAMPLE_RATE);
        int n = (int) (len * SAMPLE_RATE);
        for (int i = 0; i < n; i++) {
            int f = start + i;
            if (f * 2 + 1 >= out.length) break;
            double time = (double) i / SAMPLE_RATE;
            double env = Math.min(1.0, time / Math.max(1e-3, attack)) * Math.min(1.0, (len - time) / 0.02);
            double phase = 2 * Math.PI * freq * time;
            out[f * 2] += (float) (Math.sin(phase) * env * gain);
            out[f * 2 + 1] += (float) (Math.cos(phase) * env * gain);
        }
    }

    private static void addVibratoTone(float[] out, double t, double len, double freq, double gain) {
        int start = (int) Math.round(t * SAMPLE_RATE);
        int n = (int) (len * SAMPLE_RATE);
        double phase = 0.0;
        for (int i = 0; i < n; i++) {
            int f = start + i;
            if (f * 2 + 1 >= out.length) break;
            double time = (double) i / SAMPLE_RATE;
            double fr = freq * (1.0 + 0.01 * Math.sin(2 * Math.PI * 5.5 * time));
            phase += 2 * Math.PI * fr / SAMPLE_RATE;
            double env = Math.min(1.0, time / 0.05) * Math.min(1.0, (len - time) / 0.08);
            double v = (Math.sin(phase) + 0.4 * Math.sin(2 * phase) + 0.2 * Math.sin(3 * phase)) * env * gain;
            out[f * 2] += (float) v;
            out[f * 2 + 1] += (float) v;
        }
    }
}
