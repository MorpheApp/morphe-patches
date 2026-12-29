/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7303
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.media.session.PlaybackState;

import org.junit.Test;

import static app.morphe.extension.youtube.patches.ClassicMiniplayerOptions.*;
import static org.junit.Assert.*;

public class ClassicMiniplayerOptionsTest {
    @Test
    public void hiddenWinsOverCornerAndButtonsHaveExactlyOnePosition() {
        for (int flags = 0; flags < 64; flags++) {
            boolean showNext = (flags & 1) != 0;
            boolean showClose = (flags & 2) != 0;
            boolean playCorner = (flags & 4) != 0;
            boolean closeCorner = (flags & 8) != 0;
            boolean nextCorner = (flags & 16) != 0;
            boolean showPrevious = (flags & 32) != 0;
            assertEquals(playCorner ? Position.OVERLAY : Position.FOOTER, position(true, playCorner));
            assertEquals(!showClose ? Position.HIDDEN : closeCorner ? Position.OVERLAY : Position.FOOTER,
                    position(showClose, closeCorner));
            assertEquals(!showNext ? Position.HIDDEN : nextCorner ? Position.OVERLAY : Position.FOOTER,
                    position(showNext, nextCorner));
            assertEquals(showPrevious ? Position.OVERLAY : Position.HIDDEN, position(showPrevious, true));
        }
    }

    @Test
    public void clampsOpacity() {
        assertEquals(.75f, opacity(75), .0001f);
        assertEquals(.25f, opacity(Integer.MIN_VALUE), .0001f);
        assertEquals(1f, opacity(Integer.MAX_VALUE), .0001f);
    }

    @Test
    public void cornerAndFooterButtonsFitSmallWindows() {
        for (int width = 0; width <= 1000; width++) {
            for (int height = 0; height <= 100; height++) {
                int size = cornerSize(width, height, 40);
                assertTrue(size >= 0 && size <= 40 && size * 2 <= width && size * 2 <= height);
            }
            for (int count = 1; count <= 3; count++) {
                int size = footerSize(width, count, 40, 48);
                assertTrue(size >= 0 && size <= 40);
                assertTrue(size * count + Math.min(width / 3, 48) <= width);
            }
        }
        assertEquals(0, footerSize(170, 0, 40, 48));
    }

    @Test
    public void queueAvailabilityFollowsOnlyTheMatchingNativeAction() {
        long next = PlaybackState.ACTION_SKIP_TO_NEXT;
        long previous = PlaybackState.ACTION_SKIP_TO_PREVIOUS;
        long unrelated = PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SEEK_TO;
        assertFalse(supportsQueueAction(0, next));
        assertFalse(supportsQueueAction(unrelated, previous));
        assertTrue(supportsQueueAction(next | unrelated, next));
        assertFalse(supportsQueueAction(next | unrelated, previous));
        assertTrue(supportsQueueAction(previous | unrelated, previous));
        assertFalse(supportsQueueAction(previous | unrelated, next));
        assertTrue(supportsQueueAction(previous | next, next));
        assertTrue(supportsQueueAction(previous | next, previous));
        assertFalse(supportsQueueAction(-1L, 0));
    }

    @Test
    public void progressIsBoundedAndHandlesUnknownDuration() {
        assertEquals(0f, progress(500, -1), 0f);
        assertEquals(0f, progress(-1, 1000), 0f);
        assertEquals(.5f, progress(500, 1000), 0f);
        assertEquals(1f, progress(Long.MAX_VALUE, 1000), 0f);
    }
}
