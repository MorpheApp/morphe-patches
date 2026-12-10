/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.ambientlight;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;

public class ShortsAndPageAmbientColorsTest {

    @Test
    public void shortsAllBlackLoadingFrameIsRejectedAndDoesNotCorruptBarHistory() {
        int[] black = new int[24 * 96];
        Arrays.fill(black, 0xFF040404);
        int[] history = {8, 8};
        int[] out = new int[4];

        assertFalse(AmbientColorMath.analyzeShortsFrame(black, 24, 96, history, out));
        assertEquals(8, history[0]);
        assertEquals(8, history[1]);
    }

    @Test
    public void shortsSymmetricBarsRequireTwoSteadyFramesAndRejectAsymmetricDarkContent() {
        int w = 24, h = 96;
        int[] frame = new int[w * h];
        for (int y = 0; y < h; y++) {
            int color = (y < 10 || y >= h - 10) ? 0xFF080808 : 0xFFE04020;
            Arrays.fill(frame, y * w, (y + 1) * w, color);
        }
        int[] history = {0, 0};
        int[] out = new int[4];

        // First capture sees 10px bars, but history was 0 -> unsteady, reports 0 bars while updating history.
        assertTrue(AmbientColorMath.analyzeShortsFrame(frame, w, h, history, out));
        assertEquals(0, out[0]);
        assertEquals(0, out[1]);
        assertEquals(10, history[0]);
        assertEquals(10, history[1]);

        // Second capture agrees within 1px -> reports 10px top and bottom bars.
        assertTrue(AmbientColorMath.analyzeShortsFrame(frame, w, h, history, out));
        assertEquals(10, out[0]);
        assertEquals(10, out[1]);

        // Asymmetric dark bottom (e.g. dark floor in a full-screen Short) is rejected as non-bar.
        int[] asymmetric = new int[w * h];
        for (int y = 0; y < h; y++) {
            int color = (y < 3 || y >= h - 20) ? 0xFF050505 : 0xFF30A0E0;
            Arrays.fill(asymmetric, y * w, (y + 1) * w, color);
        }
        assertTrue(AmbientColorMath.analyzeShortsFrame(asymmetric, w, h, history, out));
        assertEquals(0, out[0]);
        assertEquals(0, out[1]);
    }

    @Test
    public void shortsEdgeAndBarColorLeaveGrayVideosNeutralAndBoostVividColors() {
        int[] gray = new int[24 * 20];
        Arrays.fill(gray, 0xFF808080);
        int edgeGray = AmbientColorMath.shortsEdgeColor(gray, 24, 0, 20);
        assertEquals(0xFF808080, edgeGray);
        int barGray = AmbientColorMath.shortsBarColor(edgeGray);
        int r = (barGray >>> 16) & 0xFF;
        int g = (barGray >>> 8) & 0xFF;
        int b = barGray & 0xFF;
        assertEquals(r, g);
        assertEquals(g, b);

        // Vivid pixel counts far more than dull gray pixel in shortsEdgeColor.
        int[] mixed = {0xFF404040, 0xFFFF2000};
        int avg = AmbientColorMath.shortsEdgeColor(mixed, 2, 0, 1);
        assertTrue(((avg >>> 16) & 0xFF) > 190);
    }

    @Test
    public void shortsDeadbandSkipsSteadyCodecNoiseToStopContinuousFadeRedraws() {
        assertTrue(AmbientColorMath.shouldUpdateShortsColors(false, 0, 0, 0xFF203040, 0xFF102030));
        assertFalse(AmbientColorMath.shouldUpdateShortsColors(
                true, 0xFF203040, 0xFF102030, 0xFF213141, 0xFF102030));
        assertTrue(AmbientColorMath.shouldUpdateShortsColors(
                true, 0xFF203040, 0xFF102030, 0xFF253040, 0xFF102030));
    }

    @Test
    public void pageAnalyzeExtractsPrimaryAndAccentIgnoresExistingGlowAndRejectsGrayFeeds() {
        int w = 48, h = 100;
        int[] glow = new int[w * h];
        Arrays.fill(glow, 0xFF551515); // existing reddish glow background

        // 1. Frame containing ONLY the existing glow + dark gray UI -> rejected (no stale feedback loop).
        int[] onlyGlow = glow.clone();
        int[] out = new int[2];
        assertFalse(AmbientColorMath.pageColors(onlyGlow, glow, w, h, false, true, out));

        // 2. Feed with vivid cyan primary thumbnail on top and warm gold secondary thumbnail on right.
        int[] feed = glow.clone();
        for (int y = 8; y < 55; y++) {
            for (int x = 4; x < 30; x++) feed[y * w + x] = 0xFF10B8F0; // cyan
            for (int x = 30; x < 44; x++) feed[y * w + x] = 0xFFF0B018; // gold
        }
        assertTrue(AmbientColorMath.pageColors(feed, glow, w, h, false, true, out));
        int primary = out[0];
        int accent = out[1];
        assertNotEquals(primary, accent);
        // Primary should be cyan/blue-dominant; accent should be warm red/green-dominant.
        assertTrue((primary & 0xFF) > ((primary >>> 16) & 0xFF));
        assertTrue(((accent >>> 16) & 0xFF) > (accent & 0xFF));

        // 3. Small vivid avatar on a dark Channel page (<1% of screen, >=0.3%) succeeds for channel, fails for feed.
        int[] smallAvatar = new int[w * h];
        Arrays.fill(smallAvatar, 0xFF0F0F0F);
        int[] darkGlow = smallAvatar.clone();
        for (int y = 10; y < 17; y++) {
            for (int x = 10; x < 16; x++) smallAvatar[y * w + x] = 0xFF20E060;
        }
        assertFalse(AmbientColorMath.pageColors(smallAvatar, darkGlow, w, h, false, true, out));
        assertTrue(AmbientColorMath.pageColors(smallAvatar, darkGlow, w, h, true, true, out));
    }

    @Test
    public void pureBlackPageLithoColorIsNeverZero() {
        // Pure-black AMOLED theme (#FF000000) must preserve 1 LSB (0x00000001) when made transparent
        // so Litho's ColorDrawable does not ignore 0 and leave recycled feed/channel headers opaque.
        int transparentBlack = AmbientColorMath.seeThroughLithoColor(0xFF000000, 0);
        assertNotEquals(0, transparentBlack);
        assertEquals(0, transparentBlack >>> 24);
        assertEquals(0x00000001, transparentBlack);

        // Dark gray (#FF0F0F0F) and raised translucent veils stay transparent/translucent as expected.
        int transparentDark = AmbientColorMath.seeThroughLithoColor(0xFF0F0F0F, 0);
        assertEquals(0, transparentDark >>> 24);
        assertNotEquals(0, transparentDark);
        assertEquals(0x28FFFFFF, AmbientColorMath.seeThroughLithoColor(0xFF272727, 0x28FFFFFF));

        // On pure-black themes (#FF000000), YouTube's built-in dark page color (#FF0F0F0F) passed
        // to Litho before theme replacement must turn transparent (0), not a translucent white veil.
        assertEquals(0, AmbientLightMath.seeThroughColor(
                0xFF0F0F0F, 0xFF000000, AmbientLightMath.APP_DARK_PAGE_COLOR));
        assertEquals(0, AmbientLightMath.seeThroughColor(
                0xFF000000, 0xFF000000, AmbientLightMath.APP_DARK_PAGE_COLOR));
        int raisedOnPureBlack = AmbientLightMath.seeThroughColor(
                0xFF272727, 0xFF000000, AmbientLightMath.APP_DARK_PAGE_COLOR);
        assertTrue((raisedOnPureBlack >>> 24) > 0 && (raisedOnPureBlack >>> 24) < 0xFF);
    }
}
