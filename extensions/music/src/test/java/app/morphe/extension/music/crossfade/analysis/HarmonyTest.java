/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.analysis;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;

public class HarmonyTest {

    // diatonic scale, tonic, fifth and third weighted up like real music
    private static double[] scale(int tonic, boolean minor) {
        int[] steps = minor ? new int[]{0, 2, 3, 5, 7, 8, 10} : new int[]{0, 2, 4, 5, 7, 9, 11};
        double[] c = new double[12];
        for (int step : steps) c[(tonic + step) % 12] += 1.0;
        c[tonic] += 1.0;
        c[(tonic + 7) % 12] += 0.5;
        c[(tonic + (minor ? 3 : 4)) % 12] += 0.5;
        return c;
    }

    @Test
    public void findsTheKey() {
        assertEquals(7, Harmony.key(scale(7, false)));
        assertEquals(12 + 5, Harmony.key(scale(5, true)));
    }

    @Test
    public void compatibilityFollowsTheCircleOfFifths() {
        double[] c = scale(0, false);
        assertEquals("same key", 1.0, Harmony.compatibility(c, scale(0, false)), 1e-9);
        assertEquals("a fifth up", 1.0, Harmony.compatibility(c, scale(7, false)), 1e-9);
        assertEquals("a fifth down", 1.0, Harmony.compatibility(c, scale(5, false)), 1e-9);
        assertEquals("relative minor", 1.0, Harmony.compatibility(c, scale(9, true)), 1e-9);
        double twoFifths = Harmony.compatibility(c, scale(2, false));
        assertTrue("two fifths " + twoFifths, twoFifths > 0.5 && twoFifths < 0.9);
        assertTrue("three fifths", Harmony.compatibility(c, scale(9, false)) < 0.25);
        assertTrue("semitone", Harmony.compatibility(c, scale(1, false)) < 0.05);
        assertTrue("tritone", Harmony.compatibility(c, scale(6, false)) < 0.05);
    }

    @Test
    public void nothingTonalCannotClash() {
        assertEquals(1.0, Harmony.compatibility(new double[12], scale(0, false)), 1e-9);
        double[] flat = new double[12];
        Arrays.fill(flat, 1.0);
        assertEquals(1.0, Harmony.compatibility(flat, scale(1, false)), 1e-9);
    }
}
