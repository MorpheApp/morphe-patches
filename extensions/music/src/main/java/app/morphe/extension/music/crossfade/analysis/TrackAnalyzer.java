/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.analysis;

import java.util.Arrays;

import app.morphe.extension.music.crossfade.dsp.Fft;
import app.morphe.extension.music.crossfade.dsp.SortedWindows;

/** streaming feature extractor fed from the player's audio as the track plays, no second decode */
public final class TrackAnalyzer {

    public static final int FFT_SIZE = 2048;
    public static final int HOP = 512;

    private static final double LOW_BAND_HZ = 150.0;
    private static final double HIGH_BAND_HZ = 4000.0;
    private static final double KICK_BAND_HZ = 200.0;
    private static final double FLUX_MIN_HZ = 40.0;
    private static final double FLUX_MAX_HZ = 11000.0;
    private static final int FLUX_BANDS = 48;
    // log compression before flux so quiet onsets count
    private static final double FLUX_COMPRESSION = 1000.0;
    // low bins are wider than a semitone
    private static final double CHROMA_MIN_HZ = 200.0;
    private static final double CHROMA_MAX_HZ = 4200.0;
    public static final int CHROMA_BINS = 12;
    private static final double TONAL_MIN_HZ = 200.0;
    private static final double TONAL_MAX_HZ = 5000.0;
    private static final int MEDIAN_RADIUS = 8;
    // frames a mid track analyzer gives before they match the whole track's (window fills, flux has a prev frame, median has all)
    public static final int WARMUP_FRAMES = FFT_SIZE / HOP - 1 + MEDIAN_RADIUS;
    public static final int TAIL_FRAMES = MEDIAN_RADIUS;
    private static final double CENTER_SIDE_RATIO = 0.5;

    private final int sampleRate;
    private final int channels;
    private final Fft fft = new Fft(FFT_SIZE);
    private final double[] window = new double[FFT_SIZE];
    private final double[] ring = new double[FFT_SIZE];
    private final double[] sideRing = new double[FFT_SIZE];
    private int ringFill;
    private int sinceLastHop;
    private final double[] re = new double[FFT_SIZE];
    private final double[] im = new double[FFT_SIZE];
    private final int[] fluxBandOfBin = new int[FFT_SIZE / 2 + 1];
    private final int fluxBandCount;
    private final boolean[] kickFluxBand;
    private final double[] bandMag;
    private final double[] previousLogBand;
    private final int[] chromaOfBin = new int[FFT_SIZE / 2 + 1];
    private final double[] chroma = new double[CHROMA_BINS];
    private boolean hasPrevious;
    private double hopEnergy;
    private final int lowBin, highBin;
    private final int tonalLo, tonalBins;
    private final double binHz;
    private final double[] harmonicMag;
    private final float[][] historyMag, historyPercussive, historyCenter, historySide;
    private final float[] medianScratch = new float[2 * MEDIAN_RADIUS + 1];
    private final SortedWindows timeWindows;
    private final SortedWindows binWindow = new SortedWindows(1, 2 * MEDIAN_RADIUS + 1);
    private final double[] tonalChroma = new double[CHROMA_BINS];

    private final FloatList power = new FloatList();
    private final FloatList lowPower = new FloatList();
    private final FloatList midPower = new FloatList();
    private final FloatList highPower = new FloatList();
    private final FloatList flux = new FloatList();
    private final FloatList lowFlux = new FloatList();
    private final FloatList chromaList = new FloatList();
    private final FloatList centerTonal = new FloatList();
    private final FloatList sideTonal = new FloatList();
    private final FloatList tonalChromaList = new FloatList();

    public TrackAnalyzer(int sampleRate, int channels) {
        this.sampleRate = sampleRate;
        this.channels = channels;
        for (int i = 0; i < FFT_SIZE; i++) {
            window[i] = 0.5 - 0.5 * Math.cos(2.0 * Math.PI * i / FFT_SIZE);
        }
        double binHz = (double) sampleRate / FFT_SIZE;
        lowBin = (int) Math.round(LOW_BAND_HZ / binHz);
        highBin = (int) Math.round(HIGH_BAND_HZ / binHz);
        tonalLo = Math.max(1, (int) Math.round(TONAL_MIN_HZ / binHz));
        tonalBins = Math.min(FFT_SIZE / 2, (int) Math.round(TONAL_MAX_HZ / binHz)) - tonalLo + 1;
        this.binHz = binHz;
        harmonicMag = new double[tonalBins];
        int history = 2 * MEDIAN_RADIUS + 1;
        historyMag = new float[history][tonalBins];
        historyPercussive = new float[history][tonalBins];
        historyCenter = new float[history][tonalBins];
        historySide = new float[history][tonalBins];
        timeWindows = new SortedWindows(tonalBins, history);

        int band = -1;
        int lastEdgeBin = -1;
        java.util.List<Boolean> kick = new java.util.ArrayList<>();
        for (int k = 0; k <= FFT_SIZE / 2; k++) {
            double hz = k * binHz;
            chromaOfBin[k] = hz >= CHROMA_MIN_HZ && hz <= CHROMA_MAX_HZ
                    ? Math.floorMod((int) Math.round(12.0 * Math.log(hz / 440.0) / Math.log(2.0)) + 9, CHROMA_BINS)
                    : -1;
            if (hz < FLUX_MIN_HZ || hz > FLUX_MAX_HZ) {
                fluxBandOfBin[k] = -1;
                continue;
            }
            int edge = (int) Math.floor(FLUX_BANDS * Math.log(hz / FLUX_MIN_HZ) / Math.log(FLUX_MAX_HZ / FLUX_MIN_HZ));
            if (edge != lastEdgeBin) {
                band++;
                lastEdgeBin = edge;
                kick.add(hz <= KICK_BAND_HZ);
            }
            fluxBandOfBin[k] = band;
        }
        fluxBandCount = band + 1;
        kickFluxBand = new boolean[fluxBandCount];
        for (int i = 0; i < fluxBandCount; i++) kickFluxBand[i] = kick.get(i);
        bandMag = new double[fluxBandCount];
        previousLogBand = new double[fluxBandCount];
    }

    public double frameRate() {
        return (double) sampleRate / HOP;
    }

    public double analyzedSeconds() {
        return power.size() / frameRate();
    }

    public void feed(float[] interleaved, int offset, int frames) {
        for (int f = 0; f < frames; f++) {
            int base = offset + f * channels;
            double mono = 0.0;
            for (int ch = 0; ch < channels; ch++) mono += interleaved[base + ch];
            mono /= channels;
            double side = channels == 2 ? 0.5 * (interleaved[base] - interleaved[base + 1]) : 0.0;
            pushSample(mono, side);
        }
    }

    private void pushSample(double x, double side) {
        ring[ringFill] = x;
        sideRing[ringFill] = side;
        ringFill = (ringFill + 1) % FFT_SIZE;
        hopEnergy += x * x;
        if (++sinceLastHop == HOP) {
            sinceLastHop = 0;
            analyzeFrame();
        }
    }

    private void analyzeFrame() {
        int wrap = FFT_SIZE - ringFill;
        for (int i = 0; i < wrap; i++) {
            re[i] = ring[ringFill + i] * window[i];
            im[i] = sideRing[ringFill + i] * window[i];
        }
        for (int i = wrap; i < FFT_SIZE; i++) {
            re[i] = ring[i - wrap] * window[i];
            im[i] = sideRing[i - wrap] * window[i];
        }
        // mono and side are both real so one complex fft carries both
        fft.transform(re, im);

        double low = 0, mid = 0, high = 0, fluxSum = 0, kickFluxSum = 0;
        double norm = 2.0 / FFT_SIZE;
        Arrays.fill(bandMag, 0.0);
        Arrays.fill(chroma, 0.0);
        int slot = frameCount() % historyMag.length;
        boolean windowFull = frameCount() >= historyMag.length;
        for (int k = 1; k <= FFT_SIZE / 2; k++) {
            int nk = FFT_SIZE - k;
            double mRe = 0.5 * (re[k] + re[nk]), mIm = 0.5 * (im[k] - im[nk]);
            double mag = magnitude(mRe, mIm) * norm;
            double p = mag * mag;
            int t = k - tonalLo;
            if (t >= 0 && t < tonalBins) {
                double sRe = 0.5 * (im[k] + im[nk]), sIm = -0.5 * (re[k] - re[nk]);
                double sideMag = magnitude(sRe, sIm) * norm;
                // panning per bin like upmixer center finding, a centered source has no side in its bins
                double centered = clamp01((CENTER_SIDE_RATIO - sideMag / (mag + 1e-12)) / (CENTER_SIDE_RATIO - 0.1));
                historyCenter[slot][t] = (float) (p * centered);
                historySide[slot][t] = (float) (p * (1.0 - centered) + sideMag * sideMag);
                float magnitude = (float) Math.sqrt(p + sideMag * sideMag);
                if (windowFull) timeWindows.replace(t, historyMag[slot][t], magnitude);
                else timeWindows.insert(t, magnitude);
                historyMag[slot][t] = magnitude;
            }
            if (k < lowBin) low += p;
            else if (k < highBin) mid += p;
            else high += p;
            if (fluxBandOfBin[k] >= 0) bandMag[fluxBandOfBin[k]] += mag;
            if (chromaOfBin[k] >= 0) chroma[chromaOfBin[k]] += mag;
        }
        for (int b = 0; b < fluxBandCount; b++) {
            double logBand = Math.log1p(FLUX_COMPRESSION * bandMag[b]);
            if (hasPrevious) {
                double d = logBand - previousLogBand[b];
                if (d > 0) {
                    fluxSum += d;
                    if (kickFluxBand[b]) kickFluxSum += d;
                }
            }
            previousLogBand[b] = logBand;
        }
        hasPrevious = true;
        double chromaSum = 0.0;
        for (double c : chroma) chromaSum += c;
        for (double c : chroma) chromaList.add((float) (chromaSum > 0 ? c / chromaSum : 0.0));

        power.add((float) (hopEnergy / HOP));
        hopEnergy = 0.0;
        lowPower.add((float) low);
        midPower.add((float) mid);
        highPower.add((float) high);
        flux.add((float) fluxSum);
        lowFlux.add((float) kickFluxSum);

        float[] magnitudes = historyMag[slot];
        float[] percussive = historyPercussive[slot];
        binWindow.clear();
        for (int u = 0; u < Math.min(MEDIAN_RADIUS, tonalBins); u++) binWindow.insert(0, magnitudes[u]);
        for (int t = 0; t < tonalBins; t++) {
            int gone = t - MEDIAN_RADIUS - 1, come = t + MEDIAN_RADIUS;
            if (gone >= 0 && come < tonalBins) binWindow.replace(0, magnitudes[gone], magnitudes[come]);
            else if (gone >= 0) binWindow.remove(0, magnitudes[gone]);
            else if (come < tonalBins) binWindow.insert(0, magnitudes[come]);
            percussive[t] = binWindow.median(0);
        }
        int frames = frameCount();
        if (frames > MEDIAN_RADIUS) {
            addTonal(frames - 1 - MEDIAN_RADIUS, frames, centerTonal, sideTonal, tonalChromaList, true);
        }
    }

    public int frameCount() {
        return power.size();
    }

    // tonal part keeps what the median over frames keeps better than the median over bins
    private void addTonal(int frame, int frames, FloatList center, FloatList side, FloatList chromaOut) {
        addTonal(frame, frames, center, side, chromaOut, false);
    }

    private void addTonal(int frame, int frames, FloatList center, FloatList side, FloatList chromaOut,
                          boolean windowed) {
        int from = Math.max(0, frame - MEDIAN_RADIUS), to = Math.min(frames - 1, frame + MEDIAN_RADIUS);
        int slot = frame % historyMag.length;
        double c = 0.0, s = 0.0;
        Arrays.fill(tonalChroma, 0.0);
        for (int t = 0; t < tonalBins; t++) {
            double harmonic;
            if (windowed) {
                harmonic = timeWindows.median(t);
            } else {
                for (int f = from; f <= to; f++) medianScratch[f - from] = historyMag[f % historyMag.length][t];
                harmonic = median(medianScratch, to - from + 1);
            }
            double percussive = historyPercussive[slot][t];
            double h2 = harmonic * harmonic;
            double mask = h2 / (h2 + percussive * percussive + 1e-24);
            c += mask * historyCenter[slot][t];
            s += mask * historySide[slot][t];
            harmonicMag[t] = mask * historyMag[slot][t];
        }
        // peaks at interpolated freq, bins wider than a semitone under about 400 Hz would smear low notes
        for (int t = 1; t + 1 < tonalBins; t++) {
            double b = harmonicMag[t];
            if (b <= 1e-9 || b <= harmonicMag[t - 1] || b < harmonicMag[t + 1]) continue;
            double la = Math.log(harmonicMag[t - 1] + 1e-12), lb = Math.log(b);
            double lc = Math.log(harmonicMag[t + 1] + 1e-12);
            double denominator = la - 2.0 * lb + lc;
            double offset = denominator < 0 ? clamp(0.5 * (la - lc) / denominator, -0.5, 0.5) : 0.0;
            double hz = (tonalLo + t + offset) * binHz;
            int pc = Math.floorMod((int) Math.round(12.0 * Math.log(hz / 440.0) / Math.log(2.0)) + 9, CHROMA_BINS);
            tonalChroma[pc] += b;
        }
        center.add((float) c);
        side.add((float) s);
        double sum = 0.0;
        for (double v : tonalChroma) sum += v;
        for (double v : tonalChroma) chromaOut.add((float) (sum > 0 ? v / sum : 0.0));
    }

    // hypot guards overflow which only non audio samples come near, and costs several times as much
    private static double magnitude(double x, double y) {
        double square = x * x + y * y;
        return square < Double.POSITIVE_INFINITY ? Math.sqrt(square) : Math.hypot(x, y);
    }

    private static double clamp01(double v) {
        return clamp(v, 0.0, 1.0);
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static float median(float[] values, int n) {
        Arrays.sort(values, 0, n);
        return (n & 1) == 1 ? values[n / 2] : 0.5f * (values[n / 2 - 1] + values[n / 2]);
    }

    public TrackFeatures snapshot() {
        FloatList center = centerTonal.copy(), side = sideTonal.copy(), tonal = tonalChromaList.copy();
        int frames = frameCount();
        for (int f = center.size(); f < frames; f++) addTonal(f, frames, center, side, tonal);
        return new TrackFeatures(frameRate(), frames, power.toArray(), lowPower.toArray(),
                midPower.toArray(), highPower.toArray(), flux.toArray(), lowFlux.toArray(), chromaList.toArray(),
                center.toArray(), side.toArray(), tonal.toArray());
    }

    public static TrackFeatures truncate(TrackFeatures all, int n) {
        n = Math.max(0, Math.min(all.frameCount, n));
        return new TrackFeatures(all.frameRate, n,
                Arrays.copyOf(all.power, n), Arrays.copyOf(all.lowPower, n),
                Arrays.copyOf(all.midPower, n), Arrays.copyOf(all.highPower, n),
                Arrays.copyOf(all.flux, n), Arrays.copyOf(all.lowFlux, n),
                Arrays.copyOf(all.chroma, n * CHROMA_BINS),
                Arrays.copyOf(all.centerTonal, n), Arrays.copyOf(all.sideTonal, n),
                Arrays.copyOf(all.tonalChroma, n * CHROMA_BINS));
    }

    public static long firstSample(int frame) {
        return (long) HOP * Math.max(0, frame - WARMUP_FRAMES);
    }

    // part k from firstSample(from[k]), last to the end, others at least TAIL_FRAMES past from[k+1]
    public static TrackFeatures join(TrackFeatures[] parts, int[] from) {
        if (parts.length == 0 || parts.length != from.length || from[0] != 0) {
            throw new IllegalArgumentException("parts must start at frame 0");
        }
        int last = parts.length - 1;
        int total = from[last] + parts[last].frameCount - skipped(from[last]);
        if (total < from[last]) throw new IllegalArgumentException("the last part ends before it starts");
        float[][] out = new float[10][];
        for (int i = 0; i < out.length; i++) out[i] = new float[total * (i == 6 || i == 9 ? CHROMA_BINS : 1)];
        for (int k = 0; k <= last; k++) {
            TrackFeatures part = parts[k];
            int end = k == last ? total : from[k + 1];
            int skip = skipped(from[k]);
            int reached = from[k] + part.frameCount - skip;
            if (end < from[k] || end > total || part.frameRate != parts[0].frameRate
                    || (k < last && reached < end + TAIL_FRAMES && reached != total)) {
                throw new IllegalArgumentException("part " + k + " does not reach past frame " + end);
            }
            float[][] in = {part.power, part.lowPower, part.midPower, part.highPower, part.flux, part.lowFlux,
                    part.chroma, part.centerTonal, part.sideTonal, part.tonalChroma};
            for (int i = 0; i < out.length; i++) {
                int width = i == 6 || i == 9 ? CHROMA_BINS : 1;
                System.arraycopy(in[i], skip * width, out[i], from[k] * width, (end - from[k]) * width);
            }
        }
        return new TrackFeatures(parts[0].frameRate, total, out[0], out[1], out[2], out[3], out[4], out[5],
                out[6], out[7], out[8], out[9]);
    }

    static int skipped(int frame) {
        return frame - Math.max(0, frame - WARMUP_FRAMES);
    }

    /** every value rounded to the 16 bits it is stored with */
    static final class FloatList {
        private float[] data = new float[1024];
        private int size;

        void add(float v) {
            if (size == data.length) data = Arrays.copyOf(data, size * 2);
            data[size++] = TrackFeatures.round(v);
        }

        int size() {
            return size;
        }

        float[] toArray() {
            return Arrays.copyOf(data, size);
        }

        FloatList copy() {
            FloatList c = new FloatList();
            c.data = Arrays.copyOf(data, Math.max(1024, size));
            c.size = size;
            return c;
        }
    }
}
