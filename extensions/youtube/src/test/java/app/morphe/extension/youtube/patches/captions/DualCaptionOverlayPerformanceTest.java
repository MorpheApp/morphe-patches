/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class DualCaptionOverlayPerformanceTest {
    @Test
    public void unchangedPartInputsDoNotForceMeasurement() {
        assertFalse(CaptionViewportPolicy.dualPartNeedsLayout(false, false, false, false, false, false));
    }

    @Test
    public void geometryAndPresentationChangesStillForceMeasurement() {
        assertTrue(CaptionViewportPolicy.dualPartNeedsLayout(true, false, false, false, false, false));
        assertTrue(CaptionViewportPolicy.dualPartNeedsLayout(false, true, false, false, false, false));
        assertTrue(CaptionViewportPolicy.dualPartNeedsLayout(false, false, true, false, false, false));
        assertTrue(CaptionViewportPolicy.dualPartNeedsLayout(false, false, false, true, false, false));
        assertTrue(CaptionViewportPolicy.dualPartNeedsLayout(false, false, false, false, true, false));
        assertTrue(CaptionViewportPolicy.dualPartNeedsLayout(false, false, false, false, false, true));
    }

    @Test
    public void unchangedPartInputsDoNotInvalidate() {
        assertFalse(CaptionViewportPolicy.dualPartNeedsInvalidate(false, false, false, false, false, false));
        assertTrue(CaptionViewportPolicy.dualPartNeedsInvalidate(true, false, false, false, false, false));
        assertTrue(CaptionViewportPolicy.dualPartNeedsInvalidate(false, true, false, false, false, false));
        assertTrue(CaptionViewportPolicy.dualPartNeedsInvalidate(false, false, true, false, false, false));
        assertTrue(CaptionViewportPolicy.dualPartNeedsInvalidate(false, false, false, true, false, false));
        assertTrue(CaptionViewportPolicy.dualPartNeedsInvalidate(false, false, false, false, true, false));
        assertTrue(CaptionViewportPolicy.dualPartNeedsInvalidate(false, false, false, false, false, true));
    }

    @Test
    public void visibilityTransitionSuppliesParentLayoutRequest() {
        assertFalse(CaptionViewportPolicy.dualOverlayNeedsForceLayout(false, true));
        assertFalse(CaptionViewportPolicy.dualOverlayNeedsForceLayout(true, false));
        assertTrue(CaptionViewportPolicy.dualOverlayNeedsForceLayout(true, true));
    }

    @Test
    public void stableWindowColorDoesNotReplaceItsDrawable() {
        assertTrue(CaptionViewportPolicy.dualWindowBackgroundChanged(false, 0, 0));
        assertFalse(CaptionViewportPolicy.dualWindowBackgroundChanged(true, 0, 0));
        assertTrue(CaptionViewportPolicy.dualWindowBackgroundChanged(true, 0, 0x80000000));
    }
}
