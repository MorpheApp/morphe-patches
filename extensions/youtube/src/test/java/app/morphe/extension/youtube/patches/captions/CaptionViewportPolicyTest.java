/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import app.morphe.extension.youtube.patches.captions.CaptionViewportPolicy.Bounds;

public class CaptionViewportPolicyTest {
    @Test
    public void ordinaryAppearanceUsesBlackBehindTheTextAndAClearWindow() {
        assertEquals(0xCC000000, CaptionBaseStyle.backgroundColor());
        assertEquals(0, CaptionBaseStyle.windowColor() >>> 24);
    }

    @Test
    public void ordinaryScaleFollowsTheCaptionPlaneAndPreservesCompactProportions() {
        assertEquals(13f, CaptionViewportPolicy.ordinaryFontPixels(240, 135, 13, 14), 0);
        assertEquals(13.5f, CaptionViewportPolicy.ordinaryFontPixels(384, 216, 13, 14), 0);
        assertEquals(14f, CaptionViewportPolicy.ordinaryFontPixels(252, 448, 13, 14), 0);
        assertEquals(14f, CaptionViewportPolicy.ordinaryFontPixels(400, 224, 13, 14), 0);
        float previous = 0;
        for (int height = 1; height <= 8192; height++) {
            float pixels = CaptionViewportPolicy.ordinaryFontPixels(16384, height, 13, 14);
            assertTrue(pixels >= previous && pixels <= 28);
            previous = pixels;
        }
        float tall = CaptionViewportPolicy.ordinaryFontPixels(504, 896, 13, 14);
        assertEquals(Math.sqrt(14 * 28), tall, .001);
        assertEquals(tall, CaptionViewportPolicy.ordinaryFontPixels(504, 1008, 13, 14), 0);
        assertEquals(13, CaptionViewportPolicy.ordinaryFontPixels(0, 0, 13, 14), 0);
    }

    @Test
    public void continuousPortraitSizingUsesTheActualPictureShape() {
        float square = CaptionViewportPolicy.ordinaryFontPixels(504, 504, 13, 14);
        assertEquals(21, square, .001);
        assertEquals(square, CaptionViewportPolicy.ordinaryFontPixels(504, 505, 13, 14), .005);
        // Halfway from square to 9:16, the divisor is 17.
        assertEquals(Math.sqrt(14 * 504 / 17d),
                CaptionViewportPolicy.ordinaryFontPixels(504, 700, 13, 14), .001);
    }

    @Test
    public void theBaseCeilingDoesNotCapAnExplicitSizeOrOverrideSavedLineOpacity() {
        float base = CaptionViewportPolicy.ordinaryFontPixels(1920, 1080, 13, 14);
        assertEquals(28, base, 0);
        assertEquals(base, CaptionViewportPolicy.scaleFontSize(base, 100), 0);
        assertEquals(42, CaptionViewportPolicy.scaleFontSize(base, 150), 0);
        assertEquals(0xB3000000, CaptionAppearanceStyle.resolveColor(CaptionBaseStyle.backgroundColor(), -1, 7));
    }

    private static final String A = "videoA00001", B = "videoB00002";

    @Test
    public void publisherWebCoordinatesAndWidthUseTheSameSafeArea() {
        int width = 1968;
        assertEquals(39, CaptionViewportPolicy.publisherWebInset(width));
        assertEquals(1889, CaptionViewportPolicy.publisherWebSafeSize(width));
        assertEquals(209, CaptionViewportPolicy.publisherWebInset(width)
                + CaptionViewportPolicy.publisherWebSafeSize(width) * 9 / 100);
        assertEquals(340, CaptionViewportPolicy.publisherWebWidth(width, 34, 9));
        assertEquals(310, CaptionViewportPolicy.publisherWebMeasureWidth(width, 34, 9, 324));
        assertEquals(585, CaptionViewportPolicy.publisherWebWidth(width, 17, 69));
        assertEquals(1303, CaptionViewportPolicy.publisherWebWidth(width, 20, 69));
        assertEquals(418, CaptionViewportPolicy.publisherCenteredWidthLimit(width, 9, 340, -1, -1));
        assertEquals(388, CaptionViewportPolicy.publisherCenteredWidthLimit(width, 9, 310, -1, -1));
        assertEquals(340, CaptionViewportPolicy.publisherCenteredWidthLimit(width, -1, 340, -1, -1));
    }

    @Test
    public void publisherWordRescueRespectsIndependentNativeReservations() {
        int cap = CaptionViewportPolicy.publisherWebMeasureWidth(1080, 34, 9, 164);
        assertEquals(156, cap);
        // 188px native word plus 16px window padding fits at the authored anchor.
        assertEquals(198, CaptionViewportPolicy.publisherCenteredWidthLimit(1080, 9, cap, -1, -1));
        assertEquals(208, CaptionViewportPolicy.publisherCenteredWidthLimit(1080, 9, cap, 10, 20));
        assertEquals(188, CaptionViewportPolicy.publisherCenteredWidthLimit(1080, 9, cap, 20, 10));
        assertEquals(214, CaptionViewportPolicy.publisherCenteredWidthLimit(1080, 91, cap, 20, 10));
        assertEquals(198, CaptionViewportPolicy.publisherCenteredWidthLimit(1080, 9, cap, 0, 0));
        assertEquals(228, CaptionViewportPolicy.publisherCenteredWidthLimit(1080, 9, 186, 0, 0));
    }

    @Test
    public void publisherBaseSizeUsesWebVideoAndPlayerBranches() {
        assertEquals(48f, CaptionViewportPolicy.publisherBaseFontPixels(1920, 1080, 2520, 1080, 1f), .001f);
        assertEquals(49.2f, CaptionViewportPolicy.publisherBaseFontPixels(1968, 1107, 1968, 2184, 1f), .001f);
        assertEquals(27.02222f, CaptionViewportPolicy.publisherBaseFontPixels(1080, 608, 1080, 608, 1f), .001f);
        assertEquals(72f, CaptionViewportPolicy.publisherBaseFontPixels(1920, 1080, 2520, 1080, 1.5f), .001f);
        assertEquals(36f, CaptionViewportPolicy.publisherBaseFontPixels(600, 1080, 1080, 1920, 1f), .001f);
        assertEquals(49.2f, CaptionViewportPolicy.publisherBaseFontPixels(1107, 1968, 1968, 2184, 1f), .001f);
    }

    @Test
    public void automaticSettingsRemainNeutralAtTheCustomizationLayer() {
        assertEquals(67.5f, CaptionViewportPolicy.scaleFontSize(67.5f, 100), 0f);
        assertEquals(0f, CaptionViewportPolicy.positionOffset(-1, 80, 120, 0, 200), 0f);
        assertTrue(CaptionViewportPolicy.automaticWidthEnabled(1, true, true));
    }

    @Test
    public void alternatePublisherAnchorUsesMeasuredWindowAndViewportWidth() {
        int left = CaptionViewportPolicy.publisherWindowLeft(960, 101, 1, 22, 72);
        int center = CaptionViewportPolicy.publisherWindowLeft(960, 101, 2, 54, 72);
        int right = CaptionViewportPolicy.publisherWindowLeft(960, 101, 4, 78, 72);
        assertEquals(251, left);
        assertEquals(462, center);
        assertEquals(607, right);
        for (int vertical : new int[]{8, 16, 32}) {
            assertEquals(left, CaptionViewportPolicy.publisherWindowLeft(960, 101, vertical | 1, 22, 72));
            assertEquals(center, CaptionViewportPolicy.publisherWindowLeft(960, 101, vertical | 2, 54, 72));
            assertEquals(right, CaptionViewportPolicy.publisherWindowLeft(960, 101, vertical | 4, 78, 72));
        }
        assertEquals(190, CaptionViewportPolicy.publisherWindowLeft(480, 101, 34, 50, 36));
        assertEquals(72, CaptionViewportPolicy.publisherWindowLeft(960, 101, 34, -1, 72));
        assertEquals(72, CaptionViewportPolicy.publisherWindowLeft(960, 101, 34, 101, 72));
        assertEquals(72, CaptionViewportPolicy.publisherWindowLeft(960, 101, 32, 50, 72));
    }

    @Test
    public void pairedWrapCanGrowIndependentlyAndReuseAlreadyOccupiedSpace() {
        // At 1920 px both the 1010 px source and 918 px translation can use one line.
        int reading = CaptionViewportPolicy.stableReadingWidth(1878, 1920, 891 + 891 / 2);
        assertEquals(1305, CaptionViewportPolicy.pairedLineLimit(891, 891, 0, reading));
        assertEquals(48, CaptionViewportPolicy.pairedLineLimit(40, 48, 0, 32));
        assertEquals(50, CaptionViewportPolicy.pairedLineLimit(40, 80, 0, 32));
        assertEquals(49, CaptionViewportPolicy.pairedLineLimit(40, 35, 33, 54));
        assertEquals(42, CaptionViewportPolicy.pairedLineLimit(40, 35, 28, 54));
        assertEquals(40, CaptionViewportPolicy.pairedLineLimit(40, 35, 12, 54));
        assertEquals(40, CaptionViewportPolicy.pairedLineLimit(40, 35, 0, 0));
    }

    @Test
    public void pairNeverWidensBeyondTheCapOrTheReadingAreaForNewSpace() {
        for (int cap = 1; cap <= 1440; cap += 13) {
            for (int own = 1; own <= cap; own += 17) {
                int area = CaptionViewportPolicy.stableReadingWidth(cap, cap + 20, own + own / 2);
                for (int peer = 1; peer <= cap; peer += 11) {
                    int limit = CaptionViewportPolicy.pairedLineLimit(own, peer, peer, area);
                    assertTrue(own <= limit && limit <= cap);
                    if (limit > Math.max(own, peer)) {
                        assertTrue(limit <= area);
                        assertTrue(limit <= peer * 1.5);
                    }
                }
            }
        }
    }

    @Test public void fullSizeCompactRowsKeepTheNativeAnchorUnlessTheyCanFit() {
        assertEquals(0, CaptionViewportPolicy.fitOffset(97, 124, 12, 128));
        assertEquals(-4, CaptionViewportPolicy.fitOffset(72, 104, 0, 100));
        assertEquals(8, CaptionViewportPolicy.fitOffset(-8, 102, 0, 130));
        assertEquals(0, CaptionViewportPolicy.fitOffset(-8, 172, 0, 130));
        assertFalse(CaptionViewportPolicy.fitsLanes(Integer.MAX_VALUE, 2, 1, Integer.MAX_VALUE));
    }

    @Test
    public void positionsTheMeasuredGroupBetweenBothSafeEdges() {
        assertEquals(90f, CaptionViewportPolicy.positionOffset(0, 20, 90, 10, 180), 0f);
        assertEquals(40f, CaptionViewportPolicy.positionOffset(50, 20, 90, 10, 180), 0f);
        assertEquals(-10f, CaptionViewportPolicy.positionOffset(100, 20, 90, 10, 180), 0f);
    }

    @Test
    public void accountsForNewLinesAndViewportResizing() {
        assertEquals(25f, CaptionViewportPolicy.positionOffset(50, 20, 120, 10, 180), 0f);
        assertEquals(10f, CaptionViewportPolicy.positionOffset(50, 20, 120, 15, 145), 0f);
        assertEquals(-5f, CaptionViewportPolicy.positionOffset(0, 20, 120, 15, 115), 0f);
    }

    @Test
    public void preservesNativePositionWhenDefaultOrNoSafePlacementExists() {
        assertEquals(0f, CaptionViewportPolicy.positionOffset(-1, 20, 90, 10, 180), 0f);
        assertEquals(0f, CaptionViewportPolicy.positionOffset(50, 20, 120, 10, 90), 0f);
        assertEquals(0f, CaptionViewportPolicy.positionOffset(50, 20, 90, 100, 100), 0f);
        assertEquals(0f, CaptionViewportPolicy.positionOffset(50,
                Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 10, 100), 0f);
    }

    @Test
    public void letterboxedPlayerPositionsSingleAndDualCaptionsAcrossTheNativeSafeArea() {
        var video = CaptionViewportPolicy.fit(2184, 1968, 16d / 9);
        var safe = CaptionViewportPolicy.verticalBounds(1968, 0, 0, 147, 1672);
        assertTrue(safe.top() < video.top());
        assertTrue(safe.bottom() > video.bottom());

        int safeTop = safe.top(), safeBottom = safe.bottom();
        assertEquals(147f, 1651 + CaptionViewportPolicy.positionOffset(100, 1651, 1735, safeTop, safeBottom), 0f);
        assertEquals(941f, 1651 + CaptionViewportPolicy.positionOffset(50, 1651, 1735, safeTop, safeBottom), 0f);
        assertEquals(1735f, 1651 + CaptionViewportPolicy.positionOffset(0, 1651, 1735, safeTop, safeBottom), 0f);
        assertEquals(0f, CaptionViewportPolicy.positionOffset(-1, 1651, 1735, safeTop, safeBottom), 0f);

        assertEquals(147f, 1555 + CaptionViewportPolicy.positionOffset(100, 1555, 1735, safeTop, safeBottom), 0f);
        assertEquals(893f, 1555 + CaptionViewportPolicy.positionOffset(50, 1555, 1735, safeTop, safeBottom), 0f);
        assertEquals(1639f, 1555 + CaptionViewportPolicy.positionOffset(0, 1555, 1735, safeTop, safeBottom), 0f);
    }

    @Test
    public void manualPositionUsesTheClippedPresenterIncludingLetterboxForBothGroupSizes() {
        var nativeSafe = CaptionViewportPolicy.verticalBounds(440, 0, 0, 20, 400);
        var fullscreen = nativeSafe.intersect(new CaptionViewportPolicy.Bounds(0, 28.5f, 800, 410.5f));
        var watch = nativeSafe.intersect(new CaptionViewportPolicy.Bounds(0, 60.5f, 800, 360.5f));
        assertEquals(new CaptionViewportPolicy.VerticalBounds(29, 410), fullscreen);
        assertEquals(new CaptionViewportPolicy.VerticalBounds(61, 360), watch);
        for (var safe : new CaptionViewportPolicy.VerticalBounds[]{fullscreen, watch}) {
            for (int height : new int[]{40, 86}) {
                assertEquals(safe.bottom() - height,
                        230 + CaptionViewportPolicy.positionOffset(0, 230, 230 + height, safe.top(), safe.bottom()), 0f);
                assertEquals((safe.top() + safe.bottom() - height) / 2f,
                        230 + CaptionViewportPolicy.positionOffset(50, 230, 230 + height, safe.top(), safe.bottom()), 0f);
                assertEquals(safe.top(),
                        230 + CaptionViewportPolicy.positionOffset(100, 230, 230 + height, safe.top(), safe.bottom()), 0f);
            }
        }
    }

    @Test
    public void verticalBoundsPreserveNativeSafeMarginsAndViewportPadding() {
        assertEquals(new CaptionViewportPolicy.VerticalBounds(20, 88),
                CaptionViewportPolicy.verticalBounds(100, 20, 4, 7, 81));
        assertEquals(new CaptionViewportPolicy.VerticalBounds(7, 76),
                CaptionViewportPolicy.verticalBounds(100, 3, 24, 7, 81));
    }

    @Test
    public void fullWidthPreservesNativeMeasurement() {
        assertEquals(1080, CaptionViewportPolicy.limitWindowWidth(1080, 0, 48, 100));
        assertEquals(1081, CaptionViewportPolicy.limitWindowWidth(1081, 0, 18, 100));
    }

    @Test
    public void scalesTextWidthAndPreservesNativePadding() {
        assertEquals(185, CaptionViewportPolicy.limitWindowWidth(300, 0, 12, 60));
        assertEquals(874, CaptionViewportPolicy.limitWindowWidth(1080, 0, 48, 80));
        assertEquals(868, CaptionViewportPolicy.limitWindowWidth(1080, 0, 18, 80));
        assertEquals(1930, CaptionViewportPolicy.limitWindowWidth(2400, 0, 48, 80));
        assertEquals(14, CaptionViewportPolicy.limitWindowWidth(15, 0, 12, 50));
        assertEquals(13, CaptionViewportPolicy.limitWindowWidth(13, 0, 12, 50));
        assertEquals(12, CaptionViewportPolicy.limitWindowWidth(12, 0, 12, 50));
        assertEquals(0, CaptionViewportPolicy.limitWindowWidth(0, 0, 12, 50));
    }

    @Test
    public void fitsPillarboxedAndLetterboxedVideosInsideThePlayer() {
        assertEquals(new CaptionViewportPolicy.Bounds(240, 0, 1680, 1080),
                CaptionViewportPolicy.fit(1920, 1080, 4 / 3d));
        assertEquals(new CaptionViewportPolicy.Bounds(0, 145, 1080, 755),
                CaptionViewportPolicy.fit(1080, 900, 108 / 61d));
        assertNull(CaptionViewportPolicy.fit(1920, 1080, 0));
    }

    @Test
    public void clipsTransformedContentToTheActivePane() {
        var pane = new CaptionViewportPolicy.Bounds(100, 20, 1300, 820);
        var zoom = new CaptionViewportPolicy.Bounds(-100, -60, 1500, 900);
        assertEquals(pane, zoom.intersect(pane));
        var otherPane = new CaptionViewportPolicy.Bounds(1350, 20, 1700, 820);
        assertNull(pane.intersect(otherPane));
        assertEquals(1199, new CaptionViewportPolicy.Bounds(100.25f, 20, 1300.75f, 820).pixelWidth());
    }

    @Test
    public void basesEveryPercentageOnVisibleContentAndKeepsNativePadding() {
        assertEquals(1440, CaptionViewportPolicy.limitWindowWidth(1920, 1440, 42, 100));
        assertEquals(951, CaptionViewportPolicy.limitWindowWidth(1920, 1440, 42, 65));
        assertEquals(900, CaptionViewportPolicy.limitWindowWidth(900, 1440, 42, 100));
        assertEquals(1920, CaptionViewportPolicy.limitWindowWidth(1920, 0, 42, 100));
        assertEquals(100, CaptionViewportPolicy.limitWindowWidth(100, 10, 42, 100));
        assertEquals(100, CaptionViewportPolicy.overlayWidth(90, 100, 12));
        assertEquals(102, CaptionViewportPolicy.overlayWidth(90, 120, 12));
    }

    @Test
    public void onlyAutomaticPlansCanBridgeAPixelOfRounding() {
        assertTrue(CaptionViewportPolicy.compatiblePlanWidth(1884, 869, 1885, 869));
        assertTrue(CaptionViewportPolicy.compatiblePlanWidth(1885, 869, 1884, 869));
        assertFalse(CaptionViewportPolicy.compatiblePlanWidth(1884, 869, 1886, 869));
        assertFalse(CaptionViewportPolicy.compatiblePlanWidth(1884, 869, 1884, 870));
        assertTrue(CaptionViewportPolicy.compatiblePlanWidth(869, 869, 869, 869));
        assertFalse(CaptionViewportPolicy.compatiblePlanWidth(870, 869, 869, 869));
        assertFalse(CaptionViewportPolicy.compatiblePlanWidth(869, 869, 870, 869));
    }

    @Test
    public void measuredWindowFitsBothVideoEdgesAfterCentering() {
        var video = new CaptionViewportPolicy.Bounds(245.5f, 0, 1685.5f, 1080);
        int width = CaptionViewportPolicy.limitWindowWidth(1920, video.pixelWidth(), 42, 100);
        int left = CaptionViewportPolicy.centeredWindowLeft(video, 240, width);
        assertEquals(1439, width);
        assertEquals(246, left);
        assertTrue(left >= video.left());
        assertTrue(left + width <= video.right());
    }

    @Test
    public void retainedVideoIdDoesNotRequestAnotherMeasurement() {
        CaptionViewportPolicy policy = new CaptionViewportPolicy();
        assertTrue(policy.select(A));
        assertFalse(policy.select(A));
        assertTrue(policy.select(B));
        assertTrue(policy.select(""));
        assertFalse(policy.select(""));
    }

    @Test
    public void convertsOldSafeAreaPercentagesToNativeWidth() {
        assertEquals(51, CaptionViewportPolicy.migrateSafeWidth(60));
        assertEquals(68, CaptionViewportPolicy.migrateSafeWidth(80));
        assertEquals(85, CaptionViewportPolicy.migrateSafeWidth(100));
    }

    @Test public void automaticProviderWidthAllowsAComfortableSingleWithoutFillingThePicture() {
        // Same net picture, different effective type. On a tight screen reclaim only half the reserve.
        assertEquals(1200, CaptionViewportPolicy.providerLineLimit(1880, 800));
        assertEquals(1440, CaptionViewportPolicy.providerLineLimit(1880, 1000));
        assertEquals(435, CaptionViewportPolicy.providerLineLimit(450, 420));
        assertEquals(1, CaptionViewportPolicy.providerLineLimit(1, 1));
        for (int cap = 1; cap <= 4096; cap++) {
            for (float glyph : new float[]{6, 12, 24, 48, 96}) {
                int preferred = CaptionViewportPolicy.preferredReadingWidth(cap, glyph);
                int limit = CaptionViewportPolicy.providerLineLimit(cap, preferred);
                assertTrue(limit >= preferred && limit <= cap);
                assertTrue(limit - preferred <= preferred / 2);
            }
        }
    }

    @Test public void scalesEverySliderStepRelativeToNativeFont() {
        for (int percent = 30; percent <= 150; percent += 5) {
            assertEquals(80f * percent / 100f,
                    CaptionViewportPolicy.scaleFontSize(80f, percent), .001f);
        }
        assertEquals(72f, CaptionViewportPolicy.scaleFontSize(80f, 90), .001f);
        assertEquals(80f, CaptionViewportPolicy.scaleFontSize(80f, 100), .001f);
    }

    @Test public void defaultScaleKeepsTheExactNativeFontSize() {
        assertEquals(17.3f, CaptionViewportPolicy.scaleFontSize(17.3f, 100), 0f);
    }

    @Test
    public void fitsRealContentHeightOnFoldFullscreen() {
        CaptionViewportPolicy p = new CaptionViewportPolicy();
        p.select(A);
        p.record(A, 1920, 1080);
        assertEquals(1229, p.height(2184, 1968, true, false));
        p.record(A, 1440, 1080);
        assertEquals(1638, p.height(2184, 1968, true, false));
        p.record(A, 1080, 1080);
        assertEquals(1968, p.height(2184, 1968, true, false));
        p.record(A, 1080, 1920);
        assertEquals(1968, p.height(2184, 1968, true, false));
    }

    @Test
    public void preservesOrdinaryPortraitInlineAndUnknownGeometry() {
        CaptionViewportPolicy p = new CaptionViewportPolicy();
        p.select(A);
        assertEquals(1968, p.height(2184, 1968, true, false));
        p.record(A, 1920, 1080);
        assertEquals(608, p.height(1080, 608, true, false));
        assertEquals(1080, p.height(2520, 1080, true, false));
        assertEquals(2184, p.height(1968, 2184, true, false));
        assertEquals(1968, p.height(2184, 1968, false, false));
        assertEquals(0, p.height(2184, 0, true, false));
    }

    @Test
    public void prefetchedFormatsNeverReplaceSelectedVideo() {
        CaptionViewportPolicy p = new CaptionViewportPolicy();
        p.select(A);
        p.record(A, 1920, 1080);
        p.record(B, 1440, 1080);
        assertEquals(1229, p.height(2184, 1968, true, false));
        p.select(B);
        assertEquals(1638, p.height(2184, 1968, true, false));
        p.select("unknown0001");
        assertEquals(1968, p.height(2184, 1968, true, false));
    }

    @Test
    public void onlyChangedSelectedGeometryRequestsRemeasure() {
        CaptionViewportPolicy p = new CaptionViewportPolicy();
        p.select(A);
        assertTrue(p.record(A, 1920, 1080));
        assertFalse(p.record(A, 1280, 720));
        assertFalse(p.record(A, 0, 1080));
        assertFalse(p.record(B, 1440, 1080));
        assertTrue(p.record(A, 2048, 1080));

        p.select(B);
        assertEquals(1638, p.height(2184, 1968, true, false));
        assertFalse(p.record(A, 1920, 1080));
        assertTrue(p.record(B, 1920, 1080));
    }

    @Test
    public void coldStartSupportsFormatsBeforeAndAfterSelection() {
        CaptionViewportPolicy p = new CaptionViewportPolicy();
        p.record(A, 1920, 1080);
        p.select(A);
        assertEquals(1229, p.height(2184, 1968, true, false));
        p.select(B);
        assertEquals(1968, p.height(2184, 1968, true, false));
        p.record(B, 1920, 1080);
        assertEquals(1229, p.height(2184, 1968, true, false));
    }

    @Test
    public void malformedMetadataDoesNotOverrideValidSnapshot() {
        CaptionViewportPolicy p = new CaptionViewportPolicy();
        p.select(A);
        p.record(A, 1920, 1080);
        p.record(A, 0, 1080);
        p.record(A, -1, 1080);
        p.record(A, 100000, 1);
        assertEquals(1229, p.height(2184, 1968, true, false));
        p.select(null);
        assertEquals(1968, p.height(2184, 1968, true, false));
    }

    @Test
    public void boundedPrefetchCacheRetainsSelectedSnapshot() {
        CaptionViewportPolicy p = new CaptionViewportPolicy();
        p.select(A);
        p.record(A, 1920, 1080);
        for (int i = 0; i < 100; i++) p.record(String.format("%011d", i), 1440, 1080);
        assertEquals(1229, p.height(2184, 1968, true, false));
        p.select(String.format("%011d", 68));
        assertEquals(1968, p.height(2184, 1968, true, false));
        p.select(String.format("%011d", 69));
        assertEquals(1638, p.height(2184, 1968, true, false));
        p.select(String.format("%011d", 99));
        assertEquals(1638, p.height(2184, 1968, true, false));
    }

    @Test
    public void landscapeTransitionFitsEveryAnimatedFrameWithoutThresholdJump() {
        CaptionViewportPolicy p = new CaptionViewportPolicy();
        p.select(A);
        p.record(A, 1920, 1080);
        // Physical Fold exit trace, in reverse for entry as well.
        int[][] frames = {
            {2184, 1968},
            {2089, 1807},
            {1974, 1613},
            {1849, 1403},
            {1810, 1336},
            {1722, 1187},
            {1599, 979},
            {1531, 864},
            {1528, 859}
        };
        for (int[] f : frames) {
            int expected = Math.min(f[1], Math.round(f[0] * 9f / 16f));
            assertEquals(
                    "animated frame " + f[0] + "x" + f[1],
                    expected,
                    p.height(f[0], f[1], true, true));
        }
        // Target orientation is landscape even if an intermediate viewport is portrait.
        assertEquals(1107, p.height(1968, 2184, true, true));
        assertEquals(2184, p.height(1968, 2184, true, false));
        assertEquals(1968, p.height(2184, 1968, false, true));
    }

    @Test
    public void transitionKeepsUnknownGeometryAndNonWideContentNative() {
        CaptionViewportPolicy p = new CaptionViewportPolicy();
        p.select(A);
        assertEquals(1968, p.height(2184, 1968, true, true));
        p.record(A, 1080, 1920);
        assertEquals(1968, p.height(2184, 1968, true, true));
        p.record(A, 1440, 1080);
        assertEquals(1638, p.height(2184, 1968, true, true));
    }

    @Test
    public void asymmetricArrivalKeepsEitherHeldRowAtItsSelectedPosition() {
        for (int position : new int[]{0, 25, 50, 72, 100}) {
            float pending = CaptionViewportPolicy.positionOffset(position, 0, 156, 0, 1080);
            float complete = CaptionViewportPolicy.positionOffset(position, 0, 280, 0, 1080);
            // 140 px first row, 109 px arriving row, 15 px gap, 16 px window padding.
            for (boolean upper : new boolean[]{true, false}) {
                float before = pending + CaptionViewportPolicy.reservationOffset(position, upper, 155, 0);
                float after = complete + CaptionViewportPolicy.reservationOffset(position, upper, 31, 0);
                assertEquals(before, after + (upper ? 0 : 124), .001f);

                // A smaller secondary can leave room above its text in the native window.
                float taller = CaptionViewportPolicy.positionOffset(position, 0, 222, 0, 1080);
                float anchored = taller + 66 + CaptionViewportPolicy.reservationOffset(position, upper, 155, 66);
                assertEquals(before, anchored, .001f);
            }
        }
    }
}
