/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4376
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;
import static org.junit.Assert.*;

import org.junit.Test;

import java.util.List;

public class NativeCaptionPlacementTest {
    @Test
    public void compactViewportOrdersBothLanguagesBeforeUniformFit() {
        var first = List.of(b(0, 0, 40, 30));
        var second = List.of(b(0, 0, 40, 30));
        var placement = NativeCaptionPlacement.fitCompact(first, second, 0, 32, 2);
        assertEquals(1f, placement.scale(), 0);
        assertEquals(placement.primaryOffsets()[0] + 32, placement.offsets()[0]);
        assertTrue(placement.primaryOffsets()[0] < 0);
    }

    @Test
    public void onlyGeneratedUnstyledFramesCanUseDefaultBlockPlacement() {
        var publisher = new StableCaptionBlocks.Frame(new StableCaptionBlocks.State(false), 0, 0);
        var nativeStyled = new StableCaptionBlocks.Frame(new StableCaptionBlocks.State(true), 0, 0, 0, true);
        assertFalse(publisher.usesDefaultBlockPlacement());
        assertFalse(nativeStyled.usesDefaultBlockPlacement());
    }

    private NativeCaptionPlacement.Bounds b(int x,int y,int w,int h) {return new NativeCaptionPlacement.Bounds(x,y,x+w,y+h);}
    @Test public void unrelatedWindowsKeepTheirAuthoredPosition() {
        assertArrayEquals(new int[]{0},NativeCaptionPlacement.fit(List.of(b(0,80,30,20)),List.of(b(50,80,30,20)),-1,-1,0,100,2).offsets());
    }
    @Test public void overlappingEffectLayersMoveTogetherBelowPrimary() {
        var p=NativeCaptionPlacement.fit(List.of(b(0,80,40,20)),List.of(b(0,80,40,20),b(0,80,40,20)),-1,-1,0,140,2);
        assertEquals(0,p.primaryOffsets()[0]);assertArrayEquals(new int[]{22,22},p.offsets());
    }
    @Test public void nearTopMovesBelowAndDoesNotAccumulateOffset() {
        var first=List.of(b(0,0,40,20));var second=List.of(b(0,0,40,20));
        assertArrayEquals(new int[]{22},NativeCaptionPlacement.fit(first,second,-1,-1,0,100,2).offsets());
        assertArrayEquals(new int[]{22},NativeCaptionPlacement.fit(first,second,-1,-1,0,100,2).offsets());
    }
    @Test public void onlyHorizontallyRelatedSecondaryGroupMoves() {
        var p=NativeCaptionPlacement.fit(List.of(b(0,80,40,20)),List.of(b(0,80,40,20),b(60,80,30,20)),-1,-1,0,140,2);
        assertArrayEquals(new int[]{22,0},p.offsets());
    }
    @Test public void transitiveEffectLayersStayTogether() {
        var p=NativeCaptionPlacement.fit(List.of(b(0,80,20,20)),List.of(b(0,80,20,20),b(0,70,20,20),b(0,60,20,20)),-1,-1,0,120,2);
        assertEquals(-22,p.primaryOffsets()[0]);assertArrayEquals(new int[]{20,20,20},p.offsets());
    }
    @Test public void alreadyOrderedWindowsKeepTheirAuthoredPositions() {
        var p=NativeCaptionPlacement.fit(List.of(b(0,10,40,20)),List.of(b(0,70,40,20)),-1,-1,0,100,2);
        assertEquals(0,p.primaryOffsets()[0]);assertArrayEquals(new int[]{0},p.offsets());
    }
    @Test public void cannotFitDoesNotMoveOutsideViewport() {
        var p=NativeCaptionPlacement.fit(List.of(b(0,0,40,30)),List.of(b(0,0,40,30)),-1,-1,0,30,2);
        assertEquals(0,p.primaryOffsets()[0]);assertArrayEquals(new int[]{0},p.offsets());
    }
    @Test public void smallViewportCompactsOnlySecondaryTranslation() {
        var p=NativeCaptionPlacement.fit(List.of(b(0,110,100,190)),List.of(b(0,80,100,220)),-1,0,0,300,5);
        assertEquals(.45f,p.scale(),.001f);assertTrue(p.primaryOffsets()[0]<0);assertTrue(p.offsets()[0]>0);
    }
    @Test public void smallViewportKeepsNativeSecondaryAndMovesPrimaryTranslation() {
        var p=NativeCaptionPlacement.fit(List.of(b(0,80,100,220)),List.of(b(0,110,100,190)),0,-1,0,300,5);
        assertEquals(.45f,p.scale(),.001f);assertTrue(p.primaryOffsets()[0]<0);assertArrayEquals(new int[]{0},p.offsets());
    }
    @Test public void authoredWindowsNeverShrinkAndLargerViewportNeedsNoCompaction() {
        var nativeOnly=NativeCaptionPlacement.fit(List.of(b(0,110,100,190)),List.of(b(0,80,100,220)),-1,-1,0,300,5);
        assertEquals(1f,nativeOnly.scale(),0);
        var expanded=NativeCaptionPlacement.fit(List.of(b(0,510,100,190)),List.of(b(0,480,100,220)),-1,0,0,700,5);
        assertEquals(1f,expanded.scale(),0);
    }
    @Test public void primaryStaysAboveSecondaryAtBottomOfViewport() {
        var p=NativeCaptionPlacement.fit(List.of(b(0,80,40,20)),List.of(b(0,80,40,20)),-1,-1,0,100,2);
        assertEquals(-22,p.primaryOffsets()[0]);assertArrayEquals(new int[]{0},p.offsets());
    }
    @Test public void alreadyReversedNativeWindowsArePutInLanguageOrder() {
        var p=NativeCaptionPlacement.fit(List.of(b(0,60,40,20)),List.of(b(0,10,40,20)),-1,-1,0,100,2);
        assertEquals(-2,p.primaryOffsets()[0]);assertArrayEquals(new int[]{70},p.offsets());
    }
    @Test public void secondaryTranslationCompactsBelowTheNativePrimary() {
        var p=NativeCaptionPlacement.fit(List.of(b(0,110,100,190)),List.of(b(0,80,100,220)),-1,0,0,300,5);
        assertTrue(110+p.primaryOffsets()[0]+190+5 <= 190-Math.round(220*p.scale())/2+p.offsets()[0]+1);
    }
    @Test public void unrelatedPrimaryNearTopDoesNotBlockTheBottomPair() {
        var p=NativeCaptionPlacement.fit(List.of(b(0,80,40,20),b(60,0,30,20)),List.of(b(0,80,40,20)),-1,-1,0,100,2);
        assertArrayEquals(new int[]{-22,0},p.primaryOffsets());assertArrayEquals(new int[]{0},p.offsets());
    }
    @Test public void separatePrimaryAboveThePairKeepsItsAuthoredPosition() {
        var p=NativeCaptionPlacement.fit(List.of(b(0,80,40,20),b(0,0,40,20)),List.of(b(0,80,40,20)),-1,-1,0,100,2);
        assertArrayEquals(new int[]{-22,0},p.primaryOffsets());assertArrayEquals(new int[]{0},p.offsets());
    }
    @Test public void movingPrimaryDoesNotOverlapAnotherPrimaryWindow() {
        var p=NativeCaptionPlacement.fit(List.of(b(0,80,40,20),b(0,50,40,20)),List.of(b(0,80,40,20)),-1,-1,0,100,2);
        assertTrue(70+p.primaryOffsets()[1] <= 80+p.primaryOffsets()[0]);
        assertTrue(100+p.primaryOffsets()[0]+2 <= 80+p.offsets()[0]);
    }
    @Test public void secondaryObstaclesDoNotForceAnUnnecessaryFallback() {
        var p=NativeCaptionPlacement.fit(List.of(b(0,80,40,20)),List.of(b(0,80,40,20),b(0,110,40,20)),-1,-1,0,140,2);
        assertTrue(100+p.primaryOffsets()[0]+2 <= 80+p.offsets()[0]);
        assertTrue(100+p.offsets()[0] <= 110+p.offsets()[1]);
        assertTrue(130+p.offsets()[1] <= 140);
    }

    @Test public void publisherPrimaryRemainsFixedAsSecondarySizeChanges() {
        var first = List.of(b(0, 80, 40, 20), b(0, 75, 40, 20));
        for (int height : new int[]{10, 20, 40, 60}) {
            var second = List.of(b(0, 100 - height, 40, height));
            var placed = NativeCaptionPlacement.fitProtected(first, second, -1, -1, 0, 100, 2, true);
            assertArrayEquals(new int[]{0, 0}, placed.primaryOffsets());
            assertTrue(second.get(0).bottom() + placed.offsets()[0] + 2 <= 75);
            assertEquals(1f, placed.scale(), 0f);
        }
    }

    @Test public void publisherSecondaryRemainsFixedAndOnlyTranslationMayShrink() {
        var first = List.of(b(0, 20, 40, 80));
        var second = List.of(b(0, 60, 40, 40));
        var placed = NativeCaptionPlacement.fitProtected(first, second, 0, -1, 0, 100, 2, false);
        assertArrayEquals(new int[]{0}, placed.offsets());
        assertTrue(placed.scale() < 1f);
        assertTrue(first.get(0).scaled(placed.scale()).bottom() + placed.primaryOffsets()[0] + 2 <= 60);
    }

    @Test public void impossibleMixedFitDoesNotDisplaceProtectedEffect() {
        var first = List.of(b(0, 0, 40, 100));
        var second = List.of(b(0, 0, 40, 100));
        var placed = NativeCaptionPlacement.fitProtected(first, second, -1, -1, 0, 100, 2, true);
        assertArrayEquals(new int[]{0}, placed.primaryOffsets());
        assertArrayEquals(new int[]{0}, placed.offsets());
        assertEquals(1f, placed.scale(), 0f);
    }

    @Test
    public void reversingUsesActualWindowSizesAndKeepsOffsetsInLanguageOrder() {
        var first = List.of(b(0, 80, 40, 20));
        var second = List.of(b(0, 68, 40, 32));
        for (boolean compact : new boolean[]{false, true}) {
            var placement = NativeCaptionPlacement.fitLanguages(first, second, -1, -1,
                    0, 100, 6, compact, true);
            assertEquals(0, placement.primaryOffsets()[0]);
            assertEquals(-26, placement.offsets()[0]);
            assertEquals(1f, placement.scale(), 0f);
        }
    }
}
