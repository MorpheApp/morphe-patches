/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4816
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.niconicocomments;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class NiconicoCommentsOverlayViewTest {
    @Test
    public void pictureInPictureScalesWithTheWindow() {
        assertEquals(0.6f, NiconicoCommentsOverlayView.getPictureInPictureScale(648, 1080, 20), 0.001f);
        assertEquals(0.9f, NiconicoCommentsOverlayView.getPictureInPictureScale(972, 1080, 20), 0.001f);
        // An upright window can be longer than the player in portrait is wide.
        assertEquals(1f, NiconicoCommentsOverlayView.getPictureInPictureScale(1200, 1080, 20), 0);
    }

    @Test
    public void pictureInPictureKeepsSmallCommentsReadable() {
        // 20 sp comments are not drawn smaller than 10 sp.
        assertEquals(0.5f, NiconicoCommentsOverlayView.getPictureInPictureScale(324, 1080, 20), 0.001f);
        assertEquals(10f / 12, NiconicoCommentsOverlayView.getPictureInPictureScale(648, 1080, 12), 0.001f);
    }

    @Test
    public void parsesValidHexFontColorsAndFallsBackOnInvalid() {
        assertEquals(0xFFFFFFFF, NiconicoCommentsOverlayView.parseFontColor("#FFFFFF", 0));
        assertEquals(0xFF38BDF8, NiconicoCommentsOverlayView.parseFontColor("#38bdf8", 0));
        assertEquals(0xFF00FF00, NiconicoCommentsOverlayView.parseFontColor("00FF00", 0));
        // Alpha is stripped so opacity stays controlled by the opacity slider.
        assertEquals(0xFF123456, NiconicoCommentsOverlayView.parseFontColor("#00123456", 0));
        assertEquals(0, NiconicoCommentsOverlayView.parseFontColor("#FFF", 0));
        assertEquals(0, NiconicoCommentsOverlayView.parseFontColor("not-a-color", 0));
        assertEquals(0, NiconicoCommentsOverlayView.parseFontColor(null, 0));
    }

    @Test
    public void choosesContrastingStrokeColor() {
        assertEquals(0xFF000000, NiconicoCommentsOverlayView.strokeColorFor(0xFFFFFFFF));
        assertEquals(0xFF000000, NiconicoCommentsOverlayView.strokeColorFor(0xFFFFEE00));
        assertEquals(0xFF000000, NiconicoCommentsOverlayView.strokeColorFor(0xFF2BA640));
        assertEquals(0xFFFFFFFF, NiconicoCommentsOverlayView.strokeColorFor(0xFF000000));
        assertEquals(0xFFFFFFFF, NiconicoCommentsOverlayView.strokeColorFor(0xFF000040));
    }
}
