/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5669
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.musiclinks;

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

import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.requests.Requester;

/**
 * Finds the YouTube Music song, album or artist of a Spotify, Apple Music or Deezer link.
 * <p>
 * The class of each service reads the type, title and artist of its links. The title and artist
 * are then searched on YouTube Music, and the top result is the match.
 */
final class MusicLinks {

    /** Any link of a supported service, to find one in shared text. */
    private static final Pattern ANY_LINK = Pattern.compile(
            "https?://(?:open\\.spotify\\.com|spotify\\.link|spotify\\.app\\.link|music\\.apple\\.com"
                    + "|(?:www\\.)?deezer\\.com|link\\.deezer\\.com)/[^\\s\"'<>]+");

    /**
     * Short links need a desktop browser, for a mobile one they redirect to an intent:// link.
     */
    private static final String DESKTOP_USER_AGENT =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36";

    private static final int MAX_REDIRECTS = 5;
    private static final int CONNECT_TIMEOUT_MILLISECONDS = 5_000;
    private static final int READ_TIMEOUT_MILLISECONDS = 8_000;

    /**
     * Type of a link, and how to find it in YouTube Music.
     */
    enum ItemType {
        TRACK("track", SONGS_FILTER, "playlistItemData", "videoId",
                "https://music.youtube.com/watch?v="),
        ALBUM("album", ALBUMS_FILTER, "watchPlaylistEndpoint", "playlistId",
                "https://music.youtube.com/playlist?list="),
        ARTIST("artist", ARTISTS_FILTER, "browseEndpoint", "browseId",
                "https://music.youtube.com/channel/");

        /** Path segment of the link. */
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

    /**
     * Type of a link, and what to search in YouTube Music to find it.
     */
    record Item(ItemType type, String query) {
        /**
         * @param artist Artist of a track or an album, searched together with the title.
         */
        static Item of(ItemType type, String title, @Nullable String artist) {
            return new Item(type, artist == null || artist.isEmpty() ? title : title + " " + artist);
        }
    }

    private MusicLinks() {
    }

    /**
     * @return The music link of an intent that opens one or shares text with one.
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
        Item item = SpotifyLinks.read(link);
        if (item == null) item = AppleMusicLinks.read(link);
        if (item == null) item = DeezerLinks.read(link);
        if (item == null) return null;

        ItemType type = item.type();
        String query = item.query();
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
     * Follows a link and its redirects to a song, album or artist link.
     *
     * @param itemLink Song, album or artist link of the service.
     * @param siteLink Any page of the service. One that is not an item, such as a playlist, is not
     *                 loaded, as the tracks listed on its page are not what the link is for.
     * @return Match of {@code itemLink}, or null if the link leads elsewhere.
     */
    @Nullable
    static Matcher followToItem(String link, Pattern itemLink, Pattern siteLink) throws IOException {
        String url = link;
        // The first pass checks the link itself, each later pass a redirect target.
        for (int redirect = 0; redirect <= MAX_REDIRECTS; redirect++) {
            Matcher matcher = itemLink.matcher(url);
            if (matcher.find()) return matcher;
            if (siteLink.matcher(url).matches()) return null;

            HttpURLConnection connection = openConnection(url, DESKTOP_USER_AGENT);
            connection.setInstanceFollowRedirects(false);
            final int status = connection.getResponseCode();
            String location = connection.getHeaderField("Location");
            if (status < HttpURLConnection.HTTP_MULT_CHOICE || status >= HttpURLConnection.HTTP_BAD_REQUEST
                    || location == null) {
                // Some short links answer with a page that redirects with JavaScript.
                matcher = itemLink.matcher(Requester.parseStringAndDisconnect(connection));
                return matcher.find() ? matcher : null;
            }
            connection.disconnect();
            url = new URL(new URL(url), location).toString();
        }
        return null;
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

    /**
     * Connection for the API requests of the services, which need no browser user agent.
     */
    static HttpURLConnection openConnection(String url) throws IOException {
        HttpURLConnection connection = Requester.openConnection(url);
        connection.setConnectTimeout(CONNECT_TIMEOUT_MILLISECONDS);
        connection.setReadTimeout(READ_TIMEOUT_MILLISECONDS);
        return connection;
    }

    static HttpURLConnection openConnection(String url, String userAgent) throws IOException {
        HttpURLConnection connection = openConnection(url);
        connection.setRequestProperty("User-Agent", userAgent);
        return connection;
    }
}
