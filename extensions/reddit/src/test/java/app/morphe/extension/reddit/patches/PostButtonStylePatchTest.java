/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7389
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.BeforeClass;
import org.junit.Test;

import app.morphe.extension.reddit.patches.PostButtonStylePatch.Position;
import app.morphe.extension.shared.TestEnvironment;

public class PostButtonStylePatchTest {

    private static final float DELTA = 0.001f;

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    @Test
    public void positionForCountsZeroToThree() {
        assertEquals(Position.FULL, PostButtonStylePatch.getPosition(0, 0));
        assertEquals(Position.FULL, PostButtonStylePatch.getPosition(0, 1));

        assertEquals(Position.START, PostButtonStylePatch.getPosition(0, 2));
        assertEquals(Position.END, PostButtonStylePatch.getPosition(1, 2));

        assertEquals(Position.START, PostButtonStylePatch.getPosition(0, 3));
        assertEquals(Position.MIDDLE, PostButtonStylePatch.getPosition(1, 3));
        assertEquals(Position.END, PostButtonStylePatch.getPosition(2, 3));
    }

    @Test
    public void firstGroupZeroAndSingleButton() {
        assertFirstGroup(false, false, false, false, Position.FULL, Position.FULL, Position.FULL);
        assertFirstGroup(false, false, false, true, Position.FULL, Position.FULL, Position.FULL);
        assertFirstGroup(true, false, false, false, Position.FULL, Position.FULL, Position.FULL);
        assertFirstGroup(true, false, false, true, Position.FULL, Position.FULL, Position.FULL);
        assertFirstGroup(false, true, false, false, Position.FULL, Position.FULL, Position.FULL);
        assertFirstGroup(false, true, false, true, Position.FULL, Position.FULL, Position.FULL);
        assertFirstGroup(false, false, true, false, Position.FULL, Position.FULL, Position.FULL);
        assertFirstGroup(false, false, true, true, Position.FULL, Position.FULL, Position.FULL);
    }

    @Test
    public void firstGroupTwoButtonsNormalAndSwapped() {
        assertFirstGroup(true, true, false, false, Position.START, Position.END, Position.FULL);
        assertFirstGroup(true, true, false, true, Position.END, Position.START, Position.FULL);

        assertFirstGroup(false, true, true, false, Position.FULL, Position.START, Position.END);
        assertFirstGroup(false, true, true, true, Position.FULL, Position.END, Position.START);

        assertFirstGroup(true, false, true, false, Position.START, Position.FULL, Position.END);
        assertFirstGroup(true, false, true, true, Position.END, Position.FULL, Position.START);
    }

    @Test
    public void firstGroupThreeButtonsNormalAndSwapped() {
        assertFirstGroup(true, true, true, false, Position.START, Position.MIDDLE, Position.END);
        assertFirstGroup(true, true, true, true, Position.END, Position.MIDDLE, Position.START);
    }

    @Test
    public void cornerRadiiRespectsRtl() {
        float[] radii = new float[8];

        PostButtonStylePatch.setCornerRadii(radii, Position.FULL, 32f, 6f, false);
        assertArrayEquals(new float[]{16f, 16f, 16f, 16f, 16f, 16f, 16f, 16f}, radii, DELTA);

        PostButtonStylePatch.setCornerRadii(radii, Position.START, 32f, 6f, false);
        assertArrayEquals(new float[]{16f, 16f, 6f, 6f, 6f, 6f, 16f, 16f}, radii, DELTA);

        PostButtonStylePatch.setCornerRadii(radii, Position.START, 32f, 6f, true);
        assertArrayEquals(new float[]{6f, 6f, 16f, 16f, 16f, 16f, 6f, 6f}, radii, DELTA);

        PostButtonStylePatch.setCornerRadii(radii, Position.END, 32f, 6f, false);
        assertArrayEquals(new float[]{6f, 6f, 16f, 16f, 16f, 16f, 6f, 6f}, radii, DELTA);

        PostButtonStylePatch.setCornerRadii(radii, Position.END, 32f, 6f, true);
        assertArrayEquals(new float[]{16f, 16f, 6f, 6f, 6f, 6f, 16f, 16f}, radii, DELTA);

        PostButtonStylePatch.setCornerRadii(radii, Position.MIDDLE, 32f, 6f, true);
        assertArrayEquals(new float[]{6f, 6f, 6f, 6f, 6f, 6f, 6f, 6f}, radii, DELTA);
    }

    private static void assertFirstGroup(boolean hasVote, boolean hasComment, boolean hasCollapse,
                                         boolean swapped,
                                         Position vote, Position comment, Position collapse) {
        Position[] out = new Position[3];
        PostButtonStylePatch.computeFirstGroupPositions(hasVote, hasComment, hasCollapse, swapped, out);
        assertEquals("vote", vote, out[0]);
        assertEquals("comment", comment, out[1]);
        assertEquals("collapse", collapse, out[2]);
    }
}
