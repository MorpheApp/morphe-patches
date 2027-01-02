/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.analysis;

import static app.morphe.extension.music.crossfade.analysis.AnalysisMath.clamp01;

import java.util.Locale;

/** keys and compatibility from 12 bin pcps, C first */
public final class Harmony {

    private static final double[] MAJOR = {6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88};
    private static final double[] MINOR = {6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17};
    private static final String[] NAMES = {"C", "C#", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B"};
    private static final int KEYS = 24;

    private static final double CLASH_FIT = 0.3;
    private static final double SAFE_FIT = 0.6;

    private Harmony() {
    }

    private static boolean isMinor(int key) {
        return key >= 12;
    }

    private static int tonic(int key) {
        return key % 12;
    }

    // correlation with the key's profile
    private static double fit(double[] chroma, int key) {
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

    /** Best fitting key, 0 to 11 major and 12 to 23 minor from C up, -1 if nothing fits. */
    static int key(double[] chroma) {
        return best(fits(chroma));
    }

    private static double[] fits(double[] chroma) {
        double[] fits = new double[KEYS];
        for (int k = 0; k < KEYS; k++) fits[k] = fit(chroma, k);
        return fits;
    }

    private static int best(double[] fits) {
        int best = -1;
        double bestFit = 0.0;
        for (int k = 0; k < KEYS; k++) {
            if (fits[k] > bestFit) {
                bestFit = fits[k];
                best = k;
            }
        }
        return best;
    }

    // how clearly it is in a key at all
    private static double tonality(double[] fits) {
        int k = best(fits);
        return k < 0 ? 0.0 : clamp01(fits[k] / SAFE_FIT);
    }

    /** 1 if a key fits both or either has no clear key, 0 if they clash. */
    public static double compatibility(double[] a, double[] b) {
        double[] fitsA = fits(a), fitsB = fits(b);
        double shared = -1.0;
        for (int k = 0; k < KEYS; k++) shared = Math.max(shared, Math.min(fitsA[k], fitsB[k]));
        double clash = 1.0 - clamp01((shared - CLASH_FIT) / (SAFE_FIT - CLASH_FIT));
        return 1.0 - tonality(fitsA) * tonality(fitsB) * clash;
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
}
