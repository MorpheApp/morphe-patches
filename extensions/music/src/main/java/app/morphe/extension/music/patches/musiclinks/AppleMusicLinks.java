/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5713
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.musiclinks;

import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.normalize;

import android.net.Uri;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch;
import app.morphe.extension.music.patches.musiclinks.MusicLinks.Item;
import app.morphe.extension.music.patches.musiclinks.MusicLinks.ItemType;
import app.morphe.extension.music.shared.metadata.ArtistCredits;
import app.morphe.extension.shared.requests.Requester;

/**
 * Apple Music links. The title and artist come from the public iTunes lookup endpoint. The songs
 * of a playlist come from its page.
 */
final class AppleMusicLinks {

    /**
     * A song, album or artist link, such as music.apple.com/fr/song/bohemian-rhapsody/6781024437.
     * The name in the path is optional. A song shared from an album is the album link with the
     * song ID in the "i" parameter: music.apple.com/fr/album/a-night-at-the-opera/6781024026?i=6781024437
     */
    private static final Pattern ITEM_LINK = Pattern.compile(
            "https?://music\\.apple\\.com/([a-z]{2})/(song|album|artist)/(?:[^/?#]+/)?(\\d+)"
                    + "(?:\\?(?:[^#]*&)?i=(\\d+))?");
    private static final int COUNTRY_GROUP = 1;
    private static final int TYPE_GROUP = 2;
    private static final int ID_GROUP = 3;
    private static final int ALBUM_SONG_ID_GROUP = 4;

    /** A playlist link, such as music.apple.com/us/playlist/todays-hits/pl.f4d106fed2bd41149aaacabb233eb5eb */
    private static final Pattern PLAYLIST_LINK = Pattern.compile(
            "https?://music\\.apple\\.com/([a-z]{2})/playlist/(?:[^/?#]+/)?pl\\.[\\w-]+");

    /** Structured data of the playlist page, with the link of each song. */
    private static final Pattern PLAYLIST_PAGE_DATA = Pattern.compile(
            "<script id=schema:music-playlist type=\"application/ld\\+json\">(.+?)</script>", Pattern.DOTALL);
    /** The song ID is the end of the song link. */
    private static final Pattern SONG_ID = Pattern.compile("/(\\d+)$");

    /** The country of the link is required, as the lookup only finds items sold in the given country. */
    private static final String LOOKUP_URL = "https://itunes.apple.com/lookup?id=%s&country=%s";
    private static final String SEARCH_URL = "https://itunes.apple.com/search?entity=song&limit=10&term=%s&country=%s";
    /** The "uo" parameter that the search adds to its links. */
    private static final Pattern TRACKING_PARAMETER = Pattern.compile("[?&]uo=\\d+");

    private AppleMusicLinks() {
    }

    /**
     * @return Type, title and artist of the link. Null if it is not an Apple Music song, album, artist
     *         or playlist link.
     */
    @Nullable
    static Item read(String link) throws Exception {
        Matcher playlist = PLAYLIST_LINK.matcher(link);
        if (playlist.lookingAt()) return readPlaylist(playlist.group(), playlist.group(COUNTRY_GROUP));

        Matcher item = ITEM_LINK.matcher(link);
        if (!item.lookingAt()) return null;

        String path = item.group(TYPE_GROUP);
        String albumSongId = item.group(ALBUM_SONG_ID_GROUP);
        // Apple Music calls a track a song.
        ItemType type = path.equals("song") || albumSongId != null ? ItemType.TRACK : ItemType.fromPath(path);
        String id = albumSongId == null ? item.group(ID_GROUP) : albumSongId;

        JSONArray results = Requester.parseJSONObjectAndDisconnect(MusicLinks.openConnection(
                String.format(LOOKUP_URL, id, item.group(COUNTRY_GROUP)))).getJSONArray("results");
        if (results.length() == 0) throw new IOException("Not found: " + link);
        JSONObject result = results.getJSONObject(0);

        String artist = result.getString("artistName");
        return switch (type) {
            case TRACK -> Item.of(type, result.getString("trackName"), artist);
            case ALBUM -> Item.of(type, result.getString("collectionName"), artist);
            case ARTIST -> Item.of(type, artist, null);
            // Playlist links have their own pattern, and are read before.
            case PLAYLIST -> throw new IllegalStateException(link);
        };
    }

    /**
     * @param country Country of the store to search, such as "fr".
     * @return Apple Music link of the song, or null if the search finds none.
     */
    @Nullable
    static String findSong(String title, String artist, String country) throws Exception {
        JSONArray results = Requester.parseJSONObjectAndDisconnect(MusicLinks.openConnection(
                String.format(SEARCH_URL, Uri.encode(Item.query(title, artist)), country))).getJSONArray("results");
        JSONObject song = findMatch(results, title, artist);
        return song == null ? null : TRACKING_PARAMETER.matcher(song.getString("trackViewUrl")).replaceAll("");
    }

    /**
     * The search also finds covers and songs of other artists, which can even come first.
     *
     * @return Result with the same title, or else the first one that differs only in the text in
     *         brackets, such as "(Remastered 2011)". Null if there is none by one of the artists.
     */
    @Nullable
    static JSONObject findMatch(JSONArray results, String title, String artist) throws JSONException {
        Set<String> artists = splitArtists(artist);
        JSONObject otherVersion = null;
        for (int i = 0; i < results.length(); i++) {
            JSONObject song = results.getJSONObject(i);
            String songTitle = song.getString("trackName");
            if (!normalize(songTitle).equals(normalize(title))
                    || Collections.disjoint(splitArtists(song.getString("artistName")), artists)) continue;

            if (songTitle.equalsIgnoreCase(title)) return song;
            if (otherVersion == null) otherVersion = song;
        }
        return otherVersion;
    }

    private static Set<String> splitArtists(String artists) {
        return ArtistCredits.splitToSet(artists, "[,&]", EnableAudioVideoSwitchPatch::normalize);
    }

    private static Item readPlaylist(String playlistUrl, String country) throws Exception {
        JSONArray tracks = new JSONObject(MusicLinks.readPageData(playlistUrl, PLAYLIST_PAGE_DATA))
                .getJSONArray("track");
        List<String> songIds = new ArrayList<>();
        for (int i = 0; i < tracks.length(); i++) {
            Matcher songId = SONG_ID.matcher(tracks.getJSONObject(i).getString("url"));
            if (songId.find()) songIds.add(songId.group(1));
        }
        if (songIds.isEmpty()) throw new IOException("No songs on playlist page: " + playlistUrl);

        // One lookup finds the artists of all songs, in the order of the IDs.
        JSONArray results = Requester.parseJSONObjectAndDisconnect(MusicLinks.openConnection(
                String.format(LOOKUP_URL, String.join(",", songIds), country))).getJSONArray("results");
        List<String> queries = new ArrayList<>();
        for (int i = 0; i < results.length(); i++) {
            JSONObject song = results.getJSONObject(i);
            queries.add(Item.query(song.getString("trackName"), song.getString("artistName")));
        }
        return new Item(ItemType.PLAYLIST, queries);
    }
}
