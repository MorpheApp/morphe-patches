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
import android.os.StatFs;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.io.File;
import java.util.Calendar;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.music.patches.lyrics.DownloadLyricsSync;
import app.morphe.extension.music.patches.smartdownloads.SmartCleanupEngine.CleanupMode;
import app.morphe.extension.music.patches.smartdownloads.SmartCleanupEngine.StorageMode;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.OfflineVideoExporter;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;

public final class SmartDownloadsManager {

    public static final int MIN_MAX_SONGS = 40;
    public static final int MIN_MAX_STORAGE_MB = 250;

    private static final long BYTES_PER_MB = 1024L * 1024L;
    private static final double VALID_PLAY_RATIO = 0.65;
    private static final double LOOP_RESET_MIN_RATIO = 0.55;
    private static final long LOOP_RESET_MAX_POSITION_MS = 5000;
    private static final long TICK_INTERVAL_MS = 1000;
    private static final long MAX_TICK_DELTA_MS = 2500;
    private static final int MIN_PLAY_THRESHOLD = 1;
    private static final double EXPLICIT_DEFAULT_SCORE = 50.0;
    private static final long MAINTENANCE_INTERVAL_MS = TimeUnit.MINUTES.toMillis(30);
    private static final long STALE_TRACK_DAYS = 90;
    private static final int THUMBNAIL_SIZE_PX = 120;
    private static final long NEXT_SONG_METADATA_MAX_WAIT_MS = 2000;

    private static final String SERVICE_LIKE = "like/like";
    private static final String SERVICE_REMOVE_LIKE = "like/removelike";
    private static final String SERVICE_DISLIKE = "like/dislike";

    @Nullable private static volatile SmartDownloadsManager instance;

    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor();
    private final SmartDownloadStore store = new SmartDownloadStore();
    private final SmartDownloadWorker worker = new SmartDownloadWorker(this, executor);

    private volatile String metadataVideoId = "";
    private volatile String metadataTitle = "";
    private volatile String metadataArtist = "";
    @Nullable private volatile Bitmap metadataThumbnail;
    @Nullable private Bitmap metadataArt;
    @Nullable private MediaMetadata nextSongMetadata;
    private long nextSongMetadataUptimeMs;
    private boolean nextSongMetadataIsAmbiguous;

    private volatile String activeVideoId = "";
    private long accumulatedPlayMs;
    private long lastTickWallMs;
    private long lastPlaybackPositionMs;
    private boolean countedCurrentPlay;
    private volatile long lastMaintenanceMs;

    private SmartDownloadsManager() {
        VideoInformation.addVideoIdListener(this::onNewVideoId);
    }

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

    public static int getPlayThreshold() { return Math.max(MIN_PLAY_THRESHOLD, Settings.SMART_DOWNLOADS_PLAY_THRESHOLD.get()); }
    public static int getMaxSongs() { return SeekBarPreference.clampToRange(Settings.SMART_DOWNLOADS_MAX_SONGS); }
    public static long getMaxStorageBytes() { return SeekBarPreference.clampToRange(Settings.SMART_DOWNLOADS_MAX_STORAGE) * BYTES_PER_MB; }
    private static StorageMode getStorageMode() { return Settings.SMART_DOWNLOADS_STORAGE_MODE.get(); }
    private static CleanupMode getCleanupMode() { return Settings.SMART_DOWNLOADS_CLEANUP_MODE.get(); }
    private static int getInactivityDays() { return Settings.SMART_DOWNLOADS_INACTIVITY_DAYS.get(); }

    void onMetadataUpdated(MediaMetadata metadata) {
        String mediaId = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID);
        boolean hasMediaId = VideoInformation.isVideoId(mediaId);
        String videoId = hasMediaId ? mediaId : VideoInformation.getVideoId();
        if (!VideoInformation.isVideoId(videoId)) return;

        if (!hasMediaId && videoId.equals(metadataVideoId) && isOtherSong(metadataTitle, metadataArtist, metadata)) {
            MediaMetadata held = nextSongMetadata;
            if (held != null && isOtherSong(getText(held, MediaMetadata.METADATA_KEY_TITLE),
                    getText(held, MediaMetadata.METADATA_KEY_ARTIST), metadata)) {
                nextSongMetadataIsAmbiguous = true;
            }
            nextSongMetadata = metadata;
            nextSongMetadataUptimeMs = SystemClock.uptimeMillis();
            return;
        }
        clearNextSongMetadata();
        applyMetadata(metadata, videoId);
    }

    private static String getText(MediaMetadata m, String key) {
        String text = m.getString(key);
        return text == null ? "" : text.trim();
    }

    private static boolean isOtherSong(String title, String artist, MediaMetadata m) {
        if (title.isEmpty()) return false;
        String otherTitle = getText(m, MediaMetadata.METADATA_KEY_TITLE);
        if (!otherTitle.isEmpty() && !otherTitle.equals(title)) return true;
        String otherArtist = getText(m, MediaMetadata.METADATA_KEY_ARTIST);
        return !otherArtist.isEmpty() && !artist.isEmpty() && !otherArtist.equals(artist);
    }

    private void clearNextSongMetadata() {
        nextSongMetadata = null;
        nextSongMetadataIsAmbiguous = false;
    }

    private void applyNextSongMetadata(String newVideoId) {
        MediaMetadata nextSong = nextSongMetadata;
        if (nextSong == null) return;
        boolean ambiguous = nextSongMetadataIsAmbiguous;
        clearNextSongMetadata();
        long waited = SystemClock.uptimeMillis() - nextSongMetadataUptimeMs;
        if (!ambiguous && waited <= NEXT_SONG_METADATA_MAX_WAIT_MS && VideoInformation.isVideoId(newVideoId)) {
            applyMetadata(nextSong, newVideoId);
        }
    }

    private void applyMetadata(MediaMetadata metadata, String videoId) {
        if (!videoId.equals(metadataVideoId)) {
            metadataVideoId = videoId;
            metadataTitle = "";
            metadataArtist = "";
            metadataThumbnail = null;
            metadataArt = null;
        }
        String title = getText(metadata, MediaMetadata.METADATA_KEY_TITLE);
        String artist = getText(metadata, MediaMetadata.METADATA_KEY_ARTIST);
        if (!title.isEmpty()) metadataTitle = title;
        if (!artist.isEmpty()) metadataArtist = artist;

        Bitmap art = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (art == null) art = metadata.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (art != null && art != metadataArt && !art.isRecycled()) {
            metadataArt = art;
            metadataThumbnail = Bitmap.createScaledBitmap(art, THUMBNAIL_SIZE_PX, THUMBNAIL_SIZE_PX, true);
        }

        String curTitle = metadataTitle, curArtist = metadataArtist;
        Bitmap thumb = metadataThumbnail;
        long now = System.currentTimeMillis();
        executor.execute(() -> {
            try {
                store.recordOpened(videoId, now, curTitle, curArtist);
                if (thumb != null) store.saveThumbnail(videoId, thumb);
            } catch (Exception ex) {
                Logger.printException(() -> "recordOpened failure", ex);
            }
        });
    }

    void onLikeClicked(@Nullable String serviceName, @Nullable String videoId) {
        boolean liked = SERVICE_LIKE.equals(serviceName);
        if (!liked && !SERVICE_REMOVE_LIKE.equals(serviceName) && !SERVICE_DISLIKE.equals(serviceName)) return;
        String likedId = videoId != null && VideoInformation.isVideoId(videoId) ? videoId : VideoInformation.getVideoId();
        if (!VideoInformation.isVideoId(likedId)) return;

        executor.execute(() -> {
            try {
                SmartDownloadTrack track = store.markLiked(likedId, liked, System.currentTimeMillis(),
                        getMetadataTitle(likedId), getMetadataArtist(likedId));
                saveMetadataThumbnail(likedId);
                worker.reprioritize(store, getPlayThreshold());
                if (liked && Settings.SMART_DOWNLOADS_LIKE_BOOST.get() && !track.isCached && !track.isExcluded) {
                    queue(likedId, SmartDownloadTrack.PRIORITY_CRITICAL, track.recommendationScore);
                    Utils.showToastShort(str("morphe_music_smart_downloads_toast_queued_like"));
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onLikeClicked failure", ex);
            }
        });
    }

    private void onNewVideoId(String videoId) {
        Utils.runOnMainThreadNowOrLater(() -> applyNextSongMetadata(videoId));
        activeVideoId = videoId;
        accumulatedPlayMs = 0;
        lastTickWallMs = System.currentTimeMillis();
        lastPlaybackPositionMs = 0;
        countedCurrentPlay = false;

        if (Settings.SMART_DOWNLOADS.get()) {
            resumePendingQueue();
            long now = System.currentTimeMillis();
            if (now - lastMaintenanceMs >= MAINTENANCE_INTERVAL_MS) {
                lastMaintenanceMs = now;
                executor.execute(this::runMaintenance);
            }
        }
    }

    void onPlaybackTick(long currentPlaybackTimeMs) {
        String videoId = VideoInformation.getVideoId();
        if (!VideoInformation.isVideoId(videoId)) return;
        if (!videoId.equals(activeVideoId)) onNewVideoId(videoId);

        long lengthMs = VideoInformation.getVideoLength();
        long now = System.currentTimeMillis();
        if (countedCurrentPlay && lengthMs > 0
                && currentPlaybackTimeMs >= 0 && currentPlaybackTimeMs <= LOOP_RESET_MAX_POSITION_MS
                && lastPlaybackPositionMs > (long) (lengthMs * LOOP_RESET_MIN_RATIO)) {
            accumulatedPlayMs = 0;
            countedCurrentPlay = false;
            lastTickWallMs = now;
        }
        lastPlaybackPositionMs = currentPlaybackTimeMs;
        if (countedCurrentPlay) return;

        long delta = now - lastTickWallMs;
        lastTickWallMs = now;
        accumulatedPlayMs += delta > 0 && delta <= MAX_TICK_DELTA_MS ? delta : TICK_INTERVAL_MS;

        if (lengthMs > 0 && accumulatedPlayMs >= (long) (lengthMs * VALID_PLAY_RATIO)) {
            countedCurrentPlay = true;
            executor.execute(() -> onValidPlay(videoId, now));
        }
    }

    private void onValidPlay(String videoId, long nowMs) {
        try {
            SmartDownloadTrack track = store.recordValidPlay(videoId, nowMs,
                    getMetadataTitle(videoId), getMetadataArtist(videoId));
            saveMetadataThumbnail(videoId);
            int threshold = getPlayThreshold();
            worker.reprioritize(store, threshold);
            if (!track.isCached && !track.isExcluded && track.playCount >= threshold) {
                queue(videoId, SmartScoringEngine.computePriority(track, threshold), track.recommendationScore);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onValidPlay failure", ex);
        }
    }

    @Nullable private String getMetadataTitle(String videoId) { return videoId.equals(metadataVideoId) ? metadataTitle : null; }
    @Nullable private String getMetadataArtist(String videoId) { return videoId.equals(metadataVideoId) ? metadataArtist : null; }

    private void saveMetadataThumbnail(String videoId) {
        Bitmap thumb = metadataThumbnail;
        if (thumb != null && videoId.equals(metadataVideoId)) store.saveThumbnail(videoId, thumb);
    }

    private void queue(String videoId, int priority, double score) {
        store.markQualified(videoId, priority);
        worker.enqueue(videoId, priority, score);
    }

    public void resumePendingQueue() { worker.resumeIfNeeded(); }

    public void requestDownload(String videoId) {
        requestDownload(videoId, null, null, SmartDownloadTrack.SOURCE_NORMAL);
    }

    public void requestDownload(String videoId, @Nullable String title, @Nullable String artist, String source) {
        SmartDownloadTrack track = store.markExplicitRequest(
                videoId, SmartDownloadTrack.PRIORITY_CRITICAL, source, title, artist);
        worker.enqueue(videoId, SmartDownloadTrack.PRIORITY_CRITICAL,
                track.recommendationScore > 0 ? track.recommendationScore : EXPLICIT_DEFAULT_SCORE);
    }

    public void removeFromQueue(String videoId) { worker.removeFromQueue(videoId); }

    public boolean cancelActiveDownload(String videoId) {
        worker.removeFromQueue(videoId);
        SmartDownloadTrack track = store.getTrack(videoId);
        if (track == null || !track.isDownloading || !SmartDownloadsPatch.canRemoveTracks()) {
            return false;
        }
        SmartDownloadsPatch.removeTrack(videoId);
        store.markEvicted(videoId, str("morphe_music_smart_downloads_v4_reason_cancelled"));
        return true;
    }

    public void saveRecommendationThumbnail(String videoId, @Nullable Bitmap thumbnail) {
        if (thumbnail == null || thumbnail.isRecycled()) return;
        executor.execute(() -> {
            try {
                store.saveThumbnail(videoId, Bitmap.createScaledBitmap(
                        thumbnail, THUMBNAIL_SIZE_PX, THUMBNAIL_SIZE_PX, true));
            } catch (Exception ex) {
                Logger.printException(() -> "saveRecommendationThumbnail failure", ex);
            }
        });
    }

    void onTrackDownloadStarted(String videoId) { store.markDownloading(videoId, System.currentTimeMillis()); }

    void onTrackDownloadVerified(String videoId) {
        store.markCached(videoId, System.currentTimeMillis(), 0);
        DownloadLyricsSync.onVideoDownloaded(videoId);
    }

    void onTrackAlreadySaved(String videoId) {
        SmartDownloadTrack track = store.getTrack(videoId);
        if (track != null && track.isDownloading) onTrackDownloadVerified(videoId);
        else Logger.printDebug(() -> "Song is saved by the user: " + videoId);
    }

    void onTrackDownloadFailed(String videoId, String reason) { store.recordFailure(videoId, reason); }

    public void syncWithOfflineStorage() {
        for (SmartDownloadTrack track : store.getAllTracksSorted()) {
            if (!track.isCached && !track.isDownloading) continue;
            boolean saved = OfflineVideoExporter.isExportable(track.videoId);
            if (track.isCached && !saved) {
                store.markEvicted(track.videoId, str("morphe_music_smart_downloads_reason_removed_in_app"));
            } else if (track.isDownloading && saved) {
                onTrackDownloadVerified(track.videoId);
            }
        }
    }

    public int pruneUnplayedDaily() {
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return store.removeUnplayedBefore(Math.min(cal.getTimeInMillis(),
                System.currentTimeMillis() - TimeUnit.HOURS.toMillis(1)));
    }

    public int clearUnplayedOpened() { return store.removeUnplayedBefore(Long.MAX_VALUE); }

    private void runMaintenance() {
        try {
            syncWithOfflineStorage();
            pruneUnplayedDaily();
            long now = System.currentTimeMillis();
            store.removeStaleTracks(now - TimeUnit.DAYS.toMillis(STALE_TRACK_DAYS));
            if (!SmartDownloadsPatch.canRemoveTracks()) return;

            int resetDays = Settings.SMART_DOWNLOADS_RESET_DAYS.get();
            if (resetDays > 0 && now - store.getLastPersonalizationResetMs() >= TimeUnit.DAYS.toMillis(resetDays)) {
                resetNow();
                return;
            }
            CleanupMode cleanupMode = getCleanupMode();
            if (cleanupMode == CleanupMode.NEVER) return;

            List<SmartDownloadTrack> tracks = store.getAllTracksSorted();
            if (cleanupMode == CleanupMode.AUTOMATIC) {
                String reason = str("morphe_music_smart_downloads_reason_inactive", getInactivityDays());
                for (SmartDownloadTrack t : SmartCleanupEngine.findInactiveTracks(
                        tracks, getInactivityDays(), getStorageMode(), now)) {
                    evictTrack(t.videoId, reason);
                }
                tracks = store.getAllTracksSorted();
            }
            String reason = str("morphe_music_smart_downloads_reason_limits");
            for (SmartDownloadTrack t : SmartCleanupEngine.findTracksOverLimits(
                    tracks, getMaxSongs(), getMaxStorageBytes(), getStorageMode(), false)) {
                evictTrack(t.videoId, reason);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "runMaintenance failure", ex);
        }
    }

    private boolean hasRoomForNewTrack() {
        long budget = SmartCleanupEngine.effectiveStorageBudgetBytes(getMaxStorageBytes(), getStorageMode());
        return store.getCachedCount() < getMaxSongs()
                && (store.getTotalCachedStorageBytes() + SmartDownloadTrack.DEFAULT_ESTIMATED_BYTES) <= budget;
    }

    boolean makeRoomForNewTrack() {
        if (hasRoomForNewTrack()) return true;
        if (getCleanupMode() == CleanupMode.NEVER || !SmartDownloadsPatch.canRemoveTracks()) return false;

        List<SmartDownloadTrack> overLimits = SmartCleanupEngine.findTracksOverLimits(
                store.getAllTracksSorted(), getMaxSongs(), getMaxStorageBytes(), getStorageMode(), true);
        String reason = str("morphe_music_smart_downloads_reason_limits");
        for (SmartDownloadTrack track : overLimits) evictTrack(track.videoId, reason);
        return hasRoomForNewTrack();
    }

    public List<SmartDownloadTrack> getCleanupCandidates() {
        return SmartCleanupEngine.findCleanupCandidates(store.getAllTracksSorted(), getInactivityDays(),
                getMaxSongs(), getMaxStorageBytes(), getStorageMode(), System.currentTimeMillis());
    }

    public int runManualCleanup() {
        if (!SmartDownloadsPatch.canRemoveTracks()) return -1;
        List<SmartDownloadTrack> candidates = getCleanupCandidates();
        String reason = str("morphe_music_smart_downloads_reason_manual");
        for (SmartDownloadTrack track : candidates) evictTrack(track.videoId, reason);
        return candidates.size();
    }

    private void evictTrack(String videoId, String reason) {
        SmartDownloadsPatch.removeTrack(videoId);
        store.markEvicted(videoId, reason);
    }

    private void removeDownloadIfManaged(String videoId) {
        SmartDownloadTrack track = store.getTrack(videoId);
        if (track != null && (track.isCached || track.isDownloading)) SmartDownloadsPatch.removeTrack(videoId);
    }

    public boolean deleteTrack(String videoId) {
        if (!SmartDownloadsPatch.canRemoveTracks()) return false;
        worker.removeFromQueue(videoId);
        removeDownloadIfManaged(videoId);
        store.removeTrackCompletely(videoId);
        return true;
    }

    public boolean excludeTrack(String videoId) {
        if (!SmartDownloadsPatch.canRemoveTracks()) return false;
        worker.removeFromQueue(videoId);
        removeDownloadIfManaged(videoId);
        store.excludeTrack(videoId);
        return true;
    }

    public boolean resetNow() {
        if (!SmartDownloadsPatch.canRemoveTracks()) return false;
        worker.clearQueue();
        for (String videoId : store.clearNonPinned(System.currentTimeMillis())) {
            SmartDownloadsPatch.removeTrack(videoId);
        }
        return true;
    }

    public boolean togglePin(String videoId, @Nullable String title, @Nullable String artist) {
        boolean pinned = store.togglePin(videoId, title, artist);
        if (pinned) {
            SmartDownloadTrack track = store.getTrack(videoId);
            if (track != null && !track.isCached && !track.isDownloading && !track.isExcluded) {
                requestDownload(videoId);
            }
        }
        return pinned;
    }

    public boolean toggleProtected(String videoId) { return store.toggleProtected(videoId); }
    public boolean isPinned(String videoId) { return store.isPinned(videoId); }
    @Nullable public SmartDownloadTrack getTrack(String videoId) { return store.getTrack(videoId); }
    public List<SmartDownloadTrack> getAllTracksSorted() { return store.getAllTracksSorted(); }
    public List<SmartDownloadStore.ActivityEvent> getActivityLog() { return store.getActivityLog(); }
    public int getCachedCount() { return store.getCachedCount(); }
    public int getDownloadingCount() { return store.getDownloadingCount(); }
    public int getPinnedCount() { return store.getPinnedCount(); }
    public int getPendingCount() { return worker.getPendingCount(); }
    public List<SmartDownloadWorker.QueueItem> getPendingQueue() { return worker.getPendingSnapshot(); }
    public long getUsedStorageBytes() { return store.getTotalCachedStorageBytes(); }

    public long getRemainingStorageBytes() {
        long budget = SmartCleanupEngine.effectiveStorageBudgetBytes(getMaxStorageBytes(), getStorageMode());
        return Math.max(0, budget - getUsedStorageBytes());
    }

    public long getAvailableDeviceBytes() { return SmartDownloadWorker.getAvailableDeviceBytes(); }
    public long getTotalDeviceBytes() { return new StatFs(Utils.getContext().getFilesDir().getAbsolutePath()).getTotalBytes(); }
    @Nullable public File getThumbnailFile(String videoId) { return store.getThumbnailFile(videoId); }
    @Nullable public String exportBackup() { return store.exportBackup(); }

    @Nullable
    public SmartDownloadStore.RestoreResult importBackup() {
        SmartDownloadStore.RestoreResult result = store.importBackup();
        if (result == null) return null;
        int threshold = getPlayThreshold();
        for (String videoId : result.requeueVideoIds) {
            SmartDownloadTrack track = store.getTrack(videoId);
            if (track != null) {
                worker.enqueue(videoId, SmartScoringEngine.computePriority(track, threshold), track.recommendationScore);
            }
        }
        return result;
    }

    public String getStatusSummary() {
        return str("morphe_music_smart_downloads_status_summary_format",
                store.getCachedCount(), getMaxSongs(),
                getUsedStorageBytes() / BYTES_PER_MB, getMaxStorageBytes() / BYTES_PER_MB,
                store.getPinnedCount());
    }
}
