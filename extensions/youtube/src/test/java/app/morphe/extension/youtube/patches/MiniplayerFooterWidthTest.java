/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7303
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static org.junit.Assert.assertEquals;
import static app.morphe.extension.youtube.patches.MiniplayerFooterWidth.resolve;

import org.junit.Test;

public class MiniplayerFooterWidthTest {

    private static final int NO_HEIGHT_LIMIT = 10_000;

    @Test
    public void everyCornerResizesInBothDirectionsFromItsStartingWidth() {
        var drag = new MiniplayerFooterWidth.CornerDrag();
        for (int x : new int[]{-1, 1}) {
            for (int y : new int[]{-1, 1}) {
                drag.begin(x < 0 ? 16 : 264, y < 0 ? 16 : 142, 280, 158, 32, 280);
                assertEquals(0, drag.width(3, 4, 8));
                assertEquals(320, drag.width(x * 20, 0, 8));
                assertEquals(240, drag.width(-x * 20, 0, 8));
                assertEquals(312, drag.width(0, y * 18, 8));
                assertEquals(248, drag.width(0, -y * 18, 8));
                assertEquals(320, drag.width(x * 20, y * 18, 8));
                assertEquals(280, drag.width(0, 0, 8));
            }
        }
    }

    @Test
    public void ordinarySwipesAndCancelledDragsDoNotResize() {
        var drag = new MiniplayerFooterWidth.CornerDrag();
        drag.begin(140, 4, 280, 158, 32, 280);
        assertEquals(0, drag.width(0, 60, 8));
        drag.begin(4, 79, 280, 158, 32, 280);
        assertEquals(0, drag.width(50, 0, 8));
        drag.begin(8, 10, 280, 158, 32, 280);
        assertEquals(340, drag.width(-30, 0, 8));
        drag.reset();
        assertEquals(0, drag.width(-40, 0, 8));
    }

    @Test
    public void cornerDragsStayInTheLimitsEvenPastZero() {
        var drag = new MiniplayerFooterWidth.CornerDrag();
        drag.begin(275, 200, 280, 210, 32, 280);
        assertEquals(170, resolve(344, NO_HEIGHT_LIMIT, 1, 280, drag.width(-300, 0, 8)));
        assertEquals(344, resolve(344, NO_HEIGHT_LIMIT, 1, 280, drag.width(300, 0, 8)));
    }

    @Test
    public void pinchFollowsTheFingersFromTheWidthItStartedWith() {
        var pinch = new MiniplayerFooterWidth.Pinch();
        assertEquals(0, pinch.width(100));

        pinch.begin(100, 48, 280);
        assertEquals(420, pinch.width(150));
        assertEquals(140, pinch.width(50));
        assertEquals(280, pinch.width(100));

        // Fingers that start close together do not change the size until they are apart.
        pinch.begin(4, 48, 280);
        assertEquals(280, pinch.width(2));
        assertEquals(280, pinch.width(48));
        assertEquals(350, pinch.width(60));

        pinch.reset();
        assertEquals(0, pinch.width(150));
    }

    @Test
    public void convertsStartingWidthButKeepsGesturePixels() {
        assertEquals(700, resolve(1040, NO_HEIGHT_LIMIT, 2.5f, 280, 0));
        assertEquals(612, resolve(1040, NO_HEIGHT_LIMIT, 2.5f, 300, 612));
    }

    @Test
    public void enforcesMinimumForSettingsAndGestures() {
        assertEquals(425, resolve(1040, NO_HEIGHT_LIMIT, 2.5f, Integer.MIN_VALUE, 0));
        assertEquals(425, resolve(1040, NO_HEIGHT_LIMIT, 2.5f, 280, 1));
    }

    @Test
    public void fitsTheWindow() {
        assertEquals(344, resolve(344, NO_HEIGHT_LIMIT, 1, 800, 0));
        assertEquals(800, resolve(1184, NO_HEIGHT_LIMIT, 1, 800, 0));
        assertEquals(164, resolve(164, NO_HEIGHT_LIMIT, 1, 280, 0));
        assertEquals(0, resolve(-16, NO_HEIGHT_LIMIT, 1, 280, 0));
    }

    @Test
    public void isNotWiderThanTheVideoCanBe() {
        assertEquals(480, resolve(800, 270, 1, 700, 0));
        assertEquals(480, resolve(800, 270, 1, 280, 700));
        // There is always room for the controls, such as above the keyboard in landscape.
        assertEquals(170, resolve(800, 40, 1, 280, 0));
        assertEquals(170, resolve(800, 0, 1, 280, 0));
    }

    @Test
    public void reappliesRequestedWidthWhenWindowGrows() {
        assertEquals(224, resolve(224, NO_HEIGHT_LIMIT, 1, 280, 314));
        assertEquals(314, resolve(624, NO_HEIGHT_LIMIT, 1, 280, 314));
    }
}
