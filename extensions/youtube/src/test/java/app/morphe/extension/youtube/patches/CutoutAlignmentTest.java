/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7165
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.graphics.Rect;
import android.view.Surface;

import org.junit.Test;

import java.util.List;

public class CutoutAlignmentTest {
    @Test
    public void onlyNativeFold8UltraLandscapeUsesMeasuredBounds() {
        assertTrue(CutoutAlignment.hasFoldCamera("samsung", "SM-F976B", 0, 2504, 2256, Surface.ROTATION_90));
        assertTrue(CutoutAlignment.hasFoldCamera("Samsung", "SM-F976U1", 0, 2504, 2256, Surface.ROTATION_270));
        assertFalse(CutoutAlignment.hasFoldCamera("samsung", "SM-F971U", 0, 2504, 2256, Surface.ROTATION_90));
        assertFalse(CutoutAlignment.hasFoldCamera("other", "SM-F976B", 0, 2504, 2256, Surface.ROTATION_90));
        assertFalse(CutoutAlignment.hasFoldCamera("samsung", "SM-F976B", 1, 2504, 2256, Surface.ROTATION_90));
        assertFalse(CutoutAlignment.hasFoldCamera("samsung", "SM-F976B", 0, 2520, 1080, Surface.ROTATION_90));
        assertFalse(CutoutAlignment.hasFoldCamera("samsung", "SM-F976B", 0, 2256, 2504, Surface.ROTATION_0));
    }

    @Test
    public void foldAddsMarginToActualOverlapInBothRotations() {
        assertEquals(185, CutoutAlignment.foldOffset(Surface.ROTATION_90, 0, 424, 2504, 1832, 424), 0);
        assertEquals(-185, CutoutAlignment.foldOffset(Surface.ROTATION_270, 0, 424, 2504, 1832, 424), 0);
        assertEquals(107, CutoutAlignment.foldOffset(Surface.ROTATION_90, 0, 502, 2504, 1754, 502), 0);
        assertEquals(-107, CutoutAlignment.foldOffset(Surface.ROTATION_270, 0, 502, 2504, 1754, 502), 0);
    }

    @Test
    public void foldLeavesClearPicturesCenteredEvenInsideMargin() {
        assertEquals(0, CutoutAlignment.foldOffset(Surface.ROTATION_90, 0, 591, 2504, 1665, 591), 0);
        assertEquals(0, CutoutAlignment.foldOffset(Surface.ROTATION_270, 0, 600, 2504, 1656, 600), 0);
        assertEquals(0, CutoutAlignment.foldOffset(Surface.ROTATION_90, 104, 424, 2400, 1832, 424), 0);
        assertEquals(0, CutoutAlignment.foldOffset(Surface.ROTATION_270, 104, 424, 2400, 1832, 424), 0);
    }

    @Test
    public void foldLimitsMarginAndNeverCrops() {
        assertEquals(170, CutoutAlignment.foldOffset(Surface.ROTATION_90, 0, 424, 2504, 1832, 170), 0);
        assertEquals(0, CutoutAlignment.foldOffset(Surface.ROTATION_90, 0, 424, 2504, 1832, 166), 0);
    }

    @Test
    public void fallbackFollowsTheFoldThroughAHalfTurn() {
        assertEquals(185, CutoutAlignment.fallback(185, Surface.ROTATION_90, 2504, 2256, 424, 1832, 424), 0);
        assertEquals(-185, CutoutAlignment.fallback(185, Surface.ROTATION_270, 2504, 2256, 424, 1832, 424), 0);
        assertEquals(185, CutoutAlignment.fallback(-185, Surface.ROTATION_270, 2504, 2256, 424, 1832, 424), 0);
    }

    @Test
    public void fallbackSupportsNaturalLandscapeAndClampsToAvailableSpace() {
        assertEquals(40, CutoutAlignment.fallback(185, Surface.ROTATION_0, 1200, 800, 63, 737, 40), 0);
        assertEquals(-40, CutoutAlignment.fallback(185, Surface.ROTATION_180, 1200, 800, 63, 737, 40), 0);
        assertEquals(40, CutoutAlignment.fallback(Integer.MIN_VALUE, Surface.ROTATION_180, 1200, 800, 63, 737, 40), 0);
    }

    @Test
    public void fallbackLeavesPortraitAndZeroOffsetCentered() {
        assertEquals(0, CutoutAlignment.fallback(185, Surface.ROTATION_0, 800, 1200, 375, 825, 100), 0);
        assertEquals(0, CutoutAlignment.fallback(0, Surface.ROTATION_90, 1200, 800, 63, 737, 100), 0);
        assertEquals(0, CutoutAlignment.fallback(185, Surface.ROTATION_90, 1200, 800, 63, 737, 0), 0);
    }

    @Test
    public void calibrationSubtractsExtraLetterboxingAndStopsAtCenter() {
        assertEquals(107, CutoutAlignment.fallback(185, Surface.ROTATION_90, 2504, 2256, 502, 1754, 502), 0);
        assertEquals(-107, CutoutAlignment.fallback(185, Surface.ROTATION_270, 2504, 2256, 502, 1754, 502), 0);
        assertEquals(3, CutoutAlignment.fallback(185, Surface.ROTATION_90, 2504, 2256, 606, 1650, 606), 0);
        assertEquals(0, CutoutAlignment.fallback(185, Surface.ROTATION_90, 2504, 2256, 627, 1629, 627), 0);
        assertEquals(0, CutoutAlignment.fallback(-185, Surface.ROTATION_90, 2504, 2256, 627, 1629, 627), 0);
    }

    @Test
    public void calibrationUsesTheCameraSideAndAvailableRoom() {
        assertEquals(-109, CutoutAlignment.fallback(-185, Surface.ROTATION_90, 2504, 2256, 502, 1756, 500), 0);
        assertEquals(209, CutoutAlignment.fallback(185, Surface.ROTATION_90, 2504, 2256, 400, 1856, 400), 0);
        assertEquals(100, CutoutAlignment.fallback(185, Surface.ROTATION_90, 2504, 2256, 100, 2156, 100), 0);
        assertEquals(0, CutoutAlignment.fallback(0, Surface.ROTATION_90, 2504, 2256, 100, 2156, 100), 0);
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
