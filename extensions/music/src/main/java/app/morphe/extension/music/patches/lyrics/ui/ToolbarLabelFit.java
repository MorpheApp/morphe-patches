/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import android.graphics.drawable.Drawable;
import android.widget.TextView;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Utils;

/**
 * Predicts whether a toolbar button can show a temporary text label without pushing its row
 * past the available width. Kept static so the geometry decision is unit-testable without a
 * real Android view hierarchy.
 */
final class ToolbarLabelFit {

    private ToolbarLabelFit() {
    }

    /**
     * {@return true} when {@code button} can grow to fit {@code text} within {@code availableWidth}.
     * A null button or a zero/unknown width means there is nothing to constrain, so growth is safe.
     */
    static boolean canExpand(@Nullable TextView button, @Nullable String text, int availableWidth) {
        if (button == null || !Utils.isNotEmpty(text) || availableWidth <= 0) {
            return false;
        }
        final Drawable start = button.getCompoundDrawablesRelative()[0];
        final int gap = start != null ? button.getCompoundDrawablePadding() : 0;
        final int expanded = expandedWidth(button.getWidth(),
                button.getPaint().measureText(text), gap);
        return fits(expanded, availableWidth);
    }

    /**
     * Width the button would occupy with {@code text} shown: its current width plus the text
     * width and the icon/text gap (the padding is already part of the measured width).
     */
    static int expandedWidth(int currentWidth, float textWidth, int iconTextGap) {
        return Math.max(0, currentWidth) + Math.round(textWidth) + Math.max(0, iconTextGap);
    }

    /** Pure fit decision: a temporary label fits only within a known, non-zero available width. */
    static boolean fits(int expandedWidth, int availableWidth) {
        return availableWidth > 0 && expandedWidth <= availableWidth;
    }

    /**
     * The active look a button keeps when its label is suppressed on a narrow row. Only the
     * duet palette has an active state that is not already written into the button's own look.
     */
    static boolean activeWithoutLabel(@Nullable TextView button, @Nullable TextView duetPaletteView,
                                      boolean duetActive) {
        return button != null && button == duetPaletteView && duetActive;
    }
}
