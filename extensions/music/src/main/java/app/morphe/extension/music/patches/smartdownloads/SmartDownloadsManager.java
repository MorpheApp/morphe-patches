/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5782
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches.smartdownloads;

import static app.morphe.extension.shared.StringRef.str;

import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.widget.Toast;

import androidx.annotation.Nullable;

import java.io.File;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.OfflineVideoExporter;

/**
 * Coordinates playback tracking, scoring, priority queuing, cleanup, and offline synchronization.
 */
public final class SmartDownloadsManager {

    private static final double VALID_PLAY_RATIO = 0.65;
    private static final double LOOP_RESET_MIN_RATIO = 0.55;
    private static final long LOOP_RESET_MAX_POS_MS = 5000L;
    private static final long TICK_INTERVAL_MS = 1000L;
    private static final long MAX_TICK_DELTA_MS = 2500L;
    private static final long BYTES_PER_MB = 1024L * 1024L;

    public static final int MIN_CAPACITY = 40;
    private static final int DEFAULT_CAPACITY = 60;
    private static final int MIN_PLAY_THRESHOLD = 3;
    private static final int DEFAULT_STORAGE_MB = 1024;
    private static final int DEFAULT_INACTIVITY_DAYS = 14;
    private static final double EXPLICIT_DEFAULT_SCORE = 50.0;

    private static volatile SmartDownloadsManager instance;

    private final SmartDownloadStore store = new SmartDownloadStore();
    private final SmartDownloadWorker worker = new SmartDownloadWorker(this);
    private final ExecutorService maintenanceExecutor = Executors.newSingleThreadExecutor();

    private volatile String activeVideoId = "";
    private volatile String activeTitle = "";
    private volatile String activeArtist = "";
    private volatile long accumulatedPlayMs;
    private volatile long lastTickWallMs;
    private volatile long lastPlaybackPosMs;
    private volatile boolean countedCurrentPlay;

    private SmartDownloadsManager() {
        VideoInformation.addVideoIdListener(this::onNewVideoId);
    }

    /** Lazy singleton so disabled settings allocate no threads or listeners. */
    public static SmartDownloadsManager getInstance() {
        SmartDownloadsManager current = instance;
        if (current == null) {
            synchronized (SmartDownloadsManager.class) {
                current = instance;
                if (current == null) {
                    current = new SmartDownloadsManager();
                    instance = current;
                }
            }
        }
        return current;
    }

    public static boolean isEnabled() {
        return Settings.SMART_DOWNLOADS_ENABLED.get();
    }

    public static boolean isWifiOnly() {
        return Settings.SMART_DOWNLOADS_WIFI_ONLY.get();
    }

    public static boolean isBatteryGuardEnabled() {
        return Settings.SMART_DOWNLOADS_BATTERY_GUARD.get();
    }

    public static boolean isLikeBoostEnabled() {
        return Settings.SMART_DOWNLOADS_LIKE_BOOST.get();
    }

    public static int getPlayThreshold() {
        return Math.max(MIN_PLAY_THRESHOLD, parseIntSafe(Settings.SMART_DOWNLOADS_PLAY_THRESHOLD.get(), MIN_PLAY_THRESHOLD));
    }

    public static int getMaxCapacity() {
        return Math.max(MIN_CAPACITY, parseIntSafe(Settings.SMART_DOWNLOADS_MAX_SONGS.get(), DEFAULT_CAPACITY));
    }

    public static long getMaxStorageBytes() {
        final int mb = Math.max(SmartCleanupEngine.MIN_STORAGE_MB,
                parseIntSafe(Settings.SMART_DOWNLOADS_MAX_STORAGE_MB.get(), DEFAULT_STORAGE_MB));
        return mb * BYTES_PER_MB;
    }

    public static String getOptimizationMode() {
        String mode = Settings.SMART_DOWNLOADS_OPTIMIZATION_MODE.get();
        return mode != null && !mode.isBlank() ? mode : SmartCleanupEngine.OPT_BALANCED;
    }

    public static String getCleanupMode() {
        String mode = Settings.SMART_DOWNLOADS_CLEANUP_MODE.get();
        return mode != null && !mode.isBlank() ? mode : SmartCleanupEngine.CLEANUP_AUTO;
    }

    public static int getInactivityDays() {
        return parseIntSafe(Settings.SMART_DOWNLOADS_INACTIVITY_DAYS.get(), DEFAULT_INACTIVITY_DAYS);
    }

    public static int getRePersonalizeDays() {
        return parseIntSafe(Settings.SMART_DOWNLOADS_REPERSONALIZE_DAYS.get(), 0);
    }

    private static int parseIntSafe(@Nullable String value, final int fallback) {
        if (value == null || value.isBlank()) return fallback;
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException ex) {
            Logger.printDebug(() -> "SmartDownloadsManager: invalid integer setting: " + value, ex);
            return fallback;
        }
    }

    public void syncWithOfflineStorage() {
        try {
            for (SmartDownloadTrack t : store.getAllTracksSorted()) {
                final boolean offlineReady = OfflineVideoExporter.isExportable(t.videoId);
                if (t.isCached && !offlineReady) {
                    store.markEvicted(t.videoId, str("morphe_smart_downloads_reason_removed_ytm"));
                } else if (t.isDownloading && offlineReady) {
                    store.markCached(t.videoId, System.currentTimeMillis(), 0L);
                }
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "SmartDownloadsManager: syncWithOfflineStorage skipped", ex);
        }
    }

    public void onMetadataUpdated(@Nullable MediaMetadata metadata) {
        if (!isEnabled() || metadata == null) return;
        String title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE);
        String artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST);
        String mediaId = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID);

        if (title != null && !title.isBlank()) activeTitle = title.trim();
        if (artist != null && !artist.isBlank()) activeArtist = artist.trim();

        String vid = (mediaId != null && VideoInformation.isVideoId(mediaId))
                ? mediaId
                : VideoInformation.getVideoId();
        if (vid != null && VideoInformation.isVideoId(vid)) {
            store.updateMetadata(vid, activeTitle, activeArtist);
            Bitmap art = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
            if (art == null) art = metadata.getBitmap(MediaMetadata.METADATA_KEY_ART);
            if (art != null) store.saveThumbnailAsync(vid, art);
        }
    }

    public void onLikeClicked(@Nullable String serviceName, @Nullable String videoId) {
        if (!isEnabled()) return;
        String vid = (videoId != null && VideoInformation.isVideoId(videoId))
                ? videoId
                : VideoInformation.getVideoId();
        if (vid == null || !VideoInformation.isVideoId(vid)) return;

        final boolean liked = "like/like".equals(serviceName);
        final boolean unliked = "like/removelike".equals(serviceName) || "like/dislike".equals(serviceName);
        if (!liked && !unliked) return;

        final long now = System.currentTimeMillis();
        SmartDownloadTrack track = store.markLiked(vid, liked, now, activeTitle, activeArtist);
        worker.reprioritize(store, getPlayThreshold());

        if (liked && isLikeBoostEnabled() && !track.isCached && !track.isExcluded) {
            final int prio = SmartDownloadTrack.PRIORITY_CRITICAL;
            store.markQualified(vid, prio);
            worker.enqueue(vid, prio, track.recommendationScore);
            Utils.runOnMainThreadNowOrLater(() -> {
                if (Utils.getContext() != null) {
                    Toast.makeText(Utils.getContext(),
                            str("morphe_smart_downloads_toast_queued_like"),
                            Toast.LENGTH_SHORT).show();
                }
            });
        }
    }

    private void onNewVideoId(String videoId) {
        activeVideoId = videoId;
        activeTitle = "";
        activeArtist = "";
        accumulatedPlayMs = 0L;
        lastTickWallMs = System.currentTimeMillis();
        lastPlaybackPosMs = 0L;
        countedCurrentPlay = false;

        if (isEnabled()) {
            maintenanceExecutor.submit(this::runMaintenance);
        }
    }

    public void onPlaybackTick(final long currentPlaybackTimeMs) {
        if (!isEnabled()) return;
        String videoId = VideoInformation.getVideoId();
        if (videoId.isEmpty() || !VideoInformation.isVideoId(videoId)) return;

        if (!videoId.equals(activeVideoId)) {
            onNewVideoId(videoId);
        }

        final long lengthMs = VideoInformation.getVideoLength();

        if (countedCurrentPlay && lengthMs > 0L
                && currentPlaybackTimeMs >= 0L && currentPlaybackTimeMs <= LOOP_RESET_MAX_POS_MS
                && lastPlaybackPosMs > (long) (lengthMs * LOOP_RESET_MIN_RATIO)) {
            accumulatedPlayMs = 0L;
            countedCurrentPlay = false;
            lastTickWallMs = System.currentTimeMillis();
        }
        lastPlaybackPosMs = currentPlaybackTimeMs;

        if (countedCurrentPlay) return;

        final long now = System.currentTimeMillis();
        final long delta = now - lastTickWallMs;
        lastTickWallMs = now;
        if (delta > 0L && delta <= MAX_TICK_DELTA_MS) {
            accumulatedPlayMs += delta;
        } else {
            accumulatedPlayMs += TICK_INTERVAL_MS;
        }

        if (lengthMs > 0L && accumulatedPlayMs >= (long) (lengthMs * VALID_PLAY_RATIO)) {
            countedCurrentPlay = true;
            onValidPlayCompleted(videoId, now);
        }
    }

    private void onValidPlayCompleted(String videoId, final long nowMs) {
        SmartDownloadTrack track = store.recordValidPlay(videoId, nowMs, activeTitle, activeArtist);
        worker.reprioritize(store, getPlayThreshold());

        if (!track.isCached && !track.isExcluded && track.playCount >= getPlayThreshold()) {
            final int priority = SmartScoringEngine.computePriority(track, false, getPlayThreshold());
            store.markQualified(videoId, priority);
            worker.enqueue(videoId, priority, track.recommendationScore);
        }
    }

    public void requestExplicitDownload(String videoId) {
        SmartDownloadTrack track = store.getTrack(videoId);
        final double score = track != null ? track.recommendationScore : EXPLICIT_DEFAULT_SCORE;
        store.markQualified(videoId, SmartDownloadTrack.PRIORITY_CRITICAL);
        worker.enqueue(videoId, SmartDownloadTrack.PRIORITY_CRITICAL, score);
    }

    public void runMaintenance() {
        syncWithOfflineStorage();
        final long now = System.currentTimeMillis();

        final int resetDays = getRePersonalizeDays();
        if (resetDays > 0 && now - store.getLastPersonalizationResetMs() >= TimeUnit.DAYS.toMillis(resetDays)) {
            rePersonalizeNow();
            return;
        }

        String cleanupMode = getCleanupMode();
        if (SmartCleanupEngine.CLEANUP_AUTO.equals(cleanupMode)) {
            for (SmartDownloadTrack t : SmartCleanupEngine.findInactivityCandidates(
                    store, getInactivityDays(), getOptimizationMode(), now)) {
                evictTrack(t.videoId, str("morphe_smart_downloads_reason_inactive", getInactivityDays()));
            }
        }

        if (!SmartCleanupEngine.CLEANUP_NEVER.equals(cleanupMode)) {
            for (SmartDownloadTrack t : SmartCleanupEngine.findCapacityEvictionCandidates(
                    store, getMaxCapacity(), getMaxStorageBytes(), getOptimizationMode(), false, now)) {
                evictTrack(t.videoId, str("morphe_smart_downloads_reason_storage"));
            }
        }
    }

    public void ensureCapacityForNewTrack() {
        final long now = System.currentTimeMillis();
        for (SmartDownloadTrack t : SmartCleanupEngine.findCapacityEvictionCandidates(
                store, getMaxCapacity(), getMaxStorageBytes(), getOptimizationMode(), true, now)) {
            evictTrack(t.videoId, str("morphe_smart_downloads_reason_capacity"));
        }
    }

    public int runManualCleanupNow() {
        List<SmartDownloadTrack> candidates = previewCleanupCandidates();
        for (SmartDownloadTrack t : candidates) {
            evictTrack(t.videoId, str("morphe_smart_downloads_reason_manual"));
        }
        return candidates.size();
    }

    public List<SmartDownloadTrack> previewCleanupCandidates() {
        return SmartCleanupEngine.previewCleanupCandidates(
                store, getInactivityDays(), getMaxCapacity(), getMaxStorageBytes(),
                getOptimizationMode(), System.currentTimeMillis());
    }

    private void evictTrack(String videoId, String reason) {
        SmartDownloadsPatch.dispatchOfflineRemove(videoId);
        store.markEvicted(videoId, reason);
    }

    public void deleteSingleTrack(String videoId) {
        worker.removeFromQueue(videoId);
        SmartDownloadsPatch.dispatchOfflineRemove(videoId);
        store.removeTrackCompletely(videoId);
    }

    public void excludeTrack(String videoId) {
        worker.removeFromQueue(videoId);
        SmartDownloadsPatch.dispatchOfflineRemove(videoId);
        store.excludeTrack(videoId);
    }

    void onTrackDownloadStarted(String videoId) {
        store.markDownloading(videoId, System.currentTimeMillis());
    }

    void onTrackDownloadVerified(String videoId) {
        store.markCached(videoId, System.currentTimeMillis(), 0L);
    }

    void onTrackDownloadFailed(String videoId, String reason) {
        store.recordFailure(videoId, reason);
    }

    public void rePersonalizeNow() {
        worker.clearQueue();
        for (String videoId : store.clearNonPinned(System.currentTimeMillis())) {
            SmartDownloadsPatch.dispatchOfflineRemove(videoId);
        }
    }

    public boolean togglePin(String videoId, @Nullable String title, @Nullable String artist) {
        return store.togglePin(videoId, title, artist);
    }

    public boolean toggleProtected(String videoId) {
        return store.toggleProtected(videoId);
    }

    public boolean isPinned(String videoId) {
        return store.isPinned(videoId);
    }

    public List<SmartDownloadTrack> getAllTracksSorted() {
        return store.getAllTracksSorted();
    }

    public List<SmartDownloadStore.ActivityEvent> getActivityLog() {
        return store.getActivityLog();
    }

    public int getPendingCount() {
        return worker.getPendingCount();
    }

    public List<SmartDownloadWorker.QueueItem> getPendingQueue() {
        return worker.getPendingSnapshot();
    }

    public long getUsedStorageBytes() {
        return store.getTotalCachedStorageBytes();
    }

    public long getRemainingStorageBytes() {
        final long budget = SmartCleanupEngine.effectiveStorageBudgetBytes(getMaxStorageBytes(), getOptimizationMode());
        return Math.max(0L, budget - getUsedStorageBytes());
    }

    @Nullable
    public File getThumbnailFile(String videoId) {
        return store.getThumbnailFile(videoId);
    }

    @Nullable
    public String exportBackup() {
        return store.exportBackup();
    }

    @Nullable
    public SmartDownloadStore.RestoreResult importBackupAndRevalidate() {
        SmartDownloadStore.RestoreResult result = store.importBackup();
        if (result == null) return null;
        for (String vid : result.requeueVideoIds) {
            SmartDownloadTrack t = store.getTrack(vid);
            if (t != null) {
                final int prio = SmartScoringEngine.computePriority(t, false, getPlayThreshold());
                worker.enqueue(vid, prio, t.recommendationScore);
            }
        }
        return result;
    }

    public String getStatusSummary() {
        final long usedMb = getUsedStorageBytes() / BYTES_PER_MB;
        final long maxMb = getMaxStorageBytes() / BYTES_PER_MB;
        return str("morphe_smart_downloads_status_summary_fmt",
                store.getCachedCount(), getMaxCapacity(), usedMb, maxMb, store.getPinnedCount());
    }
}
