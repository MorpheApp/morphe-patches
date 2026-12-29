/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7303
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import org.junit.Test;

import static app.morphe.extension.youtube.patches.MiniplayerFooterWidth.resolve;
import static org.junit.Assert.assertEquals;

public class MiniplayerFooterWidthTest {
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
    public void cornerDragsRespectPinchLimitsEvenPastZero() {
        var drag = new MiniplayerFooterWidth.CornerDrag();
        drag.begin(275, 200, 280, 210, 32, 280);
        assertEquals(170, resolve(360, 344, 1, 280, drag.width(-300, 0, 8)));
        assertEquals(344, resolve(360, 344, 1, 280, drag.width(300, 0, 8)));
    }

    @Test
    public void sliderSupportsExactEntryAndReset() {
        assertEquals(170, MiniplayerFooterWidth.sliderWidth("170"));
        assertEquals(281, MiniplayerFooterWidth.sliderWidth("281"));
        assertEquals(1000, MiniplayerFooterWidth.sliderWidth("1000"));
        assertEquals(280, MiniplayerFooterWidth.sliderWidth("280"));
    }

    @Test
    public void sliderHandlesInvalidOrLegacyValues() {
        assertEquals(170, MiniplayerFooterWidth.sliderWidth("0"));
        assertEquals(1000, MiniplayerFooterWidth.sliderWidth("4096"));
        assertEquals(280, MiniplayerFooterWidth.sliderWidth(""));
        assertEquals(280, MiniplayerFooterWidth.sliderWidth(null));
        assertEquals(280, MiniplayerFooterWidth.sliderWidth("9999999999999"));
    }

    @Test
    public void sliderSelectionSurvivesWindowLimits() {
        int selection = MiniplayerFooterWidth.sliderWidth("800");
        assertEquals(344, resolve(360, 344, 1f, selection, 0));
        assertEquals(800, resolve(1200, 1184, 1f, selection, 0));
    }

    @Test
    public void convertsStartingWidthButKeepsGesturePixels() {
        assertEquals(700, resolve(1080, 1040, 2.5f, 280, 0));
        assertEquals(612, resolve(1080, 1040, 2.5f, 300, 612));
        assertEquals(750, resolve(1080, 1040, 2.5f, 300, 0));
    }

    @Test
    public void enforcesMinimumForSettingsAndPinches() {
        assertEquals(425, resolve(1080, 1040, 2.5f, Integer.MIN_VALUE, 0));
        assertEquals(425, resolve(1080, 1040, 2.5f, 280, 1));
    }

    @Test
    public void roundsWindowLimitDownWithoutSubtractingMarginsTwice() {
        assertEquals(790, resolve(824, 792, 2f, Integer.MAX_VALUE, 0));
        assertEquals(790, resolve(824, 792, 2f, 280, 824));
        assertEquals(345, resolve(360, 360, 1f, 400, 0));
        assertEquals(344, resolve(360, 344, 1f, 400, 0));
    }

    @Test
    public void fitsNarrowOrUnmeasuredWindows() {
        assertEquals(170, resolve(180, 180, 1f, 280, 0));
        assertEquals(164, resolve(180, 164, 1f, 280, 0));
        assertEquals(0, resolve(0, -16, 1f, 280, 0));
    }

    @Test
    public void reappliesRequestedWidthWhenWindowGrows() {
        assertEquals(224, resolve(240, 224, 1f, 280, 0));
        assertEquals(280, resolve(640, 624, 1f, 280, 0));
        assertEquals(224, resolve(240, 224, 1f, 280, 314));
        assertEquals(314, resolve(640, 624, 1f, 280, 314));
    }
}
