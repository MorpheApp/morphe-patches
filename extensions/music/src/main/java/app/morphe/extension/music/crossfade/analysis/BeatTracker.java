/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.analysis;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

// tempo by autocorrelation of onset envelope, then DP beat tracking (Ellis 2007), then downbeat phase from kick, harmony change and arrangement change (new parts start on the one)
public final class BeatTracker {

    public static final double MIN_BPM = 60.0;
    public static final double MAX_BPM = 200.0;
    private static final double PRIOR_BPM = 120.0;
    private static final double PRIOR_OCTAVES = 1.0;
    // below this a strong pulse at 2x tempo is the beat, see track
    private static final double HALF_TIME_BPM = 80.0;
    private static final int[] REPEATS = {1, 2, 4, 8};
    private static final int STRUCTURE_WINDOW_BEATS = 4;
    private static final int STRUCTURE_PEAKS = 12;
    private static final double STRUCTURE_WEIGHT = 0.5;
    private static final double CHORD_WEIGHT = 2.0;
    private static final double LOUD_KICK_WEIGHT = 2.0;
    private static final double LOUD_KICK_SECONDS = 0.12;
    private static final double STOP_SECONDS = 0.3;
    private static final double STOP_DB = 12.0;
    private static final double STOP_SURE_DB = 30.0;
    private static final int STOPS = 6;
    private static final double LOUD_SECONDS = 4.0;
    private static final double TIGHTNESS = 800.0;
    // a phase-jumped stretch keeps its own beats when they hit the kick this much harder than the anchor's phase
    private static final double KICKED_RATIO = 1.5;
    // beats that come this much of a beat early or late start on a new phase: under a sixteenth (a quarter)
    private static final double PHASE_JUMP = 0.125;
    private static final int JUMP_BEATS = 4;
    public static final int BEATS_PER_BAR = 4;
    // a beat's onset peak is clear above this x the median onset within REFINE_MEDIAN_SECONDS
    private static final double REFINE_PEAK_RATIO = 1.5;
    private static final double REFINE_MEDIAN_SECONDS = 1.0;
    // this many beats in a row without a clear peak get put on a line, fitted on clear beats each side
    private static final int REFINE_WEAK_RUN = 4;
    private static final int REFINE_FIT_BEATS = 8;
    private static final int EVEN_BEATS = 16;
    private static final double FIXED_RATIO = 0.75;
    private static final double CLOSE_TEMPO = 0.9;

    public static final class Result {
        public final double bpm;
        public final double[] beats;
        public final double[] downbeats;
        // 0 no usable pulse, 1 steady + accented
        public final double confidence;
        public final double downbeatConfidence;

        Result(double bpm, double[] beats, double[] downbeats, double confidence, double downbeatConfidence) {
            this.bpm = bpm;
            this.beats = beats;
            this.downbeats = downbeats;
            this.confidence = confidence;
            this.downbeatConfidence = downbeatConfidence;
        }

        static final Result NONE = new Result(0.0, new double[0], new double[0], 0.0, 0.0);
    }

    private BeatTracker() {
    }

    public static Result track(TrackFeatures f) {
        int n = f.frameCount;
        double fr = f.frameRate;
        // Less than about 6 s holds too few beats for a stable tempo
        if (n < fr * 6.0) return Result.NONE;

        double[] onset = normalizedOnset(f.flux, fr);

        int minLag = (int) Math.floor(60.0 * fr / MAX_BPM);
        int maxLag = (int) Math.ceil(60.0 * fr / MIN_BPM);
        double[] acf = autocorrelation(onset, REPEATS[REPEATS.length - 1] * (maxLag + 1) + 2, n);
        if (acf[0] <= 0.0) return Result.NONE;
        // which pulse is the beat: the one that the kick repeats on too, over 2 beats, the bar and 2 bars
        double[] kick = normalizedOnset(f.lowFlux, fr);
        double[] kickAcf = autocorrelation(kick, acf.length, n);
        int beat = beatLag(onset, kick, acf, kickAcf, minLag, maxLag, n, fr);
        if (beat <= 0) return Result.NONE;
        return trackAt(f, onset, acf, beat, minLag, maxLag);
    }

    private static double[] autocorrelation(double[] x, int lags, int n) {
        double[] acf = new double[lags];
        for (int lag = 0; lag < lags && lag < n; lag++) {
            double s = 0.0;
            for (int i = 0; i + lag < n; i++) s += x[i] * x[i + lag];
            acf[lag] = s / (n - lag);
        }
        return acf;
    }

    private static double prior(double bpm) {
        double octaves = Math.log(bpm / PRIOR_BPM) / Math.log(2.0);
        return Math.exp(-0.5 * octaves * octaves / (PRIOR_OCTAVES * PRIOR_OCTAVES));
    }

    private static double repeats(double[] acf, double[] kickAcf, double kickScale, double lag) {
        double sum = 0.0;
        for (int m : REPEATS) {
            int at = (int) Math.round(m * lag);
            sum += peakNear(acf, at) + kickScale * peakNear(kickAcf, at);
        }
        return sum / REPEATS.length;
    }

    private static int beatLag(double[] onset, double[] kick, double[] acf, double[] kickAcf, int minLag, int maxLag, int n, double fr) {
        double kickScale = kickAcf[0] > 0.0 ? acf[0] / kickAcf[0] : 0.0;
        int beat = -1;
        double[] all = new double[maxLag + 1];
        double top = Double.NEGATIVE_INFINITY;
        for (int lag = minLag; lag <= maxLag && lag < n; lag++) {
            double exact = between(acf, lag);
            all[lag] = repeats(acf, kickAcf, kickScale, exact) * prior(60.0 * fr / lag);
            if (all[lag] > top) {
                top = all[lag];
                beat = lag;
            }
        }
        double most = Double.NEGATIVE_INFINITY;
        int close = beat;
        for (int lag = minLag; lag <= maxLag && lag < n; lag++) {
            if (all[lag] < CLOSE_TEMPO * top || lag > minLag && all[lag - 1] > all[lag] || lag < maxLag && all[lag + 1] >= all[lag]) continue;
            double hits = gridHits(onset, kick, between(acf, lag)) * prior(60.0 * fr / lag);
            if (hits > most) {
                most = hits;
                close = lag;
            }
        }
        beat = close;
        if (beat <= 0) return -1;
        double exact = between(acf, beat);
        int pick = beat;
        double level = Double.NEGATIVE_INFINITY;
        for (double r : new double[]{0.5, 1.0, 2.0}) {
            int center = (int) Math.round(exact * r), l = -1;
            for (int k = center - 1; k <= center + 1; k++) if (k >= minLag && k <= maxLag && (l < 0 || acf[k] > acf[l])) l = k;
            if (l < 0) continue;
            double s = acf[l] * prior(60.0 * fr / l);
            if (s > level) {
                level = s;
                pick = l;
            }
        }
        if (60.0 * fr / pick < HALF_TIME_BPM) {
            int center = (int) Math.round(pick / 2.0), doubled = -1;
            for (int l = Math.max(minLag, center - 1); l <= center + 1; l++) if (doubled < 0 || acf[l] > acf[doubled]) doubled = l;
            if (doubled > 0 && acf[doubled] >= 0.5 * acf[pick]) pick = doubled;
        }
        return pick;
    }

    private static Result trackAt(TrackFeatures f, double[] onset, double[] acf, int bestLag, int minLag, int maxLag) {
        int n = f.frameCount;
        double fr = f.frameRate;
        double lag = bestLag;
        if (bestLag > minLag && bestLag < maxLag) {
            double a = acf[bestLag - 1], b = acf[bestLag], c = acf[bestLag + 1];
            double denominator = a - 2 * b + c;
            if (denominator < 0) lag += 0.5 * (a - c) / denominator;
        }
        double period = lag;
        double tempoClarity = acf[bestLag] / acf[0];

        double[] kickOnset = normalizedOnset(f.lowFlux, fr);
        double[] guide = new double[n];
        for (int i = 0; i < n; i++) guide[i] = onset[i] + 0.5 * kickOnset[i];
        Marks marks = new Marks(f, kickOnset);
        int[] path = dynamicProgramming(guide, period);
        int[] fixed = fixedGrid(path, guide, onset, kickOnset, period);
        int[] beatFrames = trimOutlierEdges(trimWeakEdges(unifyPhase(path, guide, kickOnset, n, marks), onset, period), period);
        int[] evidence = trimOutlierEdges(trimWeakEdges(unifyPhase(path, guide, null, n, marks), onset, period), period);
        if (fixed != null) {
            int[] heard = trimWeakEdges(path, onset, period);
            double first = heard.length == 0 ? 0 : heard[0] - period / 2.0, last = heard.length == 0 ? n : heard[heard.length - 1] + period / 2.0;
            beatFrames = evidence = shifted(Arrays.stream(fixed).filter(b -> b >= first && b <= last).toArray(), marks, period, n);
        }
        if (beatFrames.length < 4 || evidence.length < 4) return Result.NONE;

        // tempo from straight line thru beat frames (whole frame positions would quantize median to ~1% at 128)
        double[] intervals = new double[evidence.length - 1];
        for (int i = 1; i < evidence.length; i++) intervals[i - 1] = evidence[i] - evidence[i - 1];
        double medianInterval = median(intervals);
        double framesPerBeat = regressionSlope(evidence, 0, evidence.length);
        if (!(framesPerBeat > 0) || Math.abs(framesPerBeat - medianInterval) > medianInterval * 0.1) {
            framesPerBeat = medianInterval;
        }
        double bpm = 60.0 * fr / framesPerBeat;

        // tracker adapts to any peaks, even noise, so evidence = rigid grid fitted thru beats (music lines up, noise doesn't)
        double[] fitted = localGrid(evidence);
        double[] raw = detrendedFlux(f.flux, fr);
        double onBeat = 0.0, offBeat = 0.0, residual = 0.0, rawOn = 0.0, rawOff = 0.0, kickOn = 0.0, kickOff = 0.0, snareOn = 0.0, snareOff = 0.0, between = 0.0;
        double half = framesPerBeat / 2.0;
        for (int i = 0; i < evidence.length; i++) {
            onBeat += evidenceAt(onset, fitted[i], fixed != null);
            offBeat += evidenceAt(onset, fitted[i] + half, fixed != null);
            between += 0.5 * (evidenceAt(onset, fitted[i] + 0.5 * half, fixed != null) + evidenceAt(onset, fitted[i] + 1.5 * half, fixed != null));
            kickOn += evidenceAt(kickOnset, fitted[i], fixed != null);
            snareOn += evidenceAt(marks.snare, fitted[i], fixed != null);
            kickOff += evidenceAt(kickOnset, fitted[i] + half, fixed != null);
            snareOff += evidenceAt(marks.snare, fitted[i] + half, fixed != null);
            rawOn += evidenceAt(raw, fitted[i], fixed != null);
            rawOff += evidenceAt(raw, fitted[i] + half, fixed != null);
            residual += (evidence[i] - fitted[i]) * (evidence[i] - fitted[i]);
        }
        onBeat /= evidence.length;
        offBeat /= evidence.length;
        between /= evidence.length;
        residual = Math.sqrt(residual / evidence.length);
        double salience = Math.max(rawOn, rawOff) / evidence.length;
        // off-beat hats + bass make half beat as busy as beat in dance music, kick still marks it: low band accent counts too (else grid on off-beats)
        double accent = Math.max(clamp01((snareOn - snareOff) / (snareOn + 1e-9) * 1.5), Math.max(clamp01((onBeat - offBeat) / (onBeat + 1e-9) * 1.5),
                clamp01((kickOn - kickOff) / (kickOn + 1e-9) * 1.5)));
        // one fixed beat all along whose off-beats are as busy: the pulse is there if both stand out from what is between
        if (fixed != null) {
            double pulse = 0.5 * (onBeat + offBeat);
            accent = Math.max(accent, 1.0 * clamp01((pulse - between) / (pulse + 1e-9) * 1.5));
        }
        // ~1 frame of fit steady, several frames jitter not
        double steadiness = clamp01(1.0 - (residual - 0.8) / 2.0);
        double clarity = clamp01((tempoClarity - 0.2) / 0.5);
        // Soft strums still reach a few units, so the ramp starts low
        double salient = clamp01((salience - 1.0) / 3.0);
        double confidence = clamp01(accent * (0.6 + 0.4 * steadiness) * (0.7 + 0.3 * clarity) * salient);

        double[] beats = refinedBeats(beatFrames, guide, fr);
        // a fixed beat has no jitter of its own, what is left of it is the onsets'
        if (fixed != null) beats = evened(beats);
        // the hit itself, a frame or two beside the grid: what is read right after a beat needs its start
        int[] hits = new int[beatFrames.length];
        for (int i = 0; i < hits.length; i++) {
            hits[i] = beatFrames[i];
            for (int d = -2; d <= 2; d++) {
                int k = beatFrames[i] + d;
                if (k >= 0 && k < n && guide[k] > guide[hits[i]]) hits[i] = k;
            }
        }

        int[] index = beatIndices(beats);
        double[] kick = zScore(kickStrength(f, hits));
        double[] harmony = zScore(harmonicChange(f, hits));
        double[] phaseScore = new double[BEATS_PER_BAR];
        int[] phaseCount = new int[BEATS_PER_BAR];
        for (int i = 0; i < beatFrames.length; i++) {
            int phase = Math.floorMod(index[i], BEATS_PER_BAR);
            phaseScore[phase] += kick[i] + harmony[i];
            phaseCount[phase]++;
        }
        for (int p = 0; p < BEATS_PER_BAR; p++) phaseScore[p] /= Math.max(1, phaseCount[p]);
        double[] structure = structureVotes(f, hits, index);
        double[] loud = zScore(loudKicks(f, hits));
        double[] loudScore = new double[BEATS_PER_BAR];
        for (int i = 0; i < hits.length; i++) loudScore[Math.floorMod(index[i], BEATS_PER_BAR)] += loud[i];
        double[] stops = stopVotes(f, f.power, hits, index), highStops = stopVotes(f, f.highPower, hits, index);
        for (int p = 0; p < BEATS_PER_BAR; p++) {
            phaseScore[p] += STRUCTURE_WEIGHT * (structure[p] + stops[p] + highStops[p]) + LOUD_KICK_WEIGHT * loudScore[p] / Math.max(1, phaseCount[p]);
        }
        int bestPhase = 0;
        for (int p = 0; p < BEATS_PER_BAR; p++) if (phaseScore[p] > phaseScore[bestPhase]) bestPhase = p;
        double secondBest = Double.NEGATIVE_INFINITY;
        for (int p = 0; p < BEATS_PER_BAR; p++) if (p != bestPhase) secondBest = Math.max(secondBest, phaseScore[p]);
        double downbeatConfidence = clamp01(phaseScore[bestPhase] - secondBest);

        List<Double> downbeats = new ArrayList<>();
        for (int i = 0; i < beats.length; i++) {
            if (Math.floorMod(index[i], BEATS_PER_BAR) == bestPhase) downbeats.add(beats[i]);
        }
        double[] downbeatArray = new double[downbeats.size()];
        for (int i = 0; i < downbeatArray.length; i++) downbeatArray[i] = downbeats.get(i);

        return new Result(bpm, beats, downbeatArray, confidence, downbeatConfidence);
    }

    // beat times in s, finer than a frame (whole frames jitter ~11 ms, an audible flam between two kicks)
    static double[] refinedBeats(int[] frames, double[] onset, double frameRate) {
        int n = frames.length;
        double[] pos = new double[n];
        boolean[] clear = new boolean[n];
        int radius = (int) Math.round(frameRate * REFINE_MEDIAN_SECONDS);
        for (int i = 0; i < n; i++) {
            int b = frames[i];
            pos[i] = b;
            if (b <= 0 || b >= onset.length - 1) continue;
            double y0 = onset[b], ym = onset[b - 1], yp = onset[b + 1];
            if (y0 < ym || y0 < yp) continue;
            if (y0 < REFINE_PEAK_RATIO * localMedian(onset, b, radius)) continue;
            clear[i] = true;
            double denominator = ym - 2 * y0 + yp;
            if (denominator < 0) pos[i] += Math.max(-0.5, Math.min(0.5, 0.5 * (ym - yp) / denominator));
        }
        for (int i = 0; i < n; ) {
            if (clear[i]) {
                i++;
                continue;
            }
            int end = i;
            while (end < n && !clear[end]) end++;
            if (end - i >= REFINE_WEAK_RUN) straighten(pos, clear, i, end);
            i = end;
        }
        double[] out = new double[n];
        for (int i = 0; i < n; i++) out[i] = pos[i] / frameRate;
        // keep order (a straightened beat never passes a neighbour, but be safe)
        for (int i = 1; i < n; i++) if (out[i] <= out[i - 1]) out[i] = out[i - 1] + 1e-4;
        return out;
    }

    private static double[] evened(double[] beats) {
        int n = beats.length;
        double[] out = beats.clone();
        for (int i = 0; i < n && n >= 2 * REFINE_FIT_BEATS; i++) {
            int lo = Math.max(0, i - EVEN_BEATS), hi = Math.min(n, i + EVEN_BEATS + 1);
            double meanX = 0, meanY = 0, sxy = 0, sxx = 0;
            for (int k = lo; k < hi; k++) {
                meanX += k;
                meanY += beats[k];
            }
            meanX /= hi - lo;
            meanY /= hi - lo;
            for (int k = lo; k < hi; k++) {
                sxy += (k - meanX) * (beats[k] - meanY);
                sxx += (k - meanX) * (k - meanX);
            }
            out[i] = meanY + sxy / sxx * (i - meanX);
        }
        return out;
    }

    private static void straighten(double[] pos, boolean[] clear, int from, int to) {
        List<Integer> fit = new ArrayList<>();
        for (int k = from - 1, got = 0; k >= 0 && got < REFINE_FIT_BEATS; k--) if (clear[k]) { fit.add(k); got++; }
        int before = fit.size();
        for (int k = to, got = 0; k < pos.length && got < REFINE_FIT_BEATS; k++) if (clear[k]) { fit.add(k); got++; }
        // a line needs a hold on both sides, else it would extrapolate
        if (before < 4 || fit.size() - before < 4) return;
        double meanX = 0, meanY = 0;
        for (int k : fit) {
            meanX += k;
            meanY += pos[k];
        }
        meanX /= fit.size();
        meanY /= fit.size();
        double sxy = 0, sxx = 0;
        for (int k : fit) {
            sxy += (k - meanX) * (pos[k] - meanY);
            sxx += (k - meanX) * (k - meanX);
        }
        double slope = sxy / sxx;
        // tracker's own beats may skip a period in a breakdown: the line is only for a straight run
        for (int k = from; k < to; k++) {
            double line = meanY + slope * (k - meanX);
            if (Math.abs(line - pos[k]) < 0.25 * slope) pos[k] = line;
        }
    }

    private static double between(double[] acf, int lag) {
        if (lag < 1 || lag + 1 >= acf.length) return lag;
        double a = acf[lag - 1], b = acf[lag], c = acf[lag + 1];
        return b >= a && b >= c && a - 2 * b + c < 0 ? lag + 0.5 * (a - c) / (a - 2 * b + c) : lag;
    }

    // acf peak within a frame of lag (multiples of a fractional lag round either way). 0 past the end
    private static double peakNear(double[] acf, int lag) {
        double best = 0.0;
        for (int l = lag - 1; l <= lag + 1; l++) if (l > 0 && l < acf.length) best = Math.max(best, acf[l]);
        return best;
    }

    private static double localMedian(double[] x, int center, int radius) {
        int lo = Math.max(0, center - radius), hi = Math.min(x.length, center + radius + 1);
        double[] w = Arrays.copyOfRange(x, lo, hi);
        Arrays.sort(w);
        return w[w.length / 2];
    }

    public static int[] beatIndices(double[] beats) {
        int[] index = new int[beats.length];
        if (beats.length < 2) return index;
        double[] intervals = new double[beats.length - 1];
        for (int i = 1; i < beats.length; i++) intervals[i - 1] = beats[i] - beats[i - 1];
        double period = median(intervals);
        for (int i = 1; i < beats.length; i++) {
            index[i] = index[i - 1] + Math.max(1, (int) Math.round(intervals[i - 1] / period));
        }
        return index;
    }

    private static double[] structureVotes(TrackFeatures f, int[] beatFrames, int[] index) {
        int n = beatFrames.length;
        double[] votes = new double[BEATS_PER_BAR];
        if (n < 4 * STRUCTURE_WINDOW_BEATS) return votes;
        // Band levels in dB per beat
        double[][] level = new double[3][n];
        for (int i = 0; i < n; i++) {
            int from = beatFrames[i], to = i + 1 < n ? beatFrames[i + 1] : Math.min(f.frameCount, from + (beatFrames[i] - beatFrames[i - 1]));
            double lo = 0, mid = 0, hi = 0;
            int count = 0;
            for (int k = from; k < to && k < f.frameCount; k++) {
                lo += f.lowPower[k];
                mid += f.midPower[k];
                hi += f.highPower[k];
                count++;
            }
            count = Math.max(1, count);
            level[0][i] = 10.0 * Math.log10(lo / count + 1e-12);
            level[1][i] = 10.0 * Math.log10(mid / count + 1e-12);
            level[2][i] = 10.0 * Math.log10(hi / count + 1e-12);
        }
        double total = 0.0;
        for (int w : new int[]{STRUCTURE_WINDOW_BEATS, 2 * STRUCTURE_WINDOW_BEATS}) {
            double[] change = new double[n];
            for (int i = w; i + w <= n; i++) {
                for (double[] band : level) {
                    double before = 0, after = 0;
                    for (int k = i - w; k < i; k++) before += band[k];
                    for (int k = i; k < i + w; k++) after += band[k];
                    change[i] += Math.abs(after - before) / w;
                }
            }
            List<Integer> peaks = new ArrayList<>();
            for (int i = w; i + w <= n; i++) {
                boolean peak = change[i] > 0;
                for (int k = Math.max(0, i - 2); k <= Math.min(n - 1, i + 2) && peak; k++) {
                    if (change[k] > change[i] || (change[k] == change[i] && k < i)) peak = false;
                }
                if (peak) peaks.add(i);
            }
            peaks.sort((a, b) -> Double.compare(change[b], change[a]));
            for (int k = 0; k < Math.min(STRUCTURE_PEAKS, peaks.size()); k++) {
                int i = peaks.get(k);
                votes[Math.floorMod(index[i], BEATS_PER_BAR)] += change[i];
                total += change[i];
            }
        }
        if (total <= 0) return votes;
        for (int p = 0; p < BEATS_PER_BAR; p++) votes[p] = (votes[p] / total - 1.0 / BEATS_PER_BAR) * BEATS_PER_BAR;
        return votes;
    }

    // level of the lows in the beat's first LOUD_KICK_SECONDS: the one is often the loudest kick
    private static double[] loudKicks(TrackFeatures f, int[] beats) {
        double[] out = new double[beats.length];
        int w = (int) (LOUD_KICK_SECONDS * f.frameRate);
        for (int i = 0; i < beats.length; i++) out[i] = Math.sqrt(meanPower(f.lowPower, beats[i], w));
        return out;
    }

    // votes per bar position from the hardest stops: the music (or its highs) falls away right before a beat and hits
    // again on it
    private static double[] stopVotes(TrackFeatures f, float[] power, int[] beats, int[] index) {
        double body = 0.0;
        for (int k = 0; k < f.frameCount; k++) body += power[k];
        body /= Math.max(1, f.frameCount);
        int n = beats.length, w = (int) (LOUD_KICK_SECONDS * f.frameRate), back = (int) (STOP_SECONDS * f.frameRate);
        double[] stop = new double[n], votes = new double[BEATS_PER_BAR];
        for (int i = 0; i < n; i++) {
            double hit = meanPower(power, beats[i], w), gap = Double.POSITIVE_INFINITY;
            for (int k = Math.max(0, beats[i] - back); k < beats[i] - 4; k++) gap = Math.min(gap, meanPower(power, k, 4));
            if (hit < 0.1 * body || Double.isInfinite(gap)) continue;
            stop[i] = Math.max(0.0, 10.0 * Math.log10((hit + 1e-9) / (gap + 1e-9)) - STOP_DB);
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < n; i++) if (stop[i] > 0.0) order.add(i);
        order.sort((a, b) -> Double.compare(stop[b], stop[a]));
        double total = 0.0;
        for (int k = 0; k < Math.min(STOPS, order.size()); k++) {
            votes[Math.floorMod(index[order.get(k)], BEATS_PER_BAR)] += stop[order.get(k)];
            total += stop[order.get(k)];
        }
        if (total > 0.0) for (int p = 0; p < BEATS_PER_BAR; p++) votes[p] *= Math.min(1.0, total / STOP_SURE_DB) / total;
        return votes;
    }

    private static double meanPower(float[] power, int from, int frames) {
        double sum = 0.0;
        int count = 0;
        for (int k = Math.max(0, from); k < from + frames && k < power.length; k++, count++) sum += power[k];
        return count == 0 ? 0.0 : sum / count;
    }

    private static double[] kickStrength(TrackFeatures f, int[] beats) {
        double[] out = new double[beats.length];
        for (int i = 0; i < beats.length; i++) {
            int b = beats[i];
            double before = 0.0, after = 0.0;
            for (int k = b - 3; k < b; k++) if (k >= 0) before = Math.max(before, f.lowPower[k]);
            for (int k = b; k <= b + 3 && k < f.frameCount; k++) after = Math.max(after, f.lowPower[k]);
            out[i] = Math.sqrt(Math.max(0.0, after - before));
        }
        return out;
    }

    private static double[] harmonicChange(TrackFeatures f, int[] beats) {
        int bins = TrackAnalyzer.CHROMA_BINS;
        double[][] perBeat = new double[beats.length][bins];
        for (int i = 0; i + 1 < beats.length; i++) {
            int count = 0;
            for (int k = beats[i]; k < beats[i + 1] && k < f.frameCount; k++) {
                for (int c = 0; c < bins; c++) perBeat[i][c] += f.chroma[k * bins + c];
                count++;
            }
            if (count > 0) for (int c = 0; c < bins; c++) perBeat[i][c] /= count;
        }
        double[] out = new double[beats.length];
        for (int i = 2; i + 2 < beats.length; i++) {
            double dot = 0.0, na = 0.0, nb = 0.0;
            for (int c = 0; c < bins; c++) {
                double a = perBeat[i - 2][c] + perBeat[i - 1][c];
                double b = perBeat[i][c] + perBeat[i + 1][c];
                dot += a * b;
                na += a * a;
                nb += b * b;
            }
            out[i] = na > 0 && nb > 0 ? 1.0 - dot / Math.sqrt(na * nb) : 0.0;
        }
        return out;
    }

    private static double[] zScore(double[] x) {
        double mean = 0.0, sq = 0.0;
        for (double v : x) mean += v;
        mean /= Math.max(1, x.length);
        for (double v : x) sq += (v - mean) * (v - mean);
        double std = Math.sqrt(sq / Math.max(1, x.length));
        double[] out = new double[x.length];
        for (int i = 0; i < x.length; i++) out[i] = std > 1e-12 ? (x[i] - mean) / std : 0.0;
        return out;
    }

    // seconds (or frames) per beat over [from,to): LS slope per steady run, weighted by its beats
    static double regressionSlope(double[] values, int from, int to) {
        int n = to - from;
        if (n < 2) return Double.NaN;
        double[] intervals = new double[n - 1];
        for (int i = 1; i < n; i++) intervals[i - 1] = values[from + i] - values[from + i - 1];
        double median = median(intervals);
        double sum = 0.0;
        int weight = 0, runFrom = from;
        for (int i = from + 1; i <= to; i++) {
            boolean jump = i < to && median > 0 && Math.abs((values[i] - values[i - 1]) / median - 1.0) > 0.25;
            if (i < to && !jump) continue;
            if (runFrom == from && i == to) return lineSlope(values, from, to);
            if (i - runFrom >= 4) {
                sum += lineSlope(values, runFrom, i) * (i - runFrom - 1);
                weight += i - runFrom - 1;
            }
            runFrom = i;
        }
        return weight > 0 ? sum / weight : lineSlope(values, from, to);
    }

    private static double lineSlope(double[] values, int from, int to) {
        int n = to - from;
        if (n < 2) return Double.NaN;
        double meanX = (n - 1) / 2.0, meanY = 0.0;
        for (int i = from; i < to; i++) meanY += values[i];
        meanY /= n;
        double sxy = 0.0, sxx = 0.0;
        for (int i = 0; i < n; i++) {
            double dx = i - meanX;
            sxy += dx * (values[from + i] - meanY);
            sxx += dx * dx;
        }
        return sxy / sxx;
    }

    private static double regressionSlope(int[] values, int from, int to) {
        double[] d = new double[to - from];
        for (int i = from; i < to; i++) d[i - from] = values[i];
        return regressionSlope(d, 0, d.length);
    }

    private static double[] detrendedFlux(float[] flux, double frameRate) {
        int n = flux.length;
        int half = Math.max(1, (int) Math.round(frameRate * 0.5));
        double[] prefix = new double[n + 1];
        for (int i = 0; i < n; i++) prefix[i + 1] = prefix[i] + flux[i];
        double[] out = new double[n];
        for (int i = 0; i < n; i++) {
            int lo = Math.max(0, i - half), hi = Math.min(n, i + half + 1);
            out[i] = Math.max(0.0, flux[i] - (prefix[hi] - prefix[lo]) / (hi - lo));
        }
        return out;
    }

    static double[] normalizedOnset(float[] flux, double frameRate) {
        int n = flux.length;
        int half = Math.max(1, (int) Math.round(frameRate * 0.5));
        double[] prefix = new double[n + 1];
        for (int i = 0; i < n; i++) prefix[i + 1] = prefix[i] + flux[i];
        double[] out = new double[n];
        double sumSq = 0.0;
        for (int i = 0; i < n; i++) {
            int lo = Math.max(0, i - half), hi = Math.min(n, i + half + 1);
            double mean = (prefix[hi] - prefix[lo]) / (hi - lo);
            double v = Math.max(0.0, flux[i] - mean);
            out[i] = v;
            sumSq += v * v;
        }
        double std = Math.sqrt(sumSq / Math.max(1, n));
        if (std > 0) for (int i = 0; i < n; i++) out[i] /= std;
        return out;
    }

    private static double gridHits(double[] onset, double[] kick, double period) {
        return gridSearch(hits(onset, kick), period)[0];
    }

    private static double[] hits(double[] onset, double[] kick) {
        int n = onset.length;
        double[] hit = new double[n];
        for (int i = 0; i < n; i++) hit[i] = peakAround(onset, i, 1) + 0.5 * peakAround(kick, i, 1);
        return hit;
    }

    private static double[] gridSearch(double[] hit, double period) {
        int n = hit.length;
        double step = period / n;
        double[] best = new double[3];
        for (double p = period * 0.985; p <= period * 1.015; p += step) {
            for (int start = 0; start < p; start++) {
                double sum = 0.0;
                int count = 0;
                for (double t = start; t < n; t += p, count++) sum += hit[(int) t];
                if (sum / count > best[0]) best = new double[]{sum / count, p, start};
            }
        }
        return best;
    }

    // produced music keeps one tempo and one phase from start to end: the line that hits the most onsets and kicks
    private static int[] fixedGrid(int[] path, double[] guide, double[] onset, double[] kick, double period) {
        int n = onset.length;
        if (path.length < 16) return null;
        double[] hit = hits(onset, kick);
        double followed = 0.0;
        for (int b : path) followed += hit[b];
        followed /= path.length;
        double[] line = gridSearch(hit, period);
        if (line[0] < FIXED_RATIO * followed) return null;
        // the search takes hits a frame or two beside the line, so its tempo is only near
        double p = line[1], start = line[2];
        int reach = 2;
        for (int round = 0; round < 3; round++) {
            double sw = 0, sx = 0, sy = 0, sxx = 0, sxy = 0;
            int k = 0;
            for (double t = start; t < n; t += p, k++) {
                int c = (int) Math.round(t), at = -1;
                for (int f = Math.max(1, c - reach); f <= Math.min(n - 2, c + reach); f++) {
                    if (at < 0 || guide[f] > guide[at]) at = f;
                }
                if (at < 0 || guide[at] <= 0.0 || guide[at] < guide[at - 1] || guide[at] < guide[at + 1]) continue;
                double a = guide[at - 1], b = guide[at], c2 = guide[at + 1], bend = a - 2 * b + c2;
                double x = bend < 0 ? at + 0.5 * (a - c2) / bend : at, v = b;
                sw += v;
                sx += v * k;
                sy += v * x;
                sxx += v * k * k;
                sxy += v * k * x;
            }
            double d = sw * sxx - sx * sx;
            if (!(d > 0.0)) break;
            p = (sw * sxy - sx * sy) / d;
            start = (sy - p * sx) / sw;
        }
        List<Integer> out = new ArrayList<>();
        for (double t = start; Math.round(t) < n; t += p) if (Math.round(t) >= 0) out.add((int) Math.round(t));
        return out.stream().mapToInt(Integer::intValue).toArray();
    }

    private static int[] dynamicProgramming(double[] onset, double period) {
        int n = onset.length;
        double[] score = new double[n];
        int[] back = new int[n];
        int minBack = Math.max(1, (int) Math.round(period / 2.0));
        int maxBack = (int) Math.round(period * 2.0);
        for (int i = 0; i < n; i++) {
            double best = Double.NEGATIVE_INFINITY;
            int bestJ = -1;
            for (int j = i - maxBack; j <= i - minBack; j++) {
                if (j < 0) continue;
                double dev = Math.log((i - j) / period);
                double s = score[j] - TIGHTNESS * dev * dev;
                if (s > best) {
                    best = s;
                    bestJ = j;
                }
            }
            score[i] = onset[i] + (bestJ >= 0 ? Math.max(0.0, best) : 0.0);
            back[i] = bestJ >= 0 && best > 0.0 ? bestJ : -1;
        }
        int start = Math.max(0, n - (int) Math.round(period));
        int last = start;
        for (int i = start; i < n; i++) if (score[i] > score[last]) last = i;

        List<Integer> frames = new ArrayList<>();
        for (int i = last; i >= 0; i = back[i]) {
            frames.add(i);
            if (back[i] < 0) break;
        }
        int[] out = new int[frames.size()];
        for (int i = 0; i < out.length; i++) out[i] = frames.get(out.length - 1 - i);
        return out;
    }

    private static List<int[]> steadyStretches(int[] beats, double[] intervals) {
        List<int[]> out = new ArrayList<>();
        int start = 0, n = beats.length;
        for (int i = 0; i + 1 < n; i++) {
            if (!jumps(beats, intervals, i)) continue;
            int end = i;
            while (end + 2 < n && jumps(beats, intervals, end + 1)) end++;
            int lastBefore = Math.min(i + JUMP_BEATS - 1, n - 2);
            int firstAfter = Math.max(end + 1, lastBefore + 1);
            if (lastBefore + 1 > start) out.add(new int[]{start, lastBefore + 1});
            start = firstAfter;
            i = Math.max(end, firstAfter - 1);
        }
        if (start < n) out.add(new int[]{start, n});
        return out;
    }

    private static boolean jumps(int[] beats, double[] intervals, int i) {
        int to = Math.min(beats.length - 1, i + JUMP_BEATS);
        double local = median(Arrays.copyOfRange(intervals, Math.max(0, i - 16), Math.min(intervals.length, i + 16 + JUMP_BEATS)));
        return Math.abs((beats[to] - beats[i]) / local - (to - i)) > PHASE_JUMP;
    }

    // what marks the beat: kick, snare (mids) and chord changes
    private static final class Marks {
        final TrackFeatures f;
        final double[] kick, snare;
        // the same by how loud they are, a soft hit counts less
        final double[] loudKick, loudSnare;

        Marks(TrackFeatures f, double[] kick) {
            this.f = f;
            this.kick = kick;
            float[] rise = new float[f.frameCount];
            for (int i = 2; i < rise.length; i++) {
                rise[i] = (float) Math.max(0.0, Math.log1p(1e6 * f.midPower[i]) - Math.log1p(1e6 * f.midPower[i - 2]));
            }
            snare = normalizedOnset(rise, f.frameRate);
            loudKick = loudRise(f.lowPower, f.frameCount, f.frameRate);
            loudSnare = loudRise(f.midPower, f.frameCount, f.frameRate);
        }

        private static double[] loudRise(float[] power, int n, double frameRate) {
            int half = (int) (LOUD_SECONDS * frameRate);
            double[] prefix = new double[n + 1], out = new double[n];
            for (int i = 0; i < n; i++) prefix[i + 1] = prefix[i] + Math.sqrt(power[i]);
            for (int i = 2; i < n; i++) {
                int lo = Math.max(0, i - half), hi = Math.min(n, i + half);
                double around = (prefix[hi] - prefix[lo]) / (hi - lo);
                if (around > 0.0) out[i] = Math.max(0.0, Math.sqrt(power[i]) - Math.sqrt(power[i - 2])) / around;
            }
            return out;
        }

        double shift(List<Integer> beats, double period) {
            double[] kicks = new double[4], snares = new double[4], chords = new double[4], loudKicks = new double[4], loudSnares = new double[4];
            for (int q = 0; q < 4; q++) {
                double d = (q == 3 ? -1 : q) * period / 4.0;
                for (int b : beats) {
                    int at = (int) Math.round(b + d);
                    kicks[q] += peakAround(kick, at, 2);
                    snares[q] += peakAround(snare, at, 2);
                    loudKicks[q] += peakAround(loudKick, at, 2);
                    loudSnares[q] += peakAround(loudSnare, at, 2);
                    chords[q] += chordChange(at, (int) Math.round(2 * period));
                }
            }
            int best = 0;
            double top = 0.0;
            for (int q = 0; q < 4; q++) {
                double s = 0.5 * (share(kicks, q) + share(snares, q) + share(loudKicks, q) + share(loudSnares, q)) + CHORD_WEIGHT * share(chords, q);
                if (s > top) {
                    top = s;
                    best = q;
                }
            }
            return (best == 3 ? -1 : best) * period / 4.0;
        }

        private static double share(double[] x, int q) {
            double sum = x[0] + x[1] + x[2] + x[3];
            return sum > 0.0 ? x[q] / sum : 0.0;
        }

        private double chordChange(int at, int frames) {
            int bins = TrackAnalyzer.CHROMA_BINS;
            double dot = 0.0, na = 0.0, nb = 0.0;
            for (int c = 0; c < bins; c++) {
                double a = 0.0, b = 0.0;
                for (int k = Math.max(0, at - frames); k < Math.min(f.frameCount, at); k++) a += f.chroma[k * bins + c];
                for (int k = Math.max(0, at); k < Math.min(f.frameCount, at + frames); k++) b += f.chroma[k * bins + c];
                dot += a * b;
                na += a * a;
                nb += b * b;
            }
            return na > 0 && nb > 0 ? 1.0 - dot / Math.sqrt(na * nb) : 0.0;
        }
    }

    private static int[] shifted(int[] beats, Marks marks, double period, int frameCount) {
        List<Integer> l = new ArrayList<>();
        for (int b : beats) l.add(b);
        double d = marks.shift(l, period);
        if (d == 0.0) return beats;
        return Arrays.stream(beats).map(b -> (int) Math.round(b + d)).filter(b -> b >= 0 && b < frameCount).toArray();
    }

    static int[] unifyPhase(int[] beats, double[] strength, double[] kick, int frameCount, Marks marks) {
        if (beats.length < 16) return beats;
        double[] intervals = new double[beats.length - 1];
        for (int i = 1; i < beats.length; i++) intervals[i - 1] = beats[i] - beats[i - 1];
        double median = median(intervals);

        List<int[]> segments = steadyStretches(beats, intervals);
        if (segments.size() == 1) return shifted(beats, marks, median, frameCount);

        int anchor = 0;
        double best = Double.NEGATIVE_INFINITY;
        double[] at = new double[segments.size()];
        for (int k = 0; k < segments.size(); k++) {
            int[] seg = segments.get(k);
            if (k > 0) {
                double gap = (beats[seg[0]] - beats[segments.get(k - 1)[1] - 1]) / median;
                at[k] = at[k - 1] + gap - Math.rint(gap);
            }
            if (seg[1] - seg[0] < 4) continue;
            double sum = 0.0;
            for (int i = seg[0]; i < seg[1]; i++) sum += peakAround(strength, beats[i], 1);
            double score = sum / Math.sqrt(seg[1] - seg[0]);
            if (score > best) {
                best = score;
                anchor = k;
            }
        }
        int[] a = segments.get(anchor);
        if (a[1] - a[0] < 4) return beats;
        double anchorPeriod = (double) (beats[a[1] - 1] - beats[a[0]]) / (a[1] - 1 - a[0]);

        List<Integer> out = new ArrayList<>();
        // walk out from anchor while neighbours keep its tempo
        int left = anchor;
        while (left > 0) {
            int[] seg = segments.get(left - 1);
            if (seg[1] - seg[0] >= REFINE_FIT_BEATS && Math.abs(segmentPeriod(beats, seg) / anchorPeriod - 1.0) > 0.03) break;
            left--;
        }
        int right = anchor;
        while (right < segments.size() - 1) {
            int[] seg = segments.get(right + 1);
            if (seg[1] - seg[0] >= REFINE_FIT_BEATS && Math.abs(segmentPeriod(beats, seg) / anchorPeriod - 1.0) > 0.03) break;
            right++;
        }
        for (int k = 0; k < left; k++) {
            int[] seg = segments.get(k);
            for (int i = seg[0]; i < seg[1]; i++) out.add(beats[i]);
        }
        // each stretch moves by what it is off the anchor's phase and keeps its own beats: one line over minutes would
        // run off them
        List<Integer> regrid = new ArrayList<>();
        for (int k = left; k <= right; k++) {
            double off = at[anchor] - at[k];
            double d = (off - Math.rint(off)) * anchorPeriod;
            for (int i = segments.get(k)[0]; i < segments.get(k)[1]; i++) {
                int beat = (int) Math.round(beats[i] + d);
                if (!regrid.isEmpty()) {
                    int last = regrid.get(regrid.size() - 1);
                    if (beat - last < anchorPeriod / 2.0) continue;
                    int missing = (int) Math.round((beat - last) / anchorPeriod);
                    for (int m = 1; m < missing; m++) regrid.add((int) Math.round(last + (double) (beat - last) * m / missing));
                }
                regrid.add(beat);
            }
        }
        double move = marks.shift(regrid, anchorPeriod);
        if (move != 0.0) regrid.replaceAll(b -> (int) Math.round(b + move));
        if (kick != null) regrid = keepKickedSegments(beats, segments, left, right, regrid, kick, anchorPeriod);
        for (int frame : regrid) {
            if (frame >= 0 && frame < frameCount && (out.isEmpty() || frame > out.get(out.size() - 1))) out.add(frame);
        }
        for (int k = right + 1; k < segments.size(); k++) {
            int[] seg = segments.get(k);
            for (int i = seg[0]; i < seg[1]; i++) if (beats[i] > out.get(out.size() - 1)) out.add(beats[i]);
        }
        int[] result = new int[out.size()];
        for (int i = 0; i < result.length; i++) result[i] = out.get(i);
        return result;
    }

    // drop edge beats off the line thru their 16 neighbours (last beat snaps to nearby onset where drums stop, would skew outro)
    static int[] trimOutlierEdges(int[] beats, double period) {
        int lo = 0, hi = beats.length;
        double tolerance = 0.06 * period;
        int n = beats.length;
        if (n >= 24) {
            int refFrom = Math.min(16, n / 3), refTo = Math.min(48, n);
            lo = steadyFrom(beats, 0, 1, refFrom, refTo, tolerance);
            hi = n - steadyFrom(reversed(beats), 0, 1, refFrom, refTo, tolerance);
        }
        while (hi - lo > 17 && Math.abs(predicted(beats, lo + 1, lo + 17, lo) - beats[lo]) > tolerance) lo++;
        while (hi - lo > 17 && Math.abs(predicted(beats, hi - 17, hi - 1, hi - 1) - beats[hi - 1]) > tolerance) hi--;
        return Arrays.copyOfRange(beats, lo, hi);
    }

    // first index below refFrom where 4 beats in a row lie on line thru [refFrom,refTo), else refFrom
    private static int steadyFrom(int[] beats, int start, int step, int refFrom, int refTo, double tolerance) {
        for (int k = start; k < refFrom; k += step) {
            boolean steady = true;
            for (int j = k; j < k + 4 && steady; j++) {
                steady = Math.abs(predicted(beats, refFrom, refTo, j) - beats[j]) <= tolerance;
            }
            if (steady) return k;
        }
        return refFrom;
    }

    private static int[] reversed(int[] beats) {
        int[] r = new int[beats.length];
        // negated so sequence still rises, line fit unchanged
        for (int i = 0; i < beats.length; i++) r[i] = -beats[beats.length - 1 - i];
        return r;
    }

    private static double predicted(int[] beats, int from, int to, int index) {
        double meanX = 0, meanY = 0;
        for (int k = from; k < to; k++) {
            meanX += k;
            meanY += beats[k];
        }
        meanX /= to - from;
        meanY /= to - from;
        double sxy = 0, sxx = 0;
        for (int k = from; k < to; k++) {
            sxy += (k - meanX) * (beats[k] - meanY);
            sxx += (k - meanX) * (k - meanX);
        }
        return meanY + sxy / sxx * (index - meanX);
    }

    private static List<Integer> keepKickedSegments(int[] beats, List<int[]> segments, int left, int right,
                                                    List<Integer> regrid, double[] kick, double period) {
        List<Integer> out = new ArrayList<>(regrid);
        for (int k = left; k <= right; k++) {
            int[] seg = segments.get(k);
            if (seg[1] - seg[0] < REFINE_FIT_BEATS) continue;
            double from = beats[seg[0]] - period / 2.0, to = beats[seg[1] - 1] + period / 2.0;
            double own = 0.0, grid = 0.0;
            int gridCount = 0;
            for (int i = seg[0]; i < seg[1]; i++) own += peakAround(kick, beats[i], 1);
            own /= seg[1] - seg[0];
            for (int frame : regrid) {
                if (frame < from || frame > to) continue;
                grid += peakAround(kick, frame, 1);
                gridCount++;
            }
            if (gridCount == 0 || own <= KICKED_RATIO * (grid / gridCount)) continue;
            out.removeIf(frame -> frame >= from && frame <= to);
            for (int i = seg[0]; i < seg[1]; i++) out.add(beats[i]);
        }
        Collections.sort(out);
        return out;
    }

    private static double segmentPeriod(int[] beats, int[] seg) {
        return (double) (beats[seg[1] - 1] - beats[seg[0]]) / Math.max(1, seg[1] - 1 - seg[0]);
    }

    // drop beats in near-silent edges (tracker only extrapolates there)
    private static int[] trimWeakEdges(int[] beats, double[] onset, double period) {
        if (beats.length == 0) return beats;
        int window = Math.max(1, (int) Math.round(period));
        double[] local = new double[beats.length];
        double sumSq = 0.0;
        for (int i = 0; i < beats.length; i++) {
            double s = 0.0;
            int count = 0;
            for (int k = beats[i] - window; k <= beats[i] + window; k++) {
                if (k >= 0 && k < onset.length) {
                    s += onset[k];
                    count++;
                }
            }
            local[i] = count == 0 ? 0.0 : s / count;
            sumSq += local[i] * local[i];
        }
        double threshold = 0.5 * Math.sqrt(sumSq / beats.length);
        int lo = 0, hi = beats.length;
        while (lo < hi && local[lo] < threshold) lo++;
        while (hi > lo && local[hi - 1] < threshold) hi--;
        return Arrays.copyOfRange(beats, lo, hi);
    }

    // each beat's position on line thru its 16 neighbours (follows slow drift, not jitter)
    private static double[] localGrid(int[] beats) {
        int n = beats.length;
        double[] out = new double[n];
        int radius = 8;
        for (int i = 0; i < n; i++) {
            int lo = Math.max(0, Math.min(i - radius, n - 2 * radius - 1));
            int hi = Math.min(n, lo + 2 * radius + 1);
            double meanX = 0, meanY = 0;
            for (int k = lo; k < hi; k++) {
                meanX += k;
                meanY += beats[k];
            }
            meanX /= hi - lo;
            meanY /= hi - lo;
            double sxy = 0, sxx = 0;
            for (int k = lo; k < hi; k++) {
                sxy += (k - meanX) * (beats[k] - meanY);
                sxx += (k - meanX) * (k - meanX);
            }
            double slope = sxx > 0 ? sxy / sxx : 0.0;
            out[i] = meanY + slope * (i - meanX);
        }
        return out;
    }

    private static double evidenceAt(double[] x, double position, boolean line) {
        return line ? peakAround(x, (int) Math.round(position), 1) : interpolatedPeak(x, position);
    }

    private static double interpolatedPeak(double[] x, double position) {
        int i = (int) Math.floor(position);
        double frac = position - i;
        double a = i >= 0 && i < x.length ? x[i] : 0.0;
        double b = i + 1 >= 0 && i + 1 < x.length ? x[i + 1] : 0.0;
        return Math.max(a * (1.0 - frac * 0.5), b * (0.5 + frac * 0.5));
    }

    private static double peakAround(double[] x, int center, int radius) {
        double best = 0.0;
        for (int k = center - radius; k <= center + radius; k++) {
            if (k >= 0 && k < x.length) best = Math.max(best, x[k]);
        }
        return best;
    }

    static double median(double[] values) {
        if (values.length == 0) return 0.0;
        double[] copy = values.clone();
        Arrays.sort(copy);
        int mid = copy.length / 2;
        return copy.length % 2 == 1 ? copy[mid] : 0.5 * (copy[mid - 1] + copy[mid]);
    }

    static double clamp01(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }
}
