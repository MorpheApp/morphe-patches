/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6285
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.askmusic;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;

import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import app.morphe.extension.music.patches.askmusic.AskMusicData.Playlist;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Track;
import app.morphe.extension.music.patches.musiclinks.MusicLinks;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;

/**
 * Plays, exports and syncs the songs of Ask Music.
 */
final class AskMusicPlaylists {

    private static final String YOUTUBE_API_URL = "https://www.googleapis.com/youtube/v3";
    private static final String WATCH_URL = "https://music.youtube.com/watch?v=";

    /**
     * Video IDs of the searches of the songs, or an empty string for a song not found.
     */
    private static final Map<String, String> videoIds = new ConcurrentHashMap<>();

    private AskMusicPlaylists() {
    }

    /**
     * Finds the video ID of a song, such as for its thumbnail.
     *
     * @param onFound Called on the main thread with the ID, or with null if the song is not found.
     */
    static void findVideoId(Track track, Consumer<String> onFound) {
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
     * Called on a background thread.
     */
    @Nullable
    private static String videoId(Track track) {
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
                List<String> queries = new ArrayList<>();
                for (Track track : tracks) queries.add(track.query());
                if (!MusicLinks.playSongs(context, queries)) {
                    Utils.showToastLong(str("morphe_music_ask_music_not_found"));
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
            String id = videoIds.get(track.query());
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
