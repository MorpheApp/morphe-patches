/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade;

import java.util.Arrays;

import app.morphe.extension.music.crossfade.output.PeakLimiter;
import app.morphe.extension.music.crossfade.dsp.BandSplitter;
import app.morphe.extension.music.crossfade.dsp.Biquad;
import app.morphe.extension.music.crossfade.dsp.StemSeparator;
import app.morphe.extension.music.crossfade.dsp.TransientDetector;
import app.morphe.extension.music.crossfade.plan.DeckAutomation;
import app.morphe.extension.music.crossfade.plan.Envelope;
import app.morphe.extension.music.crossfade.plan.TransitionSettings;

/**
 * applies a DeckAutomation to one player's audio in place on interleaved float pcm
 * one per player ahead of sonic, so position is deck media time
 */
public final class DeckProcessor {

    public static final double WARM_UP_SECONDS = 0.5;
    public static final double WET_RAMP_SECONDS = 0.02;
    private static final int BLOCK_FRAMES = 32;

    private static final double HIGH_PASS_OPEN_HZ = 20.0;
    private static final double HIGH_PASS_CLOSED_HZ = 8000.0;
    private static final double HIGH_PASS_Q = 1.0;

    private static final double[] TRANSIENT_TIME_SCALE = {2.5, 1.0, 0.5};

    private final int sampleRate;
    private final int channels;
    private final BandSplitter splitter;
    private final TransientDetector[] detectors = new TransientDetector[BandSplitter.BAND_COUNT];
    private final double wetStep;

    private volatile DeckAutomation automation = DeckAutomation.IDENTITY;
    private long positionFrames;
    private double wet;
    private boolean splitRunning;

    private final double[][] bandSamples;
    private final double[] bandGain = new double[BandSplitter.BAND_COUNT];
    private final double[] g0 = new double[BandSplitter.BAND_COUNT];
    private final double[] g1 = new double[BandSplitter.BAND_COUNT];
    private final double[] centerGain = new double[BandSplitter.BAND_COUNT];
    private final boolean midSide;

    private final StemSeparator separator;
    private final int latency;
    private final float[] dryDelay;
    private int dryPos;
    private long separatorBase;
    private final double[] stemMid = new double[StemSeparator.STEM_COUNT];
    private final double[] stemSide = new double[StemSeparator.STEM_COUNT];
    private final double[] lowWeight, midWeight, highWeight;

    private final Biquad highPass;
    private boolean highPassRunning;
    // a song limited to full scale peaks well past it once split or its bass swept out, filters shift what added up flat
    private final PeakLimiter peaks;
    private float[] own = new float[0];
    private int ownAt;

    public static DeckProcessor forSettings(int sampleRate, int channels, TransitionSettings s) {
        return new DeckProcessor(sampleRate, channels, s.lowCrossoverHz, s.highCrossoverHz, s.transientSensitivity,
                s.separation == TransitionSettings.Separation.STEMS);
    }

    public DeckProcessor(int sampleRate, int channels, double lowCrossoverHz, double highCrossoverHz,
                         double transientSensitivity, boolean stems) {
        this.sampleRate = sampleRate;
        this.channels = channels;
        splitter = new BandSplitter(channels, sampleRate, lowCrossoverHz, highCrossoverHz);
        for (int b = 0; b < detectors.length; b++) {
            detectors[b] = new TransientDetector(sampleRate, TRANSIENT_TIME_SCALE[b], transientSensitivity);
        }
        wetStep = 1.0 / Math.max(1.0, WET_RAMP_SECONDS * sampleRate);
        bandSamples = new double[channels][BandSplitter.BAND_COUNT];
        midSide = channels == 2;
        highPass = new Biquad(channels);
        peaks = new PeakLimiter(sampleRate, channels);

        if (stems && midSide) {
            separator = new StemSeparator(sampleRate);
            latency = separator.latencyFrames();
            dryDelay = new float[(latency + 1) * 2];
            int bins = StemSeparator.FFT_SIZE / 2 + 1;
            lowWeight = new double[bins];
            midWeight = new double[bins];
            highWeight = new double[bins];
            for (int k = 0; k < bins; k++) {
                double f = (double) k * sampleRate / StemSeparator.FFT_SIZE;
                double lp = 1.0 / (1.0 + Math.pow(f / lowCrossoverHz, 4.0));
                double hp = 1.0 - 1.0 / (1.0 + Math.pow(f / highCrossoverHz, 4.0));
                lowWeight[k] = lp;
                highWeight[k] = (1.0 - lp) * hp;
                midWeight[k] = (1.0 - lp) * (1.0 - hp);
            }
            separator.setFrameGains(this::bandGains);
        } else {
            separator = null;
            latency = 0;
            dryDelay = null;
            lowWeight = midWeight = highWeight = null;
        }
    }

    // output trails input, 0 for bands and about 140 ms for stems
    public int latencyFrames() {
        return latency;
    }

    public void setAutomation(DeckAutomation automation) {
        this.automation = automation == null ? DeckAutomation.IDENTITY : automation;
    }

    public DeckAutomation automation() {
        return automation;
    }

    public void setPositionSeconds(double seconds) {
        positionFrames = Math.round(seconds * sampleRate);
        highPass.reset();
        highPassRunning = false;
        peaks.reset();
        DeckAutomation a = automation;
        // landing in the window starts the split right away instead of blending in late
        wet = a.usesSplit() && seconds >= a.splitFrom && seconds <= a.splitUntil ? 1.0 : 0.0;
        splitRunning = wet > 0.0;
        if (separator == null) {
            resetFilters();
            return;
        }
        Arrays.fill(dryDelay, 0f);
        dryPos = 0;
        separator.reset();
        separatorBase = positionFrames;
    }

    private void resetFilters() {
        splitter.reset();
        for (TransientDetector d : detectors) d.reset();
    }

    public void process(float[] buffer, int offset, int frames) {
        final DeckAutomation a = automation;
        int done = 0;
        boolean changed = false;
        if (own.length < frames) own = new float[frames];
        while (done < frames) {
            int n = Math.min(BLOCK_FRAMES, frames - done);
            ownAt = done;
            if (separator != null) processStemsBlock(a, buffer, offset + done * channels, n);
            else processBlock(a, buffer, offset + done * channels, n);
            highPassBlock(a, buffer, offset + done * channels, n);
            changed |= wet > 0.0 || highPassRunning;
            done += n;
            positionFrames += n;
        }
        peaks.process(buffer, offset / channels, frames, changed ? own : null);
    }

    private static boolean warmsUp(DeckAutomation a, double t0, double t1) {
        return a.usesSplit() && t1 >= a.splitFrom - WARM_UP_SECONDS && t0 <= a.splitUntil + WET_RAMP_SECONDS * 2;
    }

    private static double wetTarget(DeckAutomation a, double t0, double t1) {
        return a.usesSplit() && t1 >= a.splitFrom - WET_RAMP_SECONDS && t0 <= a.splitUntil ? 1.0 : 0.0;
    }

    private void stepWet(double target) {
        wet = wet < target ? Math.min(target, wet + wetStep) : Math.max(target, wet - wetStep);
    }

    private void keepOwn(float[] buffer, int offset, int frames) {
        for (int f = 0; f < frames; f++) {
            float peak = 0f;
            for (int ch = 0; ch < channels; ch++) peak = Math.max(peak, Math.abs(buffer[offset + f * channels + ch]));
            own[ownAt + f] = peak;
        }
    }

    private void processBlock(DeckAutomation a, float[] buffer, int offset, int frames) {
        double t0 = (double) positionFrames / sampleRate;
        double t1 = (double) (positionFrames + frames) / sampleRate;

        double m0 = a.master.valueAt(t0);
        double m1 = a.master.valueAt(t1);

        boolean inWarmup = warmsUp(a, t0, t1);
        double wetTarget = wetTarget(a, t0, t1);

        if (!inWarmup && wet <= 0.0) {
            if (splitRunning) resetFilters();
            splitRunning = false;
            applyMasterOnly(buffer, offset, frames, m0, m1);
            keepOwn(buffer, offset, frames);
            return;
        }
        splitRunning = true;
        keepOwn(buffer, offset, frames);

        final int bands = BandSplitter.BAND_COUNT;
        Envelope[] lanes = {a.low, a.mid, a.high};
        for (int b = 0; b < bands; b++) {
            g0[b] = lanes[b].valueAt(t0);
            g1[b] = lanes[b].valueAt(t1);
        }
        double tr0 = a.transients.valueAt(t0), tr1 = a.transients.valueAt(t1);
        double su0 = a.sustain.valueAt(t0), su1 = a.sustain.valueAt(t1);
        double le0 = a.lead.valueAt(t0), le1 = a.lead.valueAt(t1);

        for (int f = 0; f < frames; f++) {
            double k = (f + 0.5) / frames;
            double master = m0 + (m1 - m0) * k;
            double tr = tr0 + (tr1 - tr0) * k;
            double su = su0 + (su1 - su0) * k;
            double le = le0 + (le1 - le0) * k;
            int base = offset + f * channels;
            own[ownAt + f] *= (float) master;

            if (midSide) {
                double l = buffer[base], r = buffer[base + 1];
                splitter.split(0, 0.5 * (l + r), bandSamples[0]);
                splitter.split(1, 0.5 * (l - r), bandSamples[1]);
            } else {
                for (int ch = 0; ch < channels; ch++) splitter.split(ch, buffer[base + ch], bandSamples[ch]);
            }

            stepWet(wetTarget);

            for (int b = 0; b < bands; b++) {
                double level = 0.0;
                if (midSide) {
                    level = Math.abs(bandSamples[0][b]) + Math.abs(bandSamples[1][b]);
                } else {
                    for (int ch = 0; ch < channels; ch++) {
                        level = Math.max(level, Math.abs(bandSamples[ch][b]));
                    }
                }
                double w = detectors[b].next(level);
                double g = g0[b] + (g1[b] - g0[b]) * k;
                bandGain[b] = g * (w * tr + (1.0 - w) * su);
                centerGain[b] = b == BandSplitter.LOW ? bandGain[b] : g * (w * tr + (1.0 - w) * su * le);
            }

            if (midSide) {
                double m = 0.0, sd = 0.0;
                for (int b = 0; b < bands; b++) {
                    m += bandSamples[0][b] * centerGain[b];
                    sd += bandSamples[1][b] * bandGain[b];
                }
                double l = buffer[base], r = buffer[base + 1];
                buffer[base] = (float) ((wet * (m + sd) + (1.0 - wet) * l) * master);
                buffer[base + 1] = (float) ((wet * (m - sd) + (1.0 - wet) * r) * master);
            } else {
                for (int ch = 0; ch < channels; ch++) {
                    double processed = 0.0;
                    for (int b = 0; b < bands; b++) processed += bandSamples[ch][b] * centerGain[b];
                    double dry = buffer[base + ch];
                    buffer[base + ch] = (float) ((wet * processed + (1.0 - wet) * dry) * master);
                }
            }
        }
    }

    private boolean bandGains(long centerFrame, double[] gains) {
        DeckAutomation a = automation;
        double t = (double) (separatorBase + centerFrame) / sampleRate;
        double lo = a.low.valueAt(t), mi = a.mid.valueAt(t), hi = a.high.valueAt(t);
        if (lo == 1.0 && mi == 1.0 && hi == 1.0) return false;
        for (int k = 0; k < gains.length; k++) gains[k] = lo * lowWeight[k] + mi * midWeight[k] + hi * highWeight[k];
        return true;
    }

    private void processStemsBlock(DeckAutomation a, float[] buffer, int offset, int frames) {
        double lag = (double) latency / sampleRate;
        double t0 = (double) positionFrames / sampleRate - lag;
        double t1 = (double) (positionFrames + frames) / sampleRate - lag;
        double m0 = a.master.valueAt(t0), m1 = a.master.valueAt(t1);

        boolean run = warmsUp(a, t0, t1 + lag);
        double wetTarget = wetTarget(a, t0, t1);
        if ((run || wet > 0.0) && !splitRunning) {
            separator.reset();
            separatorBase = positionFrames;
        }
        splitRunning = run || wet > 0.0;

        double tr0 = a.transients.valueAt(t0), tr1 = a.transients.valueAt(t1);
        double su0 = a.sustain.valueAt(t0), su1 = a.sustain.valueAt(t1);
        double le0 = a.lead.valueAt(t0), le1 = a.lead.valueAt(t1);
        boolean voice = a.vocals != null;
        double vo0 = voice ? a.vocals.valueAt(t0) : 0.0, vo1 = voice ? a.vocals.valueAt(t1) : 0.0;
        separator.setUnweighted(voice ? StemSeparator.VOCALS : -1);
        int ring = latency + 1;
        for (int f = 0; f < frames; f++) {
            int base = offset + f * 2;
            double l = buffer[base], r = buffer[base + 1];
            int w = dryPos * 2;
            int rd = ((dryPos + 1) % ring) * 2;
            dryDelay[w] = (float) l;
            dryDelay[w + 1] = (float) r;
            double dl = dryDelay[rd], dr = dryDelay[rd + 1];
            dryPos = (dryPos + 1) % ring;

            double k = (f + 0.5) / frames;
            double master = m0 + (m1 - m0) * k;
            own[ownAt + f] = (float) (Math.max(Math.abs(dl), Math.abs(dr)) * master);
            if (!splitRunning) {
                buffer[base] = (float) (dl * master);
                buffer[base + 1] = (float) (dr * master);
                continue;
            }
            separator.next(0.5 * (l + r), 0.5 * (l - r), stemMid, stemSide);
            stepWet(wetTarget);
            double tr = tr0 + (tr1 - tr0) * k;
            double su = su0 + (su1 - su0) * k;
            double le = le0 + (le1 - le0) * k;
            double gv = voice ? vo0 + (vo1 - vo0) * k : su * le, gd = tr, gb = su, go = su;
            double m = gv * stemMid[StemSeparator.VOCALS] + gd * stemMid[StemSeparator.DRUMS]
                    + gb * stemMid[StemSeparator.BASS] + go * stemMid[StemSeparator.OTHER];
            double sd = gv * stemSide[StemSeparator.VOCALS] + gd * stemSide[StemSeparator.DRUMS]
                    + gb * stemSide[StemSeparator.BASS] + go * stemSide[StemSeparator.OTHER];
            buffer[base] = (float) ((wet * (m + sd) + (1.0 - wet) * dl) * master);
            buffer[base + 1] = (float) ((wet * (m - sd) + (1.0 - wet) * dr) * master);
        }
    }

    private void highPassBlock(DeckAutomation a, float[] buffer, int offset, int frames) {
        if (a.highPass.isUnity() && !highPassRunning) return;
        double t = (positionFrames + 0.5 * frames - latency) / (double) sampleRate;
        double v = a.highPass.valueAt(t);
        if (v >= 1.0) {
            if (highPassRunning) {
                highPass.reset();
                highPassRunning = false;
            }
            return;
        }
        highPassRunning = true;
        double hz = HIGH_PASS_OPEN_HZ * Math.pow(HIGH_PASS_CLOSED_HZ / HIGH_PASS_OPEN_HZ, 1.0 - Math.max(0.0, v));
        highPass.setHighPass(sampleRate, hz, HIGH_PASS_Q);
        for (int f = 0; f < frames; f++) {
            int base = offset + f * channels;
            for (int ch = 0; ch < channels; ch++) buffer[base + ch] = (float) highPass.process(ch, buffer[base + ch]);
        }
    }

    private void applyMasterOnly(float[] buffer, int offset, int frames, double m0, double m1) {
        if (m0 == 1.0 && m1 == 1.0) return;
        for (int f = 0; f < frames; f++) {
            double g = m0 + (m1 - m0) * ((f + 0.5) / frames);
            int base = offset + f * channels;
            for (int ch = 0; ch < channels; ch++) {
                buffer[base + ch] = (float) (buffer[base + ch] * g);
            }
        }
    }
}
