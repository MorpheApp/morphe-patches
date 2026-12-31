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

/** what the planner knows about a track, beat grid, loudness, silence, fade out, sections */
public final class TrackAnalysis {

    public static final double CURVE_RATE = 10.0;
    public static final double SILENCE_FLOOR_DB = -55.0;
    public static final double SILENCE_RELATIVE_DB = 40.0;
    private static final double MIN_FADE_OUT_SECONDS = 3.0;
    private static final double MIN_FADE_OUT_DEPTH_DB = 9.0;
    private static final double QUIET_SECTION_DB = 3.0;
    private static final double GRID_CONFIDENCE = 0.2;
    private static final double DRIVE_WINDOW_SECONDS = 2.0;
    private static final double LIFT_MID_DROP_DB = 8.0;
    private static final double LIFT_TILT_DB = 8.0;
    private static final double LIFT_MAX_FALL_DB = 6.0;
    private static final double LIFT_MIN_SECONDS = 0.25;
    // downsweep, low end drops and filter closes (highs fall vs mids, still falling at the end so not just stopped)
    private static final double DOWNSWEEP_MOTION_DB = 4.0;
    private static final double DOWNSWEEP_MAX_FALL_DB = 12.0;
    private static final double DOWNSWEEP_BODY_DB = 6.0;
    private static final double DOWNSWEEP_DRIVE = 0.5;
    private static final double IMPACT_FLUX = 6.0;
    private static final double IMPACT_RISE_DB = 6.0;
    private static final double IMPACT_DECAY_DB = 15.0;
    private static final double MIN_PHRASE_VOTES = 4.0;
    private static final double PHRASE_VOTE_MARGIN = 2.0;
    private static final double TONAL_SMOOTH_SECONDS = 0.15;
    private static final double LEAD_LEVEL_RANGE_DB = 10.0;
    // lead width term, as centered as the bed is 0.25, 1 dB more 0.5, 3 dB more full
    private static final double LEAD_BALANCE_DB = 1.0;
    private static final double LEAD_RISE_DB = 4.0;
    private static final double MAX_BALANCE_DB = 30.0;
    // bed this centered is mono, no lead from audio
    private static final double MONO_BALANCE_DB = 20.0;
    private static final double BED_BALANCE_PERCENTILE = 0.3;

    public enum Energy { LOW, MEDIUM, HIGH }

    public static final class Section {
        public final double start;
        public final double end;
        public final double loudnessDb;
        public final Energy energy;

        Section(double start, double end, double loudnessDb, Energy energy) {
            this.start = start;
            this.end = end;
            this.loudnessDb = loudnessDb;
            this.energy = energy;
        }
    }

    public final double durationSeconds;
    public final double analyzedSeconds;

    public final double bpm;
    public final double beatConfidence;
    public final double downbeatConfidence;
    public final double[] beats;
    public final double[] downbeats;
    public final double trackedFrom;
    public final double trackedTo;

    public final float[] loudnessDb;
    public final float[] lowDb;
    public final float[] highDb;
    public final double bodyLoudnessDb;
    // kick onset strength over a few beats, about 0 in beatless parts
    public final float[] drive;
    public final double bodyDrive;

    public final float[] centerTonalDb;
    public final float[] sideTonalDb;
    public final double bodyTonalDb;
    // lead in front 0 to 1, tonal, centered above the usual balance and not much quieter than the tonal body
    public final float[] lead;
    private final float[] tonalChroma;
    private final double[] keyProfile;
    public final int key;

    public final double leadingSilenceEnd;
    public final double trailingSilenceStart;
    public final double fadeOutStart;
    public final List<Section> sections;
    public final double outroStart;
    public final double introEnd;
    public final double[] lifts;
    // last hit of the part (often pushed an eighth early), music drops after
    public final double[] pushes;
    // hard hit plus sub boom dying over a couple secs, what a sweep resolves into
    public final double[] impacts;

    private TrackAnalysis(Builder b) {
        durationSeconds = b.durationSeconds;
        analyzedSeconds = b.analyzedSeconds;
        bpm = b.beat.bpm;
        beatConfidence = b.beat.confidence;
        downbeatConfidence = b.beat.downbeatConfidence;
        beats = b.beats;
        downbeats = b.downbeats;
        trackedFrom = b.beat.beats.length > 0 ? b.beat.beats[0] : Double.NaN;
        trackedTo = b.beat.beats.length > 0 ? b.beat.beats[b.beat.beats.length - 1] : Double.NaN;
        loudnessDb = b.loudnessDb;
        lowDb = b.lowDb;
        highDb = b.highDb;
        bodyLoudnessDb = b.bodyLoudnessDb;
        drive = b.drive;
        bodyDrive = b.bodyDrive;
        centerTonalDb = b.centerTonalDb;
        sideTonalDb = b.sideTonalDb;
        bodyTonalDb = b.bodyTonalDb;
        lead = b.lead;
        tonalChroma = b.tonalChroma;
        keyProfile = b.keyProfile;
        key = b.key;
        leadingSilenceEnd = b.leadingSilenceEnd;
        trailingSilenceStart = b.trailingSilenceStart;
        fadeOutStart = b.fadeOutStart;
        sections = Collections.unmodifiableList(b.sections);
        outroStart = b.outroStart;
        introEnd = b.introEnd;
        lifts = b.lifts;
        pushes = b.pushes;
        impacts = b.impacts;
    }

    // full duration from the player, can exceed the features if only the start was heard
    public static TrackAnalysis compute(TrackFeatures f, double durationSeconds) {
        Builder b = new Builder();
        b.analyzedSeconds = f.durationSeconds();
        b.durationSeconds = Math.max(durationSeconds, b.analyzedSeconds);
        // player duration can be a bit longer than the decoded audio
        b.complete = b.analyzedSeconds >= b.durationSeconds - 1.0;
        b.beat = BeatTracker.track(f);

        b.loudnessDb = curve(f, f.power);
        b.lowDb = curve(f, f.lowPower);
        b.midDb = curve(f, f.midPower);
        b.highDb = curve(f, f.highPower);
        b.bodyLoudnessDb = bodyLevel(b.loudnessDb);
        b.drive = driveCurve(f);
        b.bodyDrive = percentile(b.drive, 0.8);
        tonal(f, b);

        double silence = Math.max(SILENCE_FLOOR_DB, b.bodyLoudnessDb - SILENCE_RELATIVE_DB);
        b.leadingSilenceEnd = leadingSilenceEnd(b.loudnessDb, silence);
        b.trailingSilenceStart = b.complete ? trailingSilenceStart(b.loudnessDb, silence) : Double.NaN;
        extendGrid(b);

        if (b.complete) detectFadeOut(b);
        b.sections = sections(f, b);
        detectIntroOutro(b);
        lifts(f, b);
        b.impacts = impacts(f);
        return new TrackAnalysis(b);
    }

    private static final class Builder {
        double durationSeconds, analyzedSeconds;
        boolean complete;
        BeatTracker.Result beat;
        double[] beats, downbeats;
        float[] loudnessDb, lowDb, midDb, highDb;
        double bodyLoudnessDb;
        float[] drive;
        double bodyDrive;
        float[] centerTonalDb, sideTonalDb, lead, tonalChroma;
        double bodyCenterTonalDb, bodyTonalDb, typicalBalanceDb;
        int key = -1;
        double[] keyProfile = new double[12];
        double leadingSilenceEnd, trailingSilenceStart = Double.NaN;
        double fadeOutStart = Double.NaN;
        List<Section> sections = new ArrayList<>();
        double outroStart = Double.NaN, introEnd = Double.NaN;
        double[] lifts = new double[0], pushes = new double[0], impacts = new double[0];
    }

    public boolean hasBeatGrid(double minConfidence) {
        return beatConfidence >= minConfidence && downbeats.length >= 2;
    }

    public double musicalEnd() {
        return Double.isNaN(trailingSilenceStart) ? durationSeconds : trailingSilenceStart;
    }

    public double loudnessAt(double seconds) {
        return sample(loudnessDb, seconds);
    }

    public double driveBetween(double from, double to) {
        int lo = Math.max(0, (int) Math.floor(from * CURVE_RATE));
        int hi = Math.min(drive.length, (int) Math.ceil(to * CURVE_RATE));
        if (hi <= lo) return 0.0;
        double sum = 0.0;
        for (int i = lo; i < hi; i++) sum += drive[i];
        return sum / (hi - lo);
    }

    public double lowDbAt(double seconds) {
        return sample(lowDb, seconds);
    }

    public double leadAt(double seconds) {
        int i = (int) Math.floor(seconds * CURVE_RATE);
        return i < 0 || i >= lead.length ? 0.0 : lead[i];
    }

    public double tonalPresenceAt(double seconds) {
        int i = (int) Math.floor(seconds * CURVE_RATE);
        if (i < 0 || i >= centerTonalDb.length) return 0.0;
        return clamp01((tonalDbAt(seconds) - (bodyTonalDb - 15.0)) / 15.0);
    }

    public double tonalDbAt(double seconds) {
        return toDb(Math.pow(10.0, sample(centerTonalDb, seconds) / 10.0)
                + Math.pow(10.0, sample(sideTonalDb, seconds) / 10.0));
    }

    public double[] keyProfile() {
        return keyProfile.clone();
    }

    public double[] chromaBetween(double from, double to) {
        double[] c = new double[12];
        int steps = tonalChroma.length / 12;
        int lo = Math.max(0, (int) Math.floor(from * CURVE_RATE));
        int hi = Math.min(steps, (int) Math.ceil(to * CURVE_RATE));
        for (int i = lo; i < hi; i++) {
            for (int k = 0; k < 12; k++) c[k] += tonalChroma[i * 12 + k];
        }
        return c;
    }

    public double loudnessBetween(double from, double to) {
        return meanDb(loudnessDb, from, to);
    }

    public double lowDbBetween(double from, double to) {
        return meanDb(lowDb, from, to);
    }

    public double localBpm(double from, double to) {
        // extrapolated beats carry no info
        if (!Double.isNaN(trackedFrom)) {
            from = Math.max(from, trackedFrom - 1e-6);
            to = Math.min(to, trackedTo + 1e-6);
        }
        int lo = 0;
        while (lo < beats.length && beats[lo] < from) lo++;
        int hi = lo;
        while (hi < beats.length && beats[hi] <= to) hi++;
        if (hi - lo < 8) return bpm;
        double secondsPerBeat = BeatTracker.regressionSlope(beats, lo, hi);
        if (!(secondsPerBeat > 0) || Math.abs(60.0 / secondsPerBeat - bpm) > bpm * 0.08) return bpm;
        return 60.0 / secondsPerBeat;
    }

    public double nearestDownbeat(double seconds) {
        double db = nearest(downbeats, seconds);
        if (Double.isNaN(db) || seconds >= downbeats[0]) return db;
        double bar = barSeconds(downbeats[0], downbeats[0] + 20.0);
        double back = downbeats[0] - Math.round((downbeats[0] - seconds) / bar) * bar;
        return back >= -0.02 ? back : back + bar;
    }

    public double firstDownbeatAtOrAfter(double seconds) {
        for (double d : downbeats) if (d >= seconds - 1e-6) return d;
        return Double.NaN;
    }

    public double barSeconds(double from, double to) {
        double local = localBpm(from, to);
        return local > 0 ? 60.0 / local * BeatTracker.BEATS_PER_BAR : 2.0;
    }

    private static float[] curve(TrackFeatures f, float[] power) {
        int frames = f.frameCount;
        int length = (int) Math.ceil(frames / f.frameRate * CURVE_RATE);
        float[] out = new float[length];
        for (int i = 0; i < length; i++) {
            int lo = (int) Math.floor(i / CURVE_RATE * f.frameRate);
            int hi = Math.min(frames, (int) Math.floor((i + 1) / CURVE_RATE * f.frameRate));
            double sum = 0.0;
            int count = 0;
            for (int k = lo; k < hi; k++) {
                sum += power[k];
                count++;
            }
            out[i] = (float) toDb(count == 0 ? 0.0 : sum / count);
        }
        return out;
    }

    private static void tonal(TrackFeatures f, Builder b) {
        int length = b.loudnessDb.length;
        b.centerTonalDb = smooth(curve(f, f.centerTonal), (int) Math.round(TONAL_SMOOTH_SECONDS * CURVE_RATE));
        b.sideTonalDb = smooth(curve(f, f.sideTonal), (int) Math.round(TONAL_SMOOTH_SECONDS * CURVE_RATE));

        b.tonalChroma = new float[length * 12];
        double[] total = new double[12];
        for (int i = 0; i < length; i++) {
            int lo = (int) Math.floor(i / CURVE_RATE * f.frameRate);
            int hi = Math.min(f.frameCount, (int) Math.floor((i + 1) / CURVE_RATE * f.frameRate));
            for (int k = lo; k < hi; k++) {
                // loud leads, quiet still counts
                double w = Math.sqrt(f.centerTonal[k] + f.sideTonal[k]);
                for (int c = 0; c < 12; c++) {
                    double v = w * f.tonalChroma[k * 12 + c];
                    b.tonalChroma[i * 12 + c] += (float) v;
                    total[c] += v;
                }
            }
        }
        b.keyProfile = total;
        b.key = Harmony.key(total);

        b.bodyCenterTonalDb = bodyLevel(b.centerTonalDb);
        float[] tonalDb = new float[length];
        for (int i = 0; i < length; i++) {
            tonalDb[i] = (float) toDb(Math.pow(10.0, b.centerTonalDb[i] / 10.0)
                    + Math.pow(10.0, b.sideTonalDb[i] / 10.0));
        }
        b.bodyTonalDb = bodyLevel(tonalDb);
        float[] balance = new float[length];
        int active = 0;
        for (int i = 0; i < length; i++) {
            balance[i] = b.centerTonalDb[i] - b.sideTonalDb[i];
            if (b.centerTonalDb[i] > b.bodyCenterTonalDb - 12.0) active++;
        }
        float[] activeBalance = new float[active];
        for (int i = 0, j = 0; i < length; i++) {
            if (b.centerTonalDb[i] > b.bodyCenterTonalDb - 12.0) {
                activeBalance[j++] = (float) Math.min(MAX_BALANCE_DB, balance[i]);
            }
        }
        b.typicalBalanceDb = percentile(activeBalance, BED_BALANCE_PERCENTILE);

        b.lead = new float[length];
        if (b.typicalBalanceDb >= MONO_BALANCE_DB) return;
        for (int i = 0; i < length; i++) {
            double below = b.bodyCenterTonalDb - b.centerTonalDb[i];
            double level = clamp01(1.0 - below / LEAD_LEVEL_RANGE_DB);
            double width = clamp01((Math.min(MAX_BALANCE_DB, balance[i]) - b.typicalBalanceDb + LEAD_BALANCE_DB)
                    / LEAD_RISE_DB);
            b.lead[i] = (float) (level * width);
        }
    }

    private static double clamp01(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }

    private static float[] driveCurve(TrackFeatures f) {
        int length = (int) Math.ceil(f.frameCount / f.frameRate * CURVE_RATE);
        int radius = (int) Math.round(DRIVE_WINDOW_SECONDS / 2.0 * f.frameRate);
        double[] prefix = new double[f.frameCount + 1];
        for (int k = 0; k < f.frameCount; k++) prefix[k + 1] = prefix[k] + f.lowFlux[k];
        float[] out = new float[length];
        for (int i = 0; i < length; i++) {
            int center = (int) Math.floor((i + 0.5) / CURVE_RATE * f.frameRate);
            int lo = Math.max(0, center - radius), hi = Math.min(f.frameCount, center + radius);
            out[i] = hi > lo ? (float) ((prefix[hi] - prefix[lo]) / (hi - lo)) : 0f;
        }
        return out;
    }

    private static double percentile(float[] x, double q) {
        if (x.length == 0) return 0.0;
        float[] sorted = x.clone();
        Arrays.sort(sorted);
        return sorted[(int) Math.floor(q * (sorted.length - 1))];
    }

    static double toDb(double power) {
        return 10.0 * Math.log10(Math.max(power, 1e-12));
    }

    // high percentile so quiet intros dont pull it down
    private static double bodyLevel(float[] loudness) {
        if (loudness.length == 0) return SILENCE_FLOOR_DB;
        float[] sorted = loudness.clone();
        Arrays.sort(sorted);
        return sorted[(int) Math.floor(0.75 * (sorted.length - 1))];
    }

    private static double leadingSilenceEnd(float[] loudness, double threshold) {
        for (int i = 0; i < loudness.length; i++) {
            if (loudness[i] > threshold) return Math.max(0.0, i / CURVE_RATE - 0.05);
        }
        return 0.0;
    }

    private static double trailingSilenceStart(float[] loudness, double threshold) {
        for (int i = loudness.length - 1; i >= 0; i--) {
            if (loudness[i] > threshold) return (i + 1) / CURVE_RATE;
        }
        return loudness.length / CURVE_RATE;
    }

    private static float[] smooth(float[] x, int radius) {
        float[] out = new float[x.length];
        for (int i = 0; i < x.length; i++) {
            double powerSum = 0.0;
            int count = 0;
            for (int k = i - radius; k <= i + radius; k++) {
                if (k >= 0 && k < x.length) {
                    powerSum += Math.pow(10.0, x[k] / 10.0);
                    count++;
                }
            }
            out[i] = (float) toDb(powerSum / count);
        }
        return out;
    }

    private static void detectFadeOut(Builder b) {
        float[] smoothed = smooth(b.loudnessDb, (int) Math.round(CURVE_RATE * 0.5));
        int end = Math.min(smoothed.length - 1, (int) Math.floor(b.trailingSilenceStart * CURVE_RATE) - 1);
        if (end < CURVE_RATE * 5) return;
        double tolerance = 2.0;
        double runningMax = smoothed[end];
        int start = end;
        for (int i = end - 1; i >= 0; i--) {
            if (smoothed[i] < runningMax - tolerance) break;
            runningMax = Math.max(runningMax, smoothed[i]);
            start = i;
            if (smoothed[i] >= b.bodyLoudnessDb - 1.5) break;
        }
        double startSeconds = start / CURVE_RATE;
        // 0.5 s before the end where the fade is still audible
        int depthIndex = Math.max(start, end - (int) Math.round(CURVE_RATE * 0.5));
        double depth = smoothed[start] - smoothed[depthIndex];
        double midLevel = smoothed[(start + depthIndex) / 2];
        double linearMid = (smoothed[start] + smoothed[depthIndex]) / 2.0;
        boolean gradual = Math.abs(midLevel - linearMid) <= Math.max(3.0, depth * 0.3);
        if (gradual && b.trailingSilenceStart - startSeconds >= MIN_FADE_OUT_SECONDS && depth >= MIN_FADE_OUT_DEPTH_DB) {
            b.fadeOutStart = startSeconds;
        }
    }

    private static final double MIN_SECTION_SECONDS = 4.0;

    private static List<Section> sections(TrackFeatures f, Builder b) {
        List<Double> unitStarts = new ArrayList<>();
        boolean bars = b.beat.confidence >= GRID_CONFIDENCE && b.downbeats.length >= 8;
        if (bars) {
            for (double d : b.downbeats) unitStarts.add(d);
        } else {
            for (double t = 0.0; t < b.analyzedSeconds; t += 2.0) unitStarts.add(t);
        }
        double contentStart = b.leadingSilenceEnd;
        double contentEnd = Double.isNaN(b.trailingSilenceStart) ? b.analyzedSeconds : b.trailingSilenceStart;
        List<Section> out = new ArrayList<>();
        if (unitStarts.size() < 4 || contentEnd - contentStart < 8.0) {
            if (contentEnd > contentStart) {
                double level = meanDb(b.loudnessDb, contentStart, contentEnd);
                out.add(new Section(contentStart, contentEnd, level, energyOf(level, b.bodyLoudnessDb)));
            }
            return out;
        }

        int units = unitStarts.size();
        final int dims = 5;
        double[][] feat = new double[units][dims];
        for (int u = 0; u < units; u++) {
            double from = unitStarts.get(u);
            double to = u + 1 < units ? unitStarts.get(u + 1) : Math.min(b.analyzedSeconds, from + 2.0);
            feat[u][0] = meanDb(b.loudnessDb, from, to);
            feat[u][1] = meanDb(b.lowDb, from, to);
            feat[u][2] = meanDb(b.midDb, from, to);
            feat[u][3] = meanDb(b.highDb, from, to);
            feat[u][4] = meanFlux(f, from, to);
        }
        for (int d = 0; d < dims; d++) {
            double mean = 0.0, sq = 0.0;
            for (double[] row : feat) mean += row[d];
            mean /= units;
            for (double[] row : feat) sq += (row[d] - mean) * (row[d] - mean);
            double std = Math.sqrt(sq / units);
            for (double[] row : feat) row[d] = std > 1e-9 ? (row[d] - mean) / std : 0.0;
        }

        int w = 4;
        double[] novelty = new double[units];
        for (int u = 2; u < units - 1; u++) {
            int before = Math.min(w, u), after = Math.min(w, units - u);
            if (before < 2 || after < 2) continue;
            double dist = 0.0;
            for (int d = 0; d < dims; d++) {
                double mb = 0.0, ma = 0.0;
                for (int k = u - before; k < u; k++) mb += feat[k][d];
                for (int k = u; k < u + after; k++) ma += feat[k][d];
                double diff = mb / before - ma / after;
                dist += diff * diff;
            }
            novelty[u] = Math.sqrt(dist);
        }
        double mean = 0.0, sq = 0.0;
        for (double v : novelty) mean += v;
        mean /= units;
        for (double v : novelty) sq += (v - mean) * (v - mean);
        double threshold = Math.max(0.8, mean + 0.5 * Math.sqrt(sq / units));

        double edge = bars ? Math.min(MIN_SECTION_SECONDS, 1.9 * barNear(b.downbeats, contentStart)) : MIN_SECTION_SECONDS;
        List<Integer> peaks = new ArrayList<>();
        int minSpacing = 4;
        int lastPeak = -minSpacing;
        for (int u = 1; u < units - 1; u++) {
            if (novelty[u] < threshold) continue;
            boolean isPeak = true;
            for (int k = Math.max(0, u - 2); k <= Math.min(units - 1, u + 2); k++) {
                if (novelty[k] > novelty[u]) {
                    isPeak = false;
                    break;
                }
            }
            double t = unitStarts.get(u);
            if (isPeak && u - lastPeak >= minSpacing && t > contentStart + edge && t < contentEnd - edge) {
                peaks.add(u);
                lastPeak = u;
            }
        }
        if (bars) {
            liftRisesPastPickups(peaks, feat, units);
            snapFallsToPhrases(peaks, feat, novelty, units);
        }
        List<Double> boundaries = new ArrayList<>();
        boundaries.add(contentStart);
        for (int u : peaks) boundaries.add(unitStarts.get(u));
        boundaries.add(contentEnd);

        for (int i = 0; i + 1 < boundaries.size(); i++) {
            double from = boundaries.get(i), to = boundaries.get(i + 1);
            double level = meanDb(b.loudnessDb, from, to);
            out.add(new Section(from, to, level, energyOf(level, b.bodyLoudnessDb)));
        }
        return out;
    }

    private static void lifts(TrackFeatures f, Builder b) {
        List<Double> out = new ArrayList<>(), starts = new ArrayList<>();
        b.lifts = new double[0];
        b.pushes = new double[0];
        if (b.beat.confidence < GRID_CONFIDENCE) return;
        for (double one : b.downbeats) {
            if (one > b.analyzedSeconds) break;
            double bar = barNear(b.downbeats, one);
            for (double s = one - bar; s < one - LIFT_MIN_SECONDS; s += 0.025) {
                if (s < 0.5) continue;
                double midDrop = framesDb(f, f.midPower, s - 0.5, s) - framesDb(f, f.midPower, s, s + 0.3);
                double tiltBefore = framesDb(f, f.highPower, s - 0.5, s) - framesDb(f, f.midPower, s - 0.5, s);
                double tiltAfter = framesDb(f, f.highPower, s, one) - framesDb(f, f.midPower, s, one);
                double fall = framesDb(f, f.power, s - 0.5, s) - framesDb(f, f.power, s, one);
                boolean riser = midDrop >= LIFT_MID_DROP_DB && tiltAfter - tiltBefore >= LIFT_TILT_DB
                        && fall <= LIFT_MAX_FALL_DB;
                double lowDrop = framesDb(f, f.lowPower, s - 0.5, s) - framesDb(f, f.lowPower, s, one);
                double third = (one - s) / 3.0;
                double tiltFirst = framesDb(f, f.highPower, s, s + third) - framesDb(f, f.midPower, s, s + third);
                double tiltLast = framesDb(f, f.highPower, one - third, one) - framesDb(f, f.midPower, one - third, one);
                boolean downsweep = meanDb(b.loudnessDb, s - 0.5, s) >= b.bodyLoudnessDb - DOWNSWEEP_BODY_DB
                        && mean(b.drive, s - bar, s) >= DOWNSWEEP_DRIVE * b.bodyDrive
                        && lowDrop >= LIFT_MID_DROP_DB && tiltBefore - tiltAfter >= LIFT_TILT_DB
                        && tiltFirst - tiltLast >= DOWNSWEEP_MOTION_DB && fall <= DOWNSWEEP_MAX_FALL_DB;
                if (riser || downsweep) {
                    out.add(one);
                    starts.add(s);
                    break;
                }
            }
        }
        b.lifts = toArray(out);
        b.pushes = toArray(starts);
    }

    private static double[] impacts(TrackFeatures f) {
        List<Double> out = new ArrayList<>();
        if (f.frameCount < 3) return new double[0];
        float[] sorted = f.flux.clone();
        java.util.Arrays.sort(sorted);
        double median = sorted[sorted.length / 2];
        double last = Double.NEGATIVE_INFINITY;
        for (int i = 1; i < f.frameCount - 1; i++) {
            double t = f.timeOf(i);
            if (f.flux[i] < IMPACT_FLUX * median || f.flux[i] < f.flux[i - 1] || f.flux[i] < f.flux[i + 1]) continue;
            if (t - last < 2.0 || t + 2.5 > f.durationSeconds()) continue;
            double hit = framesDb(f, f.lowPower, t, t + 0.3);
            if (hit - framesDb(f, f.lowPower, t - 0.5, t - 0.05) >= IMPACT_RISE_DB
                    && hit - framesDb(f, f.lowPower, t + 1.5, t + 2.5) >= IMPACT_DECAY_DB) {
                out.add(t);
                last = t;
            }
        }
        return toArray(out);
    }

    private static double mean(float[] curve, double from, double to) {
        int lo = Math.max(0, (int) Math.floor(from * CURVE_RATE));
        int hi = Math.min(curve.length, (int) Math.ceil(to * CURVE_RATE));
        double sum = 0.0;
        for (int i = lo; i < hi; i++) sum += curve[i];
        return hi > lo ? sum / (hi - lo) : 0.0;
    }

    private static double framesDb(TrackFeatures f, float[] power, double from, double to) {
        int lo = Math.max(0, f.frameAt(from)), hi = Math.min(f.frameCount, Math.max(lo + 1, f.frameAt(to)));
        double sum = 0.0;
        for (int i = lo; i < hi; i++) sum += power[i];
        return 10.0 * Math.log10(Math.max(hi > lo ? sum / (hi - lo) : 0.0, 1e-12));
    }

    private static double barNear(double[] downbeats, double t) {
        for (int i = 1; i < downbeats.length; i++) if (downbeats[i] >= t) return downbeats[i] - downbeats[i - 1];
        return downbeats.length >= 2 ? downbeats[downbeats.length - 1] - downbeats[downbeats.length - 2] : 2.0;
    }

    private static double[] toArray(List<Double> list) {
        double[] a = new double[list.size()];
        for (int i = 0; i < a.length; i++) a[i] = list.get(i);
        return a;
    }

    public boolean impactAt(double t, double tolerance) {
        for (double x : impacts) if (Math.abs(x - t) <= tolerance) return true;
        return false;
    }

    public boolean pushAt(double t, double tolerance) {
        for (double x : pushes) if (Math.abs(x - t) <= tolerance) return true;
        return false;
    }

    public boolean liftAt(double t, double tolerance) {
        for (double x : lifts) if (Math.abs(x - t) <= tolerance) return true;
        return false;
    }

    private static void snapFallsToPhrases(List<Integer> peaks, double[][] feat, double[] novelty, int units) {
        double[] votes = new double[4];
        for (int u : peaks) if (rise(feat, u, units) > 0) votes[u % 4] += novelty[u];
        int phase = 0;
        for (int p = 1; p < 4; p++) if (votes[p] > votes[phase]) phase = p;
        for (int p = 0; p < 4; p++) if (p != phase && votes[p] * PHRASE_VOTE_MARGIN > votes[phase]) return;
        if (votes[phase] < MIN_PHRASE_VOTES) return;
        for (int i = 0; i < peaks.size(); i++) {
            int u = peaks.get(i);
            if ((u + 1) % 4 != phase || u + 1 >= units - 1 || rise(feat, u, units) >= 0) continue;
            if (i + 1 < peaks.size() && peaks.get(i + 1) <= u + 2) continue;
            peaks.set(i, u + 1);
        }
    }

    private static void liftRisesPastPickups(List<Integer> peaks, double[][] feat, int units) {
        for (int i = 0; i < peaks.size(); i++) {
            int u = peaks.get(i);
            if (u + 2 >= units || rise(feat, u, units) <= 0) continue;
            if (i + 1 < peaks.size() && peaks.get(i + 1) <= u + 2) continue;
            double before = 0.0, after = 0.0;
            int nb = 0, na = 0;
            for (int k = Math.max(0, u - 4); k < u; k++, nb++) before += feat[k][0];
            for (int k = u + 1; k < Math.min(units, u + 5); k++, na++) after += feat[k][0];
            if (nb == 0) continue;
            before /= nb;
            after /= na;
            if (Math.abs(feat[u][0] - before) < Math.abs(feat[u][0] - after)) peaks.set(i, u + 1);
        }
    }

    private static double rise(double[][] feat, int u, int units) {
        double before = 0.0, after = 0.0;
        int nb = 0, na = 0;
        for (int k = Math.max(0, u - 4); k < u; k++, nb++) before += feat[k][0];
        for (int k = u; k < Math.min(units, u + 4); k++, na++) after += feat[k][0];
        return nb == 0 || na == 0 ? 0.0 : after / na - before / nb;
    }

    private static void extendGrid(Builder b) {
        double[] beats = b.beat.beats;
        b.beats = beats;
        b.downbeats = b.beat.downbeats;
        if (b.beat.confidence < GRID_CONFIDENCE || beats.length < 8 || b.downbeats.length == 0) return;
        double contentStart = b.leadingSilenceEnd;
        double contentEnd = Double.isNaN(b.trailingSilenceStart) ? b.analyzedSeconds : b.trailingSilenceStart;
        double headPeriod = edgePeriod(beats, b.beat.bpm, true);
        double tailPeriod = edgePeriod(beats, b.beat.bpm, false);
        // from a line thru the edge beats, the last beat alone wobbles when drums drop
        double headAnchor = edgeAnchor(beats, headPeriod, true);
        double tailAnchor = edgeAnchor(beats, tailPeriod, false);

        List<Double> head = new ArrayList<>();
        for (double t = headAnchor - headPeriod; t >= contentStart - 0.05; t -= headPeriod) head.add(0, t);
        List<Double> tail = new ArrayList<>();
        for (double t = tailAnchor + tailPeriod; t <= contentEnd; t += tailPeriod) tail.add(t);

        double[] all = new double[head.size() + beats.length + tail.size()];
        int i = 0;
        for (double t : head) all[i++] = t;
        for (double t : beats) all[i++] = t;
        for (double t : tail) all[i++] = t;

        int firstDownbeat = Arrays.binarySearch(all, b.beat.downbeats[0]);
        if (firstDownbeat < 0) return;
        int[] index = BeatTracker.beatIndices(all);
        int phase = Math.floorMod(index[firstDownbeat], BeatTracker.BEATS_PER_BAR);
        List<Double> downbeats = new ArrayList<>();
        for (int k = 0; k < all.length; k++) {
            if (Math.floorMod(index[k], BeatTracker.BEATS_PER_BAR) == phase) downbeats.add(all[k]);
        }
        double[] downbeatArray = new double[downbeats.size()];
        for (int k = 0; k < downbeatArray.length; k++) downbeatArray[k] = downbeats.get(k);
        b.beats = all;
        b.downbeats = downbeatArray;
    }

    // fit over 32 edge beats if within 1% of the global tempo, else global
    private static double edgePeriod(double[] beats, double bpm, boolean head) {
        double global = 60.0 / bpm;
        int n = Math.min(32, beats.length);
        double local = head
                ? BeatTracker.regressionSlope(beats, 0, n)
                : BeatTracker.regressionSlope(beats, beats.length - n, beats.length);
        return local > 0 && Math.abs(local / global - 1.0) < 0.01 ? local : global;
    }

    private static double edgeAnchor(double[] beats, double period, boolean head) {
        int n = Math.min(32, beats.length);
        int edge = head ? 0 : beats.length - 1;
        double sum = 0.0;
        for (int k = 0; k < n; k++) {
            int i = head ? k : beats.length - 1 - k;
            sum += beats[i] + (edge - i) * period;
        }
        return sum / n;
    }

    private static Energy energyOf(double level, double body) {
        if (level < body - 6.0) return Energy.LOW;
        if (level < body - QUIET_SECTION_DB) return Energy.MEDIUM;
        return Energy.HIGH;
    }

    private static void detectIntroOutro(Builder b) {
        List<Section> s = b.sections;
        double quiet = b.bodyLoudnessDb - QUIET_SECTION_DB;
        if (s.size() >= 2) {
            int i = 0;
            while (i < s.size() - 1 && s.get(i).loudnessDb <= quiet) i++;
            if (i > 0) {
                double end = s.get(i - 1).end;
                if (end <= 45.0 && b.analyzedSeconds >= end + 4.0) b.introEnd = end;
            }
            int j = s.size() - 1;
            while (j > 0 && s.get(j).loudnessDb <= quiet) j--;
            if (b.complete && j < s.size() - 1) {
                double start = s.get(j + 1).start;
                if (start >= b.durationSeconds - 75.0) b.outroStart = start;
            }
        }
        if (!Double.isNaN(b.fadeOutStart) && (Double.isNaN(b.outroStart) || b.fadeOutStart < b.outroStart)) {
            b.outroStart = b.fadeOutStart;
        }
    }

    private static double meanFlux(TrackFeatures f, double from, double to) {
        int lo = Math.max(0, f.frameAt(from)), hi = Math.min(f.frameCount, f.frameAt(to));
        if (hi <= lo) return 0.0;
        double s = 0.0;
        for (int k = lo; k < hi; k++) s += f.flux[k];
        return s / (hi - lo);
    }

    static double meanDb(float[] curve, double from, double to) {
        int lo = Math.max(0, (int) Math.floor(from * CURVE_RATE));
        int hi = Math.min(curve.length, (int) Math.ceil(to * CURVE_RATE));
        if (hi <= lo) return lo < curve.length && lo >= 0 ? curve[lo] : SILENCE_FLOOR_DB - 20.0;
        double power = 0.0;
        for (int i = lo; i < hi; i++) power += Math.pow(10.0, curve[i] / 10.0);
        return toDb(power / (hi - lo));
    }

    private static double sample(float[] curve, double seconds) {
        if (curve.length == 0) return SILENCE_FLOOR_DB - 20.0;
        int i = (int) Math.floor(seconds * CURVE_RATE);
        return curve[Math.max(0, Math.min(curve.length - 1, i))];
    }

    private static double nearest(double[] times, double seconds) {
        if (times.length == 0) return Double.NaN;
        int i = Arrays.binarySearch(times, seconds);
        if (i >= 0) return times[i];
        int ins = -i - 1;
        if (ins == 0) return times[0];
        if (ins == times.length) return times[times.length - 1];
        return seconds - times[ins - 1] <= times[ins] - seconds ? times[ins - 1] : times[ins];
    }
}
