/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5860
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;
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
    @Test public void busySampleDiscardsOnlyChangedEffectiveGeometry() throws Exception {
        // Hold the single outstanding render at its UI publication boundary.
        var layer = new NekoCapAssLayer(null, null);
        var busy = NekoCapAssLayer.class.getDeclaredField("busy");
        busy.setAccessible(true);
        busy.setBoolean(layer, true);
        var lastTime = NekoCapAssLayer.class.getDeclaredField("lastTime");
        lastTime.setAccessible(true);
        var frames = NekoCapAssLayer.class.getDeclaredField("frames");
        frames.setAccessible(true);
        var state = (NekoCapAssLayer.FrameState) frames.get(layer);

        layer.sample(100, 320, 180, 0, 0);
        lastTime.setLong(layer, 100);
        long old = state.generation();
        layer.sample(100, 320, 180, 320, 180);
        assertEquals(old, state.generation());
        layer.sample(100, 320, 180, 180, 320);
        assertFalse(state.complete(old, 1));
        assertEquals(Long.MIN_VALUE, lastTime.getLong(layer));

        lastTime.setLong(layer, 100);
        old = state.generation();
        layer.sample(100, 160, 160, 180, 320);
        assertFalse(state.complete(old, 1));
        old = state.generation();
        layer.sample(100, 0, 0, 180, 320);
        assertEquals(old, state.generation());
    }

    @Test public void staleFailuresDoNotSpendTheRecoveryFrame() {
        var state = new NekoCapAssLayer.FrameState();
        assertTrue(state.complete(0, -1));
        assertFalse(state.complete(0, -1));
        assertFalse(state.exhausted());
        assertTrue(state.complete(state.generation(), 1));
        assertTrue(state.complete(state.generation(), -1));
        assertFalse(state.exhausted());
        assertTrue(state.complete(state.generation(), -1));
        assertTrue(state.exhausted());
    }

    @Test public void seekWhileRenderingRejectsOldMaskButAllowsFastPlayback() {
        assertTrue(NekoCapAssLayer.FrameState.discontinuity(0, -1, 0, 1));
        assertFalse(NekoCapAssLayer.FrameState.discontinuity(0, 0, 0, 1));
        assertTrue(NekoCapAssLayer.FrameState.discontinuity(1000, 999, 40, 1));
        assertTrue(NekoCapAssLayer.FrameState.discontinuity(1000, 5000, 40, 4));
        assertFalse(NekoCapAssLayer.FrameState.discontinuity(1000, 1180, 40, 4));
        assertFalse(NekoCapAssLayer.FrameState.discontinuity(1000, 1000, 5000, 1));
    }

    @Test public void onlyPresentedCommunityTrackCanReplaceNativePictureAcrossGaps() {
        var frames = new NekoCapAssLayer.FrameState();
        assertFalse(frames.presented());
        assertTrue(frames.complete(0, 2)); // No dialogue yet.
        assertFalse(frames.presented());
        frames.discard();
        assertFalse(frames.complete(0, 1));
        assertFalse(frames.presented());
        assertTrue(frames.complete(1, -1));
        assertFalse(frames.presented());
        assertTrue(frames.complete(frames.generation(), 1));
        assertTrue(frames.presented());
        assertTrue(frames.complete(frames.generation(), 2));
        assertFalse(frames.visible());
        assertTrue(frames.presented());
        assertFalse(new NekoCapAssLayer.FrameState().presented());
    }

    @Test public void unchangedAfterSilenceCannotShowThePreviousBitmap() {
        var frames = new NekoCapAssLayer.FrameState();
        assertTrue(frames.complete(0, 1));
        assertTrue(frames.visible());
        assertTrue(frames.complete(0, 2));
        assertFalse(frames.visible());
        assertTrue(frames.complete(0, 0));
        assertFalse(frames.visible());
        assertTrue(frames.complete(0, 1));
        frames.discard();
        assertFalse(frames.visible());
        assertFalse(frames.complete(0, 1));
        assertFalse(frames.visible());
    }
}
