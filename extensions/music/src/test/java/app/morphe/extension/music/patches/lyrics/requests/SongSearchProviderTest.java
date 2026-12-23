/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.requests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.music.patches.lyrics.LyricsFixtures;
import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;

public class SongSearchProviderTest {

    private static final TrackInfo TRACK = new TrackInfo("Blue Sky", "Some Artist", null, 200);

    private static final class FakeProvider extends SongSearchProvider {
        private final List<Song> songs = new ArrayList<>();
        private final List<String> fetched = new ArrayList<>();

        FakeProvider(int minScore) {
            super(minScore);
        }

        void add(String id, String title, String artist, long durationSec) throws JSONException {
            songs.add(new Song(new JSONObject().put("id", id), title, artist, durationSec, null));
        }

        @Override
        protected List<Song> searchSongs(String keyword) {
            assertEquals("Blue Sky Some Artist", keyword);
            return songs;
        }

        @Override
        protected Lyrics fetchLyrics(JSONObject song) throws JSONException {
            String id = song.getString("id");
            fetched.add(id);
            if (id.equals("empty")) return null;
            if (id.equals("broken")) throw new JSONException("broken");
            return LyricsFixtures.synced(LyricsFixtures.line(1000, id));
        }

        @Override
        public String name() {
            return "Fake";
        }
    }

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
        LyricsRequests.setCustomMatchMode(false);
    }

    @After
    public void tearDown() {
        LyricsRequests.setCustomMatchMode(false);
    }

    @Test
    public void lookupUsesTheBestSong() throws Exception {
        FakeProvider provider = new FakeProvider(LyricsRequests.SOFT_MIN);
        provider.add("other", "Red Sea", "Nobody", 90);
        provider.add("match", "Blue Sky", "Some Artist", 200);

        LyricsProvider.FetchResult result = provider.fetch(TRACK);
        assertNotNull(result);
        assertEquals("Blue Sky", result.sourceTitle());
        assertEquals("Some Artist", result.sourceArtist());
        assertEquals(200, result.sourceDurationSec());
        assertEquals(List.of("match"), provider.fetched);
    }

    @Test
    public void lookupIgnoresSongsBelowTheMinimumScore() throws Exception {
        FakeProvider provider = new FakeProvider(LyricsRequests.SOFT_MIN);
        assertNull(provider.fetch(TRACK));

        provider.add("other", "Red Sea", "Nobody", 90);
        assertNull(provider.fetch(TRACK));
        assertEquals(List.of(), provider.fetched);
    }

    @Test
    public void candidatesSkipSongsWithoutLyrics() throws Exception {
        FakeProvider provider = new FakeProvider(LyricsRequests.SOFT_MIN);
        provider.add("empty", "Blue Sky", "Some Artist", 200);
        provider.add("broken", "Blue Sky", "Some Artist", 200);
        provider.add("match", "Blue Sky", "Some Artist", 200);

        List<Lyrics.ScoredLyrics> candidates = provider.fetchCandidates(TRACK);
        assertEquals(List.of("empty", "broken", "match"), provider.fetched);
        assertEquals(1, candidates.size());
        assertEquals("match", candidates.get(0).lyrics().lines().get(0).text());
    }
}
