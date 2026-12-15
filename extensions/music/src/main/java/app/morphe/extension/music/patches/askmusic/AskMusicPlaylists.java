/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6285
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.askmusic;

import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.SEARCH_URL;
import static app.morphe.extension.music.shared.WebRequests.SONGS_FILTER;
import static app.morphe.extension.music.shared.WebRequests.collectRenderers;
import static app.morphe.extension.music.shared.WebRequests.requestWebRemix;
import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.function.Consumer;

import app.morphe.extension.music.patches.askmusic.AskMusicData.Playlist;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Track;
import app.morphe.extension.music.patches.musiclinks.MusicLinks;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;

/**
 * Searches, plays, exports and syncs the songs of Ask Music.
 */
final class AskMusicPlaylists {

    private static final String YOUTUBE_API_URL = "https://www.googleapis.com/youtube/v3";
    private static final String WATCH_URL = "https://music.youtube.com/watch?v=";

    /**
     * Video IDs of the searches of the songs, or an empty string for a song not found.
     */
    private static final Map<String, String> videoIds = new ConcurrentHashMap<>();

    /**
     * A song or video of the YouTube Music search, which the AI can pick by its ID.
     *
     * @param subtitle Type, artist, album and length of the result.
     */
    record SearchHit(String videoId, String title, String subtitle) {
        String promptLine() {
            return "[videoId: " + videoId + "] " + title + (subtitle.isEmpty() ? "" : " - " + subtitle);
        }
    }

    private AskMusicPlaylists() {
    }

    /**
     * Searches YouTube Music. Called on a background thread.
     *
     * @param includeVideos Also search all types first, such as music videos and theme songs
     *                      that are not in the songs results.
     * @return The songs and videos of the top results, without duplicates.
     */
    static List<SearchHit> search(String query, boolean includeVideos, int maxResults) {
        Map<String, SearchHit> hits = new LinkedHashMap<>();
        try {
            if (includeVideos) {
                addSearchHits(requestWebRemix(SEARCH_URL, new JSONObject().put("query", query)), hits);
            }
            addSearchHits(requestWebRemix(SEARCH_URL,
                    new JSONObject().put("query", query).put("params", SONGS_FILTER)), hits);
        } catch (Exception ex) {
            Logger.printInfo(() -> "Search failed: " + query, ex);
        }
        List<SearchHit> list = new ArrayList<>(hits.values());
        return list.subList(0, Math.min(list.size(), maxResults));
    }

    private static void addSearchHits(JSONObject results, Map<String, SearchHit> hits) {
        // The top result, which can be a video that is not in the rows.
        List<JSONObject> cards = new ArrayList<>();
        collectRenderers(results, "musicCardShelfRenderer", cards);
        for (JSONObject card : cards) {
            JSONObject onTap = card.optJSONObject("onTap");
            JSONObject watch = onTap == null ? null : onTap.optJSONObject("watchEndpoint");
            addSearchHit(hits, watch, runsText(card.optJSONObject("title")), runsText(card.optJSONObject("subtitle")));
        }

        List<JSONObject> rows = new ArrayList<>();
        collectRenderers(results, "musicResponsiveListItemRenderer", rows);
        for (JSONObject row : rows) {
            JSONArray columns = row.optJSONArray("flexColumns");
            if (columns == null) continue;
            // The title, then the type, artist, album and length.
            addSearchHit(hits, row.optJSONObject("playlistItemData"),
                    columnText(columns.optJSONObject(0)), columnText(columns.optJSONObject(1)));
        }
    }

    /**
     * @param item Object with the video ID, or null for a result that is not a song or a video,
     *             such as an artist or an album.
     */
    private static void addSearchHit(Map<String, SearchHit> hits, @Nullable JSONObject item,
                                     String title, String subtitle) {
        String videoId = item == null ? "" : item.optString("videoId");
        if (!videoId.isEmpty() && !title.isEmpty()) {
            hits.putIfAbsent(videoId, new SearchHit(videoId, title, subtitle));
        }
    }

    private static String columnText(@Nullable JSONObject column) {
        JSONObject renderer = column == null ? null : column.optJSONObject("musicResponsiveListItemFlexColumnRenderer");
        return renderer == null ? "" : runsText(renderer.optJSONObject("text"));
    }

    private static String runsText(@Nullable JSONObject text) {
        JSONArray runs = text == null ? null : text.optJSONArray("runs");
        StringBuilder builder = new StringBuilder();
        for (int i = 0; runs != null && i < runs.length(); i++) {
            JSONObject run = runs.optJSONObject(i);
            if (run != null) builder.append(run.optString("text"));
        }
        return builder.toString().trim();
    }

    /**
     * Finds the video ID of a song, such as for its thumbnail.
     *
     * @param onFound Called on the main thread with the ID, or with null if the song is not found.
     */
    static void findVideoId(Track track, Consumer<String> onFound) {
        if (!track.videoId().isEmpty()) {
            onFound.accept(track.videoId());
            return;
        }
        String saved = videoIds.get(track.query());
        if (saved != null) {
            onFound.accept(saved.isEmpty() ? null : saved);
            return;
        }
        Utils.runOnBackgroundThread(() -> {
            String id = videoId(track);
            Utils.runOnMainThread(() -> onFound.accept(id));
        });
    }

    /**
     * @return The video ID the AI picked from the search results, or else of the top song result.
     *         Called on a background thread.
     */
    @Nullable
    private static String videoId(Track track) {
        if (!track.videoId().isEmpty()) return track.videoId();

        String query = track.query();
        String id = videoIds.get(query);
        if (id == null) {
            id = MusicLinks.searchSong(query);
            videoIds.put(query, id == null ? "" : id);
        }
        return id == null || id.isEmpty() ? null : id;
    }

    /**
     * Plays the songs in this order as the queue of YouTube Music.
     */
    static void play(Context context, List<Track> tracks) {
        Utils.showToastShort(str("morphe_music_ask_music_playing"));
        Utils.runOnBackgroundThread(() -> {
            try {
                List<Future<String>> searches = new ArrayList<>();
                for (Track track : tracks) {
                    searches.add(Utils.submitOnBackgroundThread(() -> videoId(track)));
                }
                List<String> ids = new ArrayList<>();
                for (Future<String> search : searches) {
                    String id = search.get();
                    if (id != null && !ids.contains(id)) ids.add(id);
                }

                if (ids.isEmpty()) {
                    Utils.showToastLong(str("morphe_music_ask_music_not_found"));
                } else {
                    MusicLinks.playVideos(context, ids, tracks.size());
                }
            } catch (Exception ex) {
                Logger.printInfo(() -> "Could not play: " + tracks, ex);
                Utils.showToastLong(str("morphe_music_ask_music_not_found"));
            }
        });
    }

    /**
     * @return The playlist as an M3U file, with the links of the songs already found,
     *         and searches of the others.
     */
    static String toM3u(Playlist playlist) {
        StringBuilder m3u = new StringBuilder("#EXTM3U\n#PLAYLIST:").append(playlist.title()).append('\n');
        for (Track track : playlist.tracks()) {
            m3u.append("#EXTINF:-1,").append(track.artist()).append(" - ").append(track.title()).append('\n');
            String id = !track.videoId().isEmpty() ? track.videoId() : videoIds.get(track.query());
            m3u.append(id == null || id.isEmpty() ? "ytsearch:" + track.query() : WATCH_URL + id).append('\n');
        }
        return m3u.toString();
    }

    /**
     * Creates the playlist in the YouTube account of the OAuth token of the settings.
     */
    static void syncToYouTube(Playlist playlist) {
        String token = Settings.ASK_MUSIC_YOUTUBE_TOKEN.get().trim();
        if (token.isEmpty()) {
            Utils.showToastLong(str("morphe_music_ask_music_youtube_token_missing"));
            return;
        }

        Utils.showToastShort(str("morphe_music_ask_music_syncing"));
        Utils.runOnBackgroundThread(() -> {
            try {
                JSONObject created = postYouTube(token, "/playlists?part=snippet,status", new JSONObject()
                        .put("snippet", new JSONObject()
                                .put("title", playlist.title())
                                .put("description", playlist.description()))
                        .put("status", new JSONObject()
                                .put("privacyStatus", Settings.ASK_MUSIC_YOUTUBE_PRIVACY.get())));
                String playlistId = created.getString("id");

                for (Track track : playlist.tracks()) {
                    String videoId = videoId(track);
                    if (videoId == null) continue;
                    postYouTube(token, "/playlistItems?part=snippet", new JSONObject()
                            .put("snippet", new JSONObject()
                                    .put("playlistId", playlistId)
                                    .put("resourceId", new JSONObject()
                                            .put("kind", "youtube#video")
                                            .put("videoId", videoId))));
                }
                Utils.showToastLong(str("morphe_music_ask_music_synced"));
            } catch (Exception ex) {
                Logger.printInfo(() -> "Could not sync the playlist", ex);
                Utils.showToastLong(str("morphe_music_ask_music_sync_failed", ex.getMessage()));
            }
        });
    }

    private static JSONObject postYouTube(String token, String path, JSONObject body) throws Exception {
        HttpURLConnection connection = Requester.openConnection(YOUTUBE_API_URL + path);
        try {
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            connection.setDoOutput(true);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }

            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException(code + " " + Requester.parseErrorString(connection));
            }
            return Requester.parseJSONObject(connection);
        } finally {
            connection.disconnect();
        }
    }
}
