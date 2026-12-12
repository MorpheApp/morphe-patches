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
import app.morphe.extension.youtube.patches.captions.CaptionViewportPolicy.CompactFit;

public class CaptionViewportPolicyTest {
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
    public void sharedWidthReusesOnlyExistingPairSpaceWithinOneExpansion() {
        assertEquals(48, CaptionViewportPolicy.sharedSingleLineWidth(40, 2, 48));
        assertEquals(50, CaptionViewportPolicy.sharedSingleLineWidth(40, 2, 80));
        assertEquals(40, CaptionViewportPolicy.sharedSingleLineWidth(40, 2, 40));
        assertEquals(40, CaptionViewportPolicy.sharedSingleLineWidth(40, 1, 80));
        assertEquals(40, CaptionViewportPolicy.sharedSingleLineWidth(40, 3, 80));
    }

    @Test
    public void compactPlayerKeepsFittingTextAtItsNativeSize() {
        var area = new Bounds(0, 12, 260, 128);
        assertEquals(new CompactFit(1, 0, 0),
                CaptionViewportPolicy.compactFit(new Bounds(48, 97, 212, 124), area));
        assertEquals(new CompactFit(1, 0, 0),
                CaptionViewportPolicy.compactFit(new Bounds(18, 43, 241, 125), area));
    }

    @Test
    public void compactPlayerScalesTheWholeOverflowingGroupAndKeepsItsBottomAnchor() {
        var group = new Bounds(40, -30, 220, 130);
        var small = new Bounds(0, 20, 260, 120);
        var fit = CaptionViewportPolicy.compactFit(group, small);
        assertEquals(0.625f, fit.scale(), 0f);
        assertEquals(20f, fit.y(group.top()), .001f);
        assertEquals(120f, fit.y(group.bottom()), .001f);
        assertEquals(130f, fit.x(130), .001f);
        assertEquals(25f, fit.y(70) - fit.y(30), .001f);
        assertEquals(new CompactFit(1, 0, 0),
                CaptionViewportPolicy.compactFit(group, new Bounds(0, -40, 300, 160)));
    }

    @Test
    public void compactPlayerRepositionsAnAlreadyFittingWindowWithoutShrinkingIt() {
        var fit = CaptionViewportPolicy.compactFit(new Bounds(-8, 72, 102, 104), new Bounds(0, 0, 130, 100));
        assertEquals(new CompactFit(1, 8, -4), fit);
        assertEquals(new CompactFit(1, 0, 0),
                CaptionViewportPolicy.compactFit(new Bounds(0, 0, 100, 30), new Bounds(0, 0, 0, 0)));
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
}
