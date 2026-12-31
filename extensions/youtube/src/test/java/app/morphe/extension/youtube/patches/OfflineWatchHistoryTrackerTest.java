/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

public class OfflineWatchHistoryTrackerTest {

    private static final class RecordingSink implements OfflineWatchHistoryTracker.ReportSink {
        final List<String> events = new ArrayList<>();

        @Override
        public void report(String videoId, long positionMillis, Consumer<Boolean> onResult) {
            events.add(videoId + "@" + positionMillis);
            onResult.accept(true);
        }
    }

    @Test
    public void reportsExactPositionOnPauseAndCloseForDownloads() {
        RecordingSink sink = new RecordingSink();
        OfflineWatchHistoryTracker tracker = new OfflineWatchHistoryTracker(sink, () -> sink);

        tracker.onPlaybackTime(true, "vid1", OfflineWatchHistoryTracker.DOWNLOADS_PLAYLIST_ID, 12_345L, 120_000L);
        tracker.onPaused();
        assertEquals(List.of("vid1@12345"), sink.events);

        // Pausing again at the same position does not send a duplicate report.
        tracker.onPaused();
        assertEquals(List.of("vid1@12345"), sink.events);

        // Advancing playback and closing the player reports the updated exact position.
        tracker.onPlaybackTime(true, "vid1", OfflineWatchHistoryTracker.DOWNLOADS_PLAYLIST_ID, 47_890L, 120_000L);
        tracker.onPlayerClosedOrVideoChanged();
        assertEquals(List.of("vid1@12345", "vid1@47890"), sink.events);
    }

    @Test
    public void flushesPreviousDownloadOnVideoChange() {
        RecordingSink sink = new RecordingSink();
        OfflineWatchHistoryTracker tracker = new OfflineWatchHistoryTracker(sink, () -> sink);

        tracker.onPlaybackTime(true, "vid1", OfflineWatchHistoryTracker.DOWNLOADS_PLAYLIST_ID, 18_000L, 90_000L);
        tracker.onVideoIdChanged("vid2");
        assertEquals(List.of("vid1@18000"), sink.events);

        // Online video after download is ignored.
        tracker.onPlaybackTime(true, "vid2", "", 25_000L, 90_000L);
        tracker.onPaused();
        assertEquals(List.of("vid1@18000"), sink.events);
    }

    @Test
    public void ignoresNonDownloadAndDisabledModeAndVeryShortPositions() {
        RecordingSink sink = new RecordingSink();
        OfflineWatchHistoryTracker tracker = new OfflineWatchHistoryTracker(sink, () -> sink);

        // Non-PPSV video.
        tracker.onPlaybackTime(true, "online1", "PL123", 15_000L, 60_000L);
        tracker.onPaused();
        assertEquals(List.of(), sink.events);

        // In-app download mode disabled.
        tracker.onPlaybackTime(false, "dl1", OfflineWatchHistoryTracker.DOWNLOADS_PLAYLIST_ID, 15_000L, 60_000L);
        tracker.onPaused();
        assertEquals(List.of(), sink.events);

        // Too short (< 2s) unless ended.
        tracker.onPlaybackTime(true, "dl1", OfflineWatchHistoryTracker.DOWNLOADS_PLAYLIST_ID, 1_500L, 60_000L);
        tracker.onPaused();
        assertEquals(List.of(), sink.events);
    }

    @Test
    public void reportsEndedAndPeriodicCheckpoints() {
        RecordingSink sink = new RecordingSink();
        OfflineWatchHistoryTracker tracker = new OfflineWatchHistoryTracker(sink, () -> sink);

        tracker.onPlaybackTime(true, "vid1", OfflineWatchHistoryTracker.DOWNLOADS_PLAYLIST_ID, 35_000L, 100_000L);
        assertEquals(List.of("vid1@35000"), sink.events);

        // Only 10s later: no new periodic report yet.
        tracker.onPlaybackTime(true, "vid1", OfflineWatchHistoryTracker.DOWNLOADS_PLAYLIST_ID, 45_000L, 100_000L);
        assertEquals(List.of("vid1@35000"), sink.events);

        // 30s after last report: checkpoint fires.
        tracker.onPlaybackTime(true, "vid1", OfflineWatchHistoryTracker.DOWNLOADS_PLAYLIST_ID, 65_000L, 100_000L);
        assertEquals(List.of("vid1@35000", "vid1@65000"), sink.events);

        // Ended reports the full duration once.
        tracker.onEnded();
        tracker.onEnded();
        assertEquals(List.of("vid1@35000", "vid1@65000", "vid1@100000"), sink.events);
    }

    private static final class DeferredSink implements OfflineWatchHistoryTracker.ReportSink {
        final List<String> events = new ArrayList<>();
        final List<Consumer<Boolean>> callbacks = new ArrayList<>();
        Object epoch = new Object();

        @Override
        public void report(String videoId, long positionMillis, Consumer<Boolean> onResult) {
            events.add(videoId + "@" + positionMillis);
            callbacks.add(onResult);
        }

        void complete(int index, boolean success) {
            callbacks.get(index).accept(success);
        }
    }

    @Test
    public void retriesFailedReportEvenAfterClose() {
        DeferredSink sink = new DeferredSink();
        OfflineWatchHistoryTracker tracker = new OfflineWatchHistoryTracker(sink, () -> sink.epoch);
        tracker.onPlaybackTime(true, "vid1", "PPSV", 12_345L, 120_000L);
        tracker.onPaused();
        tracker.onPlayerClosedOrVideoChanged();
        assertEquals(List.of("vid1@12345"), sink.events);
        sink.complete(0, false);
        assertEquals(List.of("vid1@12345", "vid1@12345"), sink.events);
        sink.complete(1, true);
        assertEquals(2, sink.events.size());
    }

    @Test
    public void stopsAfterOneAutomaticRetryAndRetriesOnNextFlush() {
        DeferredSink sink = new DeferredSink();
        OfflineWatchHistoryTracker tracker = new OfflineWatchHistoryTracker(sink, () -> sink.epoch);
        tracker.onPlaybackTime(true, "vid1", "PPSV", 12_345L, 120_000L);
        tracker.onPaused();
        sink.complete(0, false);
        sink.complete(1, false);
        assertEquals(2, sink.events.size());
        tracker.onPlayerClosedOrVideoChanged();
        assertEquals(List.of("vid1@12345", "vid1@12345", "vid1@12345"), sink.events);
        sink.complete(2, true);
    }

    @Test
    public void newerBackwardSeekSupersedesFailedCheckpoint() {
        DeferredSink sink = new DeferredSink();
        OfflineWatchHistoryTracker tracker = new OfflineWatchHistoryTracker(sink, () -> sink.epoch);
        tracker.onPlaybackTime(true, "vid1", "PPSV", 35_000L, 120_000L);
        tracker.onPlaybackTime(true, "vid1", "PPSV", 9_500L, 120_000L);
        tracker.onPaused();
        tracker.onPaused();
        assertEquals(List.of("vid1@35000"), sink.events);
        sink.complete(0, false);
        assertEquals(List.of("vid1@35000", "vid1@9500"), sink.events);
        sink.complete(1, true);
        tracker.onPlayerClosedOrVideoChanged();
        assertEquals(2, sink.events.size());
    }

    @Test
    public void preservesOrderingWhenSwitchingAndReopeningVideo() {
        DeferredSink sink = new DeferredSink();
        OfflineWatchHistoryTracker tracker = new OfflineWatchHistoryTracker(sink, () -> sink.epoch);
        tracker.onPlaybackTime(true, "vid1", "PPSV", 12_345L, 120_000L);
        tracker.onPaused();
        tracker.onPlaybackTime(true, "vid2", "PPSV", 18_000L, 120_000L);
        tracker.onVideoIdChanged("vid1");
        tracker.onPlaybackTime(true, "vid1", "PPSV", 8_000L, 120_000L);
        tracker.onPaused();
        sink.complete(0, false);
        sink.complete(1, true);
        sink.complete(2, true);
        sink.complete(3, true);
        assertEquals(List.of("vid1@12345", "vid1@12345", "vid2@18000", "vid1@8000"), sink.events);
    }

    @Test
    public void retriesCompletionAndIgnoresDuplicateCallbacks() {
        DeferredSink sink = new DeferredSink();
        OfflineWatchHistoryTracker tracker = new OfflineWatchHistoryTracker(sink, () -> sink.epoch);
        tracker.onPlaybackTime(true, "vid1", "PPSV", 12_345L, 120_000L);
        tracker.onEnded();
        sink.complete(0, false);
        sink.complete(0, false);
        tracker.onEnded();
        sink.complete(1, true);
        tracker.onPlayerClosedOrVideoChanged();
        assertEquals(List.of("vid1@120000", "vid1@120000"), sink.events);
    }

    @Test
    public void discardsQueuedReportsWhenAccountChanges() {
        DeferredSink sink = new DeferredSink();
        OfflineWatchHistoryTracker tracker = new OfflineWatchHistoryTracker(sink, () -> sink.epoch);
        tracker.onPlaybackTime(true, "vid1", "PPSV", 35_000L, 120_000L);
        tracker.onPlaybackTime(true, "vid1", "PPSV", 60_000L, 120_000L);
        tracker.onPaused();
        sink.epoch = new Object();
        sink.complete(0, false);
        tracker.onPlayerClosedOrVideoChanged();
        assertEquals(List.of("vid1@35000"), sink.events);
        tracker.onPlaybackTime(true, "vid2", "PPSV", 25_000L, 120_000L);
        tracker.onPaused();
        assertEquals(List.of("vid1@35000", "vid2@25000"), sink.events);
    }

    private static final class Connection {
        Runnable waiting;
        boolean offline = true;

        boolean defer(Runnable action) {
            if (offline) waiting = action;
            return offline;
        }

        void reconnect() {
            offline = false;
            waiting.run();
        }
    }

    @Test
    public void reconnectAfterCloseKeepsLatestPositionAndOrder() {
        RecordingSink sink = new RecordingSink();
        Connection connection = new Connection();
        OfflineWatchHistoryTracker tracker = new OfflineWatchHistoryTracker(sink, () -> sink, connection::defer);
        tracker.onPlaybackTime(true, "A", "PPSV", 45_000L, 90_000L);
        tracker.onPlaybackTime(true, "A", "PPSV", 14_500L, 90_000L);
        tracker.onPlayerClosedOrVideoChanged();
        assertEquals(List.of(), sink.events);
        connection.reconnect();
        tracker.onPlaybackTime(true, "B", "PPSV", 13_000L, 90_000L);
        tracker.onPaused();
        assertEquals(List.of("A@14500", "B@13000"), sink.events);
    }

    @Test
    public void reconnectResumesRetryAfterNetworkLossDuringRequest() {
        DeferredSink sink = new DeferredSink();
        Connection connection = new Connection();
        connection.offline = false;
        OfflineWatchHistoryTracker tracker = new OfflineWatchHistoryTracker(sink, () -> sink.epoch, connection::defer);
        tracker.onPlaybackTime(true, "A", "PPSV", 14_500L, 90_000L);
        tracker.onPlayerClosedOrVideoChanged();
        connection.offline = true;
        sink.complete(0, false);
        assertEquals(List.of("A@14500"), sink.events);
        connection.reconnect();
        assertEquals(List.of("A@14500", "A@14500"), sink.events);
        sink.complete(1, true);
    }

    @Test
    public void reconnectDropsClosedPlaybackAfterAccountChange() {
        DeferredSink sink = new DeferredSink();
        Connection connection = new Connection();
        OfflineWatchHistoryTracker tracker = new OfflineWatchHistoryTracker(sink, () -> sink.epoch, connection::defer);
        tracker.onPlaybackTime(true, "A", "PPSV", 14_500L, 90_000L);
        tracker.onPlayerClosedOrVideoChanged();
        sink.epoch = new Object();
        connection.reconnect();
        assertEquals(List.of(), sink.events);
    }
}
