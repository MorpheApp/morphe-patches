/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */
package app.morphe.extension.music.patches;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AudioVideoQueueReplacementTest {
    @Test
    public void unavailableClickKeepsKeywordSearchReachableWithoutCandidates() {
        assertTrue(EnableAudioVideoSwitchPatch.shouldOpenVersionPicker(true, false, false));
        assertTrue(EnableAudioVideoSwitchPatch.shouldOpenVersionPicker(true, true, false));
        assertFalse(EnableAudioVideoSwitchPatch.shouldOpenVersionPicker(false, true, false));
        assertTrue(EnableAudioVideoSwitchPatch.shouldOpenVersionPicker(false, true, true));
    }

    @Test
    public void onlyAcceptsAnInsertionAfterTheExactSourceOccurrence() {
        Object first = new Object();
        Object source = new Object();
        Object target = new Object();
        Object last = new Object();
        Object[] before = {first, source, last};
        assertTrue(EnableAudioVideoSwitchPatch.onlyInserted(before,
                new Object[]{first, source, target, last}, 1, target));
        assertFalse(EnableAudioVideoSwitchPatch.onlyInserted(before,
                new Object[]{first, target, source, last}, 1, target));
        assertFalse(EnableAudioVideoSwitchPatch.onlyInserted(before,
                new Object[]{source, first, target, last}, 1, target));
        assertFalse(EnableAudioVideoSwitchPatch.onlyInserted(before,
                new Object[]{first, source, new Object(), last}, 1, target));
    }
}
