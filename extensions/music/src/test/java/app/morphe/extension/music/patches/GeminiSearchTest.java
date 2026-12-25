/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7000
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.music.patches.AndroidAutoSearchResponseParser.ResultCategory;
import app.morphe.extension.music.patches.AndroidAutoSearchResponseParser.SearchResult;
import app.morphe.extension.shared.TestEnvironment;
import app.morphe.extension.shared.innertube.queue.PlaylistQueueRenderer.NavigationEndpoint;
import app.morphe.extension.shared.innertube.queue.PlaylistQueueRenderer.WatchPlaylistEndpoint;

/**
 * The rows are shortened copies of real search results, in the order YouTube Music lists them.
 */
public class GeminiSearchTest {

    private static final List<SearchResult> QUEEN = List.of(
            video("Don't Stop Me Now (Digital Remaster)", "Video • Queen • 3:35"),
            song("Don't Stop Me Now (Remastered 2011)", "Queen • 3:30"),
            artist("Queen"),
            video("Don't Stop Me Now", "Video • Foxes"),
            song("Don't Stop Me Now", "Song • Queen"));

    private static final List<SearchResult> BLINDING_LIGHTS = List.of(
            video("The Weeknd - Blinding Lights (Bazan Tariq Remix)", "Video • Swick Trap • 3:01"),
            song("Blinding Lights (Remix)", "Song • The Weeknd & ROSALÍA"),
            song("Blinding Lights", "Song • The Weeknd"),
            song("Blinding Lights (Major Lazer Remix) (feat. Major Lazer)", "Song • The Weeknd"),
            song("Blinding Lights (Cyberpunk Shamisen Cover)", "Song • TOKYO SAMURAI SYNDICATE"),
            artist("The Weeknd"));

    private static final List<SearchResult> MONEY = List.of(
            video("Money (Early Mix)", "Video • PINK FLOYD • 4:44"),
            song("Money", "Song • Easy Star All-Stars"),
            song("Money", "Song • Pink Floyd"));

    @BeforeClass
    public static void setUp() {
        TestEnvironment.bootstrap();
    }

    @Test
    public void titleAndArtistMatchInEitherOrder() {
        String expected = "Don't Stop Me Now | Song • Queen";
        assertEquals(expected, play(spoken("dont stop me now queen"), QUEEN));
        assertEquals(expected, play(spoken("queen dont stop me now on morphe music"), QUEEN));
        assertEquals(expected, play(songRequest("dont stop me now", "queen", ""), QUEEN));
    }

    @Test
    public void requestedVersionIsPreferred() {
        assertEquals("Blinding Lights (Remix) | Song • The Weeknd & ROSALÍA",
                play(spoken("blinding lights remix the weeknd"), BLINDING_LIGHTS));
        assertEquals("Blinding Lights | Song • The Weeknd",
                play(spoken("the weeknd blinding lights"), BLINDING_LIGHTS));
    }

    @Test
    public void queryCanRepeatTheSeparateArtist() {
        String expected = "Blinding Lights (Remix) | Song • The Weeknd & ROSALÍA";
        assertEquals(expected, play(spoken("blinding lights remix the weeknd", "The Weeknd"), BLINDING_LIGHTS));
        assertEquals(expected, play(spoken("the weeknd blinding lights remix", "The Weeknd"), BLINDING_LIGHTS));
        assertEquals("Don't Stop Me Now | Song • Queen",
                play(spoken("dont stop me now by queen", "Queen"), QUEEN));
    }

    @Test
    public void oneWordTitleWithoutArtistKeepsTheFirstArtist() {
        assertEquals("Money | Song • Pink Floyd",
                play(songRequest("Money", "", "The Dark Side of the Moon"), MONEY));
        assertEquals("Money (Early Mix) | Video • PINK FLOYD • 4:44",
                play(songRequest("Time", "", "The Dark Side of the Moon"), MONEY));
    }

    @Test
    public void artistSpellingCanDifferUnlessTheArtistIsKnown() {
        List<SearchResult> results = List.of(
                video("Starboy ft. Daft Punk (Official Video)", "Video • The Weeknd • 4:34"),
                song("Starboy (feat. Daft Punk)", "Song • The Weeknd"));
        assertEquals("Starboy (feat. Daft Punk) | Song • The Weeknd", play(spoken("starboy the weekend"), results));

        results = List.of(
                song("Bones", "Song • Imagine Dragons"),
                song("Hello", "Song • Adela"));
        assertEquals("Bones | Song • Imagine Dragons", play(songRequest("Hello", "Adele", ""), results));
    }

    @Test
    public void spokenWordsCanBeSplitDifferently() {
        List<SearchResult> results = List.of(
                video("Back In Black (Official 4K Video)", "Video • AC/DC • 4:14"),
                song("Back In Black", "Song • AC/DC"));
        assertEquals("Back In Black | Song • AC/DC", play(spoken("back in black acdc"), results));
    }

    @Test
    public void firstPlayableResultIsTheFallback() {
        List<SearchResult> results = new ArrayList<>();
        results.add(row(ResultCategory.VIDEOS, "Unavailable", "Video • Someone", false));
        results.addAll(MONEY);
        assertEquals("Money (Early Mix) | Video • PINK FLOYD • 4:44", play(spoken("something else"), results));
    }

    @Test
    public void otherMediaTypesHaveNoFallback() {
        assertNull(play(new GeminiSearch("Money", ResultCategory.ALBUMS, true, "", ""), MONEY));
        assertNull(play(spoken("money"), Collections.emptyList()));
    }

    @Test
    public void savedPlaylistsAreCheckedUnlessASongIsRequested() {
        assertTrue(spoken("dont stop me now queen").select(QUEEN).searchLibrary());
        assertTrue(new GeminiSearch("Money", ResultCategory.PLAYLISTS, true, "", "").select(MONEY).searchLibrary());
        assertFalse(songRequest("dont stop me now", "queen", "").select(QUEEN).searchLibrary());
        assertFalse("A direct match was not used",
                spoken("don't stop me now queen").select(QUEEN).searchLibrary());
    }

    private static GeminiSearch spoken(String query) {
        return spoken(query, "");
    }

    private static GeminiSearch spoken(String query, String artist) {
        return new GeminiSearch(query, null, false, artist, "");
    }

    private static GeminiSearch songRequest(String title, String artist, String album) {
        return new GeminiSearch(title, ResultCategory.SONGS, true, artist, album);
    }

    private static SearchResult song(String title, String subtitle) {
        return row(ResultCategory.SONGS, title, subtitle, true);
    }

    private static SearchResult video(String title, String subtitle) {
        return row(ResultCategory.VIDEOS, title, subtitle, true);
    }

    private static SearchResult artist(String name) {
        return row(ResultCategory.ARTISTS, name, "Artist • 153M monthly audience", true);
    }

    private static SearchResult row(ResultCategory category, String title, String subtitle, boolean playable) {
        var playCommand = NavigationEndpoint.newBuilder();
        if (playable) playCommand.setWatchPlaylistEndpoint(WatchPlaylistEndpoint.newBuilder().setPlaylistId("PL1"));
        return new SearchResult(title, subtitle, "", playCommand.build().toByteArray(), false, category, false,
                ProtoMessage.EMPTY);
    }

    private static String play(GeminiSearch search, List<SearchResult> results) {
        SearchResult result = search.select(results).result();
        return result == null ? null : result.title() + " | " + result.subtitle();
    }
}
