/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5134
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.holdgesture;

/**
 * Values between two others, for what the overlays draw while they move.
 */
final class Blend {
    private Blend() {
    }

    static float clamp01(float value) {
        return Math.max(0, Math.min(1, value));
    }

    static float lerp(float from, float to, float t) {
        return from + (to - from) * t;
    }
}
