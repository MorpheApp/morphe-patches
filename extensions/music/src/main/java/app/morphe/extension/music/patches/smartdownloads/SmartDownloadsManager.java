package app.morphe.extension.music.patches.smartdownloads;

import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.widget.Toast;

import androidx.annotation.NonNull;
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

public final class SmartDownloadsManager {

    private static final double VALID_PLAY_RATIO = 0.65;
    private static final long TICK_INTERVAL_MS = 1000L;
    public static final int MIN_CAPACITY = 40;

    private static final SmartDownloadsManager INSTANCE = new SmartDownloadsManager();

    private final SmartDownloadStore store = new SmartDownloadStore();
    private final SmartDownloadWorker worker = new SmartDownloadWorker(this);
    private final ExecutorService maintenanceExecutor = Executors.newSingleThreadExecutor();

    private volatile String activeVideoId = "";
    private volatile String activeTitle = "";
    private volatile String activeArtist = "";
    private volatile long accumulatedPlayMs = 0L;
    private volatile long lastTickWallMs = 0L;
    private volatile long lastPlaybackPosMs = 0L;
    private volatile boolean countedCurrentPlay = false;

    private SmartDownloadsManager() {
        VideoInformation.addVideoIdListener(this::onNewVideoId);
    }

    public static SmartDownloadsManager getInstance() {
        return INSTANCE;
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
        return Math.max(3, parseIntSafe(Settings.SMART_DOWNLOADS_PLAY_THRESHOLD.get(), 3));
    }

    public static int getMaxCapacity() {
        return Math.max(MIN_CAPACITY, parseIntSafe(Settings.SMART_DOWNLOADS_MAX_SONGS.get(), 60));
    }

    public static long getMaxStorageBytes() {
        int mb = Math.max(SmartCleanupEngine.MIN_STORAGE_MB,
                parseIntSafe(Settings.SMART_DOWNLOADS_MAX_STORAGE_MB.get(), 1024));
        return mb * 1024L * 1024L;
    }

    @NonNull
    public static String getOptimizationMode() {
        String mode = Settings.SMART_DOWNLOADS_OPTIMIZATION_MODE.get();
        return mode != null && !mode.isBlank() ? mode : SmartCleanupEngine.OPT_BALANCED;
    }

    @NonNull
    public static String getCleanupMode() {
        String mode = Settings.SMART_DOWNLOADS_CLEANUP_MODE.get();
        return mode != null && !mode.isBlank() ? mode : SmartCleanupEngine.CLEANUP_AUTO;
    }

    public static int getInactivityDays() {
        return parseIntSafe(Settings.SMART_DOWNLOADS_INACTIVITY_DAYS.get(), 14);
    }

    public static int getRePersonalizeDays() {
        return parseIntSafe(Settings.SMART_DOWNLOADS_REPERSONALIZE_DAYS.get(), 0);
    }

    private static int parseIntSafe(@Nullable String value, int fallback) {
        if (value == null || value.isBlank()) return fallback;
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    public void syncWithOfflineStorage() {
        try {
            for (SmartDownloadTrack t : store.getAllTracksSorted()) {
                boolean offlineReady = OfflineVideoExporter.isExportable(t.videoId);
                if (t.isCached && !offlineReady) {
                    store.markEvicted(t.videoId, "Removed from YT Music Downloads");
                } else if (t.isDownloading && offlineReady) {
                    store.markCached(t.videoId, System.currentTimeMillis(), 0L);
                }
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "SmartDownloads: syncWithOfflineStorage skipped", ex);
        }
    }

    public void onMetadataUpdated(@Nullable MediaMetadata metadata) {
        if (metadata == null) return;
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

        boolean liked = "like/like".equals(serviceName);
        boolean unliked = "like/removelike".equals(serviceName) || "like/dislike".equals(serviceName);
        if (!liked && !unliked) return;

        long now = System.currentTimeMillis();
        SmartDownloadTrack track = store.markLiked(vid, liked, now, activeTitle, activeArtist);
        worker.reprioritize(store, getPlayThreshold());

        if (liked && isLikeBoostEnabled() && !track.isCached && !track.isExcluded) {
            int prio = SmartDownloadTrack.PRIORITY_CRITICAL;
            store.markQualified(vid, prio);
            worker.enqueue(vid, prio, track.recommendationScore);
            Utils.runOnMainThreadNowOrLater(() -> {
                if (Utils.getContext() != null) {
                    Toast.makeText(Utils.getContext(), "Smart Cache: Queued liked song", Toast.LENGTH_SHORT).show();
                }
            });
        }
    }

    private void onNewVideoId(@NonNull String videoId) {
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

    public void onPlaybackTick(long currentPlaybackTimeMs) {
        if (!isEnabled()) return;
        String videoId = VideoInformation.getVideoId();
        if (videoId.isEmpty() || !VideoInformation.isVideoId(videoId)) return;

        if (!videoId.equals(activeVideoId)) {
            onNewVideoId(videoId);
        }

        long lengthMs = VideoInformation.getVideoLength();

        if (countedCurrentPlay && lengthMs > 0
                && currentPlaybackTimeMs >= 0 && currentPlaybackTimeMs <= 5000L
                && lastPlaybackPosMs > (long) (lengthMs * 0.55)) {
            accumulatedPlayMs = 0L;
            countedCurrentPlay = false;
            lastTickWallMs = System.currentTimeMillis();
        }
        lastPlaybackPosMs = currentPlaybackTimeMs;

        if (countedCurrentPlay) return;

        long now = System.currentTimeMillis();
        long delta = now - lastTickWallMs;
        lastTickWallMs = now;
        if (delta > 0 && delta <= 2500L) {
            accumulatedPlayMs += delta;
        } else {
            accumulatedPlayMs += TICK_INTERVAL_MS;
        }

        if (lengthMs > 0 && accumulatedPlayMs >= (long) (lengthMs * VALID_PLAY_RATIO)) {
            countedCurrentPlay = true;
            onValidPlayCompleted(videoId, now);
        }
    }

    private void onValidPlayCompleted(@NonNull String videoId, long nowMs) {
        SmartDownloadTrack track = store.recordValidPlay(videoId, nowMs, activeTitle, activeArtist);
        worker.reprioritize(store, getPlayThreshold());

        if (!track.isCached && !track.isExcluded && track.playCount >= getPlayThreshold()) {
            int priority = SmartScoringEngine.computePriority(track, false, getPlayThreshold());
            store.markQualified(videoId, priority);
            worker.enqueue(videoId, priority, track.recommendationScore);
        }
    }

    public void requestExplicitDownload(@NonNull String videoId) {
        SmartDownloadTrack track = store.getTrack(videoId);
        double score = track != null ? track.recommendationScore : 50.0;
        store.markQualified(videoId, SmartDownloadTrack.PRIORITY_CRITICAL);
        worker.enqueue(videoId, SmartDownloadTrack.PRIORITY_CRITICAL, score);
    }

    public void runMaintenance() {
        syncWithOfflineStorage();
        long now = System.currentTimeMillis();

        int resetDays = getRePersonalizeDays();
        if (resetDays > 0 && now - store.getLastPersonalizationResetMs() >= TimeUnit.DAYS.toMillis(resetDays)) {
            rePersonalizeNow();
            return;
        }

        String cleanupMode = getCleanupMode();
        if (SmartCleanupEngine.CLEANUP_AUTO.equals(cleanupMode)) {
            for (SmartDownloadTrack t : SmartCleanupEngine.findInactivityCandidates(
                    store, getInactivityDays(), getOptimizationMode(), now)) {
                evictTrack(t.videoId, "Inactive (" + getInactivityDays() + "d)");
            }
        }

        if (!SmartCleanupEngine.CLEANUP_NEVER.equals(cleanupMode)) {
            for (SmartDownloadTrack t : SmartCleanupEngine.findCapacityEvictionCandidates(
                    store, getMaxCapacity(), getMaxStorageBytes(), getOptimizationMode(), false, now)) {
                evictTrack(t.videoId, "Storage / Cap optimization");
            }
        }
    }

    public void ensureCapacityForNewTrack() {
        long now = System.currentTimeMillis();
        for (SmartDownloadTrack t : SmartCleanupEngine.findCapacityEvictionCandidates(
                store, getMaxCapacity(), getMaxStorageBytes(), getOptimizationMode(), true, now)) {
            evictTrack(t.videoId, "Capacity limit");
        }
    }

    public int runManualCleanupNow() {
        List<SmartDownloadTrack> candidates = previewCleanupCandidates();
        for (SmartDownloadTrack t : candidates) {
            evictTrack(t.videoId, "Manual cleanup");
        }
        return candidates.size();
    }

    public List<SmartDownloadTrack> previewCleanupCandidates() {
        return SmartCleanupEngine.previewCleanupCandidates(
                store, getInactivityDays(), getMaxCapacity(), getMaxStorageBytes(),
                getOptimizationMode(), System.currentTimeMillis());
    }

    private void evictTrack(@NonNull String videoId, @NonNull String reason) {
        SmartDownloadsPatch.dispatchOfflineRemove(videoId);
        store.markEvicted(videoId, reason);
    }

    public void deleteSingleTrack(@NonNull String videoId) {
        worker.removeFromQueue(videoId);
        SmartDownloadsPatch.dispatchOfflineRemove(videoId);
        store.removeTrackCompletely(videoId);
    }

    public void excludeTrack(@NonNull String videoId) {
        worker.removeFromQueue(videoId);
        SmartDownloadsPatch.dispatchOfflineRemove(videoId);
        store.excludeTrack(videoId);
    }

    void onTrackDownloadStarted(@NonNull String videoId) {
        store.markDownloading(videoId, System.currentTimeMillis());
    }

    void onTrackDownloadVerified(@NonNull String videoId) {
        store.markCached(videoId, System.currentTimeMillis(), 0L);
    }

    void onTrackDownloadFailed(@NonNull String videoId, @NonNull String reason) {
        store.recordFailure(videoId, reason);
    }

    public void rePersonalizeNow() {
        worker.clearQueue();
        for (String videoId : store.clearNonPinned(System.currentTimeMillis())) {
            SmartDownloadsPatch.dispatchOfflineRemove(videoId);
        }
    }

    public boolean togglePin(@NonNull String videoId, @Nullable String title, @Nullable String artist) {
        return store.togglePin(videoId, title, artist);
    }

    public boolean toggleProtected(@NonNull String videoId) {
        return store.toggleProtected(videoId);
    }

    public boolean isPinned(@NonNull String videoId) {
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
        long budget = SmartCleanupEngine.effectiveStorageBudgetBytes(getMaxStorageBytes(), getOptimizationMode());
        return Math.max(0L, budget - getUsedStorageBytes());
    }

    @Nullable
    public File getThumbnailFile(@NonNull String videoId) {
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
                int prio = SmartScoringEngine.computePriority(t, false, getPlayThreshold());
                worker.enqueue(vid, prio, t.recommendationScore);
            }
        }
        return result;
    }

    public String getStatusSummary() {
        long usedMb = getUsedStorageBytes() / (1024L * 1024L);
        long maxMb = getMaxStorageBytes() / (1024L * 1024L);
        return store.getCachedCount() + "/" + getMaxCapacity() + " songs • "
                + usedMb + "/" + maxMb + " MB • "
                + store.getPinnedCount() + " pinned";
    }
}
