/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5782
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches.smartdownloads;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Metadata and state model for a track managed by Smart Downloads.
 */
public final class SmartDownloadTrack {

    /** Conservative fallback estimate (~4.5 MB) when exact stream byte size is unknown. */
    public static final long DEFAULT_ESTIMATED_BYTES = 4_500_000L;

    public static final int PRIORITY_NORMAL = 0;
    public static final int PRIORITY_MEDIUM = 1;
    public static final int PRIORITY_HIGH = 2;
    public static final int PRIORITY_CRITICAL = 3;

    public final String videoId;
    public String title = "";
    public String artist = "";
    public int playCount;
    public long firstPlayedMs;
    public long lastPlayedMs;
    public long cachedAtMs;
    public boolean isCached;
    public boolean isDownloading;
    public boolean isPinned;
    public boolean isProtected;
    public boolean isLiked;
    public boolean isExcluded;
    public long sizeBytes;
    public int activeDayCount;
    public long lastActiveDayEpoch;
    public double recommendationScore;
    public int priorityLevel = PRIORITY_NORMAL;
    public int retryCount;
    public String failureReason = "";

    public SmartDownloadTrack(String videoId) {
        this.videoId = videoId;
    }

    public String displayName() {
        if (!title.isEmpty() && !artist.isEmpty()) {
            return title + " - " + artist;
        }
        if (!title.isEmpty()) {
            return title;
        }
        return videoId;
    }

    public long effectiveSizeBytes() {
        return sizeBytes > 0L ? sizeBytes : DEFAULT_ESTIMATED_BYTES;
    }

    public boolean isEvictionProtected() {
        return isPinned || isProtected;
    }

    public JSONObject toJson() throws JSONException {
        JSONObject obj = new JSONObject();
        obj.put("videoId", videoId);
        obj.put("title", title);
        obj.put("artist", artist);
        obj.put("playCount", playCount);
        obj.put("firstPlayedMs", firstPlayedMs);
        obj.put("lastPlayedMs", lastPlayedMs);
        obj.put("cachedAtMs", cachedAtMs);
        obj.put("isCached", isCached);
        obj.put("isDownloading", isDownloading);
        obj.put("isPinned", isPinned);
        obj.put("isProtected", isProtected);
        obj.put("isLiked", isLiked);
        obj.put("isExcluded", isExcluded);
        obj.put("sizeBytes", sizeBytes);
        obj.put("activeDayCount", activeDayCount);
        obj.put("lastActiveDayEpoch", lastActiveDayEpoch);
        obj.put("recommendationScore", recommendationScore);
        obj.put("priorityLevel", priorityLevel);
        obj.put("retryCount", retryCount);
        obj.put("failureReason", failureReason);
        return obj;
    }

    public static SmartDownloadTrack fromJson(JSONObject obj) throws JSONException {
        SmartDownloadTrack track = new SmartDownloadTrack(obj.getString("videoId"));
        track.title = obj.optString("title", "");
        track.artist = obj.optString("artist", "");
        track.playCount = obj.optInt("playCount", 0);
        track.firstPlayedMs = obj.optLong("firstPlayedMs", 0L);
        track.lastPlayedMs = obj.optLong("lastPlayedMs", 0L);
        track.cachedAtMs = obj.optLong("cachedAtMs", 0L);
        track.isCached = obj.optBoolean("isCached", false);
        track.isDownloading = obj.optBoolean("isDownloading", false);
        track.isPinned = obj.optBoolean("isPinned", false);
        track.isProtected = obj.optBoolean("isProtected", false);
        track.isLiked = obj.optBoolean("isLiked", false);
        track.isExcluded = obj.optBoolean("isExcluded", false);
        track.sizeBytes = obj.optLong("sizeBytes", 0L);
        track.activeDayCount = obj.optInt("activeDayCount", track.playCount > 0 ? 1 : 0);
        track.lastActiveDayEpoch = obj.optLong("lastActiveDayEpoch", 0L);
        track.recommendationScore = obj.optDouble("recommendationScore", 0.0);
        track.priorityLevel = obj.optInt("priorityLevel", PRIORITY_NORMAL);
        track.retryCount = obj.optInt("retryCount", 0);
        track.failureReason = obj.optString("failureReason", "");
        return track;
    }
}
