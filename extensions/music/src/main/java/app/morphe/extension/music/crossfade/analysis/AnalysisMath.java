/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.analysis;

import java.util.Arrays;
import java.util.List;
import java.util.function.IntToDoubleFunction;

/** Small math shared by the analysis classes. */
final class AnalysisMath {

    private AnalysisMath() {
    }

    static double clamp01(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }

    static double median(double[] values) {
        if (values.length == 0) return 0.0;
        double[] copy = values.clone();
        Arrays.sort(copy);
        int mid = copy.length / 2;
        return copy.length % 2 == 1 ? copy[mid] : 0.5 * (copy[mid - 1] + copy[mid]);
    }

    /** 1 minus the cosine similarity, 0 if either is all zero. */
    static double cosineDistance(double[] a, double[] b) {
        double dot = 0.0, na = 0.0, nb = 0.0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        return na > 0 && nb > 0 ? 1.0 - dot / Math.sqrt(na * nb) : 0.0;
    }

    static double[] toArray(List<Double> list) {
        return list.stream().mapToDouble(Double::doubleValue).toArray();
    }

    static int[] toIntArray(List<Integer> list) {
        return list.stream().mapToInt(Integer::intValue).toArray();
    }

    /** Least squares line. */
    record Line(double meanX, double meanY, double slope) {

        /** Through y at each whole x in [from, to). */
        static Line through(int from, int to, IntToDoubleFunction y) {
            return through(to - from, i -> from + i, i -> y.applyAsDouble(from + i));
        }

        static Line through(int points, IntToDoubleFunction x, IntToDoubleFunction y) {
            double meanX = 0.0, meanY = 0.0;
            for (int i = 0; i < points; i++) {
                meanX += x.applyAsDouble(i);
                meanY += y.applyAsDouble(i);
            }
            meanX /= points;
            meanY /= points;
            double sxy = 0.0, sxx = 0.0;
            for (int i = 0; i < points; i++) {
                double dx = x.applyAsDouble(i) - meanX;
                sxy += dx * (y.applyAsDouble(i) - meanY);
                sxx += dx * dx;
            }
            return new Line(meanX, meanY, sxy / sxx);
        }

        double at(double x) {
            return meanY + slope * (x - meanX);
        }
    }
}
