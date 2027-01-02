/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7303
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.youtube.patches.ClassicMiniplayerButtonPosition.*;
import static org.junit.Assert.*;

import java.util.Arrays;
import java.util.List;

import org.junit.Test;

public class ClassicMiniplayerButtonPositionTest {

    private static final int BUTTON = 40;
    private static final int GAP = 4;
    private static final List<ClassicMiniplayerButtonPosition> OVERLAYS = Arrays.stream(values())
            .filter(position -> position != FOOTER).toList();

    @Test
    public void originalCornerPositionsRemainUnchanged() {
        var bounds = layout(List.of(TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT),
                280, 158, BUTTON, GAP);
        assertEquals(List.of(new Bounds(0, 0, 40), new Bounds(240, 0, 40),
                new Bounds(0, 118, 40), new Bounds(240, 118, 40)), bounds);
    }

    @Test
    public void horizontalInsetsLeaveRoomForCornerResizing() {
        var bounds = layout(List.of(TOP_LEFT_INSET, TOP_RIGHT_INSET, BOTTOM_LEFT_INSET, BOTTOM_RIGHT_INSET),
                170, 96, BUTTON, GAP);
        assertEquals(List.of(new Bounds(43, 0, 40), new Bounds(87, 0, 40),
                new Bounds(43, 56, 40), new Bounds(87, 56, 40)), bounds);
        for (var button : bounds) {
            assertTrue(button.left() >= 32);
            assertTrue(button.left() + button.size() <= 170 - 32);
        }
    }

    @Test
    public void verticallyCenteredPositionsAreMirrored() {
        var bounds = layout(List.of(MIDDLE_LEFT, MIDDLE_RIGHT), 170, 96, BUTTON, GAP);
        assertEquals(List.of(new Bounds(0, 28, 40), new Bounds(130, 28, 40)), bounds);
    }

    @Test
    public void conflictingPreferencesDoNotDisplaceDistinctRequestedPositions() {
        var bounds = layout(List.of(TOP_LEFT, TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT),
                280, 158, BUTTON, GAP);
        assertEquals(new Bounds(0, 0, 40), bounds.get(0));
        assertEquals(new Bounds(240, 0, 40), bounds.get(2));
        assertEquals(new Bounds(0, 118, 40), bounds.get(3));
        assertFalse(bounds.get(0).overlaps(bounds.get(1)));
    }

    @Test
    public void conflictingInsetPreferencesStillLeaveCornersFree() {
        var bounds = layout(List.of(TOP_LEFT_INSET, TOP_LEFT_INSET, TOP_LEFT_INSET, TOP_LEFT_INSET),
                280, 158, BUTTON, GAP);
        for (var button : bounds) {
            boolean side = button.left() == 0 || button.left() + button.size() == 280;
            boolean topOrBottom = button.top() == 0 || button.top() + button.size() == 158;
            assertFalse(side && topOrBottom);
        }
    }

    @Test
    public void noOverlayButtonsAndZeroHeightAreHandled() {
        assertTrue(layout(List.of(), 280, 158, BUTTON, GAP).isEmpty());
        for (var button : layout(OVERLAYS.subList(0, 4), 80, 0, BUTTON, GAP)) {
            assertEquals(0, button.size());
        }
    }

    @Test
    public void allFourButtonAssignmentsFitWithoutOverlapping() {
        // Compact 16:9, standard 16:9, portrait video, short landscape, split screen and tablet.
        int[][] sizes = {{170, 96}, {280, 158}, {170, 302}, {280, 48}, {100, 55}, {1000, 563}};
        assertEquals(10, OVERLAYS.size());
        for (int[] size : sizes) {
            for (var a : OVERLAYS) for (var b : OVERLAYS)
                for (var c : OVERLAYS) for (var d : OVERLAYS) {
                    var buttons = layout(List.of(a, b, c, d), size[0], size[1], BUTTON, GAP);
                    assertEquals(4, buttons.size());
                    for (int i = 0; i < buttons.size(); i++) {
                        var button = buttons.get(i);
                        assertTrue(button.size() > 0);
                        assertTrue(button.left() >= 0 && button.top() >= 0);
                        assertTrue(button.left() + button.size() <= size[0]);
                        assertTrue(button.top() + button.size() <= size[1]);
                        for (int j = 0; j < i; j++) {
                            assertFalse(button.overlaps(buttons.get(j)));
                        }
                    }
                }
        }
    }
}
