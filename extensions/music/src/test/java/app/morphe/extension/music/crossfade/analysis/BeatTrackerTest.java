/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.analysis;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** beats read from onsets put at known times */
public class BeatTrackerTest {
    private static final double RATE = 44100.0 / 512.0;
    // breakbeat, hits on every sixteenth, kick on the one, 3 sixteenths after and again from the third beat
    private static final double[] ONSETS = {3.6, 2.7, 1.3, 3.7, 2.0, 2.8, 2.5, 2.1, 3.1, 3.5, 1.8, 3.5, 1.9, 2.4, 2.9, 1.8};
    private static final double[] KICKS = {4.5, 0.5, 0.2, 3.8, 2.3, 1.0, 2.3, 0.5, 4.4, 0.6, 0.5, 3.3, 1.7, 1.1, 3.3, 0.3};
    // same with the offbeat kicks the louder ones
    private static final double[] PUSHED = {3.0, 0.5, 0.2, 5.0, 1.0, 1.0, 2.3, 1.5, 3.0, 0.6, 0.5, 5.0, 1.0, 1.1, 3.3, 1.5};

    // patterns are relative, a real kick is several units
    private static final double LOUD = 3.0;

    private final float[] flux, low;

    public BeatTrackerTest() {
        int n = (int) (180 * RATE);
        flux = new float[n];
        low = new float[n];
    }

    private static void hit(float[] x, double seconds, double strength) {
        double at = seconds * RATE;
        int i = (int) at;
        if (i + 1 >= x.length) return;
        x[i] += (float) (strength * (1.0 - (at - i)));
        x[i + 1] += (float) (strength * (at - i));
    }

    private BeatTracker.Result track() {
        int n = flux.length;
        float[] flat = new float[n], chroma = new float[12 * n];
        Arrays.fill(flat, 1f);
        Arrays.fill(chroma, 1f);
        return BeatTracker.track(new TrackFeatures(RATE, n, flat, flat, flat, flat, flux, low, chroma, flat, flat, chroma));
    }

    private static void assertOnBeat(BeatTracker.Result r, double first, double beat, double within) {
        assertTrue("beats " + r.beats.length, r.beats.length > 100);
        for (double b : r.beats) {
            double off = (b - first) / beat;
            assertEquals("beat at " + b, 0.0, (off - Math.rint(off)) * beat, within);
        }
    }

    @Test
    public void breakbeatIsReadOnItsBeatAllAlong() {
        // 131.16 is a beat of 39.4 frames, its bar isnt 4 times 39
        double sixteenth = 60.0 / 131.16 / 4.0;
        for (int k = 0; k * sixteenth < 180; k++) {
            boolean pushed = k * sixteenth > 60 && k * sixteenth < 110;
            hit(flux, 0.04 + k * sixteenth, LOUD * ONSETS[k % 16]);
            hit(low, 0.04 + k * sixteenth, LOUD * (pushed ? PUSHED : KICKS)[k % 16]);
        }
        BeatTracker.Result r = track();
        assertEquals(131.16, r.bpm, 0.05);
        assertTrue("confidence " + r.confidence, r.confidence > 0.3);
        assertOnBeat(r, 0.04, 4 * sixteenth, 0.012);
    }

    @Test
    public void theTempoIsExactAtAnyBeatLength() {
        for (double bpm : new double[]{87.3, 118.7, 123.79, 126.0, 128.4, 140.9}) {
            Arrays.fill(flux, 0f);
            Arrays.fill(low, 0f);
            double beat = 60.0 / bpm;
            for (int k = 0; k * beat / 2 < 180; k++) {
                hit(flux, 0.3 + k * beat / 2, k % 2 == 0 ? 5 : 3);
                if (k % 2 == 0) hit(low, 0.3 + k * beat / 2, 5);
            }
            BeatTracker.Result r = track();
            assertEquals(bpm, r.bpm, 0.03);
            assertOnBeat(r, 0.3, beat, 0.006);
        }
    }

    @Test
    public void aTempoThatDriftsIsFollowed() {
        // played live, 116 to 124 over 3 minutes
        List<Double> beats = new ArrayList<>();
        for (double t = 0.3; t < 180; t += 60.0 / (116 + 8 * t / 180)) beats.add(t);
        for (int i = 0; i + 1 < beats.size(); i++) {
            hit(flux, beats.get(i), 5);
            hit(low, beats.get(i), 5);
            hit(flux, 0.5 * (beats.get(i) + beats.get(i + 1)), 3);
        }
        BeatTracker.Result r = track();
        int hits = 0;
        for (double b : r.beats) for (double t : beats) if (Math.abs(b - t) < 0.03) hits++;
        assertTrue(hits + " of " + beats.size(), hits > 0.95 * beats.size());
    }

    @Test
    public void busyOffBeatsAreStillAPulse() {
        // hits between beats as loud as on them, which is which is open here but the steady pulse isnt
        double beat = 60.0 / 133.0;
        for (int k = 0; k * beat / 2 < 180; k++) {
            hit(flux, 0.3 + k * beat / 2, 5);
            hit(low, 0.3 + k * beat / 2, 5);
        }
        BeatTracker.Result r = track();
        assertEquals(133.0, r.bpm, 0.05);
        assertTrue("confidence " + r.confidence, r.confidence > 0.3);
    }

    @Test
    public void beatCountingSurvivesAMissedBeat() {
        double[] beats = {0.0, 0.5, 1.0, 1.5, 2.5, 3.0, 3.52, 3.98};
        int[] index = BeatTracker.beatIndices(beats);
        assertArrayEquals(new int[]{0, 1, 2, 3, 5, 6, 7, 8}, index);
    }
}
