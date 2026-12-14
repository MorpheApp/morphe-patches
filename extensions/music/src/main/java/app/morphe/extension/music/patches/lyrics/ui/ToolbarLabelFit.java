/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

/**
 * Pure geometry helpers for predicting whether a temporary label makes a toolbar row too wide.
 * Kept free of Android view types so the decision is unit-testable without a view hierarchy.
 */
final class ToolbarLabelFit {

    private ToolbarLabelFit() {
    }

    /** Width a button takes with no label: its horizontal padding plus the leading icon. */
    static int iconOnlyWidth(int paddingLeft, int paddingRight, int iconWidth) {
        return Math.max(0, paddingLeft) + Math.max(0, paddingRight) + Math.max(0, iconWidth);
    }

    /** Width the button occupies once its label is shown, including the icon/text gap. */
    static int expandedWidth(int iconOnlyWidth, float textWidth, int iconTextGap) {
        return Math.max(0, iconOnlyWidth) + Math.round(textWidth) + Math.max(0, iconTextGap);
    }

    /**
     * Whether the whole row still fits after one button grows. {@code availableWidth} must be a
     * known, positive width; an unknown width means the caller should allow the label.
     */
    static boolean fits(int rowWidthWithLabel, int availableWidth) {
        return availableWidth > 0 && rowWidthWithLabel <= availableWidth;
    }
}
