/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5669
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.spotify;

import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.SEARCH_URL;
import static app.morphe.extension.music.shared.WebRequests.ALBUMS_FILTER;
import static app.morphe.extension.music.shared.WebRequests.ARTISTS_FILTER;
import static app.morphe.extension.music.shared.WebRequests.SONGS_FILTER;
import static app.morphe.extension.music.shared.WebRequests.collectRenderers;
import static app.morphe.extension.music.shared.WebRequests.requestWebRemix;

import android.app.SearchManager;
import android.content.Intent;
import android.net.Uri;
import android.provider.MediaStore;
import android.text.Html;

import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.requests.Requester;

/**
 * Finds the YouTube Music song, album or artist of a Spotify link.
 * <p>
 * Short links are followed to the open.spotify.com link. The title comes from the oEmbed
 * endpoint of Spotify and the artist from the description of the Spotify page. Both are then
 * searched on YouTube Music, and the top result is the match.
 */
final class SpotifyLinks {

    /**
     * An open.spotify.com song, album or artist link, with an optional "/intl-fr/" language prefix.
     * Spotify IDs are 22 letters and digits.
     */
    private static final Pattern ITEM_LINK = Pattern.compile(
            "https?://open\\.spotify\\.com/(?:intl-[a-zA-Z-]+/)?(track|album|artist)/([A-Za-z0-9]{22})");

    /**
     * Any open.spotify.com link. One that is not a song, album or artist, such as a playlist,
     * is not loaded, as the tracks listed on its page are not what the link is for.
     */
    private static final Pattern OPEN_SPOTIFY_LINK = Pattern.compile("https?://open\\.spotify\\.com/.*");

    /** Any Spotify link, to find one in shared text. */
    private static final Pattern ANY_LINK = Pattern.compile(
            "https?://(?:open\\.spotify\\.com|spotify\\.link|spotify\\.app\\.link)/[^\\s\"'<>]+");

    /**
     * "Queen · A Night At The Opera · Song · 1975" for a song,
     * "Queen · album · 1975 · 12 songs" for an album. The artist comes first.
     */
    private static final Pattern PAGE_DESCRIPTION = Pattern.compile(
            "<meta[^>]+property=\"og:description\"[^>]+content=\"([^\"]*)\"");
    private static final String DESCRIPTION_SEPARATOR = " \u00b7 ";

    private static final String OEMBED_URL = "https://open.spotify.com/oembed?url=";

    /**
     * Short links need a desktop browser, for a mobile one they redirect to an intent:// link.
     */
    private static final String DESKTOP_USER_AGENT =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36";

    /**
     * Spotify pages need a mobile browser, a desktop one gets the web player without the description.
     */
    private static final String MOBILE_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36";

    private static final int MAX_REDIRECTS = 5;
    private static final int CONNECT_TIMEOUT_MILLISECONDS = 5_000;
    private static final int READ_TIMEOUT_MILLISECONDS = 8_000;

    /**
     * Type of a Spotify link, and how to find it in YouTube Music.
     */
    private enum ItemType {
        TRACK("track", SONGS_FILTER, "playlistItemData", "videoId",
                "https://music.youtube.com/watch?v="),
        ALBUM("album", ALBUMS_FILTER, "watchPlaylistEndpoint", "playlistId",
                "https://music.youtube.com/playlist?list="),
        ARTIST("artist", ARTISTS_FILTER, "browseEndpoint", "browseId",
                "https://music.youtube.com/channel/");

        /** Path segment of the Spotify link. */
        final String path;
        /** Search filter of the YouTube Music tab with this type. */
        final String searchFilter;
        /** Object of a search result row that has the ID. */
        final String renderer;
        final String idKey;
        final String youTubeMusicUrl;

        ItemType(String path, String searchFilter, String renderer, String idKey, String youTubeMusicUrl) {
            this.path = path;
            this.searchFilter = searchFilter;
            this.renderer = renderer;
            this.idKey = idKey;
            this.youTubeMusicUrl = youTubeMusicUrl;
        }

        static ItemType fromPath(String path) {
            for (ItemType type : values()) {
                if (type.path.equals(path)) return type;
            }
            throw new IllegalArgumentException("Unknown type: " + path);
        }
    }

    private SpotifyLinks() {
    }

    /**
     * @return The Spotify link of an intent that opens one or shares text with one.
     */
    @Nullable
    static String findLink(@Nullable Intent intent) {
        if (intent == null) return null;

        // Shared text can be styled text instead of a String.
        CharSequence text = Intent.ACTION_SEND.equals(intent.getAction())
                ? intent.getCharSequenceExtra(Intent.EXTRA_TEXT)
                : intent.getDataString();
        if (text == null) return null;

        Matcher matcher = ANY_LINK.matcher(text);
        return matcher.find() ? matcher.group() : null;
    }

    /**
     * @return Intent that opens the matching song, album or artist in YouTube Music, or that plays the
     *         top search result if the search finds nothing. Null if the link is not a song, an album
     *         or an artist.
     */
    @Nullable
    static Intent findInYouTubeMusic(String link) throws Exception {
        Matcher item = followToItem(link);
        if (item == null) return null;

        ItemType type = ItemType.fromPath(item.group(1));
        String spotifyUrl = "https://open.spotify.com/" + type.path + "/" + item.group(2);

        String query = readTitle(spotifyUrl);
        // The title of an artist page is already the artist.
        if (type != ItemType.ARTIST) {
            String artist = readArtist(spotifyUrl);
            if (artist != null) query += " " + artist;
        }

        String youTubeMusicUrl = search(query, type);
        if (youTubeMusicUrl != null) {
            return new Intent(Intent.ACTION_VIEW, Uri.parse(youTubeMusicUrl));
        }

        // The app plays the top result of its own search.
        Intent playFromSearch = new Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH);
        playFromSearch.putExtra(SearchManager.QUERY, query);
        return playFromSearch;
    }

    /**
     * @return Match of {@link #ITEM_LINK}, following short links. Null if the link leads elsewhere,
     *         such as to a playlist.
     */
    @Nullable
    private static Matcher followToItem(String link) throws IOException {
        String url = link;
        // The first pass checks the link itself, each later pass a redirect target.
        for (int redirect = 0; redirect <= MAX_REDIRECTS; redirect++) {
            Matcher matcher = ITEM_LINK.matcher(url);
            if (matcher.find()) return matcher;
            if (OPEN_SPOTIFY_LINK.matcher(url).matches()) return null;

            HttpURLConnection connection = openConnection(url, DESKTOP_USER_AGENT);
            connection.setInstanceFollowRedirects(false);
            final int status = connection.getResponseCode();
            String location = connection.getHeaderField("Location");
            if (status < HttpURLConnection.HTTP_MULT_CHOICE || status >= HttpURLConnection.HTTP_BAD_REQUEST
                    || location == null) {
                // Some short links answer with a page that redirects with JavaScript.
                matcher = ITEM_LINK.matcher(Requester.parseStringAndDisconnect(connection));
                return matcher.find() ? matcher : null;
            }
            connection.disconnect();
            url = new URL(new URL(url), location).toString();
        }
        return null;
    }

    private static String readTitle(String spotifyUrl) throws Exception {
        HttpURLConnection connection = openConnection(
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
        HttpURLConnection connection = openConnection(spotifyUrl, MOBILE_USER_AGENT);
        Matcher description = PAGE_DESCRIPTION.matcher(Requester.parseStringAndDisconnect(connection));
        if (!description.find()) {
            Logger.printInfo(() -> "No description on: " + spotifyUrl);
            return null;
        }

        String artist = Html.fromHtml(description.group(1), Html.FROM_HTML_MODE_LEGACY).toString()
                .split(DESCRIPTION_SEPARATOR)[0].trim();
        return artist.isEmpty() ? null : artist;
    }

    /**
     * @return YouTube Music link of the top result, or null if there is none.
     */
    @Nullable
    private static String search(String query, ItemType type) {
        try {
            JSONObject results = requestWebRemix(SEARCH_URL, new JSONObject()
                    .put("query", query)
                    .put("params", type.searchFilter));
            List<JSONObject> rows = new ArrayList<>();
            collectRenderers(results, "musicResponsiveListItemRenderer", rows);
            if (rows.isEmpty()) return null;

            List<JSONObject> found = new ArrayList<>();
            collectRenderers(rows.get(0), type.renderer, found);
            String id = found.isEmpty() ? "" : found.get(0).optString(type.idKey);
            return id.isEmpty() ? null : type.youTubeMusicUrl + id;
        } catch (Exception ex) {
            Logger.printInfo(() -> "Search failed: " + query, ex);
            return null;
        }
    }

    private static HttpURLConnection openConnection(String url, String userAgent) throws IOException {
        HttpURLConnection connection = Requester.openConnection(url);
        connection.setConnectTimeout(CONNECT_TIMEOUT_MILLISECONDS);
        connection.setReadTimeout(READ_TIMEOUT_MILLISECONDS);
        connection.setRequestProperty("User-Agent", userAgent);
        return connection;
    }
}
