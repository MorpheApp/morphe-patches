/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4576
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.ambientlight;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;

public class AmbientLightMathTest {
    private static final int RED = 0xFFFF0000;
    private static final int BLUE = 0xFF0000FF;
    private static final int DARK_PAGE = 0xFF0F0F0F;
    private static final int LIGHT_PAGE = 0xFFFFFFFF;

    private static int[] filled(int color, int length) {
        int[] pixels = new int[length];
        Arrays.fill(pixels, color);
        return pixels;
    }

    @Test
    public void downsampleAveragesEveryPixelOfACell() {
        int[] source = {0xFF000000, 0xFF646464, 0xFF000000, 0xFF646464};
        int[] target = new int[1];
        AmbientLightMath.downsample(source, 2, new int[]{0, 0, 2, 2}, target, 1, 1);
        assertEquals(0xFF323232, target[0]);
    }

    @Test
    public void downsampleUsesOnlyTheRegion() {
        int[] source = {0xFF000000, RED, RED, 0xFF000000};
        int[] target = new int[1];
        AmbientLightMath.downsample(source, 4, new int[]{1, 0, 3, 1}, target, 1, 1);
        assertEquals(RED, target[0]);
    }

    @SuppressWarnings("SameParameterValue")
    private static int[] pictureWithBars(int width, int height, int barX, int barY) {
        int[] pixels = new int[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                boolean bar = x < barX || x >= width - barX || y < barY || y >= height - barY;
                pixels[y * width + x] = bar ? 0xFF000000 : RED;
            }
        }
        return pixels;
    }

    @Test
    public void findsBlackBarsOnBothSides() {
        assertArrayEquals(new int[]{10, 0, 86, 54},
                AmbientLightMath.pictureBounds(pictureWithBars(96, 54, 10, 0), 96, 54));
        assertArrayEquals(new int[]{0, 7, 96, 47},
                AmbientLightMath.pictureBounds(pictureWithBars(96, 54, 0, 7), 96, 54));
    }

    @Test
    public void fullPictureAndAllDarkFrames() {
        assertArrayEquals(new int[]{0, 0, 96, 54},
                AmbientLightMath.pictureBounds(filled(RED, 96 * 54), 96, 54));
        assertNull(AmbientLightMath.pictureBounds(filled(0xFF000000, 96 * 54), 96, 54));
    }

    @Test
    public void aBarWithSubtitlesLeavesBothBarsAlone() {
        int[] pixels = pictureWithBars(96, 54, 0, 7);
        // A subtitle in the bottom bar: enough bright pixels on every line of that bar.
        for (int y = 47; y < 54; y++) {
            for (int x = 20; x < 76; x++) pixels[y * 96 + x] = 0xFFFFFFFF;
        }
        //noinspection DataFlowIssue
        assertArrayEquals(new int[]{0, 0, 96, 54}, AmbientLightMath.withoutOneSidedBars(
                AmbientLightMath.pictureBounds(pixels, 96, 54), 96, 54));
    }

    @Test
    public void differenceIsThePerChannelMean() {
        assertEquals(0, AmbientLightMath.difference(filled(RED, 4), filled(RED, 4)));
        assertEquals(170, AmbientLightMath.difference(filled(RED, 4), filled(BLUE, 4)));
    }

    @Test
    public void blendWithoutKeepJumpsToTheTarget() {
        float[] current = {255f, 0f, 0f, 255f, 0f, 0f};
        int[] colors = new int[2];
        AmbientLightMath.blend(current, filled(BLUE, 2), 0f, colors);
        assertArrayEquals(filled(BLUE, 2), colors);
    }

    @Test
    public void aSlowBlendStillReachesTheTarget() {
        // In whole levels a step this small would be rounded away.
        float[] current = {100f, 100f, 100f};
        int[] target = {0xFF6E6E6E};
        int[] colors = new int[1];
        for (int i = 0; i < 400; i++) AmbientLightMath.blend(current, target, 0.98f, colors);
        assertEquals(target[0], colors[0]);
    }

    @Test
    public void theLightKeepsAThirdOfAChangeAfterItsSmoothingTime() {
        assertEquals(1f, AmbientLightMath.keptShare(0, 1f), 0.001f);
        assertEquals(0.368f, AmbientLightMath.keptShare(1_000, 1f), 0.001f);
        assertEquals(0.368f, AmbientLightMath.keptShare(500, 0.5f), 0.001f);
    }

    private static float[] linear(int... pixels) {
        float[] result = new float[pixels.length * 3];
        AmbientLightMath.toLinear(pixels, result);
        return result;
    }

    @Test
    public void lightNextToThePictureContinuesItsNearestEdge() {
        // Left half red, right half blue. The window is a picture with only a thin row below it.
        float[] near = linear(RED, BLUE, RED, BLUE);
        float[] far = linear(0xFF808080, 0xFF808080, 0xFF808080, 0xFF808080);
        float[] out = new float[6];
        AmbientLightMath.render(near, 2, 2, far, 2, 2, new int[]{0, -1000, 100, 100}, 100, 101, 0f, out, 2, 1);

        assertTrue(out[0] > out[3]);
        assertTrue(out[5] > out[2]);
    }

    @Test
    public void lightOnePictureHeightAwayIsOnlyTheSoftLight() {
        float[] near = linear(RED, RED, RED, RED);
        float[] far = linear(0xFF646464, 0xFF646464, 0xFF646464, 0xFF646464);
        float[] out = new float[3];
        AmbientLightMath.render(near, 2, 2, far, 2, 2, new int[]{0, 0, 100, 100}, 100, 400, 0f, out, 1, 1);

        float expected = (0x64 / 255f) * (0x64 / 255f);
        assertEquals(expected, out[0], 0.001f);
        assertEquals(expected, out[1], 0.001f);
        assertEquals(expected, out[2], 0.001f);
    }

    @Test
    public void withBlurTheSoftLightTakesOverCloserToThePicture() {
        // The last of four rows is three quarters of a picture height below the picture.
        float[] near = linear(RED, RED, RED, RED);
        float[] far = linear(0xFF646464, 0xFF646464, 0xFF646464, 0xFF646464);
        float[] plain = new float[12];
        float[] blurred = new float[12];
        AmbientLightMath.render(near, 2, 2, far, 2, 2, new int[]{0, 0, 100, 100}, 100, 200, 0f, plain, 1, 4);
        AmbientLightMath.render(near, 2, 2, far, 2, 2, new int[]{0, 0, 100, 100}, 100, 200, 1f, blurred, 1, 4);

        float soft = (0x64 / 255f) * (0x64 / 255f);
        assertTrue(plain[9] > soft * 1.5f);
        assertEquals(soft, blurred[9], 0.001f);
    }

    private static void soften(float[] light, int width, int height, float[] picture) {
        soften(light, width, height, picture, 0f);
    }

    private static void soften(float[] light, int width, int height, float[] picture, float blur) {
        AmbientLightMath.soften(light, new float[light.length], new float[light.length],
                width, height, picture, new float[]{0f, 0f, 0f}, blur);
    }

    @Test
    public void softenKeepsAFlatLightFlatAboveThePicturesBottomEdge() {
        float[] light = new float[3 * 4 * 8];
        Arrays.fill(light, 0.25f);
        soften(light, 4, 8, new float[]{0f, 0f, 4f, 8f});

        for (float value : light) assertEquals(0.25f, value, 0.001f);
    }

    @Test
    public void softenFallsOffTowardsThePageColorAtTheBottom() {
        float[] light = new float[3 * 4 * 8];
        Arrays.fill(light, 0.25f);
        soften(light, 4, 8, new float[]{0f, 0f, 4f, 0f});

        assertTrue(light[light.length - 1] < light[0] * 0.9f);
    }

    @Test
    public void lightKeepsTheShapesOfThePictureNextToIt() {
        // A hard edge between two colors, right below the picture and far below it.
        int width = 64;
        int height = 160;
        float[] light = new float[3 * width * height];
        for (int i = 0; i < width * height; i++) {
            light[i * 3] = i % width < width / 2 ? 1f : 0f;
        }
        soften(light, width, height, new float[]{0f, 0f, 64f, 10f});

        float nearContrast = light[(12 * width + 26) * 3] - light[(12 * width + 38) * 3];
        float farContrast = light[(150 * width + 26) * 3] - light[(150 * width + 38) * 3];
        assertTrue(nearContrast > farContrast * 1.5f);
    }

    @Test
    public void blurTakesTheShapesOutOfTheLightNextToThePicture() {
        int width = 64;
        int height = 160;
        float[] plain = new float[3 * width * height];
        for (int i = 0; i < width * height; i++) {
            plain[i * 3] = i % width < width / 2 ? 1f : 0f;
        }
        float[] blurred = plain.clone();
        soften(plain, width, height, new float[]{0f, 0f, 64f, 10f});
        soften(blurred, width, height, new float[]{0f, 0f, 64f, 10f}, 1f);

        // Close to the edge between the two colors, right below the picture.
        float plainContrast = plain[(12 * width + 30) * 3] - plain[(12 * width + 33) * 3];
        float blurredContrast = blurred[(12 * width + 30) * 3] - blurred[(12 * width + 33) * 3];
        assertTrue(plainContrast > blurredContrast * 1.5f);
    }

    @Test
    public void pageColorsBecomeTransparent() {
        assertEquals(0, AmbientLightMath.seeThroughColor(DARK_PAGE, DARK_PAGE, DARK_PAGE));
        assertEquals(0, AmbientLightMath.seeThroughColor(0xFF000000, DARK_PAGE, DARK_PAGE));
        assertEquals(0, AmbientLightMath.seeThroughColor(LIGHT_PAGE, LIGHT_PAGE, LIGHT_PAGE));
    }

    @Test
    public void raisedSurfacesBecomeATranslucentVeil() {
        int veil = AmbientLightMath.seeThroughColor(0xFF272727, DARK_PAGE, DARK_PAGE);
        assertEquals(0xFFFFFF, veil & 0xFFFFFF);
        assertTrue(veil >>> 24 > 0 && veil >>> 24 < 0xFF);
    }

    @Test
    public void surfacesLighterThanALightPageAreMostlyOpaque() {
        // The white feed cards on the gray the server sends for the light home feed.
        int card = AmbientLightMath.raisedOnLightPage(LIGHT_PAGE, 0xFFF2F2F2);
        assertEquals(0xFFFFFF, card & 0xFFFFFF);
        assertTrue(card >>> 24 > AmbientLightMath.seeThroughColor(0xFF272727, DARK_PAGE, DARK_PAGE) >>> 24
                && card >>> 24 < 0xFF);
        // The page itself, a page of the app color and a darker surface are not raised.
        assertEquals(0, AmbientLightMath.raisedOnLightPage(0xFFF2F2F2, 0xFFF2F2F2));
        assertEquals(0, AmbientLightMath.raisedOnLightPage(LIGHT_PAGE, LIGHT_PAGE));
        assertEquals(0, AmbientLightMath.raisedOnLightPage(0xFFE5E5E5, 0xFFF2F2F2));
        // Not on a dark page, and not a translucent surface.
        assertEquals(0, AmbientLightMath.raisedOnLightPage(0xFF272727, DARK_PAGE));
        assertEquals(0, AmbientLightMath.raisedOnLightPage(0x80FFFFFF, 0xFFF2F2F2));
    }

    @Test
    public void cardsOfTheColorOfALightPageLookLikeTheGrayCards() {
        assertEquals(AmbientLightMath.seeThroughColor(0xFFF2F2F2, LIGHT_PAGE, LIGHT_PAGE),
                AmbientLightMath.cardOnLightPage(LIGHT_PAGE, LIGHT_PAGE));
        // Not a surface of another color, a dark page or a translucent surface.
        assertEquals(0, AmbientLightMath.cardOnLightPage(0xFFE5E5E5, LIGHT_PAGE));
        assertEquals(0, AmbientLightMath.cardOnLightPage(DARK_PAGE, DARK_PAGE));
        assertEquals(0, AmbientLightMath.cardOnLightPage(0x80FFFFFF, LIGHT_PAGE));
    }

    @SuppressWarnings("SameParameterValue")
    private static float[] flatLight(int width, int height, float gammaBrightness) {
        float[] light = new float[3 * width * height];
        Arrays.fill(light, gammaBrightness * gammaBrightness);
        return light;
    }

    @Test
    public void darkLightNeedsNoCoverOnADarkPage() {
        assertEquals(0f, AmbientLightMath.readabilityCover(flatLight(10, 10, 0.3f), 10, 10, 0, 0, 0, 10, true), 0f);
    }

    @Test
    public void brightLightIsCoveredDownToAReadableBrightnessOnADarkPage() {
        float cover = AmbientLightMath.readabilityCover(flatLight(10, 10, 1f), 10, 10, 0, 0, 0, 10, true);
        assertEquals(0.4f, 1f - cover, 0.02f);
    }

    @Test
    public void aFewBrightSpotsDoNotCoverThePage() {
        float[] light = flatLight(10, 10, 0.3f);
        Arrays.fill(light, 0, 3 * 5, 1f);
        assertEquals(0f, AmbientLightMath.readabilityCover(light, 10, 10, 0, 0, 0, 10, true), 0f);
    }

    @Test
    public void darkLightIsCoveredOnALightPage() {
        float cover = AmbientLightMath.readabilityCover(flatLight(10, 10, 0.1f), 10, 10, 0, 0, 0, 10, false);
        assertTrue(cover > 0f);
        assertEquals(0f, AmbientLightMath.readabilityCover(flatLight(10, 10, 0.9f), 10, 10, 0, 0, 0, 10, false), 0f);
    }

    @Test
    public void aWeakerLightNeedsLessCover() {
        assertEquals(0.5f, AmbientLightMath.coverAtStrength(0.5f, 1f), 0f);
        // As much of the light is left as at full strength: 0.75 * (1 - 1/3) = 0.5.
        assertEquals(1f / 3f, AmbientLightMath.coverAtStrength(0.5f, 0.75f), 0.001f);
        assertEquals(0f, AmbientLightMath.coverAtStrength(0.5f, 0.5f), 0f);
        assertEquals(0f, AmbientLightMath.coverAtStrength(0.5f, 0.25f), 0f);
        assertEquals(0f, AmbientLightMath.coverAtStrength(0f, 0.75f), 0f);
    }

    @Test
    public void onlyTheRowsBelowThePictureCount() {
        float[] light = flatLight(10, 10, 0.3f);
        Arrays.fill(light, 0, 3 * 10 * 5, 1f);
        assertEquals(0f, AmbientLightMath.readabilityCover(light, 10, 10, 5, 5, 0, 10, true), 0f);
    }

    @Test
    public void thePageNextToThePlayerCountsToo() {
        // The player covers the upper left of the window, and a bright picture lights the column next to it.
        float[] light = flatLight(10, 10, 0.3f);
        for (int y = 0; y < 5; y++) Arrays.fill(light, 3 * (y * 10 + 6), 3 * (y * 10 + 10), 1f);
        assertTrue(AmbientLightMath.readabilityCover(light, 10, 10, 5, 0, 0, 6, true) > 0f);
        // A player as wide as the window has no page next to it.
        assertEquals(0f, AmbientLightMath.readabilityCover(light, 10, 10, 5, 0, 0, 10, true), 0f);
    }

    @Test
    public void halfFloatEncoding() {
        assertEquals((short) 0x3C00, AmbientLightMath.encodeHalf(1f));
        assertEquals((short) 0x3800, AmbientLightMath.encodeHalf(0.5f));
        assertEquals((short) 0, AmbientLightMath.encodeHalf(0f));
    }

    @Test
    public void encodingIsTheSquareRootAndReportsTheLargestChange() {
        float[] light = {0.25f, 4f, 0f};
        short[] halfFloats = new short[4];
        short[] presented = {AmbientLightMath.encodeHalf(0.5f), AmbientLightMath.encodeHalf(0.75f), 0, 0};
        float change = AmbientLightMath.encodeToHalfFloats(light, halfFloats, presented, 1, 1,
                new float[]{5f, 5f, 6f, 6f});

        assertEquals(AmbientLightMath.encodeHalf(0.5f), halfFloats[0]);
        assertEquals(AmbientLightMath.encodeHalf(1f), halfFloats[1]);
        assertEquals(0, halfFloats[2]);
        assertEquals(0.25f, change, 0.0001f);
    }

    @Test
    public void encodingTakesLightBelowZeroAsZero() {
        float[] light = {-0f, -0.0001f, -1f};
        short[] halfFloats = new short[4];
        AmbientLightMath.encodeToHalfFloats(light, halfFloats, new short[4], 1, 1, new float[]{5f, 5f, 6f, 6f});

        assertArrayEquals(new short[4], halfFloats);
    }

    @Test
    public void hiddenCellsDoNotCountAsAChange() {
        float[] light = new float[3 * 10 * 10];
        Arrays.fill(light, 1f);
        short[] presented = new short[10 * 10 * 4];
        Arrays.fill(presented, AmbientLightMath.encodeHalf(1f));
        // Only the middle cell is hidden behind this picture.
        presented[(5 * 10 + 5) * 4] = 0;
        float change = AmbientLightMath.encodeToHalfFloats(light, new short[presented.length], presented, 10, 10,
                new float[]{2f, 2f, 8f, 8f});

        assertEquals(0f, change, 0f);
    }

    @Test
    public void hiddenCellsAreEncodedToo() {
        float[] light = new float[3 * 10 * 10];
        Arrays.fill(light, 0.25f);
        short[] halfFloats = new short[10 * 10 * 4];
        AmbientLightMath.encodeToHalfFloats(light, halfFloats, new short[halfFloats.length], 10, 10,
                new float[]{2f, 2f, 8f, 8f});

        // The middle cell is behind the picture, and comes into view when the picture moves.
        assertEquals(AmbientLightMath.encodeHalf(0.5f), halfFloats[(5 * 10 + 5) * 4]);
    }

    /** A picture with dark and bright parts, where every channel is different. */
    private static int[] scene(int shift) {
        int[] pixels = new int[48 * 27];
        for (int i = 0; i < pixels.length; i++) {
            final int x = (i + shift) % 48;
            final int y = i / 48;
            pixels[i] = 0xFF000000 | (x * 5) << 16 | (y * 8) << 8 | (x * 2 + y * 3);
        }
        return pixels;
    }

    /** The BT.709 curve of a level converted to the sRGB curve, as a device does it. */
    private static int converted(int level) {
        final double value = level / 255.0;
        final double light = value < 0.081 ? value / 4.5 : Math.pow((value + 0.099) / 1.099, 1 / 0.45);
        return (int) Math.round(255 * (light <= 0.0031308 ? 12.92 * light : 1.055 * Math.pow(light, 1 / 2.4) - 0.055));
    }

    private static int[] converted(int[] pixels) {
        int[] result = new int[pixels.length];
        for (int i = 0; i < pixels.length; i++) {
            result[i] = 0xFF000000 | converted((pixels[i] >> 16) & 0xFF) << 16
                    | converted((pixels[i] >> 8) & 0xFF) << 8 | converted(pixels[i] & 0xFF);
        }
        return result;
    }

    private static int[] scaled(int[] pixels, int numerator, int denominator, int offset) {
        int[] result = new int[pixels.length];
        for (int i = 0; i < pixels.length; i++) {
            int color = 0xFF000000;
            for (int shift = 16; shift >= 0; shift -= 8) {
                final int value = ((pixels[i] >> shift) & 0xFF) * numerator / denominator + offset;
                color |= Math.max(0, Math.min(255, value)) << shift;
            }
            result[i] = color;
        }
        return result;
    }

    @Test
    public void convertedCaptureIsFound() {
        assertTrue(AmbientLightMath.isConverted(scene(0), converted(scene(0))));
        // Also when something moved between the two captures.
        assertTrue(AmbientLightMath.isConverted(scene(0), converted(scene(3))));
    }

    @Test
    public void conversionIsTakenOutAgain() {
        int[] picture = converted(scene(0));
        AmbientLightMath.undoConversion(picture);
        assertTrue(AmbientLightMath.difference(scene(0), picture) <= 1);
    }

    @Test
    public void realChangesAreNotAConversion() {
        assertFalse(AmbientLightMath.isConverted(scene(0), scene(0)));
        assertFalse(AmbientLightMath.isConverted(scene(0), scene(3)));
        // The converted capture is the reference: the next capture is as it should be.
        assertFalse(AmbientLightMath.isConverted(converted(scene(0)), scene(0)));
        // Another scene that happens to be a little brighter.
        assertFalse(AmbientLightMath.isConverted(filled(0xFF404040, 48 * 27), scene(0)));
        // A brighter exposure scales the picture, and leaves black as it is.
        assertFalse(AmbientLightMath.isConverted(scene(0), scaled(scene(0), 23, 20, 0)));
        // A strong fade to white raises black much more than the conversion does.
        assertFalse(AmbientLightMath.isConverted(scene(0), scaled(scene(0), 17, 20, 38)));
        // Every level raised by the same amount, which moves the bright parts too far.
        assertFalse(AmbientLightMath.isConverted(scene(0), scaled(scene(0), 1, 1, 30)));
    }

    @Test
    public void blackPictureIsFound() {
        assertTrue(AmbientLightMath.isBlack(filled(0xFF000000, 48 * 27)));
        assertTrue(AmbientLightMath.isBlack(filled(0xFF101010, 48 * 27)));
        assertFalse(AmbientLightMath.isBlack(filled(0xFF202020, 48 * 27)));
        assertFalse(AmbientLightMath.isBlack(scene(0)));
    }

    @Test
    public void colorsOfAThemePageBecomeTransparent() {
        final int darkBlue = 0xFF001029;
        final int lightBlue = 0xFFD1E0FF;
        // The theme color, and the page colors of the app that the theme replaces later.
        assertEquals(0, AmbientLightMath.seeThroughColor(darkBlue, darkBlue, DARK_PAGE));
        assertEquals(0, AmbientLightMath.seeThroughColor(DARK_PAGE, darkBlue, DARK_PAGE));
        assertEquals(0, AmbientLightMath.seeThroughColor(0xFF000000, darkBlue, DARK_PAGE));
        assertEquals(0, AmbientLightMath.seeThroughColor(lightBlue, lightBlue, LIGHT_PAGE));
        assertEquals(0, AmbientLightMath.seeThroughColor(LIGHT_PAGE, lightBlue, LIGHT_PAGE));
        // A lighter blue is a raised surface of the theme.
        int veil = AmbientLightMath.seeThroughColor(0xFF081838, darkBlue, DARK_PAGE);
        assertEquals(0xFFFFFF, veil & 0xFFFFFF);
        assertTrue(veil >>> 24 > 0 && veil >>> 24 < 0xFF);
        assertEquals(RED, AmbientLightMath.seeThroughColor(RED, darkBlue, DARK_PAGE));
        assertEquals(0xFF290000, AmbientLightMath.seeThroughColor(0xFF290000, darkBlue, DARK_PAGE));
        // A bright color of the dark theme still has the dark page colors of the app under it.
        final int brightBlue = 0xFFA0C0FF;
        assertEquals(0, AmbientLightMath.seeThroughColor(brightBlue, brightBlue, DARK_PAGE));
        assertEquals(0, AmbientLightMath.seeThroughColor(DARK_PAGE, brightBlue, DARK_PAGE));
        // A black theme judges the colors of the app as the page of the app does.
        assertEquals(0, AmbientLightMath.seeThroughColor(DARK_PAGE, 0xFF000000, DARK_PAGE));
        assertEquals(AmbientLightMath.seeThroughColor(0xFF272727, DARK_PAGE, DARK_PAGE),
                AmbientLightMath.seeThroughColor(0xFF272727, 0xFF000000, DARK_PAGE));
    }

    @Test
    public void otherColorsAreKept() {
        assertEquals(RED, AmbientLightMath.seeThroughColor(RED, DARK_PAGE, DARK_PAGE));
        assertEquals(LIGHT_PAGE, AmbientLightMath.seeThroughColor(LIGHT_PAGE, DARK_PAGE, DARK_PAGE));
        assertEquals(0x80000000, AmbientLightMath.seeThroughColor(0x80000000, DARK_PAGE, DARK_PAGE));
    }

    @Test
    public void singleColorToLinearMatchesArrayOverload() {
        float[] fromArray = new float[3];
        float[] fromSingle = new float[3];
        AmbientLightMath.toLinear(new int[]{0xFF3A7BC8}, fromArray);
        AmbientLightMath.toLinear(0xFF3A7BC8, fromSingle);
        assertArrayEquals(fromArray, fromSingle, 0f);
    }

    @Test
    public void fastTwoByTwoDownsampleMatchesGeneralPath() {
        int[] src = new int[8 * 4];
        for (int i = 0; i < src.length; i++) {
            src[i] = 0xFF000000 | ((i * 7) & 0xFF) << 16 | ((i * 13) & 0xFF) << 8 | ((i * 19) & 0xFF);
        }
        int[] fast = new int[4 * 2];
        AmbientLightMath.downsample(src, 8, new int[]{0, 0, 8, 4}, fast, 4, 2);
        // Check cell (0,0) = average of (0,0), (1,0), (0,1), (1,1).
        int r = (((src[0] >> 16) & 0xFF) + ((src[1] >> 16) & 0xFF) + ((src[8] >> 16) & 0xFF) + ((src[9] >> 16) & 0xFF)) / 4;
        int g = (((src[0] >> 8) & 0xFF) + ((src[1] >> 8) & 0xFF) + ((src[8] >> 8) & 0xFF) + ((src[9] >> 8) & 0xFF)) / 4;
        int b = ((src[0] & 0xFF) + (src[1] & 0xFF) + (src[8] & 0xFF) + (src[9] & 0xFF)) / 4;
        assertEquals(0xFF000000 | r << 16 | g << 8 | b, fast[0]);
    }

    @Test
    public void softenCompressesBrightHighlightsOnDarkPageOnly() {
        // Pure white on dark page is smoothly rolled off below 0.70 linear.
        float[] darkWhite = new float[3 * 4 * 8];
        Arrays.fill(darkWhite, 1f);
        soften(darkWhite, 4, 8, new float[]{0f, 0f, 4f, 8f});
        float expectedWhite = 0.35f + 0.35f * 0.65f / (0.65f + 0.35f);
        assertEquals(expectedWhite, darkWhite[0], 0.002f);
        assertEquals(darkWhite[0], darkWhite[1], 0.0001f);
        assertEquals(darkWhite[0], darkWhite[2], 0.0001f);

        // Pure white on light page is untouched.
        float[] lightWhite = new float[3 * 4 * 8];
        Arrays.fill(lightWhite, 1f);
        AmbientLightMath.soften(lightWhite, new float[lightWhite.length], new float[lightWhite.length],
                4, 8, new float[]{0f, 0f, 4f, 8f}, new float[]{1f, 1f, 1f}, 0f);
        assertEquals(1f, lightWhite[0], 0.001f);

        // Saturated mid-dark colors below the knee (luma <= 0.35) are untouched on dark page.
        float[] neonCyan = new float[3 * 4 * 8];
        for (int i = 0; i < neonCyan.length; i += 3) {
            neonCyan[i] = 0.05f;
            neonCyan[i + 1] = 0.30f;
            neonCyan[i + 2] = 0.50f;
        }
        soften(neonCyan, 4, 8, new float[]{0f, 0f, 4f, 8f});
        float gray = 0.2126f * 0.05f + 0.7152f * 0.30f + 0.0722f * 0.50f;
        assertEquals(gray + (0.30f - gray) * 1.25f, neonCyan[1], 0.002f);
        assertEquals(gray + (0.50f - gray) * 1.25f, neonCyan[2], 0.002f);
    }

    @Test
    public void softenHighlightCompressionPreservesHue() {
        float[] brightWarm = new float[3 * 4 * 8];
        for (int i = 0; i < brightWarm.length; i += 3) {
            brightWarm[i] = 1.0f;
            brightWarm[i + 1] = 0.8f;
            brightWarm[i + 2] = 0.5f;
        }
        soften(brightWarm, 4, 8, new float[]{0f, 0f, 4f, 8f});
        float gray = 0.2126f * 1.0f + 0.7152f * 0.8f + 0.0722f * 0.5f;
        float satR = gray + (1.0f - gray) * 1.25f;
        float satG = gray + (0.8f - gray) * 1.25f;
        float satB = gray + (0.5f - gray) * 1.25f;
        // Uniform scaling keeps exact R:G and G:B ratios.
        assertEquals(satR / satG, brightWarm[0] / brightWarm[1], 0.002f);
        assertEquals(satG / satB, brightWarm[1] / brightWarm[2], 0.002f);
        assertTrue(brightWarm[0] < satR);
    }
}
