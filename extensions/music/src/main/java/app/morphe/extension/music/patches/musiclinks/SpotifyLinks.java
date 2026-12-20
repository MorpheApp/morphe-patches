/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5669
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.musiclinks;

import android.net.Uri;
import android.text.Html;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.music.patches.musiclinks.MusicLinks.Item;
import app.morphe.extension.music.patches.musiclinks.MusicLinks.ItemType;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.requests.Requester;

/**
 * Spotify links. Short links are followed to the open.spotify.com link. The title comes from the
 * oEmbed endpoint of Spotify and the artist from the description of the Spotify page. The songs
 * of a playlist come from its embed page.
 */
final class SpotifyLinks {

    private static final String SITE_URL = "https://open.spotify.com/";

    /** Short links, which redirect to an open.spotify.com link. */
    private static final Pattern SHORT_LINK = Pattern.compile("https?://(?:spotify\\.link|spotify\\.app\\.link)/.*");

    /**
     * An open.spotify.com song, album, artist or playlist link, with an optional "/intl-fr/" language
     * prefix. Spotify IDs are 22 letters and digits.
     */
    private static final Pattern ITEM_LINK = Pattern.compile(
            "https?://open\\.spotify\\.com/(?:intl-[a-zA-Z-]+/)?(track|album|artist|playlist)/([A-Za-z0-9]{22})");

    /** Any open.spotify.com link. */
    private static final Pattern OPEN_SPOTIFY_LINK = Pattern.compile("https?://open\\.spotify\\.com/.*");

    /**
     * "Queen · A Night At The Opera · Song · 1975" for a song,
     * "Queen · album · 1975 · 12 songs" for an album. The artist comes first.
     */
    private static final Pattern PAGE_DESCRIPTION = Pattern.compile(
            "<meta[^>]+property=\"og:description\"[^>]+content=\"([^\"]*)\"");
    private static final String DESCRIPTION_SEPARATOR = " \u00b7 ";

    private static final String OEMBED_URL = SITE_URL + "oembed?url=";

    /** Lists the first songs of a playlist, without the need for an account. */
    private static final String PLAYLIST_EMBED_URL = SITE_URL + "embed/playlist/";
    /** Data of the embed page, with the title and the artists of each song. */
    private static final Pattern EMBED_PAGE_DATA = Pattern.compile(
            "<script id=\"__NEXT_DATA__\" type=\"application/json\">(.+?)</script>", Pattern.DOTALL);
    /** A playlist with this many songs on its embed page can have more. */
    private static final int MAX_EMBED_PAGE_SONGS = 100;
    /** Number of songs of a playlist, on its page. */
    private static final Pattern PAGE_SONG_COUNT = Pattern.compile(
            "<meta[^>]+name=\"music:song_count\"[^>]+content=\"(\\d+)\"");

    /**
     * Spotify pages need a mobile browser, a desktop one gets the web player without the description.
     */
    private static final String MOBILE_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36";

    /**
     * Spotify IDs of the songs with a title and an artist, from ListenBrainz, as the search of Spotify
     * needs an account. The album (release) is required, but can be empty.
     */
    private static final String ID_FROM_METADATA_URL = "https://labs.api.listenbrainz.org/"
            + "spotify-id-from-metadata/json?release_name=&artist_name=%s&track_name=%s";

    private SpotifyLinks() {
    }

    /**
     * @return Type, title and artist of the link. Null if it is not a Spotify song, album, artist or
     *         playlist link.
     */
    @Nullable
    static Item read(String link) throws Exception {
        if (!OPEN_SPOTIFY_LINK.matcher(link).matches() && !SHORT_LINK.matcher(link).matches()) return null;

        Matcher item = MusicLinks.followToItem(link, ITEM_LINK, OPEN_SPOTIFY_LINK);
        if (item == null) return null;

        ItemType type = ItemType.fromPath(item.group(1));
        String spotifyUrl = SITE_URL + type.path + "/" + item.group(2);
        if (type == ItemType.PLAYLIST) return readPlaylist(item.group(2), spotifyUrl);

        String title = readTitle(spotifyUrl);
        // The title of an artist page is already the artist.
        return Item.of(type, title, type == ItemType.ARTIST ? null : readArtist(spotifyUrl));
    }

    private static Item readPlaylist(String id, String spotifyUrl) throws Exception {
        JSONArray tracks = new JSONObject(MusicLinks.readPageData(PLAYLIST_EMBED_URL + id, EMBED_PAGE_DATA))
                .getJSONObject("props").getJSONObject("pageProps")
                .getJSONObject("state").getJSONObject("data").getJSONObject("entity").getJSONArray("trackList");
        List<String> queries = new ArrayList<>();
        for (int i = 0; i < tracks.length(); i++) {
            JSONObject track = tracks.getJSONObject(i);
            queries.add(Item.query(track.getString("title"), Item.firstArtist(track.optString("subtitle"))));
        }
        return Item.firstSongs(queries, MAX_EMBED_PAGE_SONGS, "Spotify", () -> readSongCount(spotifyUrl));
    }

    /**
     * @return Number of songs of a playlist that can have more songs than its embed page lists.
     */
    private static int readSongCount(String spotifyUrl) throws IOException {
        HttpURLConnection connection = MusicLinks.openConnection(spotifyUrl, MOBILE_USER_AGENT);
        Matcher count = PAGE_SONG_COUNT.matcher(Requester.parseStringAndDisconnect(connection));
        if (!count.find()) throw new IOException("No song count on: " + spotifyUrl);
        return Integer.parseInt(count.group(1));
    }

    private static String readTitle(String spotifyUrl) throws Exception {
        HttpURLConnection connection = MusicLinks.openConnection(
                OEMBED_URL + URLEncoder.encode(spotifyUrl, StandardCharsets.UTF_8.name()), MOBILE_USER_AGENT);
        String title = Requester.parseJSONObjectAndDisconnect(connection).getString("title").trim();
        if (title.isEmpty()) throw new IOException("No title for: " + spotifyUrl);
        return title;
    }

    /**
     * @return Artist from the page description. Null if the page has none, then the search uses
     *         only the title.
     */
    @Nullable
    private static String readArtist(String spotifyUrl) throws IOException {
        HttpURLConnection connection = MusicLinks.openConnection(spotifyUrl, MOBILE_USER_AGENT);
        Matcher description = PAGE_DESCRIPTION.matcher(Requester.parseStringAndDisconnect(connection));
        if (!description.find()) {
            Logger.printInfo(() -> "No description on: " + spotifyUrl);
            return null;
        }

        return Html.fromHtml(description.group(1), Html.FROM_HTML_MODE_LEGACY).toString()
                .split(DESCRIPTION_SEPARATOR)[0].trim();
    }

    /**
     * @return Spotify link of the song, or null if ListenBrainz knows none.
     */
    @Nullable
    static String findSong(String title, String artist) throws Exception {
        HttpURLConnection connection = MusicLinks.openConnection(
                String.format(ID_FROM_METADATA_URL, Uri.encode(artist), Uri.encode(title)));
        JSONArray ids = new JSONArray(Requester.parseStringAndDisconnect(connection))
                .getJSONObject(0).getJSONArray("spotify_track_ids");
        return ids.length() == 0 ? null : SITE_URL + ItemType.TRACK.path + "/" + ids.getString(0);
    }
}
