/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5860
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class NekoCapAssFrameTest {
    @Test public void recreatedOverlayRequiresRedrawEvenWithRetainedScript() {
        var first = new NekoCapAssLayer.FrameState();
        assertTrue(first.complete(first.generation(), 1));
        assertFalse(first.needsRedraw());
        assertTrue(new NekoCapAssLayer.FrameState().needsRedraw());
    }

    @Test public void unchangedAndEmptyFramesDoNotForceRepeatedRendering() {
        var state = new NekoCapAssLayer.FrameState();
        for (int result : new int[]{1, 0, 3, 0}) {
            assertTrue(state.complete(state.generation(), result));
            assertFalse(state.needsRedraw());
        }
    }

    @Test public void discardedViewportRejectsInFlightFrame() {
        var state = new NekoCapAssLayer.FrameState();
        long request = state.generation();
        state.discard();
        assertFalse(state.complete(request, 1));
        assertTrue(state.needsRedraw());
        assertTrue(state.complete(state.generation(), 1));
        assertFalse(state.needsRedraw());
    }

    @Test public void renderFailureRequiresFreshFrame() {
        var state = new NekoCapAssLayer.FrameState();
        state.complete(state.generation(), 1);
        assertTrue(state.complete(state.generation(), -1));
        assertTrue(state.needsRedraw());
    }
}
