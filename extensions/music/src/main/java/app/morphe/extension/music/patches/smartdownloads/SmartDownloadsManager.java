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
import android.media.ThumbnailUtils;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.io.File;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.music.patches.lyrics.DownloadLyricsSync;
import app.morphe.extension.music.patches.smartdownloads.SmartCleanupEngine.CleanupMode;
import app.morphe.extension.music.patches.smartdownloads.SmartCleanupEngine.StorageMode;
import app.morphe.extension.music.patches.smartdownloads.sync.SmartSyncManager;
import app.morphe.extension.music.patches.smartdownloads.sync.SmartSyncPayload;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.OfflineVideoExporter;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;

/**
 * Counts the plays of the songs, downloads the songs that are played often,
 * and removes the downloaded songs that are no longer played or are over the limits.
 * <p>
 * The tracks are read and written on one background thread, except for the changes made in the settings.
 */
public final class SmartDownloadsManager {

    public static final int MIN_MAX_SONGS = 40;
    public static final int MIN_MAX_STORAGE_MB = 250;

    private static final long BYTES_PER_MB = 1024L * 1024L;

    /**
     * Part of the length of a song that has to be played for the play to count.
     */
    private static final double VALID_PLAY_RATIO = 0.65;
    /**
     * A song that starts again from the beginning after this part of it was played counts as a new play.
     */
    private static final double LOOP_RESET_MIN_RATIO = 0.55;
    private static final long LOOP_RESET_MAX_POSITION_MS = 5000;
    private static final long TICK_INTERVAL_MS = 1000;
    private static final long MAX_TICK_DELTA_MS = 2500;

    private static final int MIN_PLAY_THRESHOLD = 1;
    private static final double EXPLICIT_DEFAULT_SCORE = 50.0;
    private static final long MAINTENANCE_INTERVAL_MS = TimeUnit.MINUTES.toMillis(30);
    /**
     * Tracks that are not downloaded and were not played for this long are forgotten.
     */
    private static final long STALE_TRACK_DAYS = 90;
    /**
     * Songs that were only opened are kept at least this long, and otherwise until the end of the day.
     */
    private static final long ONLY_OPENED_MIN_AGE_MS = TimeUnit.HOURS.toMillis(1);
    private static final int THUMBNAIL_SIZE_PX = 120;
    /**
     * How long metadata of the next song can wait for its video id.
     */
    private static final long NEXT_SONG_METADATA_MAX_WAIT_MS = 2000;

    private static final String SERVICE_LIKE = "like/like";
    private static final String SERVICE_REMOVE_LIKE = "like/removelike";
    private static final String SERVICE_DISLIKE = "like/dislike";

    @Nullable
    private static volatile SmartDownloadsManager instance;

    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor();
    private final SmartDownloadStore store = new SmartDownloadStore();
    private final SmartDownloadWorker worker = new SmartDownloadWorker(this, executor);

    /**
     * The metadata of the media session can be published before the video id changes,
     * so it's kept with the video it belongs to.
     */
    private volatile String metadataVideoId = "";
    private volatile String metadataTitle = "";
    private volatile String metadataArtist = "";
    @Nullable
    private volatile Bitmap metadataThumbnail;
    @Nullable
    private Bitmap metadataArt;
    /**
     * Metadata of another song that came before its video id, held for the next video id.
     * Used only on the main thread.
     */
    @Nullable
    private MediaMetadata nextSongMetadata;
    private long nextSongMetadataUptimeMs;
    /**
     * Metadata of more than one other song came before the video id changed.
     */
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

    /**
     * Created when first used, so nothing runs while Smart downloads is off.
     */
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

    /**
     * Runs work of the dashboard on the thread that reads and writes the tracks, in the order it is started.
     */
    void execute(Runnable task) {
        executor.execute(() -> {
            try {
                task.run();
            } catch (Exception ex) {
                Logger.printException(() -> "execute failure", ex);
            }
        });
    }

    // region Settings.

    public static int getPlayThreshold() {
        return Math.max(MIN_PLAY_THRESHOLD, Settings.SMART_DOWNLOADS_PLAY_THRESHOLD.get());
    }

    public static int getMaxSongs() {
        return SeekBarPreference.clampToRange(Settings.SMART_DOWNLOADS_MAX_SONGS);
    }

    public static long getMaxStorageBytes() {
        return SeekBarPreference.clampToRange(Settings.SMART_DOWNLOADS_MAX_STORAGE) * BYTES_PER_MB;
    }

    private static StorageMode getStorageMode() {
        return Settings.SMART_DOWNLOADS_STORAGE_MODE.get();
    }

    private static CleanupMode getCleanupMode() {
        return Settings.SMART_DOWNLOADS_CLEANUP_MODE.get();
    }

    private static int getInactivityDays() {
        return Settings.SMART_DOWNLOADS_INACTIVITY_DAYS.get();
    }

    // endregion

    // region Playback.

    /**
     * Called on the main thread with the metadata of the media session.
     */
    void onMetadataUpdated(MediaMetadata metadata) {
        String mediaId = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID);
        final boolean hasMediaId = VideoInformation.isVideoId(mediaId);
        String videoId = hasMediaId ? mediaId : VideoInformation.getVideoId();
        if (!VideoInformation.isVideoId(videoId)) return;

        // On a skip the app publishes the next song before the video id changes. Without a
        // media id the only sign is a new title or artist for the same video id.
        if (!hasMediaId && videoId.equals(metadataVideoId)
                && isOtherSong(metadataTitle, metadataArtist, metadata)) {
            MediaMetadata held = nextSongMetadata;
            if (held != null && isOtherSong(getText(held, MediaMetadata.METADATA_KEY_TITLE),
                    getText(held, MediaMetadata.METADATA_KEY_ARTIST), metadata)) {
                // More than one song was skipped, and the next video id can be any of them.
                nextSongMetadataIsAmbiguous = true;
            }
            nextSongMetadata = metadata;
            nextSongMetadataUptimeMs = SystemClock.uptimeMillis();
            return;
        }

        clearNextSongMetadata();
        applyMetadata(metadata, videoId);
    }

    /**
     * @return The trimmed text, or an empty string if the metadata has no text for the key.
     */
    private static String getText(MediaMetadata metadata, String key) {
        String text = metadata.getString(key);
        return text == null ? "" : text.trim();
    }

    private static boolean isOtherSong(String title, String artist, MediaMetadata metadata) {
        if (title.isEmpty()) return false;

        String otherTitle = getText(metadata, MediaMetadata.METADATA_KEY_TITLE);
        if (!otherTitle.isEmpty() && !otherTitle.equals(title)) return true;

        String otherArtist = getText(metadata, MediaMetadata.METADATA_KEY_ARTIST);
        return !otherArtist.isEmpty() && !artist.isEmpty() && !otherArtist.equals(artist);
    }

    private void clearNextSongMetadata() {
        nextSongMetadata = null;
        nextSongMetadataIsAmbiguous = false;
    }

    /**
     * Applies the held metadata to the next video id if it came in time and belongs to one song.
     * Otherwise it's dropped, as it can't be told which song it belongs to.
     */
    private void applyNextSongMetadata(String newVideoId) {
        MediaMetadata nextSong = nextSongMetadata;
        if (nextSong == null) return;
        final boolean ambiguous = nextSongMetadataIsAmbiguous;
        clearNextSongMetadata();

        final long waitedMs = SystemClock.uptimeMillis() - nextSongMetadataUptimeMs;
        if (ambiguous || waitedMs > NEXT_SONG_METADATA_MAX_WAIT_MS || !VideoInformation.isVideoId(newVideoId)) {
            Logger.printDebug(() -> "Held metadata dropped, ambiguous: " + ambiguous + " waited: " + waitedMs + "ms");
            return;
        }
        applyMetadata(nextSong, newVideoId);
    }

    private void applyMetadata(MediaMetadata metadata, String videoId) {
        if (!videoId.equals(metadataVideoId)) {
            metadataVideoId = videoId;
            metadataTitle = "";
            metadataArtist = "";
            metadataThumbnail = null;
            metadataArt = null;
        }

        // The app publishes metadata without an artist between two calls for the same song,
        // so only text that is there is kept.
        String title = getText(metadata, MediaMetadata.METADATA_KEY_TITLE);
        String artist = getText(metadata, MediaMetadata.METADATA_KEY_ARTIST);
        if (!title.isEmpty()) metadataTitle = title;
        if (!artist.isEmpty()) metadataArtist = artist;

        Bitmap art = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (art == null) art = metadata.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (art != null && art != metadataArt && !art.isRecycled()) {
            // A small copy, as the app can recycle its bitmap.
            metadataArt = art;
            metadataThumbnail = Bitmap.createScaledBitmap(art, THUMBNAIL_SIZE_PX, THUMBNAIL_SIZE_PX, true);
        }

        String currentTitle = metadataTitle;
        String currentArtist = metadataArtist;
        Bitmap thumbnail = metadataThumbnail;
        executor.execute(() -> {
            try {
                store.recordOpened(videoId, System.currentTimeMillis(), currentTitle, currentArtist);
                if (thumbnail != null) store.saveThumbnail(videoId, thumbnail);
            } catch (Exception ex) {
                Logger.printException(() -> "recordOpened failure", ex);
            }
        });
    }

    void onLikeClicked(@Nullable String serviceName, @Nullable String videoId) {
        final boolean liked = SERVICE_LIKE.equals(serviceName);
        if (!liked && !SERVICE_REMOVE_LIKE.equals(serviceName) && !SERVICE_DISLIKE.equals(serviceName)) {
            return;
        }
        String likedVideoId = videoId != null && VideoInformation.isVideoId(videoId)
                ? videoId
                : VideoInformation.getVideoId();
        if (!VideoInformation.isVideoId(likedVideoId)) return;

        executor.execute(() -> {
            try {
                SmartDownloadTrack track = store.markLiked(likedVideoId, liked, System.currentTimeMillis(),
                        getMetadataTitle(likedVideoId), getMetadataArtist(likedVideoId));
                saveMetadataThumbnail(likedVideoId);
                worker.reprioritize(store, getPlayThreshold());

                if (liked && Settings.SMART_DOWNLOADS_LIKE_BOOST.get() && !track.isCached && !track.isExcluded) {
                    queue(likedVideoId, SmartDownloadTrack.PRIORITY_CRITICAL, track.recommendationScore);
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

        if (!Settings.SMART_DOWNLOADS.get()) return;
        worker.resume();

        final long now = System.currentTimeMillis();
        if (now - lastMaintenanceMs >= MAINTENANCE_INTERVAL_MS) {
            lastMaintenanceMs = now;
            executor.execute(() -> {
                runMaintenance();
                SmartSyncManager.runIfDue();
            });
        }
    }

    /**
     * Called on the main thread with the playback time of the playing song.
     */
    void onPlaybackTick(long currentPlaybackTimeMs) {
        String videoId = VideoInformation.getVideoId();
        if (!VideoInformation.isVideoId(videoId)) return;

        if (!videoId.equals(activeVideoId)) {
            onNewVideoId(videoId);
        }

        final long lengthMs = VideoInformation.getVideoLength();
        final long now = System.currentTimeMillis();

        // The song started again from the beginning, such as with repeat one.
        if (countedCurrentPlay && lengthMs > 0
                && currentPlaybackTimeMs >= 0 && currentPlaybackTimeMs <= LOOP_RESET_MAX_POSITION_MS
                && lastPlaybackPositionMs > (long) (lengthMs * LOOP_RESET_MIN_RATIO)) {
            accumulatedPlayMs = 0;
            countedCurrentPlay = false;
            lastTickWallMs = now;
        }
        lastPlaybackPositionMs = currentPlaybackTimeMs;

        if (countedCurrentPlay) return;

        // Time between two updates after a pause or a seek counts as one update.
        final long delta = now - lastTickWallMs;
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
            final int threshold = getPlayThreshold();
            worker.reprioritize(store, threshold);

            if (!track.isCached && !track.isExcluded && track.playCount >= threshold) {
                queue(videoId, SmartScoringEngine.computePriority(track, threshold), track.recommendationScore);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onValidPlay failure", ex);
        }
    }

    @Nullable
    private String getMetadataTitle(String videoId) {
        return videoId.equals(metadataVideoId) ? metadataTitle : null;
    }

    @Nullable
    private String getMetadataArtist(String videoId) {
        return videoId.equals(metadataVideoId) ? metadataArtist : null;
    }

    private void saveMetadataThumbnail(String videoId) {
        Bitmap thumbnail = metadataThumbnail;
        if (thumbnail != null && videoId.equals(metadataVideoId)) {
            store.saveThumbnail(videoId, thumbnail);
        }
    }

    // endregion

    // region Downloads.

    private void queue(String videoId, int priority, double score) {
        store.markQualified(videoId, priority);
        worker.enqueue(videoId, priority, score);
    }

    /**
     * Downloads a song with the highest priority.
     */
    public void requestDownload(String videoId) {
        requestDownload(videoId, null, null, false);
    }

    /**
     * @param recommended If the song is one of the recommendations or of the songs of Ask Music.
     */
    public void requestDownload(String videoId, @Nullable String title, @Nullable String artist, boolean recommended) {
        SmartDownloadTrack track = store.markRequested(
                videoId, SmartDownloadTrack.PRIORITY_CRITICAL, recommended, title, artist);
        worker.enqueue(videoId, SmartDownloadTrack.PRIORITY_CRITICAL,
                Math.max(track.recommendationScore, EXPLICIT_DEFAULT_SCORE));
    }

    /**
     * Turns Smart downloads on or off. The queue is kept while it's off.
     */
    public void setEnabled(boolean enabled) {
        Settings.SMART_DOWNLOADS.save(enabled);
        if (enabled) {
            worker.resume();
            SmartSyncManager.runIfDue();
        }
        SmartDownloadsToolbarButton.update();
    }

    void removeFromQueue(String videoId) {
        worker.removeFromQueue(videoId);
    }

    /**
     * @return If the download was canceled, which fails if it finished already
     *         or the app cannot remove songs right now.
     */
    boolean cancelDownload(String videoId) {
        SmartDownloadTrack track = store.getTrack(videoId);
        if (track == null || !track.isDownloading || !SmartDownloadsPatch.canRemoveTracks()) {
            return false;
        }
        evictTrack(videoId, str("morphe_music_smart_downloads_reason_canceled"));
        return true;
    }

    void onTrackDownloadStarted(String videoId) {
        store.markDownloading(videoId, System.currentTimeMillis());
    }

    void onTrackDownloadVerified(String videoId) {
        store.markCached(videoId, System.currentTimeMillis(), 0);
        SmartDownloadsToolbarButton.update();
        DownloadLyricsSync.onVideoDownloaded(videoId);
    }

    /**
     * Called when a queued song turns out to be saved already.
     * Songs the user saved are left alone, so they are never removed by Smart downloads.
     */
    void onTrackAlreadySaved(String videoId) {
        SmartDownloadTrack track = store.getTrack(videoId);
        if (track != null && track.isDownloading) {
            onTrackDownloadVerified(videoId);
        } else {
            Logger.printDebug(() -> "Song is saved by the user: " + videoId);
        }
    }

    void onTrackDownloadFailed(String videoId, String reason) {
        store.recordFailure(videoId, reason);
    }

    /**
     * Updates the songs that the app finished downloading, or that were removed in the app.
     */
    public void syncWithOfflineStorage() {
        for (SmartDownloadTrack track : store.getAllTracksSorted()) {
            if (!track.isCached && !track.isDownloading) continue;

            final boolean saved = OfflineVideoExporter.isExportable(track.videoId);
            if (track.isCached && !saved) {
                store.markEvicted(track.videoId, str("morphe_music_smart_downloads_reason_removed_in_app"));
            } else if (track.isDownloading && saved) {
                onTrackDownloadVerified(track.videoId);
            }
        }
    }

    // endregion

    // region Cleanup.

    /**
     * Forgets the songs of the previous days that were only opened.
     */
    void removeOnlyOpenedBeforeToday() {
        final long startOfDayMs = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
        removeOnlyOpened(Math.min(startOfDayMs, System.currentTimeMillis() - ONLY_OPENED_MIN_AGE_MS));
    }

    /**
     * Forgets all songs that were only opened.
     *
     * @return The number of songs that were forgotten.
     */
    int removeOnlyOpened() {
        return removeOnlyOpened(Long.MAX_VALUE);
    }

    private int removeOnlyOpened(long cutoffMs) {
        return store.removeOnlyOpened(cutoffMs, getQueuedIds());
    }

    private void runMaintenance() {
        try {
            syncWithOfflineStorage();
            removeOnlyOpenedBeforeToday();
            final long now = System.currentTimeMillis();
            store.removeStaleTracks(now - TimeUnit.DAYS.toMillis(STALE_TRACK_DAYS));

            if (!SmartDownloadsPatch.canRemoveTracks()) return;

            final int resetDays = Settings.SMART_DOWNLOADS_RESET_DAYS.get();
            if (resetDays > 0 && now - store.getLastPersonalizationResetMs() >= TimeUnit.DAYS.toMillis(resetDays)) {
                resetNow();
                return;
            }

            CleanupMode cleanupMode = getCleanupMode();
            if (cleanupMode == CleanupMode.NEVER) return;

            List<SmartDownloadTrack> tracks = store.getAllTracksSorted();
            if (cleanupMode == CleanupMode.AUTOMATIC) {
                String reason = str("morphe_music_smart_downloads_reason_inactive", getInactivityDays());
                for (SmartDownloadTrack track : SmartCleanupEngine.findInactiveTracks(
                        tracks, getInactivityDays(), getStorageMode(), now)) {
                    evictTrack(track.videoId, reason);
                }
                tracks = store.getAllTracksSorted();
            }

            String reason = str("morphe_music_smart_downloads_reason_limits");
            for (SmartDownloadTrack track : SmartCleanupEngine.findTracksOverLimits(
                    tracks, getMaxSongs(), getMaxStorageBytes(), getStorageMode(), false)) {
                evictTrack(track.videoId, reason);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "runMaintenance failure", ex);
        }
    }

    /**
     * Removes the least valuable songs if one more song would be over the limits.
     *
     * @return If there is room for one more song, which there is not if too many songs are pinned or protected.
     */
    boolean makeRoomForNewTrack() {
        List<SmartDownloadTrack> overLimits = SmartCleanupEngine.findTracksOverLimits(
                store.getAllTracksSorted(), getMaxSongs(), getMaxStorageBytes(), getStorageMode(), true);
        if (!hasRoomWithout(overLimits)) return false;
        if (overLimits.isEmpty()) return true;
        if (getCleanupMode() == CleanupMode.NEVER || !SmartDownloadsPatch.canRemoveTracks()) return false;

        String reason = str("morphe_music_smart_downloads_reason_limits");
        for (SmartDownloadTrack track : overLimits) {
            evictTrack(track.videoId, reason);
        }
        return true;
    }

    private boolean hasRoomWithout(List<SmartDownloadTrack> removed) {
        long bytes = getUsedStorageBytes() + SmartDownloadTrack.DEFAULT_ESTIMATED_BYTES;
        for (SmartDownloadTrack track : removed) {
            bytes -= track.effectiveSizeBytes();
        }
        return store.getCachedCount() - removed.size() < getMaxSongs() && bytes <= getStorageBudgetBytes();
    }

    public List<SmartDownloadTrack> getCleanupCandidates() {
        return SmartCleanupEngine.findCleanupCandidates(store.getAllTracksSorted(), getInactivityDays(),
                getMaxSongs(), getMaxStorageBytes(), getStorageMode(), System.currentTimeMillis());
    }

    /**
     * @return The number of removed songs, or -1 if the app cannot remove songs right now.
     */
    public int runManualCleanup() {
        if (!SmartDownloadsPatch.canRemoveTracks()) return -1;
        List<SmartDownloadTrack> candidates = getCleanupCandidates();
        String reason = str("morphe_music_smart_downloads_reason_manual");
        for (SmartDownloadTrack track : candidates) {
            evictTrack(track.videoId, reason);
        }
        return candidates.size();
    }

    private void evictTrack(String videoId, String reason) {
        SmartDownloadsPatch.removeTrack(videoId);
        store.markEvicted(videoId, reason);
        SmartDownloadsToolbarButton.update();
    }

    /**
     * Removes the download of a song that Smart downloads saved, and does nothing for songs the user saved.
     */
    private void removeDownloadIfManaged(String videoId) {
        SmartDownloadTrack track = store.getTrack(videoId);
        if (track != null && (track.isCached || track.isDownloading)) {
            SmartDownloadsPatch.removeTrack(videoId);
        }
    }

    /**
     * @return If the song was removed, which fails if the app cannot remove songs right now.
     */
    public boolean deleteTrack(String videoId) {
        if (!SmartDownloadsPatch.canRemoveTracks()) return false;
        worker.removeFromQueue(videoId);
        removeDownloadIfManaged(videoId);
        store.removeTrackCompletely(videoId);
        return true;
    }

    /**
     * @return If the song was excluded, which fails if the app cannot remove songs right now.
     */
    public boolean excludeTrack(String videoId) {
        if (!SmartDownloadsPatch.canRemoveTracks()) return false;
        worker.removeFromQueue(videoId);
        removeDownloadIfManaged(videoId);
        store.excludeTrack(videoId);
        return true;
    }

    /**
     * Removes all songs that are not pinned or protected, so the downloads are rebuilt from the next plays.
     *
     * @return If the songs were removed, which fails if the app cannot remove songs right now.
     */
    public boolean resetNow() {
        if (!SmartDownloadsPatch.canRemoveTracks()) return false;
        worker.clearQueue();
        for (String videoId : store.clearNonPinned(System.currentTimeMillis())) {
            SmartDownloadsPatch.removeTrack(videoId);
        }
        return true;
    }

    // endregion

    // region Tracks.

    /**
     * Pins or unpins a song. A pinned song is never removed, and is downloaded if it's not downloaded yet.
     *
     * @return If the song is pinned now.
     */
    public boolean togglePin(String videoId, @Nullable String title, @Nullable String artist) {
        final boolean pinned = store.togglePin(videoId, title, artist);
        if (pinned) {
            SmartDownloadTrack track = store.getTrack(videoId);
            if (track != null && !track.isCached && !track.isDownloading && !track.isExcluded) {
                requestDownload(videoId);
            }
        }
        return pinned;
    }

    public boolean toggleProtected(String videoId) {
        return store.toggleProtected(videoId);
    }

    @Nullable
    public SmartDownloadTrack getTrack(String videoId) {
        return store.getTrack(videoId);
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

    /**
     * @return The number of songs that are downloading or waiting in the queue.
     */
    public int getQueuedCount() {
        return worker.getPendingCount() + store.getDownloadingCount();
    }

    public List<SmartDownloadWorker.QueueItem> getPendingQueue() {
        return worker.getPendingSnapshot();
    }

    Set<String> getQueuedIds() {
        Set<String> queuedIds = new HashSet<>();
        for (SmartDownloadWorker.QueueItem item : worker.getPendingSnapshot()) {
            queuedIds.add(item.videoId);
        }
        return queuedIds;
    }

    public long getUsedStorageBytes() {
        return store.getTotalCachedStorageBytes();
    }

    static long getStorageBudgetBytes() {
        return SmartCleanupEngine.effectiveStorageBudgetBytes(getMaxStorageBytes(), getStorageMode());
    }

    /**
     * Saves the cover of a song that is downloaded before it was played.
     */
    void saveCover(String videoId, Bitmap cover) {
        store.saveThumbnail(videoId, ThumbnailUtils.extractThumbnail(cover, THUMBNAIL_SIZE_PX, THUMBNAIL_SIZE_PX));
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
    public SmartDownloadStore.RestoreResult importBackup() {
        SmartDownloadStore.RestoreResult result = store.importBackup();
        if (result == null) return null;
        requeueRestoredTracks(result);
        return result;
    }

    public SmartSyncPayload exportSyncPayload() {
        return store.exportSyncPayload(getQueuedIds());
    }

    /**
     * Adds the songs of a cloud backup, and downloads the songs that were downloaded or pinned.
     */
    public SmartDownloadStore.RestoreResult restoreSyncPayload(SmartSyncPayload backup) {
        SmartDownloadStore.RestoreResult result = store.restoreSyncPayload(backup, getQueuedIds());
        requeueRestoredTracks(result);
        return result;
    }

    private void requeueRestoredTracks(SmartDownloadStore.RestoreResult result) {
        final int threshold = getPlayThreshold();
        for (String videoId : result.requeueVideoIds) {
            SmartDownloadTrack track = store.getTrack(videoId);
            if (track != null) {
                worker.enqueue(videoId, SmartScoringEngine.computePriority(track, threshold),
                        track.recommendationScore);
            }
        }
    }

    public String getStatusSummary() {
        return str("morphe_music_smart_downloads_status_summary_format",
                store.getCachedCount(), getMaxSongs(),
                getUsedStorageBytes() / BYTES_PER_MB, getMaxStorageBytes() / BYTES_PER_MB,
                store.getPinnedCount());
    }

    // endregion
}
