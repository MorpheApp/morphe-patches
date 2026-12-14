/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6059
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.utils.requests;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.requests.Route;

/**
 * Loads all videos of a playlist with what the playlist cleanup decides by, and removes many of them.
 */
public final class PlaylistCleanupRequest {

    /**
     * Actions per edit request. The web app removes up to 100 entries with one request.
     */
    private static final int REMOVE_BATCH_SIZE = 100;

    /**
     * The header of a playlist has the panel of the playlist editor only for its owner.
     */
    private static final String PLAYLIST_EDITOR_PANEL = "PAplaylist_editor";

    /**
     * The liked videos can't be edited as a playlist, and a video leaves them when its like is removed.
     */
    public static final String LIKED_VIDEOS_PLAYLIST_ID = "LL";

    public static final class Entry {
        public final String videoId;
        /**
         * Id of the entry in the playlist, or empty if it's not known.
         */
        public final String setVideoId;
        /**
         * 0 to 100, or 0 if the video was not started.
         */
        public final int watchedPercent;
        public final boolean isShort;
        /**
         * Private, deleted or otherwise unplayable.
         */
        public final boolean isUnavailable;

        Entry(String videoId, String setVideoId, int watchedPercent, boolean isShort, boolean isUnavailable) {
            this.videoId = videoId;
            this.setVideoId = setVideoId;
            this.watchedPercent = watchedPercent;
            this.isShort = isShort;
            this.isUnavailable = isUnavailable;
        }
    }

    public static final class Playlist {
        public final String title;
        /**
         * If the playlist is one the user created. Watch later and the liked videos are not,
         * although videos can be removed from them.
         */
        public final boolean isEditable;
        /**
         * In the order of the playlist, which is the order the playlist page shows.
         */
        public final List<Entry> entries;

        Playlist(String title, boolean isEditable, List<Entry> entries) {
            this.title = title;
            this.isEditable = isEditable;
            this.entries = Collections.unmodifiableList(entries);
        }
    }

    private enum RemoveResult {
        SUCCESS,
        /**
         * The server refused the edit, such as when an entry is already gone.
         */
        REJECTED,
        /**
         * No response, so the next requests would fail the same way.
         */
        NETWORK_ERROR
    }

    public interface ProgressCallback {
        void onProgress(int removed, int total);
    }

    private PlaylistCleanupRequest() {
    }

    /**
     * Must be called off the main thread.
     *
     * @return All videos of the playlist, or null if not all could be loaded. A partial playlist is never
     *         returned, as a rule such as keeping the last videos would then remove the wrong ones.
     */
    @Nullable
    public static Playlist fetch(String playlistId, Map<String, String> requestHeader) {
        Utils.verifyOffMainThread();
        final long startTime = System.currentTimeMillis();

        try {
            List<Entry> entries = new ArrayList<>();
            String[] title = {""};
            boolean[] isEditable = {false};
            final GetPlaylistItemsRequest.PagesResult result = GetPlaylistItemsRequest.fetchPages(
                    PlaylistRoutes.BROWSE_PLAYLIST_CLEANUP_VIDEOS, playlistId, requestHeader,
                    (response, page) -> {
                        JSONObject header = response.optJSONObject("header");
                        if (header != null && title[0].isEmpty()) {
                            JSONObject pageHeader = header.optJSONObject("pageHeaderRenderer");
                            title[0] = pageHeader == null ? "" : pageHeader.optString("pageTitle");
                            isEditable[0] = header.toString().contains(PLAYLIST_EDITOR_PANEL);
                        }
                        JSONArray contents = page.optJSONArray("contents");
                        if (contents != null) {
                            for (int i = 0, length = contents.length(); i < length; i++) {
                                JSONObject element = contents.optJSONObject(i);
                                JSONObject renderer = element == null ? null : element.optJSONObject("playlistVideoRenderer");
                                Entry entry = renderer == null ? null : parseEntry(renderer);
                                if (entry != null) {
                                    entries.add(entry);
                                }
                            }
                        }
                        return true;
                    });
            if (result != GetPlaylistItemsRequest.PagesResult.COMPLETE) {
                Logger.printInfo(() -> "Could not load all videos of playlist: " + playlistId + " result: " + result);
                return null;
            }
            Logger.printDebug(() -> "Loaded " + entries.size() + " videos of playlist: " + playlistId);
            return new Playlist(title[0].isEmpty() ? playlistId : title[0], isEditable[0], entries);
        } catch (SocketTimeoutException ex) {
            Logger.printInfo(() -> "Connection timeout", ex);
        } catch (IOException ex) {
            Logger.printInfo(() -> "Network error", ex);
        } catch (Exception ex) {
            Logger.printException(() -> "fetch failed", ex);
        } finally {
            Logger.printDebug(() -> "playlist cleanup fetch took: " + (System.currentTimeMillis() - startTime) + "ms");
        }
        return null;
    }

    @Nullable
    private static Entry parseEntry(JSONObject renderer) {
        String videoId = renderer.optString("videoId");
        if (videoId.isEmpty()) {
            return null;
        }

        // Only structured fields are read, as the texts of the renderer are in the language of the app.
        JSONObject navigation = renderer.optJSONObject("navigationEndpoint");
        boolean isShort = navigation != null && navigation.has("reelWatchEndpoint");
        int watchedPercent = 0;
        JSONArray overlays = renderer.optJSONArray("thumbnailOverlays");
        if (overlays != null) {
            for (int i = 0, length = overlays.length(); i < length; i++) {
                JSONObject overlay = overlays.optJSONObject(i);
                if (overlay == null) {
                    continue;
                }
                JSONObject resume = overlay.optJSONObject("thumbnailOverlayResumePlaybackRenderer");
                if (resume != null) {
                    watchedPercent = resume.optInt("percentDurationWatched");
                }
                JSONObject timeStatus = overlay.optJSONObject("thumbnailOverlayTimeStatusRenderer");
                if (timeStatus != null && "SHORTS".equals(timeStatus.optString("style"))) {
                    isShort = true;
                }
            }
        }
        final boolean isUnavailable = !renderer.optBoolean("isPlayable", true);

        return new Entry(videoId, renderer.optString("setVideoId"), watchedPercent, isShort, isUnavailable);
    }

    /**
     * Removes entries of a playlist. Must be called off the main thread.
     *
     * @param entries Entries without an entry id are removed by their video, which removes every entry of it,
     *                so the caller must leave out videos that are also kept.
     * @return The number of entries that were removed.
     */
    public static int remove(String playlistId, List<Entry> entries, Map<String, String> requestHeader,
                             BooleanSupplier isCancelled, ProgressCallback callback) {
        Utils.verifyOffMainThread();
        int removed = 0;
        if (LIKED_VIDEOS_PLAYLIST_ID.equals(playlistId)) {
            for (int i = 0, total = entries.size(); i < total && !isCancelled.getAsBoolean(); i++) {
                RemoveResult result = send(PlaylistRoutes.REMOVE_LIKE,
                        PlaylistRoutes.removeLikeBody(entries.get(i).videoId), requestHeader);
                if (result == RemoveResult.SUCCESS) {
                    removed++;
                }
                callback.onProgress(removed, total);
                if (result == RemoveResult.NETWORK_ERROR) {
                    break;
                }
            }
            return removed;
        }
        for (int start = 0, total = entries.size(); start < total && !isCancelled.getAsBoolean(); start += REMOVE_BATCH_SIZE) {
            List<Entry> batch = entries.subList(start, Math.min(total, start + REMOVE_BATCH_SIZE));
            RemoveResult result = sendRemove(playlistId, batch, requestHeader);
            if (result == RemoveResult.SUCCESS) {
                removed += batch.size();
            } else if (result == RemoveResult.REJECTED) {
                // A single entry that is already gone fails the whole request, so the others are removed one by one.
                for (Entry entry : batch) {
                    if (isCancelled.getAsBoolean()) {
                        break;
                    }
                    result = sendRemove(playlistId, Collections.singletonList(entry), requestHeader);
                    if (result == RemoveResult.SUCCESS) {
                        removed++;
                    } else if (result == RemoveResult.NETWORK_ERROR) {
                        break;
                    }
                }
            }
            callback.onProgress(removed, total);
            if (result == RemoveResult.NETWORK_ERROR) {
                break;
            }
        }
        return removed;
    }

    private static RemoveResult sendRemove(String playlistId, List<Entry> entries, Map<String, String> requestHeader) {
        List<String> setVideoIds = new ArrayList<>();
        // A video removed twice in one request fails the request.
        Set<String> videoIds = new LinkedHashSet<>();
        for (Entry entry : entries) {
            if (entry.setVideoId.isEmpty()) {
                videoIds.add(entry.videoId);
            } else {
                setVideoIds.add(entry.setVideoId);
            }
        }

        return send(PlaylistRoutes.EDIT_PLAYLIST,
                PlaylistRoutes.removeVideosBody(playlistId, setVideoIds, videoIds), requestHeader);
    }

    private static RemoveResult send(Route.CompiledRoute route, byte[] body, Map<String, String> requestHeader) {
        try {
            HttpURLConnection connection = PlaylistRoutes.getConnection(route, requestHeader);
            connection.setFixedLengthStreamingMode(body.length);
            connection.getOutputStream().write(body);
            final int responseCode = connection.getResponseCode();
            if (responseCode != Requester.HTTP_STATUS_CODE_SUCCESS) {
                Logger.printInfo(() -> "Remove from playlist failed with code: " + responseCode);
                return RemoveResult.REJECTED;
            }
            if (route != PlaylistRoutes.EDIT_PLAYLIST) {
                return RemoveResult.SUCCESS;
            }
            JSONObject json = Requester.parseJSONObject(connection);
            return "STATUS_SUCCEEDED".equals(json.optString("status"))
                    ? RemoveResult.SUCCESS
                    : RemoveResult.REJECTED;
        } catch (SocketTimeoutException ex) {
            Logger.printInfo(() -> "Connection timeout", ex);
        } catch (IOException ex) {
            Logger.printInfo(() -> "Network error", ex);
        } catch (Exception ex) {
            Logger.printException(() -> "send failed", ex);
            return RemoveResult.REJECTED;
        }
        return RemoveResult.NETWORK_ERROR;
    }
}
