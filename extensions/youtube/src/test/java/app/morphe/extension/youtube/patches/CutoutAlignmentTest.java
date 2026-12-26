/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7165
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static org.junit.Assert.assertEquals;

import android.graphics.Rect;
import android.view.Surface;

import org.junit.Test;

import java.util.List;

public class CutoutAlignmentTest {
    @Test
    public void fallbackFollowsTheFoldThroughAHalfTurn() {
        assertEquals(185, CutoutAlignment.fallback(185, Surface.ROTATION_90, 2504, 2256, 424), 0);
        assertEquals(-185, CutoutAlignment.fallback(185, Surface.ROTATION_270, 2504, 2256, 424), 0);
        assertEquals(185, CutoutAlignment.fallback(-185, Surface.ROTATION_270, 2504, 2256, 424), 0);
    }

    @Test
    public void fallbackSupportsNaturalLandscapeAndClampsToAvailableSpace() {
        assertEquals(40, CutoutAlignment.fallback(185, Surface.ROTATION_0, 1200, 800, 40), 0);
        assertEquals(-40, CutoutAlignment.fallback(185, Surface.ROTATION_180, 1200, 800, 40), 0);
        assertEquals(40, CutoutAlignment.fallback(Integer.MIN_VALUE, Surface.ROTATION_180, 1200, 800, 40), 0);
    }

    @Test
    public void fallbackLeavesPortraitAndZeroOffsetCentered() {
        assertEquals(0, CutoutAlignment.fallback(185, Surface.ROTATION_0, 800, 1200, 100), 0);
        assertEquals(0, CutoutAlignment.fallback(0, Surface.ROTATION_90, 1200, 800, 100), 0);
        assertEquals(0, CutoutAlignment.fallback(185, Surface.ROTATION_90, 1200, 800, 0), 0);
    }

    private static Rect cutout(int left, int top, int right, int bottom) {
        Rect rect = new Rect();
        rect.left = left;
        rect.top = top;
        rect.right = right;
        rect.bottom = bottom;
        return rect;
    }

    private static float offset(Rect... cutouts) {
        return CutoutAlignment.offset(0, 100, 1000, 700, 100, List.of(cutouts));
    }

    @Test
    public void halfTurnReversesOnlyTheOverlap() {
        assertEquals(24, offset(cutout(0, 80, 36, 124)), 0);
        assertEquals(-24, offset(cutout(964, 676, 1000, 720)), 0);
        assertEquals(0, offset(), 0);
    }

    @Test
    public void ignoresLetterboxAndPillarbox() {
        assertEquals(0, offset(cutout(480, 0, 520, 100)), 0);
        assertEquals(0, CutoutAlignment.offset(50, 100, 950, 700, 100,
                List.of(cutout(0, 95, 50, 120))), 0);
    }

    @Test
    public void staysCenteredWhenNeitherDirectionFits() {
        assertEquals(0, offset(cutout(0, 380, 40, 420)), 0);
        assertEquals(0, offset(cutout(0, 80, 40, 120), cutout(960, 710, 1000, 740)), 0);
    }

    @Test
    public void clearsAllCutoutsWithoutExceedingAvailableSpace() {
        assertEquals(100, offset(cutout(0, 150, 40, 200), cutout(470, 0, 530, 130)), 0);
        assertEquals(0, offset(cutout(0, 150, 40, 201)), 0);
    }
}
