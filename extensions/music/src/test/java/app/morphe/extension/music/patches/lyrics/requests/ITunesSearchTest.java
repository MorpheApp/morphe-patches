/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */


package app.morphe.extension.music.patches.lyrics.requests;

import static org.junit.Assert.assertEquals;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.music.patches.lyrics.model.TrackInfo;

public class ITunesSearchTest {
    private static final TrackInfo TRACK = new TrackInfo("Clair de Lune", "Debussy", "", 300);

    private static JSONObject song(long id, String title, String artist, int seconds) throws JSONException {
        return new JSONObject()
                .put("trackId", id)
                .put("trackName", title)
                .put("artistName", artist)
                .put("trackTimeMillis", seconds * 1000L);
    }

    private static List<Long> rankedIds(JSONObject... songs) {
        List<Long> ids = new ArrayList<>();
        for (JSONObject song : ITunesSearch.rank(new JSONArray(List.of(songs)), TRACK)) {
            ids.add(song.optLong("trackId"));
        }
        return ids;
    }

    @Test
    public void songsOfOtherArtistsAndSongsWithoutIdAreLeftOut() throws JSONException {
        assertEquals(List.of(2L), rankedIds(
                song(1, "Another Song", "Someone Else", 120),
                song(2, "Clair de Lune", "Debussy", 300),
                song(0, "Clair de Lune", "Debussy", 300)));
    }

    @Test
    public void theRecordingWithTheSameLengthComesFirst() throws JSONException {
        assertEquals(2L, (long) rankedIds(
                song(1, "Clair de Lune", "Debussy", 306),
                song(2, "Clair de Lune", "Debussy", 300)).get(0));
    }
}
