/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.utils.requests;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class MarkWatchedRequestTest {

    @Test
    public void resolvesReportPosition() {
        // Negative position keeps the default "watched to end" behavior.
        assertEquals(119.0, MarkWatchedRequest.resolveReportPositionSeconds(120.0, -1L), 0.001);
        assertEquals(0.5, MarkWatchedRequest.resolveReportPositionSeconds(0.0, -1L), 0.001);

        // Actual playback position is preserved and clamped into [1.5, length - 1].
        assertEquals(862.0, MarkWatchedRequest.resolveReportPositionSeconds(2025.0, 862_000L), 0.001);
        assertEquals(1.5, MarkWatchedRequest.resolveReportPositionSeconds(2025.0, 0L), 0.001);
        assertEquals(2024.0, MarkWatchedRequest.resolveReportPositionSeconds(2025.0, 2_025_000L), 0.001);
        assertEquals(1.0, MarkWatchedRequest.resolveReportPositionSeconds(2.0, 0L), 0.001);

        // Unknown length falls back to at least 1.5 seconds or the requested position.
        assertEquals(1.5, MarkWatchedRequest.resolveReportPositionSeconds(0.0, 0L), 0.001);
        assertEquals(2525.0, MarkWatchedRequest.resolveReportPositionSeconds(0.0, 2_525_000L), 0.001);
    }
}
