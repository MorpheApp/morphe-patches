/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.requests;

import static org.junit.Assert.assertEquals;

import androidx.annotation.Nullable;

import org.json.JSONObject;
import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.parsers.LRCParser;

public class FetchCandidatesTest {

    @Test
    public void skipsCandidatesWithoutResultAndFailures() {
        List<String> results = LyricsRequests.fetchCandidates("Test", List.of(1, 2, 3, 4), candidate -> {
            if (candidate == 2) {
                return null;
            }
            if (candidate == 3) {
                throw new IOException("expected");
            }
            return "result " + candidate;
        });

        assertEquals(List.of("result 1", "result 4"), results);
    }

    @Test
    public void stopsOnceEnoughCandidatesHaveAResult() {
        List<Integer> candidates = new ArrayList<>();
        for (int i = 0; i < 3 * LyricsRequests.MAX_CANDIDATES; i++) {
            candidates.add(i);
        }
        List<Integer> fetched = new ArrayList<>();

        // Every other candidate has a result.
        List<Integer> results = LyricsRequests.fetchCandidates("Test", candidates, candidate -> {
            fetched.add(candidate);
            return candidate % 2 == 0 ? null : candidate;
        });

        assertEquals(LyricsRequests.MAX_CANDIDATES, results.size());
        assertEquals(2 * LyricsRequests.MAX_CANDIDATES, fetched.size());
    }

    @Test
    public void ordersVideoIdCandidatesBySyncAndThenByVotes() throws Exception {
        List<JSONObject> entries = List.of(
                new JSONObject("{'text': 'plain, most votes', 'votes': 9}"),
                new JSONObject("{'text': '[00:01.00]synced, no votes'}"),
                new JSONObject("{'text': ''}"),
                new JSONObject("{'text': '[00:01.00]synced, voted', 'votes': 2}"));

        List<String> found = new ArrayList<>();
        for (Lyrics.ScoredLyrics scored : LyricsRequests.videoIdCandidates(entries, "votes",
                FetchCandidatesTest::parse)) {
            found.add(scored.lyrics().lines().get(0).text());
        }

        assertEquals(List.of("synced, voted", "synced, no votes", "plain, most votes"), found);
    }

    @Nullable
    private static Lyrics parse(JSONObject entry) {
        String text = entry.optString("text");
        if (text.isEmpty()) {
            return null;
        }
        final boolean synced = text.startsWith("[");
        return new Lyrics(synced ? LRCParser.parseSynced(text) : LRCParser.parsePlain(text), "Test", synced,
                null, null, null, null, null, null, null);
    }
}
