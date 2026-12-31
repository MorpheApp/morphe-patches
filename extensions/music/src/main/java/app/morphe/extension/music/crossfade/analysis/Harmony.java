/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.analysis;

import java.util.Locale;

/** keys and compatibility from 12 bin pcps, C first */
public final class Harmony {

    private static final double[] MAJOR = {6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88};
    private static final double[] MINOR = {6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17};
    private static final String[] NAMES = {"C", "C#", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B"};
    public static final int KEYS = 24;

    private static final double CLASH_FIT = 0.3;
    private static final double SAFE_FIT = 0.6;

    private Harmony() {
    }

    public static boolean isMinor(int key) {
        return key >= 12;
    }

    public static int tonic(int key) {
        return key % 12;
    }

    public static double fit(double[] chroma, int key) {
        double[] profile = isMinor(key) ? MINOR : MAJOR;
        int tonic = tonic(key);
        double mx = 0.0, my = 0.0;
        for (int i = 0; i < 12; i++) {
            mx += chroma[i];
            my += profile[i];
        }
        mx /= 12.0;
        my /= 12.0;
        double sxy = 0.0, sxx = 0.0, syy = 0.0;
        for (int i = 0; i < 12; i++) {
            double x = chroma[(i + tonic) % 12] - mx, y = profile[i] - my;
            sxy += x * y;
            sxx += x * x;
            syy += y * y;
        }
        return sxx > 0 && syy > 0 ? sxy / Math.sqrt(sxx * syy) : 0.0;
    }

    public static int key(double[] chroma) {
        int best = -1;
        double bestFit = 0.0;
        for (int k = 0; k < KEYS; k++) {
            double f = fit(chroma, k);
            if (f > bestFit) {
                bestFit = f;
                best = k;
            }
        }
        return best;
    }

    public static double sharedFit(double[] a, double[] b) {
        double best = -1.0;
        for (int k = 0; k < KEYS; k++) best = Math.max(best, Math.min(fit(a, k), fit(b, k)));
        return best;
    }

    public static double compatibility(double[] a, double[] b) {
        double tonalA = clamp01(bestFit(a) / SAFE_FIT), tonalB = clamp01(bestFit(b) / SAFE_FIT);
        double shared = clamp01((sharedFit(a, b) - CLASH_FIT) / (SAFE_FIT - CLASH_FIT));
        double certainty = tonalA * tonalB;
        return 1.0 - certainty * (1.0 - shared);
    }

    public static double bestFit(double[] chroma) {
        int k = key(chroma);
        return k < 0 ? 0.0 : fit(chroma, k);
    }

    public static String name(int key) {
        if (key < 0) return "no key";
        int tonic = tonic(key);
        int major = isMinor(key) ? (tonic + 3) % 12 : tonic;
        int camelot = Math.floorMod(7 * major, 12) + 8;
        camelot = (camelot - 1) % 12 + 1;
        return String.format(Locale.US, "%s %s (%d%s)", NAMES[tonic], isMinor(key) ? "minor" : "major", camelot,
                isMinor(key) ? "A" : "B");
    }

    private static double clamp01(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }
}
