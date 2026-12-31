/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.dsp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Random;

import app.morphe.extension.music.crossfade.testing.SyntheticTrack;

public class StemSeparatorTest {

    @Test
    public void stemsSumToTheDelayedInput() {
        float[] audio = new SyntheticTrack().bpm(124).full(4, true).render();
        StemSeparator sep = new StemSeparator(SyntheticTrack.SAMPLE_RATE);
        int lat = sep.latencyFrames();
        double[] m = new double[StemSeparator.STEM_COUNT], s = new double[StemSeparator.STEM_COUNT];
        int frames = audio.length / 2;
        double maxErr = 0, peak = 0;
        for (int f = 0; f < frames; f++) {
            double l = audio[2 * f], r = audio[2 * f + 1];
            sep.next(0.5 * (l + r), 0.5 * (l - r), m, s);
            double mid = 0, side = 0;
            for (int k = 0; k < StemSeparator.STEM_COUNT; k++) {
                mid += m[k];
                side += s[k];
            }
            int src = f - lat;
            double el = src < 0 ? 0 : audio[2 * src], er = src < 0 ? 0 : audio[2 * src + 1];
            maxErr = Math.max(maxErr, Math.max(Math.abs(mid + side - el), Math.abs(mid - side - er)));
            peak = Math.max(peak, Math.abs(el));
        }
        assertTrue(peak > 0.1);
        assertEquals("reconstruction error", 0.0, maxErr, 1e-5);
    }

    @Test
    public void kickGoesToDrumsAndBassLineToBass() {
        int sr = SyntheticTrack.SAMPLE_RATE, frames = sr * 6;
        // 60 Hz bass note held throughout and a broadband click every half second
        float[] audio = new float[frames * 2];
        Random rnd = new Random(1);
        for (int f = 0; f < frames; f++) {
            double t = (double) f / sr;
            double bass = 0.3 * Math.sin(2 * Math.PI * 60.0 * t);
            double since = t % 0.5;
            double click = since < 0.01 ? 0.5 * (rnd.nextDouble() * 2 - 1) * (1 - since / 0.01) : 0.0;
            audio[2 * f] = (float) (bass + click);
            audio[2 * f + 1] = (float) (bass + click);
        }
        StemSeparator sep = new StemSeparator(sr);
        int lat = sep.latencyFrames();
        double[] m = new double[4], s = new double[4];
        double[] energy = new double[4], atClicks = new double[4];
        for (int f = 0; f < frames; f++) {
            sep.next(audio[2 * f], 0.0, m, s);
            if (f < 2 * sr) continue;
            // output frame f carries input frame f minus lat, a click if it falls within 30 ms after one
            boolean click = ((double) (f - lat) / sr) % 0.5 < 0.03;
            for (int k = 0; k < 4; k++) {
                energy[k] += m[k] * m[k];
                if (click) atClicks[k] += m[k] * m[k];
            }
        }
        double total = energy[0] + energy[1] + energy[2] + energy[3];
        assertTrue("bass share " + energy[StemSeparator.BASS] / total, energy[StemSeparator.BASS] / total > 0.8);
        // of what the clicks add beside the bass the drums take most
        double clickRest = atClicks[StemSeparator.VOCALS] + atClicks[StemSeparator.DRUMS] + atClicks[StemSeparator.OTHER];
        double drumsAtClicks = atClicks[StemSeparator.DRUMS] / clickRest;
        assertTrue("drums share of the clicks " + drumsAtClicks, drumsAtClicks > 0.5);
    }
}
