/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import static app.morphe.extension.music.patches.AndroidAutoDeadline.COLLECT_MS;
import static app.morphe.extension.music.patches.AndroidAutoDeadline.STALLED_MS;

import org.junit.Test;

public class AndroidAutoDeadlineTest {
    @Test
    public void aRequestThatNeedsTheNetworkDoesNotWaitWithoutOne() {
        assertFalse(AndroidAutoDeadline.waitsForAnswer(true, false));
    }

    @Test
    public void aRequestThatCanBeAnsweredFromStorageWaitsWithoutANetwork() {
        assertTrue(AndroidAutoDeadline.waitsForAnswer(false, false));
    }

    @Test
    public void everyRequestWaitsWhileThereIsANetwork() {
        assertTrue(AndroidAutoDeadline.waitsForAnswer(true, true));
        assertTrue(AndroidAutoDeadline.waitsForAnswer(false, true));
    }

    @Test
    public void aSlowRequestIsNotGivenUpOnBeforeItHasStalled() {
        assertEquals(STALLED_MS, AndroidAutoDeadline.waitAfter(false));
    }

    @Test
    public void whatHasArrivedIsDeliveredAfterTheTimeForCollecting() {
        assertEquals(COLLECT_MS, AndroidAutoDeadline.waitAfter(true));
        assertTrue(COLLECT_MS < STALLED_MS);
    }
}
