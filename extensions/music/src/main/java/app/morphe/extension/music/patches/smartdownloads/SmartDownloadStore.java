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
import java.util.concurrent.TimeUnit;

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
        public final String type, videoId, label, detail;
        public final long timestampMs;

        public ActivityEvent(String type, String videoId, String label, String detail, long timestampMs) {
            this.type = type;
            this.videoId = videoId;
            this.label = label;
            this.detail = detail;
            this.timestampMs = timestampMs;
        }

        public JSONObject toJson() throws Exception {
            return new JSONObject().put("type", type).put("videoId", videoId)
                    .put("label", label).put("detail", detail).put("timestampMs", timestampMs);
        }

        public static ActivityEvent fromJson(JSONObject obj) {
            return new ActivityEvent(obj.optString("type", "INFO"), obj.optString("videoId", ""),
                    obj.optString("label", ""), obj.optString("detail", ""), obj.optLong("timestampMs", 0L));
        }
    }

    public static final class RestoreResult {
        public final int restoredCount;
        public final List<String> requeueVideoIds;

        public RestoreResult(int restoredCount, List<String> requeueVideoIds) {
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
            long now = System.currentTimeMillis();
            if (array != null) {
                for (JSONObject obj : JsonUtils.objects(array)) {
                    SmartDownloadTrack track = SmartDownloadTrack.fromJson(obj);
                    track.recommendationScore = SmartScoringEngine.computeRecommendationScore(track, now);
                    tracks.put(track.videoId, track);
                }
            }
            JSONArray actArray = root.optJSONArray("activity");
            if (actArray != null) {
                for (JSONObject obj : JsonUtils.objects(actArray)) activityLog.add(ActivityEvent.fromJson(obj));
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
        return (!dir.exists() && !dir.mkdirs()) ? null : new File(dir, videoId + ".jpg");
    }

    private void deleteThumbnail(String videoId) {
        File thumb = getThumbnailFile(videoId);
        if (thumb != null && thumb.exists()) Utils.deleteQuietly(thumb);
    }

    private static boolean updateNames(SmartDownloadTrack track, @Nullable String title, @Nullable String artist) {
        boolean changed = false;
        if (title != null && !title.isBlank() && !title.equals(track.title)) { track.title = title; changed = true; }
        if (artist != null && !artist.isBlank() && !artist.equals(track.artist)) { track.artist = artist; changed = true; }
        return changed;
    }

    public synchronized void updateMetadata(String videoId, @Nullable String title, @Nullable String artist) {
        ensureLoaded();
        SmartDownloadTrack track = tracks.get(videoId);
        if (track != null && updateNames(track, title, artist)) saveLocked();
    }

    public synchronized void recordOpened(String videoId, long nowMs, @Nullable String title, @Nullable String artist) {
        ensureLoaded();
        SmartDownloadTrack track = tracks.get(videoId);
        boolean changed = false;
        if (track == null) {
            if (title == null || title.isBlank()) return;
            track = getOrCreateLocked(videoId, nowMs);
            changed = true;
        }
        if (updateNames(track, title, artist)) changed = true;
        if (track.playCount == 0 && !track.isCached && !track.isExcluded) track.lastPlayedMs = nowMs;
        if (changed) saveLocked();
    }

    public synchronized SmartDownloadTrack recordValidPlay(String videoId, long nowMs, @Nullable String title, @Nullable String artist) {
        ensureLoaded();
        SmartDownloadTrack track = getOrCreateLocked(videoId, nowMs);
        updateNames(track, title, artist);
        long dayEpoch = nowMs / TimeUnit.DAYS.toMillis(1L);
        if (track.lastActiveDayEpoch != dayEpoch) { track.activeDayCount++; track.lastActiveDayEpoch = dayEpoch; }
        track.playCount++;
        track.lastPlayedMs = nowMs;
        track.isExcluded = false;
        track.recommendationScore = SmartScoringEngine.computeRecommendationScore(track, nowMs);
        saveLocked();
        return copyOf(track);
    }

    public synchronized SmartDownloadTrack markLiked(String videoId, boolean liked, long nowMs, @Nullable String title, @Nullable String artist) {
        ensureLoaded();
        SmartDownloadTrack track = getOrCreateLocked(videoId, nowMs);
        updateNames(track, title, artist);
        track.isLiked = liked;
        if (liked) track.isExcluded = false;
        track.recommendationScore = SmartScoringEngine.computeRecommendationScore(track, nowMs);
        saveLocked();
        return copyOf(track);
    }

    public synchronized void markQualified(String videoId, int priority) {
        ensureLoaded();
        SmartDownloadTrack track = tracks.get(videoId);
        if (track == null) return;
        track.priorityLevel = priority;
        addActivityLocked("QUALIFIED", videoId, track.displayName(),
                str("morphe_music_smart_downloads_activity_score", track.recommendationScore), System.currentTimeMillis());
        saveLocked();
    }

    public synchronized SmartDownloadTrack markExplicitRequest(String videoId, int priority, String source,
                                                               @Nullable String title, @Nullable String artist) {
        ensureLoaded();
        long now = System.currentTimeMillis();
        SmartDownloadTrack track = getOrCreateLocked(videoId, now);
        updateNames(track, title, artist);
        if (source != null && !source.isBlank()) track.source = source;
        track.isExcluded = false;
        track.priorityLevel = priority;
        track.recommendationScore = SmartScoringEngine.computeRecommendationScore(track, now);
        addActivityLocked("QUALIFIED", videoId, track.displayName(),
                SmartDownloadTrack.SOURCE_TASTE_AI.equals(track.source)
                        ? str("morphe_music_smart_downloads_activity_taste_ai")
                        : str("morphe_music_smart_downloads_activity_score", track.recommendationScore), now);
        saveLocked();
        return copyOf(track);
    }

    public synchronized void markDownloading(String videoId, long nowMs) {
        ensureLoaded();
        SmartDownloadTrack track = getOrCreateLocked(videoId, nowMs);
        track.isDownloading = true;
        track.isCached = false;
        track.failureReason = "";
        saveLocked();
    }

    public synchronized void markCached(String videoId, long nowMs, long sizeBytes) {
        ensureLoaded();
        SmartDownloadTrack track = getOrCreateLocked(videoId, nowMs);
        track.isDownloading = false;
        track.isCached = true;
        track.cachedAtMs = nowMs;
        track.sizeBytes = sizeBytes;
        track.retryCount = 0;
        track.failureReason = "";
        track.recommendationScore = SmartScoringEngine.computeRecommendationScore(track, nowMs);
        addActivityLocked("CACHED", videoId, track.displayName(), str("morphe_music_smart_downloads_activity_verified"), nowMs);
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
        if (track == null) return;
        track.isDownloading = false;
        track.isCached = false;
        track.cachedAtMs = 0L;
        track.sizeBytes = 0L;
        track.playCount = 0;
        track.recommendationScore = SmartScoringEngine.computeRecommendationScore(track, System.currentTimeMillis());
        addActivityLocked("REMOVED", videoId, track.displayName(), reason, System.currentTimeMillis());
        saveLocked();
    }

    public synchronized void removeTrackCompletely(String videoId) {
        ensureLoaded();
        SmartDownloadTrack removed = tracks.remove(videoId);
        if (removed == null) return;
        deleteThumbnail(videoId);
        addActivityLocked("REMOVED", videoId, removed.displayName(),
                str("morphe_music_smart_downloads_activity_removed_user"), System.currentTimeMillis());
        saveLocked();
    }

    public synchronized void excludeTrack(String videoId) {
        ensureLoaded();
        SmartDownloadTrack track = tracks.get(videoId);
        if (track == null) return;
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
        int c = 0;
        for (SmartDownloadTrack t : tracks.values()) if (t.isCached) c++;
        return c;
    }

    public synchronized int getDownloadingCount() {
        ensureLoaded();
        int c = 0;
        for (SmartDownloadTrack t : tracks.values()) if (t.isDownloading) c++;
        return c;
    }

    public synchronized int getPinnedCount() {
        ensureLoaded();
        int c = 0;
        for (SmartDownloadTrack t : tracks.values()) if (t.isPinned) c++;
        return c;
    }

    public synchronized long getTotalCachedStorageBytes() {
        ensureLoaded();
        long total = 0L;
        for (SmartDownloadTrack t : tracks.values()) if (t.isCached) total += t.effectiveSizeBytes();
        return total;
    }

    public synchronized List<SmartDownloadTrack> getAllTracksSorted() {
        ensureLoaded();
        long now = System.currentTimeMillis();
        List<SmartDownloadTrack> list = new ArrayList<>(tracks.size());
        for (SmartDownloadTrack t : tracks.values()) {
            t.recommendationScore = SmartScoringEngine.computeRecommendationScore(t, now);
            list.add(copyOf(t));
        }
        list.sort((a, b) -> {
            if (a.isPinned != b.isPinned) return a.isPinned ? -1 : 1;
            if (a.isCached != b.isCached) return a.isCached ? -1 : 1;
            int cmp = Double.compare(b.recommendationScore, a.recommendationScore);
            return cmp != 0 ? cmp : Long.compare(b.lastPlayedMs, a.lastPlayedMs);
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

    public synchronized int removeUnplayedBefore(long cutoffMs) {
        ensureLoaded();
        int removed = 0;
        Iterator<SmartDownloadTrack> it = tracks.values().iterator();
        while (it.hasNext()) {
            SmartDownloadTrack t = it.next();
            if (t.playCount == 0 && !t.isCached && !t.isDownloading && !t.isEvictionProtected()
                    && !t.isLiked && !t.isExcluded && t.lastPlayedMs < cutoffMs) {
                deleteThumbnail(t.videoId);
                it.remove();
                removed++;
            }
        }
        if (removed > 0) saveLocked();
        return removed;
    }

    public synchronized void removeStaleTracks(long cutoffMs) {
        ensureLoaded();
        boolean changed = false;
        Iterator<SmartDownloadTrack> it = tracks.values().iterator();
        while (it.hasNext()) {
            SmartDownloadTrack t = it.next();
            if (!t.isCached && !t.isDownloading && !t.isEvictionProtected()
                    && !t.isLiked && !t.isExcluded && t.lastPlayedMs < cutoffMs) {
                deleteThumbnail(t.videoId);
                it.remove();
                changed = true;
            }
        }
        if (changed) saveLocked();
    }

    public synchronized List<String> clearNonPinned(long nowMs) {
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
        addActivityLocked("REMOVED", "", str("morphe_music_smart_downloads_activity_reset_title"),
                str("morphe_music_smart_downloads_activity_reset_detail"), nowMs);
        saveLocked();
        return toDelete;
    }

    @Nullable
    public synchronized String exportBackup() {
        ensureLoaded();
        File dst = backupFile();
        if (dst == null) return null;
        try {
            JSONObject root = buildIndexJsonLocked()
                    .put("schemaVersion", BACKUP_SCHEMA_VERSION)
                    .put("exportedAtMs", System.currentTimeMillis());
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
            JSONArray array = new JSONObject(raw).optJSONArray("tracks");
            if (array == null) return null;

            long now = System.currentTimeMillis();
            int restored = 0;
            List<String> requeue = new ArrayList<>();
            for (JSONObject obj : JsonUtils.objects(array)) {
                if (!obj.has("videoId")) continue;
                SmartDownloadTrack incoming = SmartDownloadTrack.fromJson(obj);
                if (incoming.videoId.isEmpty()) continue;

                boolean wasCached = incoming.isCached;
                SmartDownloadTrack existing = tracks.get(incoming.videoId);
                if (existing == null || !existing.isCached) {
                    incoming.isCached = false;
                    incoming.isDownloading = false;
                    incoming.cachedAtMs = 0L;
                    if (wasCached && !incoming.isExcluded) requeue.add(incoming.videoId);
                } else {
                    incoming.isCached = true;
                    incoming.isDownloading = false;
                    incoming.cachedAtMs = existing.cachedAtMs;
                }
                incoming.recommendationScore = SmartScoringEngine.computeRecommendationScore(incoming, now);
                tracks.put(incoming.videoId, incoming);
                restored++;
            }
            addActivityLocked("QUALIFIED", "", str("morphe_music_smart_downloads_activity_restored_title"),
                    str("morphe_music_smart_downloads_activity_restored_detail", restored, requeue.size()), now);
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
        if (outDir == null || (!outDir.exists() && !outDir.mkdirs())) return null;
        return new File(outDir, BACKUP_FILE);
    }

    private SmartDownloadTrack getOrCreateLocked(String videoId, long nowMs) {
        SmartDownloadTrack track = tracks.get(videoId);
        if (track == null) {
            track = new SmartDownloadTrack(videoId);
            track.firstPlayedMs = nowMs;
            track.lastPlayedMs = nowMs;
            tracks.put(videoId, track);
        }
        return track;
    }

    private void addActivityLocked(String type, String videoId, String label, String detail, long ts) {
        activityLog.add(0, new ActivityEvent(type, videoId, label, detail, ts));
        while (activityLog.size() > MAX_ACTIVITY_EVENTS) activityLog.remove(activityLog.size() - 1);
    }

    private JSONObject buildIndexJsonLocked() throws Exception {
        JSONArray trackArr = new JSONArray();
        for (SmartDownloadTrack t : tracks.values()) trackArr.put(t.toJson());
        JSONArray actArr = new JSONArray();
        for (ActivityEvent e : activityLog) actArr.put(e.toJson());
        return new JSONObject().put("schemaVersion", BACKUP_SCHEMA_VERSION)
                .put("lastPersonalizationResetMs", lastPersonalizationResetMs)
                .put("tracks", trackArr).put("activity", actArr);
    }

    private void saveLocked() {
        AtomicFile file = indexFile();
        if (file == null) return;
        try { AtomicFiles.writeText(file, buildIndexJsonLocked().toString()); }
        catch (Exception ex) { Logger.printException(() -> "saveLocked failure", ex); }
    }

    @Nullable
    private static AtomicFile indexFile() {
        File dir = storeDirectory();
        return dir == null ? null : new AtomicFile(new File(dir, INDEX_FILE));
    }

    @Nullable
    private static File storeDirectory() {
        if (Utils.getContext() == null) return null;
        File dir = new File(Utils.getContext().getFilesDir(), DIR_NAME);
        return (!dir.exists() && !dir.mkdirs()) ? null : dir;
    }

    private static SmartDownloadTrack copyOf(SmartDownloadTrack src) {
        SmartDownloadTrack c = new SmartDownloadTrack(src.videoId);
        c.title = src.title;
        c.artist = src.artist;
        c.playCount = src.playCount;
        c.firstPlayedMs = src.firstPlayedMs;
        c.lastPlayedMs = src.lastPlayedMs;
        c.cachedAtMs = src.cachedAtMs;
        c.isCached = src.isCached;
        c.isDownloading = src.isDownloading;
        c.isPinned = src.isPinned;
        c.isProtected = src.isProtected;
        c.isLiked = src.isLiked;
        c.isExcluded = src.isExcluded;
        c.sizeBytes = src.sizeBytes;
        c.activeDayCount = src.activeDayCount;
        c.lastActiveDayEpoch = src.lastActiveDayEpoch;
        c.recommendationScore = src.recommendationScore;
        c.priorityLevel = src.priorityLevel;
        c.retryCount = src.retryCount;
        c.failureReason = src.failureReason;
        c.source = src.source;
        return c;
    }
}
