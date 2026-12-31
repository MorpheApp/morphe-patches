/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.analysis;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import java.util.Arrays;
import java.util.Random;

import org.junit.Test;
import org.junit.runner.RunWith;

import app.morphe.extension.music.crossfade.testing.ParallelTests;

import app.morphe.extension.music.crossfade.dsp.Resampler;

/**
 * track analyzed in parts (each from a bit before its start) must join into the same bits as one pass, resampler started mid track too
 * NaNs compare as one, see TrackAnalyzerEquivalenceTest
 */
@RunWith(ParallelTests.class)
public class SplitAnalysisTest {

    private static final int ANALYSIS_RATE = 44100;
    private static final int[] INPUT_RATES = {44100, 48000, 22050, 96000, 8000};

    @Test
    public void resamplerStartedMidTrackGivesTheSameFrames() {
        Random random = new Random(1);
        for (int rate : INPUT_RATES) {
            for (int to : new int[]{44100, 48000}) {
                if (!Resampler.needed(rate, to)) continue;
                for (int channels = 1; channels <= 2; channels++) {
                    float[] audio = noise(random, rate * 2 + random.nextInt(999), channels);
                    float[] whole = resample(rate, to, channels, audio, 0, true, 4096);
                    for (long first : new long[]{0, 1, 5, 16, 17, 40, 1000, 12345, whole.length / channels - 3,
                            whole.length / channels - 1, whole.length / channels}) {
                        for (boolean last : new boolean[]{true, false}) {
                            float[] part = resample(rate, to, channels, audio, first, last, 1 + random.nextInt(3000));
                            float[] expected = Arrays.copyOfRange(whole, (int) first * channels,
                                    (int) first * channels + part.length);
                            if (last) assertEquals(rate + "->" + to, whole.length - first * channels, part.length);
                            assertBits(expected, part, rate + "->" + to + " x" + channels + " from " + first);
                        }
                    }
                }
            }
        }
    }

    @Test
    public void partsJoinIntoTheWholeAnalysis() {
        Random random = new Random(2);
        for (Kind kind : Kind.values()) {
            for (int rate : INPUT_RATES) {
                int channels = 1 + random.nextInt(2);
                float[] audio = signal(new Random(kind.ordinal() * 31L + rate), rate, channels, 7.0, kind);
                TrackFeatures whole = analyze(rate, channels, audio);
                int frames = whole.frameCount;
                for (int run = 0; run < 4; run++) {
                    int[] from = cuts(random, frames, 1 + random.nextInt(5));
                    assertSame(whole, split(rate, channels, audio, from, random), kind + " " + rate + " Hz cut at "
                            + Arrays.toString(from));
                }
            }
        }
    }

    @Test
    public void cutsAtTheEdges() {
        Random random = new Random(3);
        for (int rate : new int[]{44100, 48000}) {
            float[] audio = signal(new Random(rate), rate, 2, 4.0, Kind.MUSIC);
            TrackFeatures whole = analyze(rate, 2, audio);
            int n = whole.frameCount;
            int w = TrackAnalyzer.WARMUP_FRAMES;
            int[][] all = {
                    {0}, {0, 1}, {0, w - 1}, {0, w}, {0, w + 1}, {0, 1, 2, 3}, {0, n}, {0, n - 1},
                    {0, n - TrackAnalyzer.TAIL_FRAMES}, {0, w, 2 * w, 3 * w}, {0, n / 2, n / 2, n},
                    {0, 5, n / 3, 2 * n / 3, n - 2},
            };
            for (int[] from : all) {
                assertSame(whole, split(rate, 2, audio, from, random), rate + " Hz cut at " + Arrays.toString(from));
            }
        }
    }

    @Test
    public void shortTracks() {
        Random random = new Random(4);
        for (int samples : new int[]{0, 1, 600, 2048, 512 * 12, 512 * 25, 512 * 40 + 7}) {
            float[] audio = noise(random, samples, 2);
            TrackFeatures whole = analyze(44100, 2, audio);
            for (int run = 0; run < 5; run++) {
                int[] from = cuts(random, whole.frameCount, 1 + random.nextInt(3));
                assertSame(whole, split(44100, 2, audio, from, random), samples + " samples cut at " + Arrays.toString(from));
            }
        }
    }

    @Test
    public void aPartThatStopsTooSoonIsRefused() {
        float[] audio = signal(new Random(5), 44100, 1, 3.0, Kind.MUSIC);
        RateAnalyzer first = new RateAnalyzer(44100, ANALYSIS_RATE, 1, 0);
        int to = 100;
        // one frame short of what the frame before the cut needs
        first.feed(audio, 0, (to + TrackAnalyzer.TAIL_FRAMES - 1) * TrackAnalyzer.HOP);
        RateAnalyzer second = new RateAnalyzer(44100, ANALYSIS_RATE, 1, to);
        int start = (int) second.firstInput();
        second.feed(audio, start, audio.length - start);
        second.finish();
        assertEquals(false, first.reached(to));
        assertThrows(IllegalArgumentException.class,
                () -> TrackAnalyzer.join(new TrackFeatures[]{first.snapshot(), second.snapshot()}, new int[]{0, to}));
    }

    // the way the phone runs it, each part fed from where it asks till it reached the next cut, in chunks as they come
    private static TrackFeatures split(int rate, int channels, float[] audio, int[] from, Random random) {
        int frames = audio.length / channels;
        TrackFeatures[] parts = new TrackFeatures[from.length];
        for (int k = 0; k < from.length; k++) {
            RateAnalyzer part = new RateAnalyzer(rate, ANALYSIS_RATE, channels, from[k]);
            boolean last = k == from.length - 1;
            int at = (int) Math.min(frames, part.firstInput());
            int chunk = 1 + random.nextInt(5000);
            while (at < frames && (last || !part.reached(from[k + 1]))) {
                int n = Math.min(chunk, frames - at);
                part.feed(audio, at * channels, n);
                at += n;
            }
            if (last || at == frames) part.finish();
            parts[k] = part.snapshot();
        }
        return TrackAnalyzer.join(parts, from);
    }

    private static TrackFeatures analyze(int rate, int channels, float[] audio) {
        RateAnalyzer a = new RateAnalyzer(rate, ANALYSIS_RATE, channels, 0);
        a.feed(audio, 0, audio.length / channels);
        a.finish();
        return a.snapshot();
    }

    private static int[] cuts(Random random, int frames, int parts) {
        int[] from = new int[parts];
        for (int k = 1; k < parts; k++) from[k] = random.nextInt(frames + 1);
        Arrays.sort(from);
        return from;
    }

    private static float[] resample(int from, int to, int channels, float[] audio, long firstOutput, boolean last,
                                    int chunk) {
        float[][] out = {new float[0]};
        int[] size = {0};
        Resampler r = new Resampler(from, to, channels, firstOutput, (pcm, frames) -> {
            if (size[0] + frames * channels > out[0].length) {
                out[0] = Arrays.copyOf(out[0], Math.max(2 * out[0].length, size[0] + frames * channels));
            }
            System.arraycopy(pcm, 0, out[0], size[0], frames * channels);
            size[0] += frames * channels;
        });
        int frames = audio.length / channels;
        int at = (int) Math.min(frames, Resampler.firstInput(from, to, firstOutput));
        int end = last ? frames : at + (frames - at) / 2;
        while (at < end) {
            int n = Math.min(chunk, end - at);
            r.feed(audio, at * channels, n);
            at += n;
        }
        if (last) r.finish();
        return Arrays.copyOf(out[0], size[0]);
    }

    private static void assertSame(TrackFeatures expected, TrackFeatures actual, String what) {
        assertEquals(what, expected.frameCount, actual.frameCount);
        assertEquals(what, expected.frameRate, actual.frameRate, 0.0);
        assertBits(expected.power, actual.power, what + " power");
        assertBits(expected.lowPower, actual.lowPower, what + " lowPower");
        assertBits(expected.midPower, actual.midPower, what + " midPower");
        assertBits(expected.highPower, actual.highPower, what + " highPower");
        assertBits(expected.flux, actual.flux, what + " flux");
        assertBits(expected.lowFlux, actual.lowFlux, what + " lowFlux");
        assertBits(expected.chroma, actual.chroma, what + " chroma");
        assertBits(expected.centerTonal, actual.centerTonal, what + " centerTonal");
        assertBits(expected.sideTonal, actual.sideTonal, what + " sideTonal");
        assertBits(expected.tonalChroma, actual.tonalChroma, what + " tonalChroma");
    }

    private static void assertBits(float[] expected, float[] actual, String what) {
        assertEquals(what, expected.length, actual.length);
        int[] e = new int[expected.length], a = new int[actual.length];
        for (int i = 0; i < e.length; i++) {
            e[i] = Float.floatToIntBits(expected[i]);
            a[i] = Float.floatToIntBits(actual[i]);
        }
        assertArrayEquals(what, e, a);
    }

    private static float[] noise(Random random, int frames, int channels) {
        float[] out = new float[frames * channels];
        for (int i = 0; i < out.length; i++) out[i] = (float) random.nextGaussian() * 0.3f;
        return out;
    }

    private enum Kind { MUSIC, NOISE, SILENT_GAPS, CONSTANT, NAN_BURSTS, INFINITIES, TINY, HUGE }

    private static float[] signal(Random random, int rate, int channels, double seconds, Kind kind) {
        int frames = (int) (seconds * rate);
        float[] out = new float[frames * channels];
        double beat = 60.0 / (100 + random.nextInt(60));
        double[] notes = {110, 220, 277.18, 329.63, 440, 554.37, 659.25, 880, 1760};
        for (int f = 0; f < frames; f++) {
            double t = (double) f / rate;
            double phase = (t % beat) / beat;
            double kick = Math.exp(-phase * 30) * Math.sin(2 * Math.PI * 55 * t);
            double chord = 0;
            int bar = (int) (t / (beat * 4));
            for (int n = 0; n < 3; n++) chord += Math.sin(2 * Math.PI * notes[(bar + 2 * n) % notes.length] * t);
            for (int ch = 0; ch < channels; ch++) {
                double noise = random.nextGaussian();
                double v = switch (kind) {
                    case MUSIC -> 0.5 * kick + 0.15 * chord * (ch == 0 ? 1.0 : 0.6) + 0.02 * noise;
                    case NOISE -> 0.3 * noise;
                    case SILENT_GAPS -> (int) (t * 4) % 2 == 0 ? 0.0 : 0.4 * kick + 0.1 * chord;
                    case CONSTANT -> 0.25;
                    case NAN_BURSTS -> (int) (t * 3) % 3 == 1 && random.nextInt(50) == 0 ? Double.NaN : 0.4 * kick + 0.1 * chord;
                    case INFINITIES -> random.nextInt(20000) == 0 ? (random.nextBoolean() ? 1.0 / 0.0 : -1.0 / 0.0) : 0.3 * chord;
                    case TINY -> 1e-30 * (kick + chord + noise);
                    case HUGE -> 1e30 * (kick + chord + noise);
                };
                out[f * channels + ch] = (float) v;
            }
        }
        return out;
    }
}
