/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.sponsorblock.objects;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;

import java.util.Arrays;

import app.morphe.extension.shared.TestEnvironment;

public class SponsorSegmentTest {

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    private static SponsorSegment segment(long start, long end) {
        return new SponsorSegment(SegmentCategory.SPONSOR, "uuid", start, end, false, 0);
    }

    @Test
    public void endIsNotPartOfTheSegment() {
        SponsorSegment segment = segment(1000, 2000);
        assertFalse(segment.containsTime(999));
        assertTrue(segment.containsTime(1000));
        assertTrue(segment.containsTime(1999));
        assertFalse(segment.containsTime(2000));
        assertEquals(1000, segment.length());
    }

    @Test
    public void nearTheStartAndEnd() {
        SponsorSegment segment = segment(1000, 2000);
        assertTrue(segment.startIsNear(900, 100));
        assertFalse(segment.startIsNear(899, 100));
        assertTrue(segment.endIsNear(2100, 100));
        assertFalse(segment.endIsNear(2101, 100));
    }

    @Test
    public void containedSegments() {
        SponsorSegment segment = segment(1000, 2000);
        assertTrue(segment.containsSegment(segment(1000, 2000)));
        assertTrue(segment.containsSegment(segment(1500, 1600)));
        assertFalse(segment.containsSegment(segment(1500, 2001)));
    }

    @Test
    public void longerSegmentIsSortedFirst() {
        SponsorSegment first = segment(0, 10);
        SponsorSegment longer = segment(1000, 3000);
        SponsorSegment shorter = segment(1000, 2000);
        SponsorSegment[] segments = {shorter, longer, first};
        Arrays.sort(segments);
        assertArrayEquals(new SponsorSegment[]{first, longer, shorter}, segments);
    }

    @Test
    public void segmentIsSkippedOnce() {
        CategoryBehaviour original = SegmentCategory.SPONSOR.behaviour;
        try {
            SponsorSegment segment = segment(0, 10);
            SegmentCategory.SPONSOR.behaviour = CategoryBehaviour.SKIP_AUTOMATICALLY_ONCE;
            assertTrue(segment.shouldAutoSkip());
            segment.didAutoSkipped = true;
            assertFalse(segment.shouldAutoSkip());

            SegmentCategory.SPONSOR.behaviour = CategoryBehaviour.SKIP_AUTOMATICALLY;
            assertTrue(segment.shouldAutoSkip());
            SegmentCategory.SPONSOR.behaviour = CategoryBehaviour.MANUAL_SKIP;
            assertFalse(segment.shouldAutoSkip());
        } finally {
            SegmentCategory.SPONSOR.behaviour = original;
        }
    }

    @Test
    public void equalSegments() {
        assertEquals(segment(0, 10), segment(0, 10));
        assertNotEquals(segment(0, 10), segment(0, 11));
        assertNotEquals(segment(0, 10), new SponsorSegment(SegmentCategory.SPONSOR, null, 0, 10, false, 0));
    }

    @Test
    public void behaviourOfTheSavedValue() {
        for (CategoryBehaviour behaviour : CategoryBehaviour.values()) {
            assertEquals(behaviour, CategoryBehaviour.byMorpheKeyValue(behaviour.morpheKeyValue));
            assertEquals(behaviour, CategoryBehaviour.byDesktopKeyValue(behaviour.desktopKeyValue));
        }
        assertNull(CategoryBehaviour.byMorpheKeyValue("unknown"));
        assertNull(CategoryBehaviour.byDesktopKeyValue(100));
    }
}
