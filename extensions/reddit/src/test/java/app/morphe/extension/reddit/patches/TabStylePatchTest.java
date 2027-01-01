/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7389
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.graphics.Color;

import org.junit.BeforeClass;
import org.junit.Test;

import app.morphe.extension.shared.TestEnvironment;

public class TabStylePatchTest {

    private static final float DELTA = 0.001f;

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    @Test
    public void contrastingLabelColor() {
        assertEquals(Color.WHITE, TabStylePatch.getContrastingLabelColor(Color.BLACK));
        assertEquals(Color.BLACK, TabStylePatch.getContrastingLabelColor(Color.WHITE));
        assertEquals(Color.WHITE, TabStylePatch.getContrastingLabelColor(0xFF1D4ED8));
        assertEquals(Color.BLACK, TabStylePatch.getContrastingLabelColor(0xFFFFEB3B));
        assertEquals(Color.BLACK, TabStylePatch.getContrastingLabelColor(0x00FFEB3B));
    }

    @Test
    public void shapeBoundsScaleOne() {
        float[] out = new float[4];

        assertTrue(TabStylePatch.computeBounds(100f, 40f, 1f, 1f, out));
        assertBounds(out, 3f, 6f, 97f, 34f);

        assertTrue(TabStylePatch.computeBounds(100f, 48f, 1f, 1f, out));
        assertBounds(out, 3f, 7.2f, 97f, 40.8f);

        assertTrue(TabStylePatch.computeBounds(100f, 60f, 1f, 1f, out));
        assertBounds(out, 3f, 9f, 97f, 51f);
    }

    @Test
    public void shapeBoundsScaleTwo() {
        float[] out = new float[4];

        assertTrue(TabStylePatch.computeBounds(100f, 40f, 1f, 2f, out));
        assertBounds(out, 3f, 2f, 97f, 38f);

        assertTrue(TabStylePatch.computeBounds(100f, 48f, 1f, 2f, out));
        assertBounds(out, 3f, 2f, 97f, 46f);

        assertTrue(TabStylePatch.computeBounds(100f, 60f, 1f, 2f, out));
        assertBounds(out, 3f, 8f, 97f, 52f);
    }

    @Test
    public void shapeBoundsRejectsTooSmallTab() {
        float[] out = new float[4];
        assertFalse(TabStylePatch.computeBounds(6f, 40f, 1f, 1f, out));
        assertFalse(TabStylePatch.computeBounds(100f, 4f, 1f, 1f, out));
    }

    @Test
    public void redditDefaultLeavesHooksUnchanged() {
        assertFalse(TabStylePatch.isFilled());
        assertFalse(TabStylePatch.isPreviewFilled());
        assertEquals(2f, TabStylePatch.getIndicatorHeight(2f), DELTA);
        assertEquals(12f, TabStylePatch.getIndicatorEdge(12f, 0f), DELTA);
        assertEquals(38f, TabStylePatch.getHomeRowHeight(38f), DELTA);
        final long color = 0xFF1D4ED800000000L;
        assertEquals(color, TabStylePatch.getLabelColor(color, true));
    }

    private static void assertBounds(float[] actual, float left, float top, float right, float bottom) {
        assertEquals(left, actual[0], DELTA);
        assertEquals(top, actual[1], DELTA);
        assertEquals(right, actual[2], DELTA);
        assertEquals(bottom, actual[3], DELTA);
    }
}
