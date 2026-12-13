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
    public void iconOnlyWidthIncludesPaddingAndIcon() {
        assertEquals(16 + 16 + 24, ToolbarLabelFit.iconOnlyWidth(16, 16, 24));
    }

    @Test
    public void expandedWidthIncludesTextAndGap() {
        int iconOnly = ToolbarLabelFit.iconOnlyWidth(16, 16, 24);
        assertEquals(iconOnly + 60 + 8, ToolbarLabelFit.expandedWidth(iconOnly, 60f, 8));
    }

    @Test
    public void expandedWidthIgnoresNegativeInputs() {
        assertEquals(60, ToolbarLabelFit.expandedWidth(-10, 60f, -4));
    }

    @Test
    public void rowFitsOnlyWithinKnownWidth() {
        assertTrue(ToolbarLabelFit.fits(200, 300));
        assertTrue(ToolbarLabelFit.fits(200, 200));
        assertFalse(ToolbarLabelFit.fits(201, 200));
        // A transient zero/unknown width is not proof of overflow, so the caller shows the label.
        assertFalse(ToolbarLabelFit.fits(200, 0));
        assertFalse(ToolbarLabelFit.fits(200, -1));
    }

    @Test
    public void narrowRowCannotHoldFiveExpandedButtons() {
        int iconOnly = ToolbarLabelFit.iconOnlyWidth(16, 16, 24); // 56dp
        int row = iconOnly * 4 + ToolbarLabelFit.expandedWidth(iconOnly, 120f, 8);
        assertFalse(ToolbarLabelFit.fits(row, 360));
        assertTrue(ToolbarLabelFit.fits(row, 700));
    }
}
