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
    private static NativeCaptionPlacement.Placement fit(List<NativeCaptionPlacement.Bounds> primary,
            List<NativeCaptionPlacement.Bounds> companion, int top, int bottom, int gap) {
        return NativeCaptionPlacement.fitLanguages(primary, companion, top, bottom, gap, false, false, false);
    }

    @Test
    public void onlyGeneratedUnstyledFramesCanUseDefaultBlockPlacement() {
        var publisher = new StableCaptionBlocks.Frame(new StableCaptionBlocks.State(false), 0, 0);
        var nativeStyled = new StableCaptionBlocks.Frame(new StableCaptionBlocks.State(true), 0, 0, 0, true);
        assertFalse(publisher.usesDefaultBlockPlacement());
        assertFalse(nativeStyled.usesDefaultBlockPlacement());
    }

    private NativeCaptionPlacement.Bounds b(int x,int y,int w,int h) {return new NativeCaptionPlacement.Bounds(x,y,x+w,y+h);}
    @Test public void defaultDialogueHoldsItsLowerAnchorAcrossIndependentGaps() {
        var nativeWindow = b(211, 388, 478, 57);
        int alone = NativeCaptionPlacement.reserveBelow(0, 388, 39, 57 + 5);
        assertEquals(-62, alone);
        for (boolean below : new boolean[]{true, false}) {
            var pair = NativeCaptionPlacement.fitLanguages(List.of(nativeWindow), List.of(nativeWindow),
                    39, 467, 5, below, false, false);
            assertEquals(alone, (below ? pair.offsets() : pair.primaryOffsets())[0]);
            assertEquals(0, (below ? pair.primaryOffsets() : pair.offsets())[0]);
        }
        assertEquals(0, NativeCaptionPlacement.reserveBelow(0, 95, 39, 62));
        assertEquals(-4, NativeCaptionPlacement.reserveBelow(-4, 95, 39, 62));
    }

    @Test public void lateCompanionKeepsUpperRowStationaryWithinSafeBounds() {
        // The native window grows upwards from 950. Reserve one matching row plus a 12 px gap.
        int pending = 820 + NativeCaptionPlacement.fitReservation(0, b(0, 820, 500, 130), 0, 1080, -142);
        assertEquals(678, pending);
        assertEquals(pending, 734 + NativeCaptionPlacement.fitReservation(0, b(0, 734, 500, 216), 0, 1080, -56));
        assertEquals(pending, 622 + NativeCaptionPlacement.fitReservation(0, b(0, 622, 500, 328), 0, 1080, 56));
        assertEquals(12, NativeCaptionPlacement.fitReservation(0, b(0, 622, 500, 328), 0, 962, 56));
        assertEquals(-8, NativeCaptionPlacement.fitReservation(-8, b(0, 622, 500, 328), 0, 942, 56));
    }

    @Test public void unrelatedWindowsKeepTheirAuthoredPosition() {
        assertArrayEquals(new int[]{0},fit(List.of(b(0,80,30,20)),List.of(b(50,80,30,20)),0,100,2).offsets());
    }
    @Test public void overlappingEffectLayersMoveTogetherBelowPrimary() {
        var p=fit(List.of(b(0,80,40,20)),List.of(b(0,80,40,20),b(0,80,40,20)),0,140,2);
        assertEquals(0,p.primaryOffsets()[0]);assertArrayEquals(new int[]{22,22},p.offsets());
    }
    @Test public void nearTopMovesBelowAndDoesNotAccumulateOffset() {
        var first=List.of(b(0,0,40,20));var second=List.of(b(0,0,40,20));
        assertArrayEquals(new int[]{22},fit(first,second,0,100,2).offsets());
        assertArrayEquals(new int[]{22},fit(first,second,0,100,2).offsets());
    }
    @Test public void onlyHorizontallyRelatedSecondaryGroupMoves() {
        var p=fit(List.of(b(0,80,40,20)),List.of(b(0,80,40,20),b(60,80,30,20)),0,140,2);
        assertArrayEquals(new int[]{22,0},p.offsets());
    }
    @Test public void transitiveEffectLayersStayTogether() {
        var p=fit(List.of(b(0,80,20,20)),List.of(b(0,80,20,20),b(0,70,20,20),b(0,60,20,20)),0,120,2);
        assertEquals(-22,p.primaryOffsets()[0]);assertArrayEquals(new int[]{20,20,20},p.offsets());
    }
    @Test public void alreadyOrderedWindowsKeepTheirAuthoredPositions() {
        var p=fit(List.of(b(0,10,40,20)),List.of(b(0,70,40,20)),0,100,2);
        assertEquals(0,p.primaryOffsets()[0]);assertArrayEquals(new int[]{0},p.offsets());
    }
    @Test public void impossiblePairWithholdsCompanionInBothOrders() {
        var each = List.of(b(0, 0, 40, 30));
        for (boolean below : new boolean[]{true, false})
            assertNull(NativeCaptionPlacement.fitLanguages(each, each, 0, 32, 3, below, false, false));
        assertNotNull(fit(each, each, 0, 63, 3));
    }

    @Test public void primaryStaysAboveSecondaryAtBottomOfViewport() {
        var p=fit(List.of(b(0,80,40,20)),List.of(b(0,80,40,20)),0,100,2);
        assertEquals(-22,p.primaryOffsets()[0]);assertArrayEquals(new int[]{0},p.offsets());
    }
    @Test public void alreadyReversedNativeWindowsArePutInLanguageOrder() {
        var p=fit(List.of(b(0,60,40,20)),List.of(b(0,10,40,20)),0,100,2);
        assertEquals(-2,p.primaryOffsets()[0]);assertArrayEquals(new int[]{70},p.offsets());
    }
    @Test public void unrelatedPrimaryNearTopDoesNotBlockTheBottomPair() {
        var p=fit(List.of(b(0,80,40,20),b(60,0,30,20)),List.of(b(0,80,40,20)),0,100,2);
        assertArrayEquals(new int[]{-22,0},p.primaryOffsets());assertArrayEquals(new int[]{0},p.offsets());
    }
    @Test public void separatePrimaryAboveThePairKeepsItsAuthoredPosition() {
        var p=fit(List.of(b(0,80,40,20),b(0,0,40,20)),List.of(b(0,80,40,20)),0,100,2);
        assertArrayEquals(new int[]{-22,0},p.primaryOffsets());assertArrayEquals(new int[]{0},p.offsets());
    }
    @Test public void movingPrimaryDoesNotOverlapAnotherPrimaryWindow() {
        var p=fit(List.of(b(0,80,40,20),b(0,50,40,20)),List.of(b(0,80,40,20)),0,100,2);
        assertTrue(70+p.primaryOffsets()[1] <= 80+p.primaryOffsets()[0]);
        assertTrue(100+p.primaryOffsets()[0]+2 <= 80+p.offsets()[0]);
    }
    @Test public void secondaryObstaclesDoNotForceAnUnnecessaryFallback() {
        var p=fit(List.of(b(0,80,40,20)),List.of(b(0,80,40,20),b(0,110,40,20)),0,140,2);
        assertTrue(100+p.primaryOffsets()[0]+2 <= 80+p.offsets()[0]);
        assertTrue(100+p.offsets()[0] <= 110+p.offsets()[1]);
        assertTrue(130+p.offsets()[1] <= 140);
    }

    @Test public void publisherPrimaryRemainsFixedAsSecondarySizeChanges() {
        var first = List.of(b(0, 80, 40, 20), b(0, 75, 40, 20));
        for (int height : new int[]{10, 20, 40, 60}) {
            var second = List.of(b(0, 100 - height, 40, height));
            var placed = NativeCaptionPlacement.fitLanguages(first, second, 0, 100, 2, false, true, false);
            assertArrayEquals(new int[]{0, 0}, placed.primaryOffsets());
            assertTrue(second.get(0).bottom() + placed.offsets()[0] + 2 <= 75);
        }
    }

    @Test public void conflictingAuthoredWindowsKeepPrimaryAndNonconflictingAnchorsStayFixed() {
        var first = List.of(b(0, 0, 40, 80));
        assertNull(NativeCaptionPlacement.fitLanguages(first, List.of(b(0, 60, 40, 40)),
                0, 100, 2, false, false, true));
        assertNull(NativeCaptionPlacement.fitLanguages(first, first, 0, 100, 2, true, true, true));
        var beside = NativeCaptionPlacement.fitLanguages(first, List.of(b(41, 5, 40, 40)),
                0, 100, 2, true, true, true);
        assertArrayEquals(new int[]{0}, beside.primaryOffsets());
        assertArrayEquals(new int[]{0}, beside.offsets());
    }

    @Test public void reversingUsesActualWindowHeights() {
        var first = List.of(b(0, 80, 40, 20));
        var second = List.of(b(0, 68, 40, 32));
        var placement = NativeCaptionPlacement.fitLanguages(first, second, 0, 100, 6, true, false, false);
        assertEquals(0, placement.primaryOffsets()[0]);
        assertEquals(-26, placement.offsets()[0]);
    }

    @Test public void measuredDialogueAgreesWithExhaustiveIntegerPlacement() {
        // Independent oracle for holes, reversed order, protected anchors and oversized cues.
        java.util.Random random = new java.util.Random(60517);
        for (int i = 0; i < 5000; i++) {
            int height = 1 + random.nextInt(20), gap = random.nextInt(4);
            var a = b(0, random.nextInt(height), 8, 1 + random.nextInt(height));
            var b = b(random.nextBoolean() ? 0 : 10, random.nextInt(height), 8, 1 + random.nextInt(height));
            boolean below = random.nextBoolean(), fixedA = random.nextBoolean(), fixedB = random.nextBoolean();
            boolean exists = false;
            for (int y = fixedA ? a.top() : 0; y <= (fixedA ? a.top() : height - (a.bottom() - a.top())); y++) {
                for (int z = fixedB ? b.top() : 0; z <= (fixedB ? b.top() : height - (b.bottom() - b.top())); z++) {
                    int bottomA = y + a.bottom() - a.top(), bottomB = z + b.bottom() - b.top();
                    if (bottomB > height) continue;
                    boolean eitherOrder = fixedA || fixedB;
                    int space = fixedA && fixedB ? 0 : gap;
                    exists |= a.right() <= b.left() || ((!below || eitherOrder) && bottomA + space <= z)
                            || ((below || eitherOrder) && bottomB + space <= y);
                }
            }
            var result = NativeCaptionPlacement.fitLanguages(List.of(a), List.of(b), 0, height, gap, below, fixedA, fixedB);
            assertEquals("trial " + i, exists, result != null);
            if (result != null) {
                int dy = result.primaryOffsets()[0], dz = result.offsets()[0];
                if (fixedA) assertEquals(0, dy);
                else assertTrue(a.top() + dy >= 0 && a.bottom() + dy <= height);
                if (fixedB) assertEquals(0, dz);
                else assertTrue(b.top() + dz >= 0 && b.bottom() + dz <= height);
                assertTrue(a.right() <= b.left() || a.bottom() + dy <= b.top() + dz || b.bottom() + dz <= a.top() + dy);
            }
        }
    }

    @Test public void fixedCompanionCannotBePartiallyClippedInEitherOrder() {
        var primary = List.of(b(0, 0, 100, 20));
        var companion = List.of(b(0, 90, 100, 25));
        for (boolean below : List.of(false, true)) {
            assertNull(NativeCaptionPlacement.fitLanguages(primary, companion, 0, 100, 2, below, false, true));
            assertNull(NativeCaptionPlacement.fitLanguages(primary, companion, 0, 100, 2, below, true, true));
            assertNotNull(NativeCaptionPlacement.fitLanguages(primary, companion, 0, 115, 2, below, true, true));
        }
    }
}
