/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */


package app.morphe.extension.music.patches.lyrics.requests;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.utils.JsonUtils;

/**
 * Public song search of iTunes. The track ids it finds are the ids of Apple Music.
 */
final class ITunesSearch {
    private static final String SEARCH_URL = "https://itunes.apple.com/search";

    private ITunesSearch() {
    }

    /**
     * @return The songs that match the track, see {@link #rank}, or an empty list if the search failed.
     */
    static List<JSONObject> search(TrackInfo track) {
        HttpURLConnection connection = null;
        try {
            String term = LyricsRequests.encode(track.title() + " " + track.artist());
            connection = LyricsRequests.openConnection(SEARCH_URL + "?term=" + term + "&entity=song&limit=5");
            if (connection.getResponseCode() != 200) {
                return List.of();
            }
            JSONArray results = LyricsRequests.parseGzipJsonObject(connection).optJSONArray("results");
            return results == null ? List.of() : rank(results, track);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not search iTunes for song", ex);
            return List.of();
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /**
     * @return The songs that match well enough. Songs with the title and the artist of the track
     *         come first, and then the song with the best score.
     */
    static List<JSONObject> rank(JSONArray results, TrackInfo track) {
        String title = track.title().toLowerCase(Locale.ROOT).trim();
        String artist = track.artist().toLowerCase(Locale.ROOT).trim();

        List<RankedSong> songs = new ArrayList<>();
        for (JSONObject item : JsonUtils.objects(results)) {
            if (item.optLong("trackId", 0) == 0) {
                continue;
            }
            String itemTitle = item.optString("trackName", "");
            String itemArtist = item.optString("artistName", "");
            final int score = LyricsRequests.scoreTrackCandidate(itemTitle, itemArtist,
                    item.optLong("trackTimeMillis", 0) / 1000, track);
            if (score < LyricsRequests.SOFT_MIN) {
                continue;
            }
            final boolean exact = !title.isEmpty() && !artist.isEmpty()
                    && itemTitle.toLowerCase(Locale.ROOT).contains(title)
                    && itemArtist.toLowerCase(Locale.ROOT).contains(artist);
            songs.add(new RankedSong(item, score, exact));
        }
        songs.sort(Comparator.comparing(RankedSong::exact).thenComparingInt(RankedSong::score).reversed());

        List<JSONObject> ranked = new ArrayList<>(songs.size());
        for (RankedSong song : songs) {
            ranked.add(song.item());
        }
        return ranked;
    }

    private record RankedSong(JSONObject item, int score, boolean exact) {
    }
}
