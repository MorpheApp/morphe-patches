/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7289
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

public enum ButtonShape {
    ORIGINAL, CIRCLE, ROUNDED_SQUARE, SQUARE;

    int inset(int width, int height) {
        return this == ORIGINAL ? 0 : Math.max(0, (width - height) / 2);
    }

    float radius(int height) {
        return switch (this) {
            case ORIGINAL, CIRCLE -> height / 2f;
            case ROUNDED_SQUARE -> height / 4f;
            case SQUARE -> 0;
        };
    }
}
