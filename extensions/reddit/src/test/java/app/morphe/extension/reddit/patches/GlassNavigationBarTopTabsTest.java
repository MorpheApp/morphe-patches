/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7389
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static org.junit.Assert.assertEquals;

import org.junit.BeforeClass;
import org.junit.Test;

import app.morphe.extension.shared.TestEnvironment;

public class GlassNavigationBarTopTabsTest {

    private static final float DELTA = 0.001f;

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    @Test
    public void scaleTabRowHeightInTopBar() {
        assertEquals(56f, GlassNavigationBarTopTabs.scaleTabRowHeight(40f, 140, true, false, 1f), DELTA);
        assertEquals(40f, GlassNavigationBarTopTabs.scaleTabRowHeight(40f, 100, true, false, 1f), DELTA);
        assertEquals(37f, GlassNavigationBarTopTabs.scaleTabRowHeight(40f, 80, true, false, 1f), DELTA);
        assertEquals(40f, GlassNavigationBarTopTabs.scaleTabRowHeight(40f, 80, true, false, 2f), DELTA);
    }

    @Test
    public void scaleTabRowHeightBelowTopBarFilled() {
        assertEquals(67.2f, GlassNavigationBarTopTabs.scaleTabRowHeight(48f, 140, false, true, 1f), DELTA);
        assertEquals(48f, GlassNavigationBarTopTabs.scaleTabRowHeight(48f, 100, false, true, 1f), DELTA);
        assertEquals(38.4f, GlassNavigationBarTopTabs.scaleTabRowHeight(48f, 80, false, true, 1f), DELTA);
        assertEquals(48f, GlassNavigationBarTopTabs.scaleTabRowHeight(48f, 80, false, true, 2f), DELTA);
    }

    @Test
    public void scaleTabRowHeightBelowTopBarDefault() {
        assertEquals(56f, GlassNavigationBarTopTabs.scaleTabRowHeight(40f, 140, false, false, 1f), DELTA);
        assertEquals(40f, GlassNavigationBarTopTabs.scaleTabRowHeight(40f, 100, false, false, 1f), DELTA);
        assertEquals(40f, GlassNavigationBarTopTabs.scaleTabRowHeight(40f, 80, false, false, 1f), DELTA);
        assertEquals(40f, GlassNavigationBarTopTabs.scaleTabRowHeight(40f, 80, false, false, 2f), DELTA);
    }

    @Test
    public void filledTabHeightGrowsToButtonHeight() {
        assertEquals(25.9f, GlassNavigationBarTopTabs.getFilledTabHeight(37f, 25.9f, 80, 48f), DELTA);
        assertEquals(28f, GlassNavigationBarTopTabs.getFilledTabHeight(40f, 28f, 100, 48f), DELTA);
        assertEquals(38f, GlassNavigationBarTopTabs.getFilledTabHeight(48f, 33.6f, 120, 48f), DELTA);
        assertEquals(48f, GlassNavigationBarTopTabs.getFilledTabHeight(52f, 36.4f, 140, 48f), DELTA);
        assertEquals(44f, GlassNavigationBarTopTabs.getFilledTabHeight(44f, 30.8f, 140, 48f), DELTA);
        assertEquals(26f, GlassNavigationBarTopTabs.getFilledTabHeight(52f, 36.4f, 140, 20f), DELTA);
    }
}
