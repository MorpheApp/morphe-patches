/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.analysis;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;

import app.morphe.extension.music.crossfade.testing.ParallelTests;
import app.morphe.extension.music.crossfade.testing.SyntheticTrack;

@RunWith(ParallelTests.class)
public class TrackAnalysisTest {

    static TrackAnalysis analyze(SyntheticTrack track) {
        float[] audio = track.render();
        TrackAnalyzer analyzer = new TrackAnalyzer(SyntheticTrack.SAMPLE_RATE, 2);
        int frames = audio.length / 2;
        // odd chunk size like an audio processor would see
        for (int f = 0; f < frames; f += 1913) analyzer.feed(audio, f * 2, Math.min(1913, frames - f));
        return TrackAnalysis.compute(analyzer.snapshot(), (double) frames / SyntheticTrack.SAMPLE_RATE);
    }

    @Test
    public void tempoBeatsAndDownbeats() {
        for (double bpm : new double[]{92, 118, 128, 140, 174}) {
            SyntheticTrack t = new SyntheticTrack().bpm(bpm).leadingSilence(1.3).full(24, false);
            TrackAnalysis a = analyze(t);
            assertEquals("tempo for " + bpm, bpm, a.bpm, bpm * 0.01);
            assertTrue("confidence " + a.beatConfidence + " at " + bpm, a.beatConfidence > 0.4);
            for (double d : a.downbeats) {
                double bars = (d - t.firstDownbeat) / t.barSeconds();
                assertEquals("downbeat off grid at " + d + " for " + bpm, Math.round(bars), bars, 0.03);
            }
        }
    }

    @Test
    public void silencesAndFadeOut() {
        SyntheticTrack t = new SyntheticTrack().bpm(120).leadingSilence(2.0).trailingSilence(3.0)
                .fadeOut(10.0).full(40, false);
        TrackAnalysis a = analyze(t);
        assertEquals(2.0, a.leadingSilenceEnd, 0.15);
        // a squared fade is inaudible a little before its nominal end
        assertTrue("trailing silence " + a.trailingSilenceStart + " vs " + t.musicEnd, a.trailingSilenceStart <= t.musicEnd + 0.2 && a.trailingSilenceStart > t.musicEnd - 2.5);
        assertFalse("fade-out not detected", Double.isNaN(a.fadeOutStart));
        assertEquals(t.fadeOutStart, a.fadeOutStart, 2.0);
        // a section boundary at the fade start may come slightly earlier
        assertTrue("outro " + a.outroStart, a.outroStart <= a.fadeOutStart && a.outroStart > t.fadeOutStart - 2.0);
    }

    @Test
    public void quietIntroAndOutroSections() {
        SyntheticTrack t = new SyntheticTrack().bpm(124).quiet(8).full(32, true).quiet(8);
        TrackAnalysis a = analyze(t);
        double introEnd = t.partStarts.get(1);
        double outroStart = t.partStarts.get(2);
        assertEquals("intro end", introEnd, a.introEnd, t.barSeconds() * 0.6);
        assertEquals("outro start", outroStart, a.outroStart, t.barSeconds() * 0.6);
        assertTrue("a sudden quiet outro is not a fade-out", Double.isNaN(a.fadeOutStart));
    }

    @Test
    public void sweepIntoAnImpact() {
        SyntheticTrack t = new SyntheticTrack().bpm(124).quiet(4).full(8, false).sweep(1).quiet(8).impact().full(8, false);
        TrackAnalysis a = analyze(t);
        double one = t.partStarts.get(3);
        assertEquals("lifts " + java.util.Arrays.toString(a.lifts), 1, a.lifts.length);
        assertEquals("the sweep leads into the downbeat", one, a.lifts[0], 0.15);
        assertEquals("the music drops out where the sweep starts", one - t.barSeconds(), a.pushes[0], 0.15);
        assertEquals("impacts " + java.util.Arrays.toString(a.impacts), 1, a.impacts.length);
        assertEquals("the hit on the downbeat", one, a.impacts[0], 0.05);
    }

    @Test
    public void downsweepIntoTheOne() {
        // beat drops out and a filter closes over the held pad, a sweep falling into the one
        SyntheticTrack t = new SyntheticTrack().bpm(150).quiet(4).full(8, false).downsweep(1).full(8, false).quiet(4);
        TrackAnalysis a = analyze(t);
        double one = t.partStarts.get(3);
        assertEquals("lifts " + java.util.Arrays.toString(a.lifts), 1, a.lifts.length);
        assertEquals("the sweep leads into the downbeat", one, a.lifts[0], 0.15);
        assertEquals("the beat drops out where the sweep starts", one - t.barSeconds(), a.pushes[0], 0.15);
    }

    @Test
    public void plainSectionChangesAreNoGestures() {
        SyntheticTrack t = new SyntheticTrack().bpm(124).quiet(8).full(16, true).quiet(8).full(8, false).quiet(4);
        TrackAnalysis a = analyze(t);
        assertEquals("lifts " + java.util.Arrays.toString(a.lifts), 0, a.lifts.length);
        assertEquals("impacts " + java.util.Arrays.toString(a.impacts), 0, a.impacts.length);
    }

    @Test
    public void outroAfterAFillBarStartsOnThePhraseLine() {
        // drums drop out a bar before the outro, a fill that still ends the phrase
        SyntheticTrack t = new SyntheticTrack().bpm(126).quiet(8).full(16, false).quiet(8).full(15, false)
                .part(1, false, true, false, true, false, 0.3).quiet(12);
        TrackAnalysis a = analyze(t);
        double line = t.partStarts.get(5);
        assertEquals("outro on the phrase line, not on the fill", line, a.outroStart, t.barSeconds() * 0.4);
    }

    @Test
    public void ambientDroneHasLowConfidence() {
        // slowly swelling chord with irregular unaligned changes, no pulse anywhere
        int sr = SyntheticTrack.SAMPLE_RATE;
        int frames = sr * 40;
        float[] audio = new float[frames * 2];
        java.util.Random random = new java.util.Random(7);
        double[] freqs = {110, 164.8, 220, 277.2, 329.6};
        double[] phases = new double[freqs.length];
        double[] amps = new double[freqs.length];
        double[] targets = new double[freqs.length];
        for (int f = 0; f < frames; f++) {
            if (f % (sr / 10) == 0) {
                for (int k = 0; k < freqs.length; k++) {
                    if (random.nextDouble() < 0.05) targets[k] = random.nextDouble() * 0.1;
                }
            }
            double v = 0;
            for (int k = 0; k < freqs.length; k++) {
                amps[k] += (targets[k] - amps[k]) * 2e-5;
                phases[k] += 2 * Math.PI * freqs[k] / sr;
                v += Math.sin(phases[k]) * amps[k];
            }
            audio[f * 2] = (float) v;
            audio[f * 2 + 1] = (float) v;
        }
        TrackAnalyzer analyzer = new TrackAnalyzer(sr, 2);
        analyzer.feed(audio, 0, frames);
        TrackAnalysis a = TrackAnalysis.compute(analyzer.snapshot(), 40.0);
        assertTrue("confidence " + a.beatConfidence, a.beatConfidence < 0.2);
    }

    @Test
    public void downbeatsAreConfident() {
        SyntheticTrack t = new SyntheticTrack().bpm(122).full(32, true);
        TrackAnalysis a = analyze(t);
        assertTrue("downbeat confidence " + a.downbeatConfidence, a.downbeatConfidence > 0.5);
    }

    @Test
    public void findsTheLeadAgainstWidePads() {
        // four bars of wide pads, then the full band with a centered voice, three bars sung and one breathing
        SyntheticTrack t = new SyntheticTrack().bpm(120).widePads().quiet(4).full(16, true);
        TrackAnalysis a = analyze(t);
        double intro = 0.0;
        int introSteps = 0;
        for (double x = 0.5; x < t.partStarts.get(1) - 0.5; x += 0.1, introSteps++) intro += a.leadAt(x);
        assertTrue("lead in the pad intro " + intro / introSteps, intro / introSteps < 0.15);
        double sung = 0.0, rest = 0.0;
        int sungSteps = 0, restSteps = 0;
        for (double x = t.partStarts.get(1); x < t.musicEnd - 1.0; x += 0.1) {
            boolean inLine = false, nearLine = false;
            for (double[] span : t.vocalSpans) {
                if (x > span[0] + 0.3 && x < span[1] - 0.3) inLine = true;
                if (x > span[0] - 0.5 && x < span[1] + 0.5) nearLine = true;
            }
            if (inLine) {
                sung += a.leadAt(x);
                sungSteps++;
            } else if (!nearLine) {
                rest += a.leadAt(x);
                restSteps++;
            }
        }
        assertTrue("lead while singing " + sung / sungSteps, sung / sungSteps > 0.6);
        assertTrue("lead in the breaths " + rest / restSteps, rest / restSteps < 0.2);
    }

    @Test
    public void keysOfTracksASemitoneApartClash() {
        TrackAnalysis a = analyze(new SyntheticTrack().bpm(120).root(55.0).full(16, false));
        TrackAnalysis same = analyze(new SyntheticTrack().bpm(100).root(55.0).seed(7).full(16, false));
        TrackAnalysis semitone = analyze(new SyntheticTrack().bpm(120).root(55.0 * Math.pow(2.0, 1.0 / 12.0))
                .full(16, false));
        assertTrue("no key found", a.key >= 0);
        assertEquals(a.key, same.key);
        double[] chroma = a.chromaBetween(0.0, 30.0);
        double sameKey = Harmony.compatibility(chroma, same.chromaBetween(0.0, 30.0));
        double clash = Harmony.compatibility(chroma, semitone.chromaBetween(0.0, 30.0));
        assertTrue("same key " + sameKey, sameKey > 0.9);
        assertTrue("a semitone apart " + clash, clash < 0.3);
    }
}
