/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.dsp;

/** streaming separation of stereo into 4 stems (vocals, drums, bass, other) with soft spectral masks */
public final class StemSeparator {

    public static final int VOCALS = 0;
    public static final int DRUMS = 1;
    public static final int BASS = 2;
    public static final int OTHER = 3;
    public static final int STEM_COUNT = 4;

    public static final int FFT_SIZE = 2048;
    public static final int HOP = FFT_SIZE / 4;

    /** masks are fitted with these, change only to refit */
    public static final class Tuning {
        public int timeRadius = 8;
        public int freqRadius = 8;
        public double maskPower = 2.0;
        public int steadyRadius = 24;
        public MaskTable table = StemMasks.table();
    }

    public interface FrameGains {
        boolean gains(long centerFrame, double[] gains);
    }

    private static final double EPS = 1e-12;

    private final Tuning tuning;
    private final int bins = FFT_SIZE / 2 + 1;
    private final int history;
    private final int centerDelay;
    private final int latency;
    private final Fft fft = new Fft(FFT_SIZE);
    private final double[] window = new double[FFT_SIZE];

    private final double[] inMid = new double[FFT_SIZE];
    private final double[] inSide = new double[FFT_SIZE];
    private int inPos;
    private long pushed;

    private final double[][] specMidRe, specMidIm, specSideRe, specSideIm;
    private final float[][] mag;
    private final float[][] steadyMag;
    private long frames;

    private final double[] re = new double[FFT_SIZE];
    private final double[] im = new double[FFT_SIZE];
    private final SortedWindows timeWindows, steadyWindows, binWindow;
    private final double[] harmonic = new double[bins];
    private final double[] percussive = new double[bins];
    private final double[] steady = new double[bins];
    private final double[] binGain = new double[bins];
    private final double[][] maskMid = new double[STEM_COUNT][bins];
    private final double[][] maskSide = new double[STEM_COUNT][bins];

    private final double[][] outMid, outSide;
    private final int outMask;

    private FrameGains frameGains;
    private int unweighted = -1;
    private final double[] hRatio = new double[bins];
    private final double[] center = new double[bins];
    private final double[] steadiness = new double[bins];
    private final int[] bandOfBin = new int[bins];

    public StemSeparator(double sampleRate) {
        this(sampleRate, new Tuning());
    }

    public StemSeparator(double sampleRate, Tuning tuning) {
        this.tuning = tuning;
        // long median looks further back than short, never ahead, so no latency
        history = tuning.timeRadius + Math.max(tuning.timeRadius, 2 * tuning.steadyRadius) + 1;
        centerDelay = tuning.timeRadius;
        latency = tuning.timeRadius * HOP + FFT_SIZE - 1;
        timeWindows = new SortedWindows(bins, 2 * tuning.timeRadius + 1);
        steadyWindows = new SortedWindows(bins, 2 * tuning.steadyRadius + 1);
        binWindow = new SortedWindows(1, 2 * tuning.freqRadius + 1);
        timeWindows.fillZero();
        steadyWindows.fillZero();
        for (int i = 0; i < FFT_SIZE; i++) {
            window[i] = Math.sqrt(0.5 - 0.5 * Math.cos(2.0 * Math.PI * i / FFT_SIZE));
        }
        specMidRe = new double[history][bins];
        specMidIm = new double[history][bins];
        specSideRe = new double[history][bins];
        specSideIm = new double[history][bins];
        mag = new float[history][bins];
        steadyMag = new float[history][bins];
        double binHz = sampleRate / FFT_SIZE;
        for (int k = 0; k < bins; k++) {
            bandOfBin[k] = MaskTable.bandOf(k * binHz);
        }
        int size = Integer.highestOneBit(2 * FFT_SIZE - 1) << 1;
        outMid = new double[STEM_COUNT][size];
        outSide = new double[STEM_COUNT][size];
        outMask = size - 1;
    }

    public int latencyFrames() {
        return latency;
    }

    public void setFrameGains(FrameGains frameGains) {
        this.frameGains = frameGains;
    }

    public void setUnweighted(int stem) {
        unweighted = stem;
    }

    public void reset() {
        for (double[][] all : new double[][][]{{inMid, inSide}, specMidRe, specMidIm, specSideRe, specSideIm, outMid, outSide}) {
            for (double[] a : all) java.util.Arrays.fill(a, 0.0);
        }
        for (float[][] all : new float[][][]{mag, steadyMag}) for (float[] a : all) java.util.Arrays.fill(a, 0f);
        timeWindows.fillZero();
        steadyWindows.fillZero();
        inPos = 0;
        pushed = frames = 0;
    }

    // push one frame, pull stems of frame latencyFrames() earlier, silent before that much input
    public void next(double mid, double side, double[] stemMid, double[] stemSide) {
        inMid[inPos] = mid;
        inSide[inPos] = side;
        inPos = (inPos + 1) & (FFT_SIZE - 1);
        pushed++;
        if (pushed % HOP == 0) analyze();
        long outFrame = pushed - 1 - latency;
        int slot = (int) (outFrame & outMask);
        for (int s = 0; s < STEM_COUNT; s++) {
            stemMid[s] = outFrame < 0 ? 0.0 : outMid[s][slot];
            stemSide[s] = outFrame < 0 ? 0.0 : outSide[s][slot];
            if (outFrame >= 0) outMid[s][slot] = outSide[s][slot] = 0.0;
        }
    }

    private void analyze() {
        for (int i = 0; i < FFT_SIZE; i++) {
            int j = (inPos + i) & (FFT_SIZE - 1);
            re[i] = inMid[j] * window[i];
            im[i] = inSide[j] * window[i];
        }
        fft.transform(re, im);
        int slot = (int) (frames % history);
        double[] mr = specMidRe[slot], mi = specMidIm[slot], sr = specSideRe[slot], si = specSideIm[slot];
        float[] m = mag[slot];
        long gone = frames - (2 * tuning.timeRadius + 1);
        float[] left = gone < 0 ? null : mag[(int) (gone % history)];
        for (int k = 0; k < bins; k++) {
            int n = (FFT_SIZE - k) & (FFT_SIZE - 1);
            mr[k] = 0.5 * (re[k] + re[n]);
            mi[k] = 0.5 * (im[k] - im[n]);
            sr[k] = 0.5 * (im[k] + im[n]);
            si[k] = -0.5 * (re[k] - re[n]);
            float level = (float) Math.sqrt(mr[k] * mr[k] + mi[k] * mi[k] + sr[k] * sr[k] + si[k] * si[k]);
            timeWindows.replace(k, left == null ? 0f : left[k], level);
            m[k] = level;
        }
        frames++;
        long center = frames - 1 - centerDelay;
        if (center < 0) return;
        separate(center);
    }

    private void separate(long frame) {
        Tuning t = tuning;
        int slot = (int) (frame % history);
        float[] m = mag[slot];
        for (int k = 0; k < bins; k++) harmonic[k] = timeWindows.middle(k);
        int fr = t.freqRadius;
        binWindow.clear();
        for (int j = 0; j < Math.min(fr, bins); j++) binWindow.insert(0, m[j]);
        for (int k = 0; k < bins; k++) {
            int gone = k - fr - 1, come = k + fr;
            if (gone >= 0 && come < bins) binWindow.replace(0, m[gone], m[come]);
            else if (gone >= 0) binWindow.remove(0, m[gone]);
            else if (come < bins) binWindow.insert(0, m[come]);
            percussive[k] = binWindow.middle(0);
        }
        float[] st = steadyMag[slot];
        long gone = frame - (2 * t.steadyRadius + 1);
        float[] left = gone < 0 ? null : steadyMag[(int) (gone % history)];
        for (int k = 0; k < bins; k++) {
            float level = (float) harmonic[k];
            steadyWindows.replace(k, left == null ? 0f : left[k], level);
            st[k] = level;
            steady[k] = steadyWindows.middle(k);
        }

        double[] mr = specMidRe[slot], mi = specMidIm[slot], sre = specSideRe[slot], sim = specSideIm[slot];
        double p = t.maskPower;
        for (int k = 0; k < bins; k++) {
            double hp = p == 2.0 ? harmonic[k] * harmonic[k] : Math.pow(harmonic[k], p);
            double pp = p == 2.0 ? percussive[k] * percussive[k] : Math.pow(percussive[k], p);
            hRatio[k] = (hp + EPS) / (hp + pp + 2.0 * EPS);
            double midPow = mr[k] * mr[k] + mi[k] * mi[k];
            double sidePow = sre[k] * sre[k] + sim[k] * sim[k];
            center[k] = (midPow + EPS) / (midPow + sidePow + 2.0 * EPS);
            steadiness[k] = Math.min(1.0, steady[k] / Math.max(EPS, harmonic[k]));
        }
        long first = frame * HOP - (FFT_SIZE - HOP);
        for (int k = 0; k < bins; k++) {
            t.table.masks(bandOfBin[k], hRatio[k], center[k], steadiness[k], maskMid, maskSide, k);
        }

        boolean weighted = frameGains != null && frameGains.gains(first + FFT_SIZE / 2, binGain);
        for (int s = 0; s < STEM_COUNT; s++) {
            double[] gm = maskMid[s], gs = maskSide[s];
            for (int k = 0; k < bins; k++) {
                double w = weighted && s != unweighted ? binGain[k] : 1.0;
                double am = gm[k] * w, as = gs[k] * w;
                double ymr = am * mr[k], ymi = am * mi[k], ysr = as * sre[k], ysi = as * sim[k];
                re[k] = ymr - ysi;
                im[k] = -(ymi + ysr);
                if (k > 0 && k < FFT_SIZE / 2) {
                    int n = FFT_SIZE - k;
                    re[n] = ymr + ysi;
                    im[n] = -(-ymi + ysr);
                }
            }
            fft.transform(re, im);
            double scale = 0.5 / FFT_SIZE;
            double[] om = outMid[s], os = outSide[s];
            for (int i = 0; i < FFT_SIZE; i++) {
                long at = first + i;
                if (at < 0) continue;
                int o = (int) (at & outMask);
                double w = window[i] * scale;
                om[o] += re[i] * w;
                os[o] -= im[i] * w;
            }
        }
    }
}
