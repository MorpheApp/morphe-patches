/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7165
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.view.Surface;

import org.junit.Test;

import java.util.List;

import app.morphe.extension.youtube.patches.CutoutAlignment.MeasuredCamera;
import app.morphe.extension.youtube.patches.captions.CaptionViewportPolicy;
import app.morphe.extension.youtube.patches.captions.CaptionViewportPolicy.Bounds;

public class CutoutAlignmentTest {
    private static final float WIDESCREEN = 16 / 9f;

    // Inner display of the Galaxy Z Fold8 Ultra in landscape.
    private static final int FOLD_WIDTH = 2504;
    private static final int FOLD_HEIGHT = 2256;
    private static final int FOLD_MARGIN = 18;

    private static float foldOffset(int rotation, double aspectRatio, float space) {
        MeasuredCamera camera = MeasuredCamera.find("SM-F976B");
        assertNotNull(camera);
        return CutoutAlignment.getOffset(CaptionViewportPolicy.fit(FOLD_WIDTH, FOLD_HEIGHT, aspectRatio),
                space, List.of(camera.getBounds(rotation)), FOLD_MARGIN);
    }

    private static float customOffset(int offset, int rotation, double aspectRatio, float space) {
        return CutoutAlignment.getCustomOffset(offset, rotation, FOLD_WIDTH, FOLD_HEIGHT,
                CaptionViewportPolicy.fit(FOLD_WIDTH, FOLD_HEIGHT, aspectRatio), space);
    }

    /**
     * Video from 100 to 700 in a window with 100 pixels of space above and below it.
     */
    private static float offset(Bounds... cutouts) {
        return CutoutAlignment.getOffset(new Bounds(50, 100, 950, 700), 100, List.of(cutouts), 0);
    }

    @Test
    public void measuredCameraIsOnlyUsedForTheWholeDisplay() {
        assertNull(MeasuredCamera.find("SM-F971U"));

        MeasuredCamera camera = MeasuredCamera.find("SM-F976U1");
        assertNotNull(camera);
        assertTrue(camera.isDisplaySize(FOLD_WIDTH, FOLD_HEIGHT));
        assertTrue(camera.isDisplaySize(FOLD_HEIGHT, FOLD_WIDTH));
        // Cover display and a window in split screen.
        assertFalse(camera.isDisplaySize(2520, 1080));
        assertFalse(camera.isDisplaySize(FOLD_WIDTH / 2, FOLD_HEIGHT));
    }

    @Test
    public void measuredCameraFollowsTheRotation() {
        MeasuredCamera camera = MeasuredCamera.find("SM-F976B");
        assertNotNull(camera);
        assertEquals(new Bounds(1665, 22, 1747, 104), camera.getBounds(Surface.ROTATION_0));
        assertEquals(new Bounds(22, 509, 104, 591), camera.getBounds(Surface.ROTATION_90));
        assertEquals(new Bounds(509, 2400, 591, 2482), camera.getBounds(Surface.ROTATION_180));
        assertEquals(new Bounds(2400, 1665, 2482, 1747), camera.getBounds(Surface.ROTATION_270));
    }

    @Test
    public void videoMovesAwayFromTheMeasuredCamera() {
        assertEquals(185, foldOffset(Surface.ROTATION_90, WIDESCREEN, 423), 0.5);
        assertEquals(-185, foldOffset(Surface.ROTATION_270, WIDESCREEN, 423), 0.5);
        assertEquals(107, foldOffset(Surface.ROTATION_90, 2, 502), 0);
        // The camera is above the video, but closer than the margin.
        assertEquals(0, foldOffset(Surface.ROTATION_90, 2.4, 606), 0);
        // The space limits only the margin.
        assertEquals(170, foldOffset(Surface.ROTATION_90, WIDESCREEN, 170), 0);
        assertEquals(0, foldOffset(Surface.ROTATION_90, WIDESCREEN, 166), 0);
    }

    @Test
    public void customOffsetFollowsTheRotation() {
        assertEquals(185, customOffset(185, Surface.ROTATION_90, WIDESCREEN, 423), 0.01);
        assertEquals(-185, customOffset(185, Surface.ROTATION_270, WIDESCREEN, 423), 0.01);
        assertEquals(-185, customOffset(-185, Surface.ROTATION_90, WIDESCREEN, 423), 0.01);
        assertEquals(185, customOffset(-185, Surface.ROTATION_270, WIDESCREEN, 423), 0.01);
        // Tablets where landscape is the natural orientation.
        assertEquals(185, customOffset(185, Surface.ROTATION_0, WIDESCREEN, 423), 0.01);
        assertEquals(-185, customOffset(185, Surface.ROTATION_180, WIDESCREEN, 423), 0.01);
    }

    @Test
    public void customOffsetIsForWidescreenVideosInLandscape() {
        // The bars of wider videos already clear a part or all of the offset.
        assertEquals(106.75, customOffset(185, Surface.ROTATION_90, 2, 502), 0.01);
        assertEquals(-106.75, customOffset(185, Surface.ROTATION_270, 2, 502), 0.01);
        assertEquals(0, customOffset(185, Surface.ROTATION_90, 2.5, 627), 0);
        // The smaller bars of a 16:10 video need a larger distance.
        assertEquals(263.25, customOffset(185, Surface.ROTATION_90, 1.6, 345), 0.01);

        assertEquals(100, customOffset(185, Surface.ROTATION_90, WIDESCREEN, 100), 0);
        assertEquals(-100, customOffset(Integer.MIN_VALUE, Surface.ROTATION_90, WIDESCREEN, 100), 0);

        assertEquals(0, CutoutAlignment.getCustomOffset(185, Surface.ROTATION_0, 1080, 1920,
                CaptionViewportPolicy.fit(1080, 1920, WIDESCREEN), 656), 0);
    }

    @Test
    public void videoMovesTheSmallestDistance() {
        assertEquals(24, offset(new Bounds(0, 80, 86, 124)), 0);
        assertEquals(-24, offset(new Bounds(914, 676, 1000, 720)), 0);
        assertEquals(100, offset(new Bounds(0, 150, 86, 200)), 0);
    }

    @Test
    public void videoStaysCenteredIfItIsClear() {
        assertEquals(0, offset(), 0);
        // Above and next to the video.
        assertEquals(0, offset(new Bounds(480, 0, 520, 100)), 0);
        assertEquals(0, offset(new Bounds(0, 95, 50, 120)), 0);
    }

    @Test
    public void videoStaysCenteredIfThereIsNotEnoughSpace() {
        assertEquals(0, offset(new Bounds(0, 150, 86, 201)), 0);
        assertEquals(0, offset(new Bounds(0, 380, 86, 420)), 0);
        assertEquals(0, offset(new Bounds(0, 0, 86, 800)), 0);
    }

    @Test
    public void videoMovesClearOfAllCutouts() {
        assertEquals(100, offset(new Bounds(0, 150, 86, 200), new Bounds(470, 0, 530, 130)), 0);
        // Moving down from the first cutout moves the video onto the second one, in either order.
        Bounds first = new Bounds(0, 80, 86, 120);
        Bounds second = new Bounds(914, 710, 1000, 740);
        assertEquals(0, offset(first, second), 0);
        assertEquals(0, offset(second, first), 0);
    }
}
