/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7289
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

/** Keep the full width of text-bearing and segmented controls. */
public enum ControlShape {
    ORIGINAL, ROUNDED_RECTANGLE, RECTANGLE;

    ButtonShape outlineShape() {
        return switch (this) {
            case ORIGINAL -> ButtonShape.ORIGINAL;
            case ROUNDED_RECTANGLE -> ButtonShape.ROUNDED_SQUARE;
            case RECTANGLE -> ButtonShape.SQUARE;
        };
    }
}
