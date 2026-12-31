/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Random;

import app.morphe.extension.music.crossfade.plan.DeckAutomation;
import app.morphe.extension.music.crossfade.plan.Envelope;
import app.morphe.extension.music.crossfade.plan.Shape;
import app.morphe.extension.music.crossfade.testing.SyntheticTrack;

public class DeckProcessorTest {

    private static float[] music(double seconds) {
        SyntheticTrack t = new SyntheticTrack().bpm(124).full((int) Math.ceil(seconds / (4 * 60.0 / 124)), true);
        return t.render();
    }

    private static DeckProcessor processor() {
        return new DeckProcessor(SyntheticTrack.SAMPLE_RATE, 2, 180, 3200, 1.5, false);
    }

    private static DeckProcessor stems(int sampleRate) {
        return new DeckProcessor(sampleRate, 2, 180, 3200, 1.5, true);
    }

    private static void runInChunks(DeckProcessor p, float[] audio, int chunkFrames) {
        int frames = audio.length / 2;
        for (int f = 0; f < frames; f += chunkFrames) {
            p.process(audio, f * 2, Math.min(chunkFrames, frames - f));
        }
    }

    @Test
    public void identityIsBitExact() {
        float[] in = music(6);
        float[] out = in.clone();
        DeckProcessor p = processor();
        runInChunks(p, out, 1024);
        assertArrayEquals(in, out, 0f);
    }

    @Test
    public void unitySplitPreservesEnergyAndDoesNotClick() {
        float[] in = music(8);
        float[] out = in.clone();
        DeckProcessor p = processor();
        // lane engaging the split at 3 s but keeping every gain at 1.0
        Envelope lane = Envelope.startingAt(3.0, 1.0).to(4.0, 0.999, Shape.LINEAR).to(5.0, 1.0, Shape.LINEAR).build();
        p.setAutomation(DeckAutomation.builder().mid(lane).build());
        runInChunks(p, out, 777);

        double eIn = 0, eOut = 0;
        for (int i = 0; i < in.length; i++) {
            eIn += in[i] * in[i];
            eOut += out[i] * out[i];
        }
        assertEquals(1.0, eOut / eIn, 0.02);
        // a click shows as a second difference larger than anywhere in the music
        int sr = SyntheticTrack.SAMPLE_RATE;
        double around = 0, elsewhere = 0;
        for (int f = 2; f < out.length / 2; f++) {
            double d2 = Math.abs(out[f * 2] - 2 * out[(f - 1) * 2] + out[(f - 2) * 2]);
            double t = (double) f / sr;
            boolean nearSwitch = Math.abs(t - 3.0) < 0.1 || Math.abs(t - 5.0) < 0.1;
            if (nearSwitch) around = Math.max(around, d2); else elsewhere = Math.max(elsewhere, d2);
        }
        assertTrue("second difference " + around + " vs " + elsewhere, around <= elsewhere * 1.05);
    }

    @Test
    public void killingTheLowBandRemovesBass() {
        float[] in = music(8);
        float[] out = in.clone();
        DeckProcessor p = processor();
        p.setAutomation(DeckAutomation.builder()
                .low(Envelope.startingAt(1.0, 1.0).to(1.5, 0.0, Shape.LINEAR).build())
                .build());
        runInChunks(p, out, 512);
        double lowIn = lowEnergy(in, 3.0, 7.0), lowOut = lowEnergy(out, 3.0, 7.0);
        assertTrue("low energy " + lowOut + " vs " + lowIn, lowOut < lowIn * 0.05);
    }

    @Test
    public void highPassLeavesTheOpenLaneUntouchedAndTakesTheBassWhenClosed() {
        float[] in = music(8);
        float[] out = in.clone();
        DeckProcessor p = processor();
        p.setAutomation(DeckAutomation.builder()
                .highPass(Envelope.startingAt(4.0, 1.0).to(5.0, 0.43, Shape.LINEAR).build())
                .build());
        runInChunks(p, out, 512);
        // a lane that opens nothing splits nothing, deck untouched while open
        for (int i = 0; i < 2 * (int) (3.9 * SyntheticTrack.SAMPLE_RATE); i++) assertEquals(in[i], out[i], 0.0);
        double lowIn = lowEnergy(in, 5.5, 8.0), lowOut = lowEnergy(out, 5.5, 8.0);
        assertTrue("low energy " + lowOut + " vs " + lowIn, lowOut < lowIn * 0.05);
    }

    @Test
    public void aBassSweepStaysWithinFullScale() {
        int sr = SyntheticTrack.SAMPLE_RATE;
        float[] audio = new float[2 * 4 * sr];
        // bass under a melody, limited flat at full scale like a mastered song
        for (int i = 0; i < audio.length / 2; i++) {
            double t = (double) i / sr, v = 1.6 * Math.sin(2 * Math.PI * 70 * t) + 0.8 * Math.sin(2 * Math.PI * 523 * t);
            audio[2 * i] = audio[2 * i + 1] = (float) Math.max(-1.0, Math.min(1.0, v));
        }
        float[] original = audio.clone();
        DeckProcessor p = processor();
        p.setAutomation(DeckAutomation.builder()
                .highPass(Envelope.startingAt(1.0, 1.0).to(2.0, 0.43, Shape.LINEAR).build()).build());
        runInChunks(p, audio, 1024);
        float peak = 0f;
        for (int i = 0; i < audio.length; i++) {
            peak = Math.max(peak, Math.abs(audio[i]));
            if (i < 2 * (int) (0.9 * sr)) assertEquals("touched before the sweep", original[i], audio[i], 0f);
        }
        assertTrue("peak " + peak, peak <= 1.00001f);
    }

    // a song past full scale by itself keeps its own peaks thru a transition, only what that adds goes
    @Test
    public void aSongPastFullScaleKeepsItsOwnPeaks() {
        int sr = SyntheticTrack.SAMPLE_RATE;
        for (boolean stems : new boolean[]{false, true}) {
            float[] audio = new float[2 * 4 * sr];
            for (int i = 0; i < audio.length / 2; i++) {
                double t = (double) i / sr, v = 1.6 * Math.sin(2 * Math.PI * 70 * t) + 0.8 * Math.sin(2 * Math.PI * 523 * t);
                audio[2 * i] = audio[2 * i + 1] = (float) Math.max(-1.3, Math.min(1.3, v));
            }
            float[] original = audio.clone();
            DeckProcessor p = stems ? stems(sr) : processor();
            p.setAutomation(DeckAutomation.builder().low(Envelope.startingAt(0.0, 1.0).to(3.9, 1.0, Shape.LINEAR).to(4.0, 0.9, Shape.LINEAR).build())
                    .highPass(Envelope.startingAt(2.0, 1.0).to(3.0, 0.43, Shape.LINEAR).build()).build());
            runInChunks(p, audio, 1024);
            float before = 0f, after = 0f;
            for (int f = sr / 2; f < 4 * sr; f++) {
                float v = Math.abs(audio[2 * f]);
                if (f < 1.9 * sr) before = Math.max(before, v);
                else after = Math.max(after, v);
            }
            assertTrue("held down though the transition adds nothing: " + before + ", stems " + stems, before > 1.29f);
            assertTrue("the sweep adds to it: " + after + ", stems " + stems, after <= 1.30001f);
            if (stems) {
                int lag = p.latencyFrames();
                for (int f = sr / 2; f < 1.9 * sr; f++) assertEquals("changed at " + f, original[2 * (f - lag)], audio[2 * f], 1e-3f);
            }
        }
    }

    @Test
    public void masterOnlyFadeReachesZero() {
        float[] out = music(4);
        DeckProcessor p = processor();
        p.setAutomation(DeckAutomation.builder()
                .master(Envelope.startingAt(1.0, 1.0).to(2.0, 0.0, Shape.ONE_MINUS_COS).build())
                .build());
        runInChunks(p, out, 300);
        for (int i = 2 * (int) (2.01 * SyntheticTrack.SAMPLE_RATE); i < out.length; i++) {
            assertEquals(0.0f, Math.abs(out[i]), 0.0);
        }
    }

    private static double lowEnergy(float[] x, double from, double to) {
        double a = Math.exp(-2 * Math.PI * 100.0 / SyntheticTrack.SAMPLE_RATE);
        double y = 0, e = 0;
        int lo = (int) (from * SyntheticTrack.SAMPLE_RATE), hi = (int) (to * SyntheticTrack.SAMPLE_RATE);
        for (int f = 0; f < hi && f * 2 < x.length; f++) {
            y = x[f * 2] + a * (y - x[f * 2]);
            if (f >= lo) e += y * y;
        }
        return e;
    }

    @Test
    public void leadLaneRemovesTheCenterAndKeepsTheSides() {
        int sr = SyntheticTrack.SAMPLE_RATE, frames = sr * 3;
        float[] audio = new float[frames * 2];
        // centered voice at 1 kHz and a wide pad note at 1.5 kHz, left and right in quadrature
        for (int f = 0; f < frames; f++) {
            double t = (double) f / sr;
            double voice = 0.2 * Math.sin(2 * Math.PI * 1000.0 * t);
            double pad = 2 * Math.PI * 1500.0 * t;
            audio[2 * f] = (float) (voice + 0.2 * Math.sin(pad));
            audio[2 * f + 1] = (float) (voice + 0.2 * Math.cos(pad));
        }
        float[] out = audio.clone();
        DeckProcessor p = processor();
        p.setAutomation(DeckAutomation.builder().lead(Envelope.startingAt(0.0, 0.0).build()).build());
        p.setPositionSeconds(0.0);
        runInChunks(p, out, 1024);
        int from = sr, to = frames;
        double voiceIn = tone(audio, 1000.0, from, to), voiceOut = tone(out, 1000.0, from, to);
        double padIn = tone(audio, 1500.0, from, to), padOut = tone(out, 1500.0, from, to);
        assertTrue("voice " + voiceOut + " of " + voiceIn, voiceOut < voiceIn * 0.05);
        // a wide part loses its mid share, half its power, and keeps its sides
        assertEquals("pad", 0.5, padOut / padIn, 0.1);
    }

    private static double tone(float[] audio, double hz, int from, int to) {
        double power = 0.0;
        for (int ch = 0; ch < 2; ch++) {
            double re = 0.0, im = 0.0;
            for (int f = from; f < to; f++) {
                double w = 2 * Math.PI * hz * f / SyntheticTrack.SAMPLE_RATE;
                re += audio[2 * f + ch] * Math.cos(w);
                im += audio[2 * f + ch] * Math.sin(w);
            }
            power += re * re + im * im;
        }
        return power;
    }

    @Test
    public void stemsIdentityIsADelayedBitExactCopy() {
        float[] in = music(4);
        float[] out = in.clone();
        DeckProcessor p = stems(SyntheticTrack.SAMPLE_RATE);
        runInChunks(p, out, 1000);
        int lat = p.latencyFrames();
        assertTrue(lat > 0);
        for (int f = 0; f < out.length / 2; f++) {
            float l = f < lat ? 0f : in[2 * (f - lat)], r = f < lat ? 0f : in[2 * (f - lat) + 1];
            assertEquals(l, out[2 * f], 0.0);
            assertEquals(r, out[2 * f + 1], 0.0);
        }
    }

    @Test
    public void stemsUnityWindowMatchesTheDelayedInput() {
        float[] in = music(8);
        float[] out = in.clone();
        DeckProcessor p = stems(SyntheticTrack.SAMPLE_RATE);
        Envelope lane = Envelope.startingAt(3.0, 1.0).to(4.0, 0.999, Shape.LINEAR).to(5.0, 1.0, Shape.LINEAR).build();
        p.setAutomation(DeckAutomation.builder().transients(lane).build());
        runInChunks(p, out, 777);
        int lat = p.latencyFrames();
        double err = 0;
        for (int f = lat; f < out.length / 2; f++) {
            err = Math.max(err, Math.abs(out[2 * f] - in[2 * (f - lat)]));
        }
        assertTrue("max difference " + err, err < 0.01);
    }

    @Test
    public void stemsDrumLaneRemovesHitsAndKeepsTheBass() {
        int sr = SyntheticTrack.SAMPLE_RATE, frames = sr * 6;
        float[] audio = new float[frames * 2];
        float[] clicks = new float[frames];
        Random rnd = new Random(3);
        for (int f = 0; f < frames; f++) {
            double t = (double) f / sr;
            double since = t % 0.5;
            double click = since < 0.01 ? 0.5 * (rnd.nextDouble() * 2 - 1) * (1 - since / 0.01) : 0.0;
            clicks[f] = (float) click;
            double v = 0.3 * Math.sin(2 * Math.PI * 70.0 * t) + click;
            audio[2 * f] = (float) v;
            audio[2 * f + 1] = (float) v;
        }
        float[] out = audio.clone();
        DeckProcessor p = stems(sr);
        p.setAutomation(DeckAutomation.builder()
                .transients(Envelope.startingAt(1.0, 1.0).to(1.1, 0.0, Shape.LINEAR).build())
                .build());
        runInChunks(p, out, 512);
        int lat = p.latencyFrames();
        int from = (int) (2.5 * sr), to = frames - lat;
        double dot = 0, norm = 0, clickEnergy = 0;
        for (int f = from; f < to; f++) {
            double bass = Math.sin(2 * Math.PI * 70.0 * f / sr);
            dot += out[2 * (f + lat)] * bass;
            norm += bass * bass;
            clickEnergy += clicks[f] * clicks[f];
        }
        double amplitude = dot / norm;
        double residual = 0;
        for (int f = from; f < to; f++) {
            double e = out[2 * (f + lat)] - amplitude * Math.sin(2 * Math.PI * 70.0 * f / sr);
            residual += e * e;
        }
        // sub bass is partly a kick's body so drums take a share, most of the line stays
        assertTrue("bass amplitude " + amplitude, amplitude > 0.6 * 0.3);
        assertTrue("residual " + residual + " vs clicks " + clickEnergy, residual < 0.25 * clickEnergy);
    }

    @Test
    public void stemsVocalsLaneKeepsTheVoiceWithoutItsTrack() {
        int sr = SyntheticTrack.SAMPLE_RATE, frames = sr * 5;
        float[] audio = new float[frames * 2];
        for (int f = 0; f < frames; f++) {
            double t = (double) f / sr;
            double phase = 2 * Math.PI * (440.0 * t + 6.0 / (2 * Math.PI * 5.0) * Math.sin(2 * Math.PI * 5.0 * t));
            double voice = 0.3 * Math.sin(phase) + 0.1 * Math.sin(2 * phase);
            double pad = 0.2 * Math.sin(2 * Math.PI * 220.0 * t);
            audio[2 * f] = (float) (voice + pad);
            audio[2 * f + 1] = (float) (voice - pad);
        }
        Envelope off = Envelope.startingAt(1.0, 1.0).to(1.1, 0.0, Shape.LINEAR).build();
        DeckAutomation.Builder base = DeckAutomation.builder().transients(off).sustain(off);
        float[] voice = audio.clone(), banded = audio.clone(), silent = audio.clone();
        DeckProcessor p = stems(sr);
        p.setAutomation(base.vocals(Envelope.UNITY).build());
        runInChunks(p, voice, 512);
        p = stems(sr);
        p.setAutomation(base.low(off).mid(off).high(off).vocals(Envelope.UNITY).build());
        runInChunks(p, banded, 512);
        p = stems(sr);
        p.setAutomation(base.vocals(off).build());
        runInChunks(p, silent, 512);

        int lat = p.latencyFrames(), from = (int) (2.5 * sr) + lat;
        double in = 0, kept = 0, gone = 0, diff = 0;
        for (int i = 2 * from; i < audio.length; i++) {
            in += audio[i - 2 * lat] * audio[i - 2 * lat];
            kept += voice[i] * voice[i];
            gone += silent[i] * silent[i];
            diff += (voice[i] - banded[i]) * (voice[i] - banded[i]);
        }
        assertTrue("voice kept " + kept / in, kept > 0.1 * in);
        assertTrue("nothing left " + gone / in, gone < 1e-6 * in);
        assertTrue("bands changed the voice " + diff / in, diff < 1e-9 * in);
    }
}
