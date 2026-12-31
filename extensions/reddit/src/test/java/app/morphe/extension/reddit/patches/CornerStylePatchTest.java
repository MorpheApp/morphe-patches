/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7381
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;

import app.morphe.extension.reddit.patches.CornerStylePatch.CornerStyle;
import app.morphe.extension.shared.TestEnvironment;

public class CornerStylePatchTest {

    private static final float DELTA = 0.001f;

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    @Test
    public void redditDefaultLeavesValuesUnchanged() {
        assertEquals(0f, CornerStylePatch.getCornerSize(0f, CornerStyle.REDDIT), DELTA);
        assertEquals(4f, CornerStylePatch.getCornerSize(4f, CornerStyle.REDDIT), DELTA);
        assertEquals(16f, CornerStylePatch.getCornerSize(16f, CornerStyle.REDDIT), DELTA);
        assertEquals(32f, CornerStylePatch.getCornerSize(32f, CornerStyle.REDDIT), DELTA);
        assertTrue(Float.isNaN(CornerStylePatch.getCornerSize(Float.NaN, CornerStyle.REDDIT)));
    }

    @Test
    public void boundsAndNanAreUnchanged() {
        for (CornerStyle style : CornerStyle.values()) {
            assertEquals(-1f, CornerStylePatch.getCornerSize(-1f, style), DELTA);
            assertEquals(0f, CornerStylePatch.getCornerSize(0f, style), DELTA);
            assertEquals(2f, CornerStylePatch.getCornerSize(2f, style), DELTA);
            assertEquals(32f, CornerStylePatch.getCornerSize(32f, style), DELTA);
            assertEquals(48f, CornerStylePatch.getCornerSize(48f, style), DELTA);
            assertTrue(Float.isNaN(CornerStylePatch.getCornerSize(Float.NaN, style)));
        }
    }

    @Test
    public void rounderAndExpressiveInterpolatePiecewise() {
        assertEquals(3.75f, CornerStylePatch.getCornerSize(3f, CornerStyle.ROUNDER), DELTA);
        assertEquals(5.5f, CornerStylePatch.getCornerSize(4f, CornerStyle.ROUNDER), DELTA);
        assertEquals(16.5f, CornerStylePatch.getCornerSize(12f, CornerStyle.ROUNDER), DELTA);
        assertEquals(22f, CornerStylePatch.getCornerSize(16f, CornerStyle.ROUNDER), DELTA);
        assertEquals(27f, CornerStylePatch.getCornerSize(24f, CornerStyle.ROUNDER), DELTA);

        assertEquals(4.5f, CornerStylePatch.getCornerSize(3f, CornerStyle.EXPRESSIVE), DELTA);
        assertEquals(7f, CornerStylePatch.getCornerSize(4f, CornerStyle.EXPRESSIVE), DELTA);
        assertEquals(21f, CornerStylePatch.getCornerSize(12f, CornerStyle.EXPRESSIVE), DELTA);
        assertEquals(28f, CornerStylePatch.getCornerSize(16f, CornerStyle.EXPRESSIVE), DELTA);
        assertEquals(30f, CornerStylePatch.getCornerSize(24f, CornerStyle.EXPRESSIVE), DELTA);
    }
}
