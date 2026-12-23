/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5917
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.videobookmarks;

import android.content.SharedPreferences;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.preference.SharedPrefCategory;

/**
 * Bookmarked times of videos, kept in their own preferences file with one key per video id.
 * Must be used from the main thread.
 */
public final class VideoBookmarks {

    public static final class Bookmark {
        public final long timeMillis;
        public final long createdMillis;
        public final String label;

        Bookmark(long timeMillis, long createdMillis, String label) {
            this.timeMillis = timeMillis;
            this.createdMillis = createdMillis;
            this.label = label;
        }
    }

    public static final class Video {
        public final String videoId;
        public final String title;
        /**
         * Sorted by time in the video.
         */
        public final List<Bookmark> bookmarks;

        Video(String videoId, String title, List<Bookmark> bookmarks) {
            this.videoId = videoId;
            this.title = title;
            this.bookmarks = bookmarks;
        }

        /**
         * @return The title, or the video id if no title was saved.
         */
        String displayTitle() {
            return title.isEmpty() ? videoId : title;
        }

        long lastCreatedMillis() {
            long last = 0;
            for (Bookmark bookmark : bookmarks) {
                last = Math.max(last, bookmark.createdMillis);
            }
            return last;
        }
    }

    /**
     * A new bookmark this close to an existing one is not added.
     */
    private static final long DUPLICATE_WINDOW_MILLIS = 3000;

    private static final String KEY_TITLE = "title";
    private static final String KEY_BOOKMARKS = "bookmarks";
    private static final String KEY_TIME = "time";
    private static final String KEY_CREATED = "created";
    private static final String KEY_LABEL = "label";

    private static final SharedPreferences prefs =
            new SharedPrefCategory("morphe_video_bookmarks").preferences;

    private VideoBookmarks() {
    }

    /**
     * @return The bookmarks of the video, or null if it has none.
     */
    @Nullable
    public static Video get(String videoId) {
        String json = prefs.getString(videoId, null);
        return json == null ? null : parse(videoId, json);
    }

    /**
     * @return All videos with bookmarks, the most recently bookmarked first.
     */
    public static List<Video> getAll() {
        List<Video> videos = new ArrayList<>();
        for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
            if (entry.getValue() instanceof String json) {
                Video video = parse(entry.getKey(), json);
                if (video != null) {
                    videos.add(video);
                }
            }
        }
        videos.sort(Comparator.comparingLong(Video::lastCreatedMillis).reversed());
        return videos;
    }

    /**
     * @param title Title of the video, or empty to keep the title saved before.
     * @return The bookmark already saved close to the time, or null if a new bookmark was added.
     */
    @Nullable
    public static Bookmark add(String videoId, String title, long timeMillis) {
        Video video = get(videoId);
        List<Bookmark> bookmarks = video == null ? new ArrayList<>() : video.bookmarks;
        for (Bookmark bookmark : bookmarks) {
            if (Math.abs(bookmark.timeMillis - timeMillis) <= DUPLICATE_WINDOW_MILLIS) {
                return bookmark;
            }
        }

        bookmarks.add(new Bookmark(timeMillis, System.currentTimeMillis(), ""));
        String savedTitle = title.isEmpty() && video != null ? video.title : title;
        save(new Video(videoId, savedTitle, bookmarks));
        return null;
    }

    public static void rename(String videoId, Bookmark bookmark, String label) {
        Video video = get(videoId);
        if (video == null) return;

        List<Bookmark> bookmarks = video.bookmarks;
        for (int i = 0, size = bookmarks.size(); i < size; i++) {
            Bookmark existing = bookmarks.get(i);
            if (existing.timeMillis == bookmark.timeMillis) {
                bookmarks.set(i, new Bookmark(existing.timeMillis, existing.createdMillis, label));
                save(video);
                return;
            }
        }
    }

    public static void remove(String videoId, Bookmark bookmark) {
        Video video = get(videoId);
        if (video == null) return;

        if (video.bookmarks.removeIf(existing -> existing.timeMillis == bookmark.timeMillis)) {
            save(video);
        }
    }

    public static void removeAll(String videoId) {
        prefs.edit().remove(videoId).apply();
    }

    /**
     * @return The time as shown in the player, such as 1:05 or 1:02:05.
     */
    public static String formatTime(long timeMillis) {
        final long totalSeconds = Math.max(0, timeMillis / 1000);
        final long hours = totalSeconds / 3600;
        final long minutes = (totalSeconds % 3600) / 60;
        final long seconds = totalSeconds % 60;
        return hours > 0
                ? String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
                : String.format(Locale.ROOT, "%d:%02d", minutes, seconds);
    }

    private static void save(Video video) {
        if (video.bookmarks.isEmpty()) {
            removeAll(video.videoId);
            return;
        }

        try {
            JSONArray bookmarks = new JSONArray();
            for (Bookmark bookmark : video.bookmarks) {
                bookmarks.put(new JSONObject()
                        .put(KEY_TIME, bookmark.timeMillis)
                        .put(KEY_CREATED, bookmark.createdMillis)
                        .put(KEY_LABEL, bookmark.label));
            }
            String json = new JSONObject()
                    .put(KEY_TITLE, video.title)
                    .put(KEY_BOOKMARKS, bookmarks)
                    .toString();
            prefs.edit().putString(video.videoId, json).apply();
        } catch (JSONException ex) {
            Logger.printException(() -> "save failure", ex);
        }
    }

    @Nullable
    private static Video parse(String videoId, String json) {
        try {
            JSONObject object = new JSONObject(json);
            JSONArray array = object.getJSONArray(KEY_BOOKMARKS);
            List<Bookmark> bookmarks = new ArrayList<>(array.length());
            for (int i = 0, length = array.length(); i < length; i++) {
                JSONObject bookmark = array.getJSONObject(i);
                bookmarks.add(new Bookmark(
                        bookmark.getLong(KEY_TIME),
                        bookmark.optLong(KEY_CREATED),
                        bookmark.optString(KEY_LABEL)));
            }
            Collections.sort(bookmarks, Comparator.comparingLong(bookmark -> bookmark.timeMillis));
            return new Video(videoId, object.optString(KEY_TITLE), bookmarks);
        } catch (JSONException ex) {
            Logger.printException(() -> "Could not read bookmarks of: " + videoId, ex);
            return null;
        }
    }
}
