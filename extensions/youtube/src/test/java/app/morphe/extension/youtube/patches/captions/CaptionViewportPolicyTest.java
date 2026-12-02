package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.*;

import org.junit.Test;

import app.morphe.extension.youtube.patches.captions.CaptionViewportPolicy.Bounds;
import app.morphe.extension.youtube.patches.captions.CaptionViewportPolicy.CompactFit;

public class CaptionViewportPolicyTest {
    private static final String A = "videoA00001", B = "videoB00002";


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
    public void verticalBoundsPreserveNativeSafeMarginsAndViewportPadding() {
        assertEquals(new CaptionViewportPolicy.VerticalBounds(20, 88),
                CaptionViewportPolicy.verticalBounds(100, 20, 4, 7, 81));
        assertEquals(new CaptionViewportPolicy.VerticalBounds(7, 76),
                CaptionViewportPolicy.verticalBounds(100, 3, 24, 7, 81));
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
    public void limitsTheWindowToTheVisibleVideoWidth() {
        assertEquals(1440, CaptionViewportPolicy.limitWindowWidth(1920, 1440, 42, 100));
        assertEquals(900, CaptionViewportPolicy.limitWindowWidth(900, 1440, 42, 100));
        assertEquals(1920, CaptionViewportPolicy.limitWindowWidth(1920, 0, 42, 100));
        assertEquals(100, CaptionViewportPolicy.limitWindowWidth(100, 10, 42, 100));
        assertEquals(12, CaptionViewportPolicy.limitWindowWidth(12, 1440, 12, 100));
        assertEquals(100, CaptionViewportPolicy.overlayWidth(90, 100, 12));
        assertEquals(102, CaptionViewportPolicy.overlayWidth(90, 120, 12));
    }

    @Test
    public void limitsTheTextWidthToTheWidthSetting() {
        assertEquals(185, CaptionViewportPolicy.limitWindowWidth(300, 0, 12, 60));
        assertEquals(874, CaptionViewportPolicy.limitWindowWidth(1080, 0, 48, 80));
        assertEquals(1160, CaptionViewportPolicy.limitWindowWidth(1920, 1440, 42, 80));
        assertEquals(13, CaptionViewportPolicy.limitWindowWidth(13, 0, 12, 50));
        assertEquals(12, CaptionViewportPolicy.limitWindowWidth(12, 0, 12, 50));
    }

    @Test
    public void positionsTheMeasuredGroupBetweenBothSafeEdges() {
        assertEquals(90f, CaptionViewportPolicy.positionOffset(0, 20, 90, 10, 180), 0f);
        assertEquals(40f, CaptionViewportPolicy.positionOffset(50, 20, 90, 10, 180), 0f);
        assertEquals(-10f, CaptionViewportPolicy.positionOffset(100, 20, 90, 10, 180), 0f);
        assertEquals(25f, CaptionViewportPolicy.positionOffset(50, 20, 120, 10, 180), 0f);
    }

    @Test
    public void keepsTheNativePositionIfNoSafePlacementExists() {
        assertEquals(0f, CaptionViewportPolicy.positionOffset(-1, 20, 90, 10, 180), 0f);
        assertEquals(0f, CaptionViewportPolicy.positionOffset(50, 20, 120, 10, 90), 0f);
        assertEquals(0f, CaptionViewportPolicy.positionOffset(50,
                Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 10, 100), 0f);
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
