/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.plan;

import java.util.Locale;

/** easing curve from (0,0) to (1,1) with two handles like css cubic bezier */
public final class CubicBezier {
    public final double x1, y1, x2, y2;

    public CubicBezier(double x1, double y1, double x2, double y2) {
        this.x1 = clamp(x1);
        this.y1 = clamp(y1);
        this.x2 = clamp(x2);
        this.y2 = clamp(y2);
    }

    public double valueAt(double t) {
        if (t <= 0.0) return 0.0;
        if (t >= 1.0) return 1.0;
        // x rises monotonic with handle x in 0 to 1
        double lo = 0.0, hi = 1.0;
        for (int i = 0; i < 32; i++) {
            double s = 0.5 * (lo + hi);
            if (coordinate(s, x1, x2) < t) lo = s;
            else hi = s;
        }
        return coordinate(0.5 * (lo + hi), y1, y2);
    }

    private static double coordinate(double s, double p1, double p2) {
        double u = 1.0 - s;
        return 3.0 * u * u * s * p1 + 3.0 * u * s * s * p2 + s * s * s;
    }

    private static double clamp(double v) {
        return Double.isNaN(v) ? 0.0 : Math.max(0.0, Math.min(1.0, v));
    }

    @Override
    public String toString() {
        return String.format(Locale.US, "%.3f,%.3f,%.3f,%.3f", x1, y1, x2, y2);
    }

    public static CubicBezier parse(String text, CubicBezier fallback) {
        if (text == null) return fallback;
        String[] parts = text.split(",");
        if (parts.length != 4) return fallback;
        try {
            return new CubicBezier(Double.parseDouble(parts[0].trim()), Double.parseDouble(parts[1].trim()),
                    Double.parseDouble(parts[2].trim()), Double.parseDouble(parts[3].trim()));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
