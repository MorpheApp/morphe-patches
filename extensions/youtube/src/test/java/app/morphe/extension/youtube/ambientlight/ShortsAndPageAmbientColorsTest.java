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

import app.morphe.extension.shared.ui.ColorMix;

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
    public void channelSamplingRegionsExcludeCustomForegroundTextAndPreserveMatchingBannerColor() {
        int w = 48, h = 25;
        int bg = 0xFF000F27;
        int customYellow = 0xFFFFC800;
        int[] glow = new int[w * h];
        Arrays.fill(glow, bg);

        // Banner (top rows 0..13): dark with a small vivid green logo; Avatar (0..9, 16..25): dark.
        // Title text beside avatar (12..48, 15..22): bright custom foreground yellow.
        int[] pixels = glow.clone();
        for (int y = 2; y < 11; y++) {
            for (int x = 2; x < 7; x++) pixels[y * w + x] = 0xFF3CB424; // green logo
        }
        for (int y = 15; y < 22; y++) {
            for (int x = 12; x < 46; x++) pixels[y * w + x] = customYellow; // yellow title & handle
        }

        int[] out = new int[2];
        // Without region masking, the bright yellow title overwhelms the small green banner logo.
        assertTrue(AmbientColorMath.pageColors(pixels, glow, w, h, true, true, out));
        assertTrue(((out[0] >>> 16) & 0xFF) > ((out[0] >>> 8) & 0xFF)); // yellow/warm dominates

        // With banner + avatar regions, the yellow title is outside the mask and green wins.
        int[] regions = {0, 0, w, 13, 0, 16, 9, 25};
        assertTrue(AmbientColorMath.pageColors(pixels, glow, w, h, true, true, 0, regions, out));
        int greenR = (out[0] >>> 16) & 0xFF;
        int greenG = (out[0] >>> 8) & 0xFF;
        int greenB = out[0] & 0xFF;
        assertTrue("Expected green primary, got #" + Integer.toHexString(out[0]), greenG > greenR && greenG > greenB);

        // If the banner itself happens to match the custom yellow foreground, masking still keeps yellow.
        int[] yellowBanner = glow.clone();
        for (int y = 2; y < 11; y++) {
            for (int x = 4; x < 44; x++) yellowBanner[y * w + x] = customYellow;
        }
        assertTrue(AmbientColorMath.pageColors(yellowBanner, glow, w, h, true, true, 0, regions, out));
        assertTrue(((out[0] >>> 16) & 0xFF) > 100 && ((out[0] >>> 8) & 0xFF) > 80 && (out[0] & 0xFF) < 40);
    }

    @Test
    public void fallbackChannelForegroundFilterIgnoresColoredUiTextAndAntialiasedEdges() {
        int w = 48, h = 25;
        int bg = 0xFF000F27;
        int customYellow = 0xFFFFC800;
        int[] glow = new int[w * h];
        Arrays.fill(glow, bg);

        int[] pixels = glow.clone();
        // Blue banner/avatar detail.
        for (int y = 2; y < 10; y++) {
            for (int x = 4; x < 16; x++) pixels[y * w + x] = 0xFF3C68A8;
        }
        // Solid custom yellow button + 50% anti-aliased yellow text over the dark navy background.
        int blendedYellow = ColorMix.mix(bg, customYellow, 0.5f);
        for (int y = 14; y < 18; y++) {
            for (int x = 10; x < 46; x++) pixels[y * w + x] = blendedYellow;
        }
        for (int y = 19; y < 24; y++) {
            for (int x = 4; x < 44; x++) pixels[y * w + x] = customYellow;
        }

        int[] out = new int[2];
        assertTrue(AmbientColorMath.pageColors(pixels, glow, w, h, true, true, customYellow, null, out));
        int r = (out[0] >>> 16) & 0xFF;
        int b = out[0] & 0xFF;
        assertTrue("Expected blue primary after filtering yellow UI, got #" + Integer.toHexString(out[0]), b > r);

        // Achromatic foreground (white) never disables sampling.
        int[] onlyYellow = glow.clone();
        for (int y = 19; y < 24; y++) {
            for (int x = 4; x < 44; x++) onlyYellow[y * w + x] = customYellow;
        }
        assertFalse(AmbientColorMath.pageColors(onlyYellow, glow, w, h, true, true, customYellow, null, out));
        assertTrue(AmbientColorMath.pageColors(onlyYellow, glow, w, h, true, true, 0xFFFFFFFF, null, out));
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

    @Test
    public void renderNextCardBlurFilterHidesMetadataBlurAndPreservesBannersAndThumbnails() {
        // 1. Full card background [0, 0, 1080, 934] at rowOffsetY = 0:
        //    - 16:9 thumbnail [0, 0, 1080, 607] is NOT a blur band.
        assertFalse(AmbientColorMath.isCardBlurImage(0, 0, 1080, 934, 0, 0, 1080, 607, 0));
        //    - Avatar glow / metadata blur [0, 607, 1080, 900] below thumbnail slot IS hidden.
        assertTrue(AmbientColorMath.isCardBlurImage(0, 0, 1080, 934, 0, 607, 1080, 900, 0));
        //    - Short blur strip right below thumbnail [0, 607, 1080, 720] IS hidden.
        assertTrue(AmbientColorMath.isCardBlurImage(0, 0, 1080, 934, 0, 607, 1080, 720, 0));

        // 2. Child metadata NodeView at rowOffsetY = 607 drawing local background [0, 0, 1080, 327]
        //    and local blur image [0, 0, 1080, 293] IS hidden.
        assertTrue(AmbientColorMath.isCardBlurImage(0, 0, 1080, 327, 0, 0, 1080, 293, 607));

        // 3. Channel banner [0, 0, 1080, 270] at top of channel header (rowOffsetY = 0 in list or -1 outside list)
        //    has height <= 0.3 * width, but has no thumbnail slot above it -> NEVER hidden.
        assertFalse(AmbientColorMath.isCardBlurImage(0, 0, 1080, 620, 0, 0, 1080, 270, 0));
        assertFalse(AmbientColorMath.isCardBlurImage(0, 0, 1080, 620, 0, 0, 1080, 270, -1));

        // 4. Small icons / avatars inside metadata [24, 640, 132, 748] -> NEVER hidden.
        assertFalse(AmbientColorMath.isCardBlurImage(0, 0, 1080, 934, 24, 640, 132, 748, 0));
    }

    @Test
    public void renderNextChannelBannerAndAvatarBoundsMatchHeaderGeometry() {
        assertTrue(AmbientColorMath.isChannelBanner(1080, 270, 1080));
        assertFalse(AmbientColorMath.isChannelBanner(540, 270, 1080)); // too narrow
        assertFalse(AmbientColorMath.isChannelBanner(1080, 607, 1080)); // 16:9 video thumbnail, not a banner

        // 72dp avatar at density 3.0 = 216px, within [44dp..140dp] = [132..420] and header Y band [200..750].
        assertTrue(AmbientColorMath.isChannelAvatar(216, 216, 290, 200, 750, 132, 420));
        assertFalse(AmbientColorMath.isChannelAvatar(216, 120, 290, 200, 750, 132, 420)); // non-square
        assertFalse(AmbientColorMath.isChannelAvatar(72, 72, 290, 200, 750, 132, 420)); // small comment/card avatar
        assertFalse(AmbientColorMath.isChannelAvatar(216, 216, 800, 200, 750, 132, 420)); // below header band
    }
}
