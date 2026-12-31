/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.plan;

/** progress curve of one envelope segment, elapsed t to progress p (both 0 to 1), value moves by p */
public enum Shape {
    LINEAR,
    // sin(t*pi/2), equal power fade in
    SINE,
    // 1 minus cos(t*pi/2), from 1 to 0 its the equal power fade out cos(t*pi/2)
    ONE_MINUS_COS,
    SMOOTHSTEP,
    // t^3, from 1 to 0 its the cubic ease out 1 minus t^3
    CUBE,
    // 1 minus (1 minus t)^2, from 1 to 0 its the quad ease out (1 minus t)^2
    INVERSE_SQUARE;

    public double progress(double t) {
        if (t <= 0.0) return 0.0;
        if (t >= 1.0) return 1.0;
        return switch (this) {
            case SINE -> Math.sin(t * Math.PI / 2.0);
            case ONE_MINUS_COS -> 1.0 - Math.cos(t * Math.PI / 2.0);
            case SMOOTHSTEP -> t * t * (3.0 - 2.0 * t);
            case CUBE -> t * t * t;
            case INVERSE_SQUARE -> 1.0 - (1.0 - t) * (1.0 - t);
            default -> t;
        };
    }
}
