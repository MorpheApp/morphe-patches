/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6548
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.musiclinks;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class MusicServiceLinksTest {

    private static JSONArray results(String... titlesAndArtists) throws Exception {
        JSONArray results = new JSONArray();
        for (int i = 0; i < titlesAndArtists.length; i += 2) {
            results.put(new JSONObject()
                    .put("trackName", titlesAndArtists[i])
                    .put("artistName", titlesAndArtists[i + 1]));
        }
        return results;
    }

    @Test
    public void findsTheVideoOfSharedLinks() {
        assertEquals("fJ9rUzIMcZQ", MusicServiceLinks.findVideoId(
                "https://music.youtube.com/watch?v=fJ9rUzIMcZQ&si=abc"));
        assertEquals("fJ9rUzIMcZQ", MusicServiceLinks.findVideoId(
                "Listen: https://www.youtube.com/watch?list=RDAMVM&v=fJ9rUzIMcZQ"));
        assertEquals("fJ9rUzIMcZQ", MusicServiceLinks.findVideoId("https://youtu.be/fJ9rUzIMcZQ"));
        assertNull(MusicServiceLinks.findVideoId("https://music.youtube.com/playlist?list=PL123"));
        assertNull(MusicServiceLinks.findVideoId(null));
    }

    @Test
    public void appleMusicMatchPrefersTheSameTitle() throws Exception {
        JSONArray results = results(
                "Despacito (Remix)", "Luis Fonsi & Daddy Yankee",
                "Despacito", "Luis Fonsi & Daddy Yankee");
        assertEquals("Despacito", AppleMusicLinks.findMatch(results, "Despacito", "Luis Fonsi")
                .getString("trackName"));
        assertEquals("Despacito (Remix)", AppleMusicLinks.findMatch(results, "Despacito (2017)", "Daddy Yankee")
                .getString("trackName"));
    }

    @Test
    public void appleMusicMatchIsNotAnotherArtistOrSong() throws Exception {
        JSONArray results = results("Blue Moon", "Eve Owen", "Moon", "Eve");
        assertNull(AppleMusicLinks.findMatch(results, "Blue Moon", "Eve"));
    }
}
