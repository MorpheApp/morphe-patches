package app.morphe.extension.music.patches.smartdownloads;

import android.graphics.Bitmap;
import android.os.Environment;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

public final class SmartDownloadStore {

    public static final int BACKUP_SCHEMA_VERSION = 3;
    private static final int MAX_ACTIVITY_EVENTS = 60;

    private static final String DIR_NAME = "SmartDownloads";
    private static final String THUMBS_DIR = "thumbs";
    private static final String INDEX_FILE = "index.json";
    private static final String BACKUP_FILE = "Morphe_SmartCache_Backup.json";

    public static final class ActivityEvent {
        public final String type;
        public final String videoId;
        public final String label;
        public final String detail;
        public final long timestampMs;

        public ActivityEvent(String type, String videoId, String label, String detail, long timestampMs) {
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

        public RestoreResult(int restoredCount, List<String> requeueVideoIds) {
            this.restoredCount = restoredCount;
            this.requeueVideoIds = requeueVideoIds;
        }
    }

    private final Map<String, SmartDownloadTrack> tracks = new HashMap<>();
    private final List<ActivityEvent> activityLog = new ArrayList<>();
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private long lastPersonalizationResetMs;
    private boolean loaded;

    public synchronized void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        File file = indexFile();
        if (file == null || !file.exists()) {
            lastPersonalizationResetMs = System.currentTimeMillis();
            return;
        }
        try {
            String json = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            if (json.isEmpty()) return;
            JSONObject root = new JSONObject(json);
            lastPersonalizationResetMs = root.optLong("lastPersonalizationResetMs", System.currentTimeMillis());
            JSONArray array = root.optJSONArray("tracks");
            long now = System.currentTimeMillis();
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

    public void saveThumbnailAsync(@NonNull String videoId, @NonNull Bitmap bitmap) {
        File thumb = getThumbnailFile(videoId);
        if (thumb == null || thumb.exists()) return;
        Bitmap copy = bitmap.copy(Bitmap.Config.ARGB_8888, false);
        if (copy == null) return;
        ioExecutor.submit(() -> {
            try {
                Bitmap scaled = Bitmap.createScaledBitmap(copy, 120, 120, true);
                try (FileOutputStream fos = new FileOutputStream(thumb)) {
                    scaled.compress(Bitmap.CompressFormat.JPEG, 82, fos);
                }
                if (scaled != copy) scaled.recycle();
            } catch (Exception ex) {
                Logger.printDebug(() -> "SmartDownloadStore: thumb save failed", ex);
            } finally {
                copy.recycle();
            }
        });
    }

    @Nullable
    public File getThumbnailFile(@NonNull String videoId) {
        if (Utils.getContext() == null) return null;
        File dir = new File(new File(Utils.getContext().getFilesDir(), DIR_NAME), THUMBS_DIR);
        if (!dir.exists() && !dir.mkdirs()) return null;
        return new File(dir, videoId + ".jpg");
    }

    private void deleteThumbnail(@NonNull String videoId) {
        File thumb = getThumbnailFile(videoId);
        if (thumb != null && thumb.exists()) {
            Utils.deleteQuietly(thumb);
        }
    }

    public synchronized void updateMetadata(@NonNull String videoId, @Nullable String title, @Nullable String artist) {
        ensureLoaded();
        SmartDownloadTrack track = getOrCreateLocked(videoId, System.currentTimeMillis());
        boolean changed = false;
        if (title != null && !title.isBlank() && !title.equals(track.title)) {
            track.title = title;
            changed = true;
        }
        if (artist != null && !artist.isBlank() && !artist.equals(track.artist)) {
            track.artist = artist;
            changed = true;
        }
        if (changed) saveLocked();
    }

    public synchronized SmartDownloadTrack recordValidPlay(@NonNull String videoId, long nowMs,
                                                           @Nullable String title, @Nullable String artist) {
        ensureLoaded();
        SmartDownloadTrack track = getOrCreateLocked(videoId, nowMs);
        if (title != null && !title.isBlank()) track.title = title;
        if (artist != null && !artist.isBlank()) track.artist = artist;

        long dayEpoch = nowMs / 86_400_000L;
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

    public synchronized SmartDownloadTrack markLiked(@NonNull String videoId, boolean liked, long nowMs,
                                                       @Nullable String title, @Nullable String artist) {
        ensureLoaded();
        SmartDownloadTrack track = getOrCreateLocked(videoId, nowMs);
        if (title != null && !title.isBlank()) track.title = title;
        if (artist != null && !artist.isBlank()) track.artist = artist;
        track.isLiked = liked;
        if (liked) track.isExcluded = false;
        track.recommendationScore = SmartScoringEngine.computeRecommendationScore(track, nowMs);
        saveLocked();
        return copyOf(track);
    }

    public synchronized void markQualified(@NonNull String videoId, int priority) {
        ensureLoaded();
        SmartDownloadTrack track = tracks.get(videoId);
        if (track == null) return;
        track.priorityLevel = priority;
        addActivityLocked("QUALIFIED", videoId, track.displayName(),
                "Score " + track.recommendationScore, System.currentTimeMillis());
        saveLocked();
    }

    public synchronized void markDownloading(@NonNull String videoId, long nowMs) {
        ensureLoaded();
        SmartDownloadTrack track = getOrCreateLocked(videoId, nowMs);
        track.isDownloading = true;
        track.isCached = false;
        track.failureReason = "";
        saveLocked();
    }

    public synchronized void markCached(@NonNull String videoId, long nowMs, long sizeBytes) {
        ensureLoaded();
        SmartDownloadTrack track = getOrCreateLocked(videoId, nowMs);
        track.isDownloading = false;
        track.isCached = true;
        track.cachedAtMs = nowMs;
        track.sizeBytes = sizeBytes;
        track.retryCount = 0;
        track.failureReason = "";
        track.recommendationScore = SmartScoringEngine.computeRecommendationScore(track, nowMs);
        addActivityLocked("CACHED", videoId, track.displayName(), "Verified offline", nowMs);
        saveLocked();
    }

    public synchronized void recordFailure(@NonNull String videoId, @NonNull String reason) {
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

    public synchronized void markEvicted(@NonNull String videoId) {
        markEvicted(videoId, "Auto cleanup");
    }

    public synchronized void markEvicted(@NonNull String videoId, @NonNull String reason) {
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

    public synchronized void removeTrackCompletely(@NonNull String videoId) {
        ensureLoaded();
        SmartDownloadTrack removed = tracks.remove(videoId);
        if (removed != null) {
            deleteThumbnail(videoId);
            addActivityLocked("REMOVED", videoId, removed.displayName(), "Removed by user", System.currentTimeMillis());
            saveLocked();
        }
    }

    public synchronized void excludeTrack(@NonNull String videoId) {
        ensureLoaded();
        SmartDownloadTrack track = tracks.get(videoId);
        if (track != null) {
            track.isDownloading = false;
            track.isCached = false;
            track.isPinned = false;
            track.isProtected = false;
            track.isExcluded = true;
            track.cachedAtMs = 0L;
            addActivityLocked("REMOVED", videoId, track.displayName(), "Excluded by user", System.currentTimeMillis());
            saveLocked();
        }
    }

    public synchronized boolean togglePin(@NonNull String videoId, @Nullable String title, @Nullable String artist) {
        ensureLoaded();
        SmartDownloadTrack track = getOrCreateLocked(videoId, System.currentTimeMillis());
        if (title != null && !title.isBlank()) track.title = title;
        if (artist != null && !artist.isBlank()) track.artist = artist;
        track.isPinned = !track.isPinned;
        saveLocked();
        return track.isPinned;
    }

    public synchronized boolean toggleProtected(@NonNull String videoId) {
        ensureLoaded();
        SmartDownloadTrack track = getOrCreateLocked(videoId, System.currentTimeMillis());
        track.isProtected = !track.isProtected;
        saveLocked();
        return track.isProtected;
    }

    public synchronized boolean isPinned(@NonNull String videoId) {
        ensureLoaded();
        SmartDownloadTrack track = tracks.get(videoId);
        return track != null && track.isPinned;
    }

    @Nullable
    public synchronized SmartDownloadTrack getTrack(@NonNull String videoId) {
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
        long now = System.currentTimeMillis();
        List<SmartDownloadTrack> list = new ArrayList<>(tracks.size());
        for (SmartDownloadTrack t : tracks.values()) {
            t.recommendationScore = SmartScoringEngine.computeRecommendationScore(t, now);
            list.add(copyOf(t));
        }
        list.sort((a, b) -> {
            if (a.isPinned != b.isPinned) return a.isPinned ? -1 : 1;
            if (a.isCached != b.isCached) return a.isCached ? -1 : 1;
            int scoreCmp = Double.compare(b.recommendationScore, a.recommendationScore);
            if (scoreCmp != 0) return scoreCmp;
            return Long.compare(b.lastPlayedMs, a.lastPlayedMs);
        });
        return list;
    }

    public synchronized List<SmartDownloadTrack> getCachedUnpinnedLruOrder() {
        ensureLoaded();
        List<SmartDownloadTrack> list = new ArrayList<>();
        for (SmartDownloadTrack t : tracks.values()) {
            if (t.isCached && !t.isEvictionProtected()) list.add(copyOf(t));
        }
        list.sort(Comparator.comparingLong(t -> t.lastPlayedMs));
        return list;
    }

    public synchronized List<SmartDownloadTrack> getInactiveCachedTracks(long cutoffMs) {
        ensureLoaded();
        List<SmartDownloadTrack> list = new ArrayList<>();
        for (SmartDownloadTrack t : tracks.values()) {
            if (t.isCached && !t.isEvictionProtected() && t.lastPlayedMs > 0 && t.lastPlayedMs < cutoffMs) {
                list.add(copyOf(t));
            }
        }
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
        addActivityLocked("REMOVED", "", "Smart Cache Reset", "Cleared all non-protected tracks", nowMs);
        saveLocked();
        return toDelete;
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
            Files.write(dst.toPath(), root.toString(2).getBytes(StandardCharsets.UTF_8));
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
            String raw = new String(Files.readAllBytes(src.toPath()), StandardCharsets.UTF_8);
            if (raw.isBlank()) return null;
            JSONObject root = new JSONObject(raw);
            JSONArray array = root.optJSONArray("tracks");
            if (array == null) return null;

            long now = System.currentTimeMillis();
            int restored = 0;
            List<String> requeue = new ArrayList<>();
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.optJSONObject(i);
                if (obj == null || !obj.has("videoId")) continue;
                SmartDownloadTrack incoming = SmartDownloadTrack.fromJson(obj);
                if (incoming.videoId.isEmpty()) continue;

                boolean wasCachedInBackup = incoming.isCached;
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
            addActivityLocked("QUALIFIED", "", "Backup Restored",
                    restored + " tracks restored, " + requeue.size() + " queued", now);
            saveLocked();
            return new RestoreResult(restored, requeue);
        } catch (Exception ex) {
            Logger.printException(() -> "SmartDownloadStore: importBackup failed", ex);
            return null;
        }
    }

    @Nullable
    public File backupFile() {
        if (Utils.getContext() == null) return null;
        File outDir = Utils.getContext().getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (outDir == null) return null;
        if (!outDir.exists() && !outDir.mkdirs()) return null;
        return new File(outDir, BACKUP_FILE);
    }

    private SmartDownloadTrack getOrCreateLocked(@NonNull String videoId, long nowMs) {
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
        File file = indexFile();
        if (file == null) return;
        File temp = new File(file.getParentFile(), INDEX_FILE + ".tmp");
        try {
            String json = buildIndexJsonLocked().toString();
            Files.write(temp.toPath(), json.getBytes(StandardCharsets.UTF_8));
            if (file.exists()) Utils.deleteQuietly(file);
            if (!temp.renameTo(file)) {
                Files.write(file.toPath(), json.getBytes(StandardCharsets.UTF_8));
                Utils.deleteQuietly(temp);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "SmartDownloadStore: failed to save index.json", ex);
        }
    }

    @Nullable
    private File indexFile() {
        if (Utils.getContext() == null) return null;
        File dir = new File(Utils.getContext().getFilesDir(), DIR_NAME);
        if (!dir.exists() && !dir.mkdirs()) return null;
        return new File(dir, INDEX_FILE);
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
        return copy;
    }
}
