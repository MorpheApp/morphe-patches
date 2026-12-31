/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import app.morphe.extension.music.crossfade.analysis.RateAnalyzer;
import app.morphe.extension.music.crossfade.analysis.TrackFeatures;

/** RateAnalyzer at the rate every song gets analyzed at */
public final class FixedRateAnalyzer {
    private final RateAnalyzer analyzer;

    public FixedRateAnalyzer(int sampleRate, int channels) {
        this(sampleRate, channels, 0);
    }

    public FixedRateAnalyzer(int sampleRate, int channels, int from) {
        analyzer = new RateAnalyzer(sampleRate, EngineDefaults.ANALYSIS_RATE, channels, from);
    }

    public long firstInput() {
        return analyzer.firstInput();
    }

    public void feed(float[] interleaved, int offset, int frames) {
        analyzer.feed(interleaved, offset, frames);
    }

    public void finish() {
        analyzer.finish();
    }

    public boolean reached(int to) {
        return analyzer.reached(to);
    }

    public double analyzedSeconds() {
        return analyzer.analyzedSeconds();
    }

    public TrackFeatures snapshot() {
        return analyzer.snapshot();
    }
}
