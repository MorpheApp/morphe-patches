/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import androidx.annotation.Nullable;

import java.util.ArrayDeque;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Tracks exact playback position for videos played from YouTube Downloads ({@code PPSV})
 * in in-app download mode, and reports it to watch history via a {@link ReportSink}.
 */
final class OfflineWatchHistoryTracker {

    static final String DOWNLOADS_PLAYLIST_ID = "PPSV";

    /**
     * Ignore accidental opens before at least 2 seconds have played, unless the video ended.
     */
    static final long MIN_REPORT_POSITION_MS = 2_000L;

    /**
     * Skip duplicate reports when the position changed by less than 2 seconds.
     */
    static final long MIN_REPORT_DELTA_MS = 2_000L;

    /**
     * Periodically checkpoint watch history during continuous playback so abrupt app kills
     * do not lose progress.
     */
    static final long PERIODIC_REPORT_DELTA_MS = 30_000L;

    @FunctionalInterface
    interface ReportSink {
        void report(String videoId, long positionMillis, Consumer<Boolean> onResult);
    }

    private static final class Playback {
        final String videoId;
        final Object accountEpoch;
        long positionMs;
        long durationMs;
        @Nullable Report latestReport;

        Playback(String videoId, Object accountEpoch) {
            this.videoId = videoId;
            this.accountEpoch = accountEpoch;
        }
    }

    private static final class Report {
        final Playback playback;
        final long positionMs;
        final boolean ended;
        int attempts;
        boolean failed;

        Report(Playback playback, long positionMs, boolean ended) {
            this.playback = playback;
            this.positionMs = positionMs;
            this.ended = ended;
        }
    }

    private final ReportSink reportSink;
    private final Supplier<Object> accountEpoch;
    private final Predicate<Runnable> deferUntilOnline;
    private final Runnable resumeReports = this::dispatchLocked;
    private final ArrayDeque<Report> pendingReports = new ArrayDeque<>();
    @Nullable private Playback trackedPlayback;
    @Nullable private Report inFlight;

    OfflineWatchHistoryTracker(ReportSink reportSink, Supplier<Object> accountEpoch) {
        this(reportSink, accountEpoch, action -> false);
    }

    OfflineWatchHistoryTracker(ReportSink reportSink, Supplier<Object> accountEpoch,
                               Predicate<Runnable> deferUntilOnline) {
        this.deferUntilOnline = Objects.requireNonNull(deferUntilOnline);
        this.reportSink = Objects.requireNonNull(reportSink);
        this.accountEpoch = Objects.requireNonNull(accountEpoch);
    }

    /**
     * Updates the active playback position for a tick from the player time hook.
     */
    synchronized void onPlaybackTime(boolean inAppMode,
                                     @Nullable String videoId,
                                     @Nullable String playlistId,
                                     long positionMs,
                                     long durationMs) {
        if (trackedPlayback != null && trackedPlayback.accountEpoch != accountEpoch.get()) {
            trackedPlayback = null;
        }
        if (!inAppMode || !isDownloadPlayback(videoId, playlistId)) {
            if (trackedPlayback != null) {
                flushLocked(true);
            }
            return;
        }

        if (trackedPlayback == null || !videoId.equals(trackedPlayback.videoId)) {
            flushLocked(true);
            trackedPlayback = new Playback(videoId, accountEpoch.get());
        }

        if (positionMs >= 0L) {
            trackedPlayback.positionMs = positionMs;
        }
        if (durationMs > 0L) {
            trackedPlayback.durationMs = durationMs;
        }

        if (shouldReportPeriodicLocked()) {
            sendReportLocked(trackedPlayback.positionMs, false);
        }
    }

    /**
     * Called when playback pauses.
     */
    synchronized void onPaused() {
        flushLocked(false);
    }

    /**
     * Called when playback ends.
     */
    synchronized void onEnded() {
        if (trackedPlayback == null) {
            return;
        }
        long endPosition = trackedPlayback.durationMs > 0L ? trackedPlayback.durationMs : trackedPlayback.positionMs;
        if (endPosition > trackedPlayback.positionMs) {
            trackedPlayback.positionMs = endPosition;
        }
        sendReportLocked(endPosition, true);
    }

    /**
     * Called when the player is hidden/closed or when switching to a different video.
     */
    synchronized void onPlayerClosedOrVideoChanged() {
        flushLocked(true);
    }

    /**
     * Called when the video ID changes; flushes the previous downloaded video's exact position
     * before resetting for the new video.
     */
    synchronized void onVideoIdChanged(@Nullable String newVideoId) {
        if (trackedPlayback != null && !trackedPlayback.videoId.equals(newVideoId)) {
            flushLocked(true);
        }
    }

    private static boolean isDownloadPlayback(@Nullable String videoId, @Nullable String playlistId) {
        return videoId != null && !videoId.isEmpty() && DOWNLOADS_PLAYLIST_ID.equals(playlistId);
    }

    private void flushLocked(boolean clearTracked) {
        if (trackedPlayback != null) {
            sendReportLocked(trackedPlayback.positionMs, false);
        }
        if (clearTracked) {
            trackedPlayback = null;
        }
    }

    private boolean shouldReportPeriodicLocked() {
        if (trackedPlayback == null || trackedPlayback.positionMs < PERIODIC_REPORT_DELTA_MS) {
            return false;
        }
        Report latest = trackedPlayback.latestReport;
        return latest == null
                || Math.abs(trackedPlayback.positionMs - latest.positionMs) >= PERIODIC_REPORT_DELTA_MS;
    }

    private void sendReportLocked(long positionMs, boolean ended) {
        if (trackedPlayback == null || trackedPlayback.accountEpoch != accountEpoch.get() || (!ended && positionMs < MIN_REPORT_POSITION_MS)) {
            return;
        }
        Report latest = trackedPlayback.latestReport;
        if (latest != null && !latest.failed) {
            if (ended && latest.ended) {
                return;
            }
            if (!ended && Math.abs(positionMs - latest.positionMs) < MIN_REPORT_DELTA_MS) {
                return;
            }
        }

        Report report = new Report(trackedPlayback, Math.max(0L, positionMs), ended);
        trackedPlayback.latestReport = report;
        // Coalesce reports waiting for dispatch, keeping the latest position for this playback.
        pendingReports.removeIf(pending -> pending.playback == report.playback);
        pendingReports.addLast(report);
        dispatchLocked();
    }

    private synchronized void dispatchLocked() {
        if (inFlight != null) {
            return;
        }
        // Keep the queue intact across player close. The shared reconnect helper
        // deduplicates this stable callback and releases it on a validated network.
        if (!pendingReports.isEmpty() && deferUntilOnline.test(resumeReports)) {
            return;
        }
        // Do not submit queued playback from an earlier account or incognito session.
        while (!pendingReports.isEmpty()) {
            Report report = pendingReports.removeFirst();
            if (report.playback.accountEpoch != accountEpoch.get()) {
                continue;
            }
            inFlight = report;
            int attempt = ++report.attempts;
            reportSink.report(report.playback.videoId, report.positionMs,
                    success -> onReportResult(report, attempt, success));
            return;
        }
    }

    private synchronized void onReportResult(Report report, int attempt, boolean success) {
        if (inFlight != report || report.attempts != attempt) {
            return;
        }
        inFlight = null;
        if (!success) {
            report.failed = true;
            // Retry once even if the player has closed. A newer queued position supersedes
            // the failed report. Serial dispatch prevents an older retry overwriting it.
            if (report.attempts == 1 && report.playback.latestReport == report) {
                report.failed = false;
                pendingReports.addFirst(report);
            }
        }
        dispatchLocked();
    }
}
