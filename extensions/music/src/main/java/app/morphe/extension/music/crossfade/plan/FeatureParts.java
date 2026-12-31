/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.plan;

import java.util.Arrays;

import app.morphe.extension.music.crossfade.analysis.TrackAnalyzer;
import app.morphe.extension.music.crossfade.analysis.TrackFeatures;

/** parts of a song's features */
public final class FeatureParts {

    private FeatureParts() {
    }

    public static TrackFeatures slice(TrackFeatures all, int from, int to) {
        to = Math.max(0, Math.min(all.frameCount, to));
        from = Math.max(0, Math.min(to, from));
        int bins = TrackAnalyzer.CHROMA_BINS;
        return new TrackFeatures(all.frameRate, to - from,
                Arrays.copyOfRange(all.power, from, to), Arrays.copyOfRange(all.lowPower, from, to),
                Arrays.copyOfRange(all.midPower, from, to), Arrays.copyOfRange(all.highPower, from, to),
                Arrays.copyOfRange(all.flux, from, to), Arrays.copyOfRange(all.lowFlux, from, to),
                Arrays.copyOfRange(all.chroma, from * bins, to * bins),
                Arrays.copyOfRange(all.centerTonal, from, to), Arrays.copyOfRange(all.sideTonal, from, to),
                Arrays.copyOfRange(all.tonalChroma, from * bins, to * bins));
    }
}
