/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7441
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.discordrpc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Set;

public class ExcludedAuthorsTest {

    @Test
    public void channelsOfAllForms() {
        assertEquals(Set.of("UC1234567890123456789012", "UCabcdefghijklmnopqrstuv", "@Some.Artist", "@other",
                "@ひろ", "@%E3%81%B2", "@shared", "c/Name", "user/Name"), ExcludedAuthors.parseChannels("""
                UC1234567890123456789012
                https://music.youtube.com/channel/UCabcdefghijklmnopqrstuv?si=abc
                https://www.youtube.com/@Some.Artist/videos
                  @other\s
                @ひろ
                https://youtube.com/@%E3%81%B2?si=UC1234567890123456789099
                https://www.youtube.com/c/Name/featured
                Youtube.com/user/Name
                Some Artist https://youtube.com/@shared

                Some Artist
                """));
    }

    @Test
    public void namesAreNotChannels() {
        assertEquals(Set.of(), ExcludedAuthors.parseChannels("""
                THE IDOLM@STER
                @ The Disco
                c/o Someone
                UC1234567890123456789012345

                """));
        assertEquals(Set.of(), ExcludedAuthors.parseChannels(""));
    }

    @Test
    public void exactNames() {
        String names = " some channel \n\nYeat - Topic";
        assertTrue(ExcludedAuthors.isNameExcluded(names, "Some Channel", false));
        assertTrue(ExcludedAuthors.isNameExcluded(names, "Yeat", false));
        assertTrue(ExcludedAuthors.isNameExcluded("Yeat", "Yeat - Topic", false));
        assertFalse(ExcludedAuthors.isNameExcluded(names, "Some Channel 2", false));
        assertFalse(ExcludedAuthors.isNameExcluded("Tom", "Tom & Jerry", false));
        assertFalse("An empty setting excludes nothing", ExcludedAuthors.isNameExcluded("", "", true));
    }

    @Test
    public void oneOfSeveralArtists() {
        String author = "Tyler, The Creator, A$AP Rocky & Yeat";
        for (String name : new String[]{"tyler, the creator", "A$AP ROCKY", "Yeat", author}) {
            assertTrue(name, ExcludedAuthors.isNameExcluded(name, author, true));
        }
        for (String name : new String[]{"Rocky", "Yea", "The"}) {
            assertFalse(name, ExcludedAuthors.isNameExcluded(name, author, true));
        }
    }

    @Test
    public void allChannelsOfTheVideo() throws JSONException {
        JSONObject response = new JSONObject("""
                {"owner": {"trackingParams": "UC0000000000000000000000", "channels": [
                {"browseEndpoint": {"browseId": "UC1234567890123456789012"}},
                {"browseEndpoint": {"browseId": "UCabcdefghijklmnopqrstuv"}},
                {"browseEndpoint": {"browseId": "FEsubscriptions"}}]}}""");
        assertEquals(Set.of("UC1234567890123456789012", "UCabcdefghijklmnopqrstuv"),
                ExcludedAuthors.findChannels(response));
        assertTrue(ExcludedAuthors.findChannels(null).isEmpty());
    }
}
