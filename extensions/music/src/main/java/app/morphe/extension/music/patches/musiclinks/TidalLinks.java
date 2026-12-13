/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6362
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.musiclinks;

import androidx.annotation.Nullable;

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
 * TIDAL links. The title and artist come from the structured data of the page. The songs of a
 * playlist come from its embed page, which lists the first 50 songs.
 */
final class TidalLinks {

    /**
     * A song, album, artist or playlist link, such as tidal.com/track/77646168,
     * tidal.com/browse/album/77646153, listen.tidal.com/artist/jay/3528326 or
     * tidal.com/playlist/36ea71a8-445e-41a4-82ab-6628c581535d. A song shared from an album is the
     * album link followed by /track/ and the song ID.
     */
    private static final Pattern ITEM_LINK = Pattern.compile(
            "https?://(?:www\\.|listen\\.)?tidal\\.com/(?:browse/)?(track|album|artist|playlist)/"
                    + "(?:[\\w-]+/)?([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}|\\d+)"
                    + "(?:/track/(\\d+))?");
    private static final int TYPE_GROUP = 1;
    private static final int ID_GROUP = 2;
    private static final int ALBUM_SONG_ID_GROUP = 3;

    private static final String PAGE_URL = "https://tidal.com/";
    /** Structured data of the page. The first one is the song, album, artist or playlist. */
    private static final Pattern PAGE_DATA = Pattern.compile(
            "<script[^>]*application/ld\\+json[^>]*>(.+?)</script>", Pattern.DOTALL);

    private static final String PLAYLIST_EMBED_URL = "https://embed.tidal.com/playlists/";
    private static final int MAX_EMBED_PAGE_SONGS = 50;
    /** Songs of the embed page, in the order of the playlist. */
    private static final Pattern EMBED_PAGE_SONG = Pattern.compile("<list-item[^>]* product-id=\"(\\d+)\"");
    /** Title and artists of each song of the embed page, by song ID. */
    private static final Pattern EMBED_PAGE_DATA = Pattern.compile(
            "window\\.tidalMediaSessionMetadata=(\\{.+?\\});\\s*\\n", Pattern.DOTALL);

    private TidalLinks() {
    }

    /**
     * @return Type, title and artist of the link. Null if it is not a TIDAL song, album, artist or
     *         playlist link.
     */
    @Nullable
    static Item read(String link) throws Exception {
        Matcher item = ITEM_LINK.matcher(link);
        if (!item.lookingAt()) return null;

        String albumSongId = item.group(ALBUM_SONG_ID_GROUP);
        ItemType type = albumSongId == null ? ItemType.fromPath(item.group(TYPE_GROUP)) : ItemType.TRACK;
        String id = albumSongId == null ? item.group(ID_GROUP) : albumSongId;
        if (type == ItemType.PLAYLIST) return readPlaylist(id);

        JSONObject data = readPageData(type, id);
        String title = data.getString("name");
        if (type == ItemType.ARTIST) return Item.of(type, title, null);
        return Item.of(type, title, data.getJSONArray("byArtist").getJSONObject(0).getString("name"));
    }

    private static Item readPlaylist(String id) throws Exception {
        String page = Requester.parseStringAndDisconnect(MusicLinks.openConnection(PLAYLIST_EMBED_URL + id));
        Matcher data = EMBED_PAGE_DATA.matcher(page);
        if (!data.find()) throw new IOException("No data on embed page of playlist: " + id);

        JSONObject songs = new JSONObject(data.group(1));
        List<String> queries = new ArrayList<>();
        Matcher song = EMBED_PAGE_SONG.matcher(page);
        while (song.find()) {
            JSONObject metadata = songs.optJSONObject(song.group(1));
            if (metadata == null) continue;
            queries.add(Item.query(metadata.getString("title"), Item.firstArtist(metadata.optString("artist"))));
        }
        return Item.firstSongs(queries, MAX_EMBED_PAGE_SONGS, "TIDAL",
                () -> readPageData(ItemType.PLAYLIST, id).getInt("numTracks"));
    }

    private static JSONObject readPageData(ItemType type, String id) throws Exception {
        return new JSONObject(MusicLinks.readPageData(PAGE_URL + type.path + "/" + id, PAGE_DATA));
    }
}
