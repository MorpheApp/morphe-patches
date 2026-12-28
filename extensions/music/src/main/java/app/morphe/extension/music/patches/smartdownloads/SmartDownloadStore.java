/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5782
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches.smartdownloads;

import static app.morphe.extension.shared.StringRef.str;

import android.graphics.Bitmap;
import android.os.Environment;
import android.util.AtomicFile;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.music.patches.smartdownloads.sync.SmartSyncPayload;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.utils.AtomicFiles;
import app.morphe.extension.shared.utils.JsonUtils;
import app.morphe.extension.shared.utils.StreamUtils;

public final class SmartDownloadStore {

    private static final int BACKUP_SCHEMA_VERSION = 3;
    private static final int MAX_ACTIVITY_EVENTS = 60;
    private static final int THUMBNAIL_JPEG_QUALITY = 82;
    private static final int BACKUP_JSON_INDENT = 2;

    private static final String DIR_NAME = "SmartDownloads";
    private static final String THUMBS_DIR = "thumbs";
    private static final String INDEX_FILE = "index.json";
    private static final String BACKUP_FILE = "Morphe_SmartDownloads_Backup.json";

    public static final class ActivityEvent {
        public final String type;
        public final String videoId;
        public final String label;
        public final String detail;
        public final long timestampMs;

        public ActivityEvent(String type, String videoId, String label, String detail, final long timestampMs) {
            this.type = type;
            this.videoId = videoId;
            this.label = label;
            this.detail = detail;
            this.timestampMs = timestampMs;
        }

        public JSONObject toJson() throws Exception {
            JSONObject obj = new JSONObject();
            obj.put("type", type);
            obj.put("videoId", videoId);
            obj.put("label", label);
            obj.put("detail", detail);
            obj.put("timestampMs", timestampMs);
            return obj;
        }

        public static ActivityEvent fromJson(JSONObject obj) {
            return new ActivityEvent(
                    obj.optString("type", "INFO"),
                    obj.optString("videoId", ""),
                    obj.optString("label", ""),
                    obj.optString("detail", ""),
                    obj.optLong("timestampMs", 0L)
            );
        }
    }

    public static final class RestoreResult {
        public final int restoredCount;
        public final List<String> requeueVideoIds;

        public RestoreResult(final int restoredCount, List<String> requeueVideoIds) {
            this.restoredCount = restoredCount;
            this.requeueVideoIds = requeueVideoIds;
        }
    }

    private final Map<String, SmartDownloadTrack> tracks = new HashMap<>();
    private final List<ActivityEvent> activityLog = new ArrayList<>();
    private long lastPersonalizationResetMs;
    private boolean loaded;

    private void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        AtomicFile file = indexFile();
        if (file == null || !file.getBaseFile().exists()) {
            lastPersonalizationResetMs = System.currentTimeMillis();
            return;
        }
        try {
            String json = AtomicFiles.readText(file);
            if (json.isEmpty()) return;
            JSONObject root = new JSONObject(json);
            lastPersonalizationResetMs = root.optLong("lastPersonalizationResetMs", System.currentTimeMillis());
            JSONArray array = root.optJSONArray("tracks");
            final long now = System.currentTimeMillis();
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    SmartDownloadTrack track = SmartDownloadTrack.fromJson(array.getJSONObject(i));
                    track.recommendationScore = SmartScoringEngine.computeRecommendationScore(track, now);
                    tracks.put(track.videoId, track);
                }
            }
            JSONArray actArray = root.optJSONArray("activity");
            if (actArray != null) {
                for (int i = 0; i < actArray.length(); i++) {
                    activityLog.add(ActivityEvent.fromJson(actArray.getJSONObject(i)));
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "SmartDownloadStore: failed to load index.json", ex);
        }
    }

    public void saveThumbnail(String videoId, Bitmap thumbnail) {
        synchronized (this) {
            ensureLoaded();
            if (!tracks.containsKey(videoId)) return;
        }
        File file = getThumbnailFile(videoId);
        if (file == null || file.exists()) return;
        try (FileOutputStream out = new FileOutputStream(file)) {
            thumbnail.compress(Bitmap.CompressFormat.JPEG, THUMBNAIL_JPEG_QUALITY, out);
        } catch (Exception ex) {
            Logger.printException(() -> "saveThumbnail failure: " + videoId, ex);
        }
    }

    @Nullable
    public File getThumbnailFile(String videoId) {
        File storeDir = storeDirectory();
        if (storeDir == null) return null;
        File dir = new File(storeDir, THUMBS_DIR);
        if (!dir.exists() && !dir.mkdirs()) return null;
        return new File(dir, videoId + ".jpg");
    }

    private void deleteThumbnail(String videoId) {
        File thumb = getThumbnailFile(videoId);
        if (thumb != null && thumb.exists()) {
            Utils.deleteQuietly(thumb);
        }
    }

    synchronized void recordOpened(String videoId, final long nowMs, @Nullable String title, @Nullable String artist) {
        ensureLoaded();
        final boolean added = !tracks.containsKey(videoId);
        if (added && (title == null || title.isBlank())) return;

        SmartDownloadTrack track = getOrCreateLocked(videoId, nowMs);
        final boolean renamed = updateNames(track, title, artist);
        if (track.isOnlyOpened()) track.lastPlayedMs = nowMs;
        if (added || renamed) saveLocked();
    }

    private static boolean updateNames(SmartDownloadTrack track, @Nullable String title, @Nullable String artist) {
        boolean changed = false;
        if (title != null && !title.isBlank() && !title.equals(track.title)) {
            track.title = title;
            changed = true;
        }
        if (artist != null && !artist.isBlank() && !artist.equals(track.artist)) {
            track.artist = artist;
            changed = true;
        }
        return changed;
    }

    public synchronized SmartDownloadTrack recordValidPlay(String videoId, final long nowMs,
                                                           @Nullable String title, @Nullable String artist) {
        ensureLoaded();
        SmartDownloadTrack track = getOrCreateLocked(videoId, nowMs);
        updateNames(track, title, artist);

        final long dayEpoch = nowMs / TimeUnit.DAYS.toMillis(1L);
        if (track.lastActiveDayEpoch != dayEpoch) {
            track.activeDayCount++;
            track.lastActiveDayEpoch = dayEpoch;
        }
        track.playCount++;
        track.lastPlayedMs = nowMs;
        track.isExcluded = false;
        track.recommendationScore = SmartScoringEngine.computeRecommendationScore(track, nowMs);
        saveLocked();
        return copyOf(track);
    }

    public synchronized SmartDownloadTrack markLiked(String videoId, final boolean liked, final long nowMs,
                                                       @Nullable String title, @Nullable String artist) {
        ensureLoaded();
        SmartDownloadTrack track = getOrCreateLocked(videoId, nowMs);
        updateNames(track, title, artist);
        track.isLiked = liked;
        if (liked) track.isExcluded = false;
        track.recommendationScore = SmartScoringEngine.computeRecommendationScore(track, nowMs);
        saveLocked();
        return copyOf(track);
    }

    public synchronized void markQualified(String videoId, final int priority) {
        ensureLoaded();
        SmartDownloadTrack track = tracks.get(videoId);
        if (track == null) return;
        track.priorityLevel = priority;
        addActivityLocked("QUALIFIED", videoId, track.displayName(),
                str("morphe_music_smart_downloads_activity_score", track.recommendationScore),
                System.currentTimeMillis());
        saveLocked();
    }

    synchronized SmartDownloadTrack markRequested(String videoId, final int priority, final boolean recommended,
                                                  @Nullable String title, @Nullable String artist) {
        ensureLoaded();
        final long now = System.currentTimeMillis();
        SmartDownloadTrack track = getOrCreateLocked(videoId, now);
        updateNames(track, title, artist);
        if (recommended) track.isRecommended = true;
        track.isExcluded = false;
        track.priorityLevel = priority;
        track.recommendationScore = SmartScoringEngine.computeRecommendationScore(track, now);
        addActivityLocked("QUALIFIED", videoId, track.displayName(),
                recommended
                        ? str("morphe_music_smart_downloads_activity_recommended")
                        : str("morphe_music_smart_downloads_activity_score", track.recommendationScore),
                now);
        saveLocked();
        return copyOf(track);
    }

    public synchronized void markDownloading(String videoId, final long nowMs) {
        ensureLoaded();
        SmartDownloadTrack track = getOrCreateLocked(videoId, nowMs);
        track.isDownloading = true;
        track.isCached = false;
        track.failureReason = "";
        saveLocked();
    }

    public synchronized void markCached(String videoId, final long nowMs, final long sizeBytes) {
        ensureLoaded();
        SmartDownloadTrack track = getOrCreateLocked(videoId, nowMs);
        track.isDownloading = false;
        track.isCached = true;
        track.cachedAtMs = nowMs;
        track.sizeBytes = sizeBytes;
        track.retryCount = 0;
        track.failureReason = "";
        track.recommendationScore = SmartScoringEngine.computeRecommendationScore(track, nowMs);
        addActivityLocked("CACHED", videoId, track.displayName(),
                str("morphe_music_smart_downloads_activity_verified"), nowMs);
        saveLocked();
    }

    public synchronized void recordFailure(String videoId, String reason) {
        ensureLoaded();
        SmartDownloadTrack track = tracks.get(videoId);
        if (track == null) return;
        track.isDownloading = false;
        track.isCached = false;
        track.retryCount++;
        track.failureReason = reason;
        addActivityLocked("FAILED", videoId, track.displayName(), reason, System.currentTimeMillis());
        saveLocked();
    }

    public synchronized void markEvicted(String videoId, String reason) {
        ensureLoaded();
        SmartDownloadTrack track = tracks.get(videoId);
        if (track != null) {
            track.isDownloading = false;
            track.isCached = false;
            track.cachedAtMs = 0L;
            track.sizeBytes = 0L;
            track.playCount = 0;
            track.recommendationScore = SmartScoringEngine.computeRecommendationScore(track, System.currentTimeMillis());
            addActivityLocked("REMOVED", videoId, track.displayName(), reason, System.currentTimeMillis());
            saveLocked();
        }
    }

    public synchronized void removeTrackCompletely(String videoId) {
        ensureLoaded();
        SmartDownloadTrack removed = tracks.remove(videoId);
        if (removed != null) {
            deleteThumbnail(videoId);
            addActivityLocked("REMOVED", videoId, removed.displayName(),
                    str("morphe_music_smart_downloads_activity_removed_user"), System.currentTimeMillis());
            saveLocked();
        }
    }

    public synchronized void excludeTrack(String videoId) {
        ensureLoaded();
        SmartDownloadTrack track = tracks.get(videoId);
        if (track != null) {
            track.isDownloading = false;
            track.isCached = false;
            track.isPinned = false;
            track.isProtected = false;
            track.isExcluded = true;
            track.cachedAtMs = 0L;
            addActivityLocked("REMOVED", videoId, track.displayName(),
                    str("morphe_music_smart_downloads_activity_excluded_user"), System.currentTimeMillis());
            saveLocked();
        }
    }

    public synchronized boolean togglePin(String videoId, @Nullable String title, @Nullable String artist) {
        ensureLoaded();
        SmartDownloadTrack track = getOrCreateLocked(videoId, System.currentTimeMillis());
        updateNames(track, title, artist);
        track.isPinned = !track.isPinned;
        saveLocked();
        return track.isPinned;
    }

    public synchronized boolean toggleProtected(String videoId) {
        ensureLoaded();
        SmartDownloadTrack track = getOrCreateLocked(videoId, System.currentTimeMillis());
        track.isProtected = !track.isProtected;
        saveLocked();
        return track.isProtected;
    }

    public synchronized boolean isPinned(String videoId) {
        ensureLoaded();
        SmartDownloadTrack track = tracks.get(videoId);
        return track != null && track.isPinned;
    }

    @Nullable
    public synchronized SmartDownloadTrack getTrack(String videoId) {
        ensureLoaded();
        SmartDownloadTrack track = tracks.get(videoId);
        return track != null ? copyOf(track) : null;
    }

    public synchronized int getCachedCount() {
        ensureLoaded();
        int count = 0;
        for (SmartDownloadTrack t : tracks.values()) if (t.isCached) count++;
        return count;
    }

    synchronized int getDownloadingCount() {
        ensureLoaded();
        int count = 0;
        for (SmartDownloadTrack t : tracks.values()) if (t.isDownloading) count++;
        return count;
    }

    public synchronized int getPinnedCount() {
        ensureLoaded();
        int count = 0;
        for (SmartDownloadTrack t : tracks.values()) if (t.isPinned) count++;
        return count;
    }

    public synchronized long getTotalCachedStorageBytes() {
        ensureLoaded();
        long total = 0L;
        for (SmartDownloadTrack t : tracks.values()) {
            if (t.isCached) total += t.effectiveSizeBytes();
        }
        return total;
    }

    public synchronized List<SmartDownloadTrack> getAllTracksSorted() {
        ensureLoaded();
        final long now = System.currentTimeMillis();
        List<SmartDownloadTrack> list = new ArrayList<>(tracks.size());
        for (SmartDownloadTrack t : tracks.values()) {
            t.recommendationScore = SmartScoringEngine.computeRecommendationScore(t, now);
            list.add(copyOf(t));
        }
        list.sort((a, b) -> {
            if (a.isPinned != b.isPinned) return a.isPinned ? -1 : 1;
            if (a.isCached != b.isCached) return a.isCached ? -1 : 1;
            final int scoreCmp = Double.compare(b.recommendationScore, a.recommendationScore);
            if (scoreCmp != 0) return scoreCmp;
            return Long.compare(b.lastPlayedMs, a.lastPlayedMs);
        });
        return list;
    }

    public synchronized List<ActivityEvent> getActivityLog() {
        ensureLoaded();
        return new ArrayList<>(activityLog);
    }

    public synchronized long getLastPersonalizationResetMs() {
        ensureLoaded();
        return lastPersonalizationResetMs;
    }

    public synchronized void removeStaleTracks(long cutoffMs) {
        ensureLoaded();
        boolean changed = false;
        Iterator<SmartDownloadTrack> iterator = tracks.values().iterator();
        while (iterator.hasNext()) {
            SmartDownloadTrack track = iterator.next();
            if (!track.isCached && !track.isDownloading && !track.isEvictionProtected()
                    && !track.isLiked && !track.isExcluded && track.lastPlayedMs < cutoffMs) {
                deleteThumbnail(track.videoId);
                iterator.remove();
                changed = true;
            }
        }
        if (changed) saveLocked();
    }

    synchronized int removeOnlyOpened(final long cutoffMs, Set<String> queuedIds) {
        ensureLoaded();
        int removed = 0;
        Iterator<SmartDownloadTrack> iterator = tracks.values().iterator();
        while (iterator.hasNext()) {
            SmartDownloadTrack track = iterator.next();
            if (track.isOnlyOpened() && track.lastPlayedMs < cutoffMs && !queuedIds.contains(track.videoId)) {
                deleteThumbnail(track.videoId);
                iterator.remove();
                removed++;
            }
        }
        if (removed > 0) saveLocked();
        return removed;
    }

    public synchronized List<String> clearNonPinned(final long nowMs) {
        ensureLoaded();
        List<String> toDelete = new ArrayList<>();
        Iterator<Map.Entry<String, SmartDownloadTrack>> it = tracks.entrySet().iterator();
        while (it.hasNext()) {
            SmartDownloadTrack t = it.next().getValue();
            if (t.isEvictionProtected()) continue;
            if (t.isCached || t.isDownloading) toDelete.add(t.videoId);
            deleteThumbnail(t.videoId);
            it.remove();
        }
        lastPersonalizationResetMs = nowMs;
        addActivityLocked("REMOVED", "",
                str("morphe_music_smart_downloads_activity_reset_title"),
                str("morphe_music_smart_downloads_activity_reset_detail"),
                nowMs);
        saveLocked();
        return toDelete;
    }

    public synchronized SmartSyncPayload exportSyncPayload() {
        ensureLoaded();
        SmartSyncPayload payload = new SmartSyncPayload();
        payload.lastModifiedSec = System.currentTimeMillis() / 1000L;
        for (SmartDownloadTrack t : tracks.values()) {
            if (t.isOnlyOpened()) continue;
            int flags = 0;
            if (t.isCached || t.isDownloading) flags |= SmartSyncPayload.FLAG_CACHED;
            if (t.isLiked) flags |= SmartSyncPayload.FLAG_LIKED;
            if (t.isPinned) flags |= SmartSyncPayload.FLAG_PINNED;
            if (t.isProtected) flags |= SmartSyncPayload.FLAG_PROTECTED;
            if (t.isExcluded) flags |= SmartSyncPayload.FLAG_EXCLUDED;
            if (t.isRecommended) flags |= SmartSyncPayload.FLAG_RECOMMENDED;
            payload.tracks.put(t.videoId, new SmartSyncPayload.SyncTrack(
                    t.videoId, flags, t.playCount, t.activeDayCount,
                    t.lastPlayedMs / 1000L, t.title, t.artist));
        }
        return payload;
    }

    public synchronized RestoreResult applySyncPayload(SmartSyncPayload payload) {
        ensureLoaded();
        final long now = System.currentTimeMillis();
        int restored = 0;
        List<String> requeue = new ArrayList<>();

        for (SmartSyncPayload.SyncTrack s : payload.tracks.values()) {
            if (s.videoId == null || s.videoId.isEmpty()) continue;
            SmartDownloadTrack track = tracks.get(s.videoId);
            if (track == null) {
                track = new SmartDownloadTrack(s.videoId);
                track.firstPlayedMs = s.lastPlayedSec > 0 ? s.lastPlayedSec * 1000L : now;
                tracks.put(s.videoId, track);
            }
            if (track.title.isEmpty() && !s.title.isEmpty()) track.title = s.title;
            if (track.artist.isEmpty() && !s.artist.isEmpty()) track.artist = s.artist;
            track.playCount = Math.max(track.playCount, s.playCount);
            track.activeDayCount = Math.max(track.activeDayCount, s.activeDayCount);
            if (s.lastPlayedSec > 0) track.lastPlayedMs = Math.max(track.lastPlayedMs, s.lastPlayedSec * 1000L);
            else if (track.lastPlayedMs == 0L) track.lastPlayedMs = now;

            track.isLiked |= s.hasFlag(SmartSyncPayload.FLAG_LIKED);
            track.isPinned |= s.hasFlag(SmartSyncPayload.FLAG_PINNED);
            track.isProtected |= s.hasFlag(SmartSyncPayload.FLAG_PROTECTED);
            track.isExcluded |= s.hasFlag(SmartSyncPayload.FLAG_EXCLUDED);
            track.isRecommended |= s.hasFlag(SmartSyncPayload.FLAG_RECOMMENDED);

            if ((s.hasFlag(SmartSyncPayload.FLAG_CACHED) || track.isPinned)
                    && !track.isCached && !track.isDownloading && !track.isExcluded) {
                requeue.add(track.videoId);
            }
            track.recommendationScore = SmartScoringEngine.computeRecommendationScore(track, now);
            restored++;
        }

        if (restored > 0) {
            addActivityLocked("QUALIFIED", "",
                    str("morphe_music_smart_downloads_activity_restored_title"),
                    str("morphe_music_smart_downloads_activity_restored_detail", restored, requeue.size()),
                    now);
            saveLocked();
        }
        return new RestoreResult(restored, requeue);
    }

    @Nullable
    public synchronized String exportBackup() {
        ensureLoaded();
        File dst = backupFile();
        if (dst == null) return null;
        try {
            JSONObject root = buildIndexJsonLocked();
            root.put("schemaVersion", BACKUP_SCHEMA_VERSION);
            root.put("exportedAtMs", System.currentTimeMillis());
            StreamUtils.writeText(dst, root.toString(BACKUP_JSON_INDENT));
            return dst.getAbsolutePath();
        } catch (Exception ex) {
            Logger.printException(() -> "SmartDownloadStore: exportBackup failed", ex);
            return null;
        }
    }

    @Nullable
    public synchronized RestoreResult importBackup() {
        ensureLoaded();
        File src = backupFile();
        if (src == null || !src.exists()) return null;
        try {
            String raw = StreamUtils.readText(src);
            if (raw.isBlank()) return null;
            JSONObject root = new JSONObject(raw);
            JSONArray array = root.optJSONArray("tracks");
            if (array == null) return null;

            final long now = System.currentTimeMillis();
            int restored = 0;
            List<String> requeue = new ArrayList<>();
            for (JSONObject obj : JsonUtils.objects(array)) {
                if (!obj.has("videoId")) continue;
                SmartDownloadTrack incoming = SmartDownloadTrack.fromJson(obj);
                if (incoming.videoId.isEmpty()) continue;

                final boolean wasCachedInBackup = incoming.isCached;
                SmartDownloadTrack existing = tracks.get(incoming.videoId);
                if (existing == null || !existing.isCached) {
                    incoming.isCached = false;
                    incoming.isDownloading = false;
                    incoming.cachedAtMs = 0L;
                    if (wasCachedInBackup && !incoming.isExcluded) {
                        requeue.add(incoming.videoId);
                    }
                } else {
                    incoming.isCached = true;
                    incoming.isDownloading = false;
                    incoming.cachedAtMs = existing.cachedAtMs;
                }
                incoming.recommendationScore = SmartScoringEngine.computeRecommendationScore(incoming, now);
                tracks.put(incoming.videoId, incoming);
                restored++;
            }
            addActivityLocked("QUALIFIED", "",
                    str("morphe_music_smart_downloads_activity_restored_title"),
                    str("morphe_music_smart_downloads_activity_restored_detail", restored, requeue.size()),
                    now);
            saveLocked();
            return new RestoreResult(restored, requeue);
        } catch (Exception ex) {
            Logger.printException(() -> "SmartDownloadStore: importBackup failed", ex);
            return null;
        }
    }

    @Nullable
    private static File backupFile() {
        if (Utils.getContext() == null) return null;
        File outDir = Utils.getContext().getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (outDir == null) return null;
        if (!outDir.exists() && !outDir.mkdirs()) return null;
        return new File(outDir, BACKUP_FILE);
    }

    private SmartDownloadTrack getOrCreateLocked(String videoId, final long nowMs) {
        SmartDownloadTrack track = tracks.get(videoId);
        if (track == null) {
            track = new SmartDownloadTrack(videoId);
            track.firstPlayedMs = nowMs;
            track.lastPlayedMs = nowMs;
            tracks.put(videoId, track);
        }
        return track;
    }

    private void addActivityLocked(String type, String videoId, String label, String detail, final long ts) {
        activityLog.add(0, new ActivityEvent(type, videoId, label, detail, ts));
        while (activityLog.size() > MAX_ACTIVITY_EVENTS) {
            activityLog.remove(activityLog.size() - 1);
        }
    }

    private JSONObject buildIndexJsonLocked() throws Exception {
        JSONObject root = new JSONObject();
        root.put("schemaVersion", BACKUP_SCHEMA_VERSION);
        root.put("lastPersonalizationResetMs", lastPersonalizationResetMs);
        JSONArray array = new JSONArray();
        for (SmartDownloadTrack t : tracks.values()) array.put(t.toJson());
        root.put("tracks", array);

        JSONArray actArray = new JSONArray();
        for (ActivityEvent e : activityLog) actArray.put(e.toJson());
        root.put("activity", actArray);
        return root;
    }

    private void saveLocked() {
        AtomicFile file = indexFile();
        if (file == null) return;
        try {
            AtomicFiles.writeText(file, buildIndexJsonLocked().toString());
        } catch (Exception ex) {
            Logger.printException(() -> "saveLocked failure", ex);
        }
    }

    @Nullable
    private static AtomicFile indexFile() {
        File dir = storeDirectory();
        return dir == null ? null : new AtomicFile(new File(dir, INDEX_FILE));
    }

    @Nullable
    static File storeDirectory() {
        if (Utils.getContext() == null) return null;
        File dir = new File(Utils.getContext().getFilesDir(), DIR_NAME);
        if (!dir.exists() && !dir.mkdirs()) return null;
        return dir;
    }

    private static SmartDownloadTrack copyOf(SmartDownloadTrack src) {
        SmartDownloadTrack copy = new SmartDownloadTrack(src.videoId);
        copy.title = src.title;
        copy.artist = src.artist;
        copy.playCount = src.playCount;
        copy.firstPlayedMs = src.firstPlayedMs;
        copy.lastPlayedMs = src.lastPlayedMs;
        copy.cachedAtMs = src.cachedAtMs;
        copy.isCached = src.isCached;
        copy.isDownloading = src.isDownloading;
        copy.isPinned = src.isPinned;
        copy.isProtected = src.isProtected;
        copy.isLiked = src.isLiked;
        copy.isExcluded = src.isExcluded;
        copy.sizeBytes = src.sizeBytes;
        copy.activeDayCount = src.activeDayCount;
        copy.lastActiveDayEpoch = src.lastActiveDayEpoch;
        copy.recommendationScore = src.recommendationScore;
        copy.priorityLevel = src.priorityLevel;
        copy.retryCount = src.retryCount;
        copy.failureReason = src.failureReason;
        copy.isRecommended = src.isRecommended;
        return copy;
    }
}
