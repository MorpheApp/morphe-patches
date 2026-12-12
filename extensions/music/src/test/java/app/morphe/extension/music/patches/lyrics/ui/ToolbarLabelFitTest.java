/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ToolbarLabelFitTest {

    @Test
    public void expandedWidthIncludesTextAndGap() {
        assertEquals(48 + 60 + 8, ToolbarLabelFit.expandedWidth(48, 60f, 8));
    }

    @Test
    public void expandedWidthIgnoresNegativeInputs() {
        assertEquals(60, ToolbarLabelFit.expandedWidth(-10, 60f, -4));
    }

    @Test
    public void labelFitsOnlyWithinKnownWidth() {
        assertTrue(ToolbarLabelFit.fits(116, 200));
        assertTrue(ToolbarLabelFit.fits(116, 116));
        assertFalse(ToolbarLabelFit.fits(117, 116));
        // A transient zero/unknown width is not proof the row is safe to grow.
        assertFalse(ToolbarLabelFit.fits(116, 0));
        assertFalse(ToolbarLabelFit.fits(116, -1));
    }

    @Test
    public void narrowRowSuppressesTheLabel() {
        // Icon 48dp + gap 8dp + text 120dp cannot fit in a 150dp row.
        int expanded = ToolbarLabelFit.expandedWidth(48, 120f, 8);
        assertFalse(ToolbarLabelFit.fits(expanded, 150));
        assertTrue(ToolbarLabelFit.fits(expanded, 300));
    }
}
