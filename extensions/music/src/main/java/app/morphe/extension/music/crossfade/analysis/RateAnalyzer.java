/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.analysis;

import app.morphe.extension.music.crossfade.dsp.Resampler;

/** TrackAnalyzer at a fixed rate whatever the input rate, the same song at 48k would plan differently */
public final class RateAnalyzer {
    private final TrackAnalyzer analyzer;
    private final Resampler resampler;
    private final int from;
    private final long firstInput;

    public RateAnalyzer(int inputRate, int analysisRate, int channels, int from) {
        TrackAnalyzer a = new TrackAnalyzer(analysisRate, channels);
        long sample = TrackAnalyzer.firstSample(from);
        analyzer = a;
        this.from = from;
        if (Resampler.needed(inputRate, analysisRate)) {
            resampler = new Resampler(inputRate, analysisRate, channels, sample, (pcm, frames) -> a.feed(pcm, 0, frames));
            firstInput = Resampler.firstInput(inputRate, analysisRate, sample);
        } else {
            resampler = null;
            firstInput = sample;
        }
    }

    public long firstInput() {
        return firstInput;
    }

    public void feed(float[] interleaved, int offset, int frames) {
        if (resampler != null) {
            resampler.feed(interleaved, offset, frames);
        } else {
            analyzer.feed(interleaved, offset, frames);
        }
    }

    public void finish() {
        if (resampler != null) resampler.finish();
    }

    public boolean reached(int to) {
        return analyzer.frameCount() - TrackAnalyzer.skipped(from) >= to - from + TrackAnalyzer.TAIL_FRAMES;
    }

    public double analyzedSeconds() {
        return (from - TrackAnalyzer.skipped(from)) / analyzer.frameRate() + analyzer.analyzedSeconds();
    }

    public TrackFeatures snapshot() {
        return analyzer.snapshot();
    }
}
