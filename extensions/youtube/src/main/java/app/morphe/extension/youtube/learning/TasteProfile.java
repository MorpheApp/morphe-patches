/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original implementation. The idea of showing the user a taste screen is inspired by
 * Flow (https://github.com/Flow-Tube/Flow), no Flow code is used.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.learning;

import java.util.List;

/**
 * Numbers about how the user watches, made from what was learned. Everything here is derived from
 * watch behavior, not from what videos are about, so no video content is classified.
 * Has no Android dependencies so it can be unit tested.
 */
public final class TasteProfile {

    public static final int AXES = 5;
    /** Axis order of {@link Snapshot#profileAxes}. */
    public static final int AXIS_DEPTH = 0;
    public static final int AXIS_FINISHING = 1;
    public static final int AXIS_LONG_FORM = 2;
    public static final int AXIS_VARIETY = 3;
    public static final int AXIS_PICKY = 4;

    /** Watched videos needed before the profile is shown as complete. */
    static final int MATURE_VIDEOS = 100;
    /** Watched videos needed before a persona is chosen. */
    static final int PERSONA_MIN_VIDEOS = 10;
    /** Watched videos in the current part of the week needed before it is compared with the whole profile. */
    static final int NOW_MIN_VIDEOS = 5;
    /** Variety reaches 1 when positive interests are spread evenly over this many words. */
    private static final double VARIETY_WORDS = 64;

    public enum Persona {
        NEWCOMER, EXPLORER, COMPLETIONIST, DEEP_DIVER, SKIMMER, SPECIALIST, REGULAR
    }

    public static final class Snapshot {
        public int videos;
        /** 0 to 1. */
        public double maturity;
        public Persona persona = Persona.NEWCOMER;
        /** Each 0 to 1. See the AXIS constants. */
        public double[] profileAxes = new double[AXES];
        /** Same axes for the current part of the week. Null if too few videos were watched then. */
        public double[] nowAxes;
        /** Share of engaged videos in each length class, 0 to 1. */
        public double[] lengthShare = new double[WatchTally.LENGTH_CLASSES];
        /** Same for the current part of the week. Null if too few videos were watched then. */
        public double[] lengthShareNow;
        /** Videos in each of the 8 parts of the week. See {@link LearningEngine#timeBucket}. */
        public long[] videosByBucket = new long[LearningEngine.TIME_BUCKETS];
        public int currentBucket;
        public double averageWatched;
        public double finishedRate;
        public double skippedRate;
        public long watchedMs;
        public int words;
        public int channels;
        public int titlesSeen;
        public int blockedChannels;
    }

    /**
     * @param total   All watched videos.
     * @param weights Positive word weights, for variety.
     */
    static double[] axes(WatchTally total, List<Double> weights) {
        final double[] axes = new double[AXES];
        if (total.videos > 0) {
            final double n = total.videos;
            axes[AXIS_DEPTH] = clamp01(total.fractionMilli / 1000.0 / n);
            axes[AXIS_FINISHING] = clamp01(total.finished / n);
            long longForm = 0;
            for (int i = 2; i < WatchTally.LENGTH_CLASSES; i++) longForm += total.lengthAll[i];
            axes[AXIS_LONG_FORM] = clamp01(longForm / n);
            axes[AXIS_PICKY] = clamp01(total.skipped / n);
        }
        axes[AXIS_VARIETY] = variety(weights);
        return axes;
    }

    /**
     * Evenness and number of interests together: the entropy of the positive word weights, compared with
     * the entropy of {@link #VARIETY_WORDS} equal interests.
     */
    static double variety(List<Double> weights) {
        double sum = 0;
        for (double w : weights) sum += w;
        if (weights.size() < 2 || sum <= 0) {
            return 0;
        }
        double entropy = 0;
        for (double w : weights) {
            final double p = w / sum;
            entropy -= p * Math.log(p);
        }
        return clamp01(entropy / Math.log(VARIETY_WORDS));
    }

    static double[] lengthShare(WatchTally tally) {
        final double[] share = new double[WatchTally.LENGTH_CLASSES];
        long sum = 0;
        for (long v : tally.lengthEngaged) sum += v;
        if (sum > 0) {
            for (int i = 0; i < share.length; i++) share[i] = (double) tally.lengthEngaged[i] / sum;
        }
        return share;
    }

    static Persona persona(int videos, double[] a) {
        if (videos < PERSONA_MIN_VIDEOS) return Persona.NEWCOMER;
        if (a[AXIS_VARIETY] >= 0.55 && a[AXIS_FINISHING] < 0.40) return Persona.EXPLORER;
        if (a[AXIS_FINISHING] >= 0.55 && a[AXIS_DEPTH] >= 0.60) return Persona.COMPLETIONIST;
        if (a[AXIS_LONG_FORM] >= 0.50) return Persona.DEEP_DIVER;
        if (a[AXIS_PICKY] >= 0.45) return Persona.SKIMMER;
        if (a[AXIS_VARIETY] < 0.30 && a[AXIS_DEPTH] >= 0.50) return Persona.SPECIALIST;
        return Persona.REGULAR;
    }

    private static double clamp01(double v) {
        return Math.max(0, Math.min(1, v));
    }

    private TasteProfile() {
    }
}
