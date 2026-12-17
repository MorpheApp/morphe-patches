/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5713
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.musiclinks;

import android.net.Uri;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.music.patches.musiclinks.MusicLinks.Item;
import app.morphe.extension.music.patches.musiclinks.MusicLinks.ItemType;
import app.morphe.extension.shared.requests.Requester;

/**
 * Deezer links. Short links are followed to the deezer.com link. The title and artist come from
 * the public Deezer API.
 */
final class DeezerLinks {

    /** Share links, which redirect to a deezer.com link. */
    private static final Pattern SHORT_LINK = Pattern.compile("https?://link\\.deezer\\.com/s/.*");

    /** A song, album, artist or playlist link, with an optional "/fr/" language prefix. */
    private static final Pattern ITEM_LINK = Pattern.compile(
            "https?://(?:www\\.)?deezer\\.com/(?:[a-z]{2}(?:-[a-z]{2})?/)?(track|album|artist|playlist)/(\\d+)");

    /** Any deezer.com link. */
    private static final Pattern DEEZER_LINK = Pattern.compile("https?://(?:www\\.)?deezer\\.com/.*");

    /** Has the same item types and IDs as the links. */
    private static final String API_URL = "https://api.deezer.com/";

    private DeezerLinks() {
    }

    /**
     * @return Type, title and artist of the link. Null if it is not a Deezer song, album, artist or
     *         playlist link.
     */
    @Nullable
    static Item read(String link) throws Exception {
        if (!DEEZER_LINK.matcher(link).matches() && !SHORT_LINK.matcher(link).matches()) return null;

        Matcher item = MusicLinks.followToItem(link, ITEM_LINK, DEEZER_LINK);
        if (item == null) return null;

        ItemType type = ItemType.fromPath(item.group(1));
        JSONObject result = Requester.parseJSONObjectAndDisconnect(
                MusicLinks.openConnection(API_URL + type.path + "/" + item.group(2)));
        // An unknown ID is answered with status 200 and an error object.
        if (result.has("error")) throw new IOException("Not found: " + link + " " + result.get("error"));

        if (type == ItemType.ARTIST) return Item.of(type, result.getString("name"), null);
        if (type == ItemType.PLAYLIST) return readPlaylist(result.getJSONObject("tracks").getJSONArray("data"));
        return Item.of(type, result.getString("title"), result.getJSONObject("artist").getString("name"));
    }

    /**
     * @return Deezer link of the song, or null if the search finds none.
     */
    @Nullable
    static String findSong(String title, String artist) throws Exception {
        // A quote in the title or artist would end the quoted search term.
        String query = "artist:\"" + artist.replace('"', ' ') + "\" track:\"" + title.replace('"', ' ') + "\"";
        JSONArray songs = Requester.parseJSONObjectAndDisconnect(MusicLinks.openConnection(
                API_URL + "search?limit=1&q=" + Uri.encode(query))).getJSONArray("data");
        return songs.length() == 0 ? null : songs.getJSONObject(0).getString("link");
    }

    private static Item readPlaylist(JSONArray tracks) throws Exception {
        List<String> queries = new ArrayList<>();
        for (int i = 0; i < tracks.length(); i++) {
            JSONObject track = tracks.getJSONObject(i);
            queries.add(Item.query(track.getString("title"), track.getJSONObject("artist").getString("name")));
        }
        return new Item(ItemType.PLAYLIST, queries);
    }
}
