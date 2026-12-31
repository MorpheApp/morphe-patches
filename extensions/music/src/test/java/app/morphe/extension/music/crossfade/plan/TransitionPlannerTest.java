/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.plan;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;

import app.morphe.extension.music.crossfade.analysis.TrackAnalysis;
import app.morphe.extension.music.crossfade.analysis.TrackAnalyzer;
import app.morphe.extension.music.crossfade.analysis.TrackFeatures;
import app.morphe.extension.music.crossfade.testing.ParallelTests;
import app.morphe.extension.music.crossfade.testing.SyntheticTrack;

@RunWith(ParallelTests.class)
public class TransitionPlannerTest {

    private static TrackAnalysis analyze(SyntheticTrack track, double lookahead) {
        float[] audio = track.render();
        TrackAnalyzer analyzer = new TrackAnalyzer(SyntheticTrack.SAMPLE_RATE, 2);
        analyzer.feed(audio, 0, audio.length / 2);
        double duration = audio.length / 2.0 / SyntheticTrack.SAMPLE_RATE;
        TrackFeatures all = analyzer.snapshot();
        return TrackAnalysis.compute(
                lookahead > 0 ? TrackAnalyzer.truncate(all, (int) Math.round(lookahead * all.frameRate)) : all, duration);
    }

    @Test
    public void beatMatchedBassSwapOnTheGrid() {
        SyntheticTrack a = new SyntheticTrack().bpm(128).full(48, false).quiet(8);
        // a fifth above the outgoing so keys fit and nothing argues against entering early
        SyntheticTrack b = new SyntheticTrack().bpm(125).root(82.5).leadingSilence(0.6).quiet(8).full(32, false);
        TrackAnalysis outA = analyze(a, 0);
        // intro has only offbeat hats so the kicks after it must be in the lookahead
        TrackAnalysis inB = analyze(b, 25);
        TransitionPlan plan = TransitionPlanner.plan(outA, inB, new TransitionSettings(),
                TransitionContext.AUTO_ADVANCE);
        plan.notes.forEach(System.out::println);

        assertEquals(TransitionPlan.Kind.BASS_SWAP, plan.kind);
        assertTrue(plan.beatMatched);
        assertEquals(128.0 / 125.0, plan.tempoRatio, 0.004);
        // swaps at the quiet outro, keys fit so the incoming builds under the last full bars and the bass goes over on the outro line
        double outroStart = a.partStarts.get(1);
        assertEquals(outroStart, plan.outStart + plan.bassSwapAt, a.barSeconds() * 0.05);
        assertTrue("fitting keys build long", plan.notes.stream().anyMatch(n -> n.startsWith("Long build")));
        double bars = (plan.outStart - a.firstDownbeat) / a.barSeconds();
        assertEquals(Math.round(bars), bars, 0.03);
        double inBars = (plan.inStart - b.firstDownbeat) / b.barSeconds();
        assertEquals("incoming entry off its bar grid: " + plan.inStart, Math.round(inBars), inBars, 0.03);
        // on its first bar, or where its beat comes in when a long build layers the beats
        double beatIn = b.partStarts.get(1);
        assertTrue("incoming entry late: " + plan.inStart + " (beat comes in at " + beatIn + ")", plan.inStart < b.firstDownbeat + b.barSeconds() || Math.abs(plan.inStart - beatIn) < 0.05 * b.barSeconds());
        double overlapBars = plan.duration / a.barSeconds();
        assertEquals(Math.round(overlapBars), overlapBars, 0.03);
        assertEquals(plan.tempoRatio, plan.incoming.speed.valueAt(plan.inStart + 0.1), 1e-9);
        assertEquals(1.0, plan.incoming.speed.valueAt(plan.inStart + 120.0), 1e-9);
    }

    @Test
    public void keptSpeedsMeetOnTheBeatsWithoutStretching() {
        SyntheticTrack a = new SyntheticTrack().bpm(128).full(48, false).quiet(8);
        SyntheticTrack b = new SyntheticTrack().bpm(125).root(82.5).leadingSilence(0.6).quiet(8).full(32, false);
        TrackAnalysis outA = analyze(a, 0), inB = analyze(b, 25);
        TransitionPlan matched = TransitionPlanner.plan(outA, inB, new TransitionSettings(), TransitionContext.AUTO_ADVANCE);
        TransitionSettings s = new TransitionSettings();
        s.keepSpeed = true;
        TransitionPlan plan = TransitionPlanner.plan(outA, inB, s, TransitionContext.AUTO_ADVANCE);
        plan.notes.forEach(System.out::println);

        assertFalse(plan.beatMatched);
        assertEquals(1.0, plan.tempoRatio, 0.0);
        assertEquals(1.0, plan.incoming.speed.valueAt(plan.inStart + 0.1), 1e-9);
        assertTrue(plan.notes.stream().anyMatch(n -> n.startsWith("No beat matching: both keep their own speed")));
        // beats still meet, the outgoing bar ends where the incoming downbeat begins
        assertFalse("no handoff", Double.isNaN(plan.handoffAt));
        double outCut = plan.outStart + plan.handoffAt, inCut = plan.inStart + plan.handoffAt;
        double outBars = (outCut - a.firstDownbeat) / a.barSeconds();
        assertEquals("cut off the outgoing bar grid: " + outCut, Math.round(outBars), outBars, 0.03);
        double inBars = (inCut - b.firstDownbeat) / b.barSeconds();
        assertEquals("incoming downbeat off the cut: " + inCut, Math.round(inBars), inBars, 0.03);
        assertTrue(matched.beatMatched);
        assertEquals("the cut moved off the swap", matched.outStart + matched.handoffAt, outCut, 0.05);
        assertEquals("the incoming moved off the swap", matched.inStart + matched.tempoRatio * matched.handoffAt, inCut, 0.05);
        // one beat at a time, outgoing drums gone by the cut and the incoming ones silent till it
        // unless its still in a beatless intro where its attack lane plays notes, not drums
        assertEquals(0.0, plan.outgoing.transients.valueAt(outCut), 1e-9);
        assertTrue("the incoming beat starts before the cut", inCut < b.partStarts.get(1) || plan.incoming.transients.valueAt(inCut - 0.25) < 1e-9);
    }

    // tempos too far apart to match, keeping both speeds changes nothing incl a beat laid under the ending
    @Test
    public void keptSpeedsLeaveAnUnmatchedPairAsItIs() {
        TrackAnalysis outA = analyze(new SyntheticTrack().bpm(142).full(32, false).quiet(8), 0);
        TrackAnalysis inB = analyze(new SyntheticTrack().bpm(174).root(82.5).quiet(8).full(32, false), 40);
        TransitionSettings s = new TransitionSettings();
        TransitionPlan free = TransitionPlanner.plan(outA, inB, s, TransitionContext.AUTO_ADVANCE);
        s.keepSpeed = true;
        TransitionPlan kept = TransitionPlanner.plan(outA, inB, s, TransitionContext.AUTO_ADVANCE);
        assertFalse(free.beatMatched);
        assertEquals(free.notes, kept.notes);
        assertEquals(free.outStart, kept.outStart, 0.0);
        assertEquals(free.inStart, kept.inStart, 0.0);
        assertEquals(free.duration, kept.duration, 0.0);
    }

    @Test
    public void aRepeatedSongBlendsIntoItself() {
        SyntheticTrack a = new SyntheticTrack().bpm(128).leadingSilence(0.6).quiet(8).full(48, false).quiet(8);
        TransitionPlan plan = TransitionPlanner.plan(analyze(a, 0), analyze(a, 60), new TransitionSettings(),
                TransitionContext.AUTO_ADVANCE);
        plan.notes.forEach(System.out::println);
        assertEquals(TransitionPlan.Kind.BASS_SWAP, plan.kind);
        assertEquals(1.0, plan.tempoRatio, 0.002);
        assertTrue("ends late in the song, starts early in it", plan.outStart > plan.inStart + 60);
    }

    @Test
    public void blendWhenTempoIsOutOfReach() {
        SyntheticTrack a = new SyntheticTrack().bpm(90).full(40, false).fadeOut(6);
        SyntheticTrack b = new SyntheticTrack().bpm(140).full(24, false);
        TransitionSettings s = new TransitionSettings();
        TransitionPlan plan = TransitionPlanner.plan(analyze(a, 0), analyze(b, 15),
                s, TransitionContext.AUTO_ADVANCE);
        assertEquals(TransitionPlan.Kind.BLEND, plan.kind);
        assertFalse(plan.beatMatched);
        assertEquals(1.0, plan.tempoRatio, 0.0);
        assertTrue(plan.outEnd() <= analyze(a, 0).musicalEnd() + 0.3);
    }

    @Test
    public void playsToTheStopWhenBeatsDontMatchEvenIfKeysFit() {
        // A runs out at full level (stops dead on its last beat), B's tempo is out of reach
        SyntheticTrack a = new SyntheticTrack().bpm(90).full(40, false);
        SyntheticTrack b = new SyntheticTrack().bpm(140).full(24, false);
        TrackAnalysis outA = analyze(a, 0);
        TransitionPlan rise = TransitionPlanner.plan(outA, analyze(b, 15), new TransitionSettings(),
                TransitionContext.AUTO_ADVANCE);
        double bar = 4.0 * 60.0 / 90.0;
        // incoming comes in under the last bars and the handover is on the stop, the last beat
        assertTrue("no rise under the ending: " + rise.outStart, rise.outStart < outA.musicalEnd() - bar);
        assertEquals(a.musicEnd - a.beatSeconds(), rise.outStart + rise.handoffAt, 0.1);
        assertTrue("the rise is a blend: " + rise.tonalOverlap, rise.tonalOverlap >= 0.5);
    }

    private static SyntheticTrack singingInA() {
        return new SyntheticTrack().bpm(120).root(55.0).widePads().full(40, true);
    }

    @Test
    public void handsTheMelodyOverInARestWhenKeysAndBeatsClash() {
        SyntheticTrack a = singingInA();
        // a semitone higher and far off in tempo, neither chords nor beats can blend
        SyntheticTrack b = new SyntheticTrack().bpm(97).root(55.0 * Math.pow(2.0, 1.0 / 12.0)).widePads()
                .quiet(4).full(16, true);
        TransitionSettings s = new TransitionSettings();
        TransitionPlan plan = TransitionPlanner.plan(analyze(a, 0), analyze(b, 40), s,
                TransitionContext.AUTO_ADVANCE);
        plan.notes.forEach(System.out::println);

        assertFalse(plan.beatMatched);
        assertFalse("no melodic handoff", Double.isNaN(plan.handoffAt));
        assertTrue("tonal overlap " + plan.tonalOverlap, plan.tonalOverlap < 0.1);
        // in a breath of the outgoing voice, not inside a line, found from the audio alone
        double at = plan.outStart + plan.handoffAt;
        for (double[] span : a.vocalSpans) {
            assertFalse("handoff inside a sung line at " + at, at > span[0] + 0.1 && at < span[1] - 0.1);
        }
        assertTrue(plan.outgoing.sustain.valueAt(at + 2.0) < 0.05);
        double inAt = plan.inStart + plan.tempoRatio * plan.handoffAt;
        assertTrue(plan.incoming.sustain.valueAt(inAt - 1.0) < 0.01);
        assertEquals(1.0, plan.incoming.sustain.valueAt(inAt + 2.0), 1e-6);
        for (double w = 0; w < plan.duration; w += 0.05) {
            double outT = plan.outStart + w, inT = plan.inStart + w * plan.tempoRatio;
            if (!sings(a, outT) || !sings(b, inT)) continue;
            double outGain = plan.outgoing.mid.valueAt(outT) * plan.outgoing.sustain.valueAt(outT)
                    * plan.outgoing.lead.valueAt(outT);
            double inGain = plan.incoming.mid.valueAt(inT) * plan.incoming.sustain.valueAt(inT)
                    * plan.incoming.lead.valueAt(inT);
            assertTrue("both voices audible at +" + w, Math.min(outGain, inGain) < 0.1);
        }
    }

    private static boolean sings(SyntheticTrack t, double time) {
        for (double[] span : t.vocalSpans) if (time >= span[0] && time < span[1]) return true;
        return false;
    }

    @Test
    public void sameKeyAndMatchedBeatsKeepTheBlend() {
        SyntheticTrack a = new SyntheticTrack().bpm(128).root(55.0).full(48, false).quiet(8);
        SyntheticTrack b = new SyntheticTrack().bpm(125).root(55.0).leadingSilence(0.6).quiet(8).full(32, false);
        TransitionPlan plan = TransitionPlanner.plan(analyze(a, 0), analyze(b, 25),
                new TransitionSettings(), TransitionContext.AUTO_ADVANCE);
        plan.notes.forEach(System.out::println);
        assertEquals(TransitionPlan.Kind.BASS_SWAP, plan.kind);
        assertTrue("tonal overlap " + plan.tonalOverlap, plan.tonalOverlap > 0.9);
        // tonal parts blend over the whole overlap, as without a handoff
        assertTrue(plan.incoming.sustain.valueAt(plan.inStart + 0.1) > 0.9);
        assertTrue(plan.outgoing.sustain.valueAt(plan.outEnd() - 0.1) > 0.9);
        assertEquals(plan.handoffAt, plan.bassSwapAt, 1e-9);
    }

    @Test
    public void copyKeepsEverySetting() throws IllegalAccessException {
        TransitionSettings s = new TransitionSettings();
        for (java.lang.reflect.Field f : TransitionSettings.class.getFields()) {
            if (java.lang.reflect.Modifier.isStatic(f.getModifiers()) || java.lang.reflect.Modifier.isFinal(f.getModifiers())) continue;
            Class<?> t = f.getType();
            if (t == boolean.class) f.setBoolean(s, !f.getBoolean(s));
            else if (t == int.class) f.setInt(s, f.getInt(s) + 1);
            else if (t == double.class) f.setDouble(s, f.getDouble(s) + 1.0);
            else if (t.isEnum()) f.set(s, t.getEnumConstants()[(((Enum<?>) f.get(s)).ordinal() + 1) % t.getEnumConstants().length]);
            else throw new AssertionError("no test value for " + f);
        }
        TransitionSettings c = s.copy();
        for (java.lang.reflect.Field f : TransitionSettings.class.getFields()) {
            if (!java.lang.reflect.Modifier.isStatic(f.getModifiers())) assertEquals(f.getName(), f.get(s), f.get(c));
        }
    }

    // soft start, loud fill and the hit it leads into, with or without a stop between
    private static TrackAnalysis fillThenHit(boolean stop) {
        SyntheticTrack b = new SyntheticTrack().bpm(100).root(55.0).quiet(3).part(1, true, true, false, false, false, 1.0)
                .full(24, false);
        float[] audio = b.render();
        int hit = (int) Math.round(4 * b.barSeconds() * SyntheticTrack.SAMPLE_RATE);
        // cymbals fill the gaps between hits like a real recording
        java.util.Random noise = new java.util.Random(1);
        for (int i = 2 * (hit - (int) (1.2 * SyntheticTrack.SAMPLE_RATE)); i < audio.length; i++) {
            audio[i] += (float) (0.05 * noise.nextGaussian());
        }
        if (stop) java.util.Arrays.fill(audio, 2 * (hit - (int) (0.25 * SyntheticTrack.SAMPLE_RATE)), 2 * hit, 0f);
        TrackAnalyzer analyzer = new TrackAnalyzer(SyntheticTrack.SAMPLE_RATE, 2);
        analyzer.feed(audio, 0, audio.length / 2);
        return TrackAnalysis.compute(analyzer.snapshot(), audio.length / 2.0 / SyntheticTrack.SAMPLE_RATE);
    }

    @Test
    public void cutsInOnTheFillBeforeAHitAtItsOwnSpeed() {
        TrackAnalysis out = analyze(new SyntheticTrack().bpm(97).root(58.3).widePads().full(40, false), 0);
        TransitionPlan plan = TransitionPlanner.plan(out, fillThenHit(true), new TransitionSettings(),
                TransitionContext.AUTO_ADVANCE);
        plan.notes.forEach(System.out::println);
        assertEquals("not on the fill", 3.5 * 2.4, plan.inStart + plan.handoffAt, 0.1);
        assertEquals(1.0, plan.tempoRatio, 1e-9);
        assertTrue(!plan.beatMatched);
        // without the stop its a beat like any other
        TransitionPlan plain = TransitionPlanner.plan(out, fillThenHit(false), new TransitionSettings(),
                TransitionContext.AUTO_ADVANCE);
        assertTrue("entered at " + plain.inStart, Math.abs(plain.inStart + plain.handoffAt - 3.5 * 2.4) > 0.3);
    }

    @Test
    public void anOutroOfBeatAloneIsMixedOver() {
        SyntheticTrack a = new SyntheticTrack().bpm(126).root(55.0).widePads().full(32, true)
                .part(10, true, true, false, false, false, 0.7);
        SyntheticTrack b = new SyntheticTrack().bpm(125).root(55.0).widePads().quiet(8).full(24, false);
        TrackAnalysis out = analyze(a, 0);
        TransitionPlan plan = TransitionPlanner.plan(out, analyze(b, 30), new TransitionSettings(),
                TransitionContext.AUTO_ADVANCE);
        plan.notes.forEach(System.out::println);
        assertTrue(plan.beatMatched);
        assertTrue("left at " + plan.outStart, plan.outStart >= 31.5 * a.barSeconds());
    }

    // song opening with six bars of plucks over a pad of that level, no bass
    private static TrackAnalysis pluckedIntro(double level, double plucks) {
        SyntheticTrack t = new SyntheticTrack().bpm(174).root(55.0).widePads().part(6, false, true, false, true, false, level)
                .full(32, true);
        float[] audio = t.render();
        for (int k = 0; k < 6 * 8; k++) {
            int from = (int) (k * t.beatSeconds() / 2.0 * SyntheticTrack.SAMPLE_RATE);
            for (int i = 0; i < 0.15 * SyntheticTrack.SAMPLE_RATE; i++) {
                double at = i / (double) SyntheticTrack.SAMPLE_RATE;
                float v = (float) (plucks * Math.exp(-at * 60.0) * Math.sin(2.0 * Math.PI * 880.0 * at));
                audio[2 * (from + i)] += v;
                audio[2 * (from + i) + 1] += v;
            }
        }
        return heard(audio, 40.0);
    }

    // sung song that stops dead, only the echo of its last word rings on
    private static TrackAnalysis endsInAnEcho(double level) {
        SyntheticTrack t = new SyntheticTrack().bpm(142).root(55.0).widePads().full(47, true).trailingSilence(4.0);
        float[] audio = t.render();
        int from = (int) (t.musicEnd * SyntheticTrack.SAMPLE_RATE);
        for (int i = 0; i < 2.5 * SyntheticTrack.SAMPLE_RATE; i++) {
            double at = i / (double) SyntheticTrack.SAMPLE_RATE;
            float v = (float) (level * Math.exp(-at) * Math.sin(2.0 * Math.PI * 440.0 * at + 3.0 * Math.sin(2.0 * Math.PI * 5.5 * at)));
            audio[2 * (from + i)] += v;
            audio[2 * (from + i) + 1] += v;
        }
        return heard(audio, 0.0);
    }

    private static TrackAnalysis heard(float[] audio, double lookahead) {
        int frames = audio.length / 2;
        TrackAnalyzer analyzer = new TrackAnalyzer(SyntheticTrack.SAMPLE_RATE, 2);
        analyzer.feed(audio, 0, lookahead > 0 ? (int) Math.min(frames, lookahead * SyntheticTrack.SAMPLE_RATE) : frames);
        return TrackAnalysis.compute(analyzer.snapshot(), frames / (double) SyntheticTrack.SAMPLE_RATE);
    }

    @Test
    public void anIntroWithoutBassLeadsInUnlessItIsCalm() {
        TransitionSettings s = new TransitionSettings();
        double bass = 6 * 4.0 * 60.0 / 174.0;
        assertEquals(bass, TransitionPlanner.dropAfterIntro(pluckedIntro(0.5, 0.7), 0.0, s), 0.1);
        // as many hits but far below the song, heard by itself, not under an ending
        TrackAnalysis calm = pluckedIntro(0.02, 0.4);
        assertTrue("no hits, nothing to check", calm.driveBetween(0.0, bass - 1.0) > 0.5 * calm.bodyDrive);
        assertTrue(Double.isNaN(TransitionPlanner.dropAfterIntro(calm, 0.0, s)));
    }

    @Test
    public void anIntroAsLoudAsTheEndingIsHeldDownUnderIt() {
        SyntheticTrack a = new SyntheticTrack().bpm(142).root(55.0).widePads().full(48, false);
        TrackAnalysis out = analyze(a, 0), same = analyze(new SyntheticTrack().bpm(142).root(55.0).widePads().full(40, false), 40);
        double bar = a.barSeconds(), start = 40 * bar, at = 8 * bar;
        Envelope open = Envelope.startingAt(at - 1.5 * bar, 0.0).to(at, 1.0, Shape.LINEAR).build();
        double level = TransitionPlanner.underLevel(out, same, start, 0.0, at, 1.5 * bar, bar, open, open, 1.5);
        // two as loud add 3 dB, the headroom takes 1.5
        assertTrue("held at " + level, level < 0.9 && level > 0.5);
        SyntheticTrack b = new SyntheticTrack().bpm(142).root(55.0).widePads().quiet(8).full(32, false);
        assertEquals(1.0, TransitionPlanner.underLevel(out, analyze(b, 40), start, 0.0, at, 1.5 * bar, bar, open, open, 1.5), 1e-9);
    }

    @Test
    public void theIncomingVoiceDoesNotWaitForAnEcho() {
        SyntheticTrack b = new SyntheticTrack().bpm(174).root(55.0).widePads().quiet(6).full(32, true);
        TransitionPlan plan = TransitionPlanner.plan(endsInAnEcho(0.045), analyze(b, 40),
                new TransitionSettings(), TransitionContext.AUTO_ADVANCE);
        plan.notes.forEach(System.out::println);
        double drop = 6 * b.barSeconds();
        assertEquals("the intro is not under the ending", 47 * 4.0 * 60.0 / 142.0, plan.outStart + drop - plan.inStart, 0.3);
        assertEquals(1.0, plan.incoming.lead.valueAt(drop + 0.5), 0.01);
    }
}
