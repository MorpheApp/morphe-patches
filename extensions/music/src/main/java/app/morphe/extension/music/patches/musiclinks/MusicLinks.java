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
import static app.morphe.extension.shared.StringRef.str;

import android.app.SearchManager;
import android.content.Context;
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
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.music.shared.metadata.ArtistCredits;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;

/**
 * Finds the YouTube Music song, album or artist of a Spotify, Apple Music, Deezer or TIDAL link, or
 * the songs of a playlist link.
 * <p>
 * The class of each service reads the type, title and artist of its links. The title and artist
 * are then searched on YouTube Music, and the top result is the match. The songs of a playlist
 * are each searched as a song, and play as the queue.
 */
public final class MusicLinks {

    /** Any link of a supported service, to find one in shared text. */
    private static final Pattern ANY_LINK = Pattern.compile(
            "https?://(?:open\\.spotify\\.com|spotify\\.link|spotify\\.app\\.link|music\\.apple\\.com"
                    + "|(?:www\\.)?deezer\\.com|link\\.deezer\\.com|(?:www\\.|listen\\.)?tidal\\.com)"
                    + "/[^\\s\"'<>]+");

    /**
     * Short links need a desktop browser, for a mobile one they redirect to an intent:// link.
     */
    private static final String DESKTOP_USER_AGENT =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36";

    private static final int MAX_REDIRECTS = 5;
    private static final int CONNECT_TIMEOUT_MILLISECONDS = 5_000;
    private static final int READ_TIMEOUT_MILLISECONDS = 8_000;

    /**
     * The app loads the songs of a playlist in the queue 25 at a time, and a temporary YouTube
     * playlist holds 50 videos at most. Temporary playlists of 25 songs are each loaded at once, so
     * the songs added to the queue after one can't come before some of it.
     */
    private static final int QUEUE_PART_SIZE = 25;
    /** Each part added to the queue is loaded before the next one is added, to keep their order. */
    private static final long MILLISECONDS_BETWEEN_QUEUE_PARTS = 2_000;
    /** Songs added to the queue one by one are this far apart. Two of them can sometimes swap places. */
    private static final long MILLISECONDS_BETWEEN_QUEUE_SONGS = 300;
    /** The songs after the first ones are added to the queue later, up to this many in all. */
    private static final int MAX_PLAYLIST_SONGS = 500;
    /** A request that fails, such as with a timeout, is tried again once after this delay. */
    private static final long MILLISECONDS_BEFORE_RETRY = 1_000;
    /** Searches run at the same time for the songs of a playlist. */
    private static final int PLAYLIST_SEARCH_THREADS = 16;

    /**
     * YouTube redirects this link with comma separated video IDs to the first video, in a temporary
     * playlist of all of them.
     */
    private static final String TEMPORARY_PLAYLIST_URL = "https://www.youtube.com/watch_videos?video_ids=";
    /** Videos a temporary YouTube playlist holds at most. */
    private static final int MAX_TEMPORARY_PLAYLIST_VIDEOS = 50;

    /**
     * Type of a link, and how to find it in YouTube Music.
     */
    enum ItemType {
        TRACK("track", SONGS_FILTER, "playlistItemData", "videoId",
                "https://music.youtube.com/watch?v="),
        ALBUM("album", ALBUMS_FILTER, "watchPlaylistEndpoint", "playlistId",
                "https://music.youtube.com/playlist?list="),
        ARTIST("artist", ARTISTS_FILTER, "browseEndpoint", "browseId",
                "https://music.youtube.com/channel/"),
        /** Each song of a playlist is searched as a {@link #TRACK}. */
        PLAYLIST("playlist", SONGS_FILTER, "playlistItemData", "videoId",
                "https://music.youtube.com/watch?v=");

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
     *
     * @param queries One search, or one for each song of a playlist.
     * @param songs   Songs of a playlist, more than the searches if the service lists only the first ones.
     * @param service Name of the service that lists only the first songs of a playlist, for the toast.
     */
    record Item(ItemType type, List<String> queries, int songs, @Nullable String service) {
        Item(ItemType type, List<String> queries) {
            this(type, queries, queries.size(), null);
        }

        static Item of(ItemType type, String title, @Nullable String artist) {
            return new Item(type, List.of(query(title, artist)));
        }

        /**
         * Playlist of a service that lists only the first songs of a playlist.
         *
         * @param maxListed Songs the service lists at most. A playlist with this many can have more.
         * @param readSongs Reads the number of songs of the playlist. It is only shown, so the
         *                  listed songs still play if it fails.
         */
        static Item firstSongs(List<String> queries, int maxListed, String service, Callable<Integer> readSongs) {
            int songs = queries.size();
            if (songs >= maxListed) {
                try {
                    songs = Math.max(songs, readSongs.call());
                } catch (Exception ex) {
                    Logger.printInfo(() -> "Could not read the number of songs of a " + service + " playlist", ex);
                }
            }
            return new Item(ItemType.PLAYLIST, queries, songs, service);
        }

        /**
         * @return The first of artists separated by commas, which is enough to find a song.
         */
        static String firstArtist(String artists) {
            return ArtistCredits.firstCommaSeparated(artists);
        }

        /**
         * @param artist Artist of a track or an album, searched together with the title.
         */
        static String query(String title, @Nullable String artist) {
            return artist == null || artist.isEmpty() ? title : title + " " + artist;
        }
    }

    /**
     * What opens a link in YouTube Music.
     *
     * @param intent     Opens the song, album or artist, or plays the first songs of a playlist.
     * @param laterSongs Searches of the other songs of a playlist, which are added to the queue once
     *                   it is opened with {@link #addToQueueLater}.
     * @param nextSongs  IDs of first songs of a playlist that were found but are not in the queue yet,
     *                   as YouTube did not create a temporary playlist. They are added before the later songs.
     * @param songsFound First songs of a playlist that were found.
     * @param songs      Songs of a playlist.
     */
    record Target(Intent intent, List<String> laterSongs, List<String> nextSongs, int songsFound, int songs) {
        Target(Intent intent) {
            this(intent, List.of(), List.of(), 0, 0);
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
     * @return Target that opens the matching song, album or artist in YouTube Music, or that plays the
     *         top search result if the search finds nothing. Null if the link is not a song, an album,
     *         an artist or a playlist, or if no song of the playlist is found.
     */
    @Nullable
    static Target findInYouTubeMusic(String link) throws Exception {
        Item item = retryOnce(() -> readItem(link));
        if (item == null) return null;

        ItemType type = item.type();
        if (type == ItemType.PLAYLIST) return findSongs(item);

        String query = item.queries().get(0);
        String id = search(query, type);
        if (id != null) {
            return new Target(new Intent(Intent.ACTION_VIEW, Uri.parse(type.youTubeMusicUrl + id)));
        }

        // The app plays the top result of its own search.
        Intent playFromSearch = new Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH);
        playFromSearch.putExtra(SearchManager.QUERY, query);
        return new Target(playFromSearch);
    }

    @Nullable
    private static Item readItem(String link) throws Exception {
        Item item = SpotifyLinks.read(link);
        if (item == null) item = AppleMusicLinks.read(link);
        if (item == null) item = DeezerLinks.read(link);
        if (item == null) item = TidalLinks.read(link);
        return item;
    }

    /**
     * @return Result of the request, which is tried again once if it fails.
     */
    private static <T> T retryOnce(Callable<T> request) throws Exception {
        try {
            return request.call();
        } catch (Exception ex) {
            Logger.printInfo(() -> "Request failed, trying again", ex);
            Thread.sleep(MILLISECONDS_BEFORE_RETRY);
            return request.call();
        }
    }

    /**
     * Follows a link and its redirects to a song, album, artist or playlist link.
     *
     * @param itemLink Song, album, artist or playlist link of the service.
     * @param siteLink Any page of the service. One that is not an item, such as a podcast, is not
     *                 loaded, as what its page lists is not what the link is for.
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
     * @return Target that plays the first songs found, in this order, as the queue of YouTube Music,
     *         with the other songs to add to the queue later. Null if none of the first songs is found.
     */
    @Nullable
    private static Target findSongs(Item playlist) throws Exception {
        List<String> queries = playlist.queries();
        if (queries.isEmpty()) return null;

        List<String> songs = queries.subList(0, Math.min(queries.size(), MAX_PLAYLIST_SONGS));
        if (queries.size() < playlist.songs()) {
            Utils.showToastLong(str("morphe_music_open_music_links_playlist_service_limit",
                    playlist.service(), queries.size(), playlist.songs()));
        } else if (songs.size() < playlist.songs()) {
            Utils.showToastLong(str("morphe_music_open_music_links_playlist_partial", songs.size(), playlist.songs()));
        }
        List<String> firstSongs = songs.subList(0, Math.min(songs.size(), QUEUE_PART_SIZE));
        return queueTarget(searchAll(firstSongs), songs.subList(firstSongs.size(), songs.size()), playlist.songs());
    }

    /**
     * @param ids        IDs of the first songs, at most {@link #MAX_TEMPORARY_PLAYLIST_VIDEOS}.
     * @param laterSongs Searches of the songs to add to the queue after them.
     * @param songs      Songs of the playlist, for the toasts.
     * @return Target that plays the songs in this order as the queue, or null if there are none.
     */
    @Nullable
    private static Target queueTarget(List<String> ids, List<String> laterSongs, int songs) throws Exception {
        if (ids.isEmpty()) return null;

        Uri firstSong = Uri.parse(ItemType.TRACK.youTubeMusicUrl + ids.get(0));
        String playlistId = createTemporaryPlaylist(ids);
        if (playlistId == null) {
            // The first song plays on its own, and the others are added after it.
            return new Target(new Intent(Intent.ACTION_VIEW, firstSong),
                    laterSongs, ids.subList(1, ids.size()), ids.size(), songs);
        }

        Uri queue = firstSong.buildUpon().appendQueryParameter("list", playlistId).build();
        return new Target(new Intent(Intent.ACTION_VIEW, queue), laterSongs, List.of(), ids.size(), songs);
    }

    /**
     * Searches the later songs of a playlist and adds them to the queue that is about to be opened.
     * Toasts tell how many songs are loaded, every {@link #QUEUE_PART_SIZE} songs, and when they all
     * are. Called on the main thread, right before the queue is opened.
     */
    static void addToQueueLater(Target target) {
        // Not a playlist.
        if (target.songs() == 0) return;

        int loaded = target.songsFound() - target.nextSongs().size();
        if (target.laterSongs().isEmpty() && target.nextSongs().isEmpty()) {
            showLoaded(loaded, target);
            return;
        }

        int queue = MusicLinksQueue.openQueue();
        showProgress(loaded, target);
        Utils.runOnBackgroundThread(() -> {
            try {
                addAtEnd(target, queue);
            } catch (Exception ex) {
                Logger.printInfo(() -> "Could not add the other songs to the queue", ex);
            }
        });
    }

    private static void showProgress(int loaded, Target target) {
        Utils.showToastShort(str("morphe_music_open_music_links_playlist_progress", loaded, target.songs()));
    }

    private static void showLoaded(int loaded, Target target) {
        Utils.showToastShort(str("morphe_music_open_music_links_playlist_loaded", loaded, target.songs()));
    }

    /**
     * Adds the first songs that are not in the queue yet, then searches the later songs part by part,
     * and adds each part at the end of the queue. YouTube Music keeps the songs it picks to play
     * after the queue apart, so the songs come before them.
     */
    private static void addAtEnd(Target target, int queue) throws Exception {
        List<String> songs = target.laterSongs();
        List<String> ids = target.nextSongs();
        int loaded = target.songsFound() - ids.size();
        // The queue that is opened is loaded before the first part is added.
        long lastAdded = System.currentTimeMillis();
        for (int start = 0; ; start += QUEUE_PART_SIZE) {
            if (!ids.isEmpty()) {
                // The previous part is loaded while this one is searched.
                Thread.sleep(Math.max(0, lastAdded + MILLISECONDS_BETWEEN_QUEUE_PARTS - System.currentTimeMillis()));
                if (!addPartAtEnd(ids, queue)) return;
                lastAdded = System.currentTimeMillis();

                loaded += ids.size();
                if (start < songs.size()) showProgress(loaded, target);
            }
            if (start >= songs.size()) break;
            ids = searchAll(songs.subList(start, Math.min(songs.size(), start + QUEUE_PART_SIZE)));
        }
        showLoaded(loaded, target);
    }

    /**
     * Adds the songs at the end of the queue in a temporary playlist of their own, or one by one if
     * YouTube does not create it.
     *
     * @return False if the songs were not all added.
     */
    private static boolean addPartAtEnd(List<String> ids, int queue) throws Exception {
        String playlistId = createTemporaryPlaylist(ids);
        if (playlistId != null) return MusicLinksQueue.addPlaylist(playlistId, queue);

        for (String id : ids) {
            if (!MusicLinksQueue.addVideoAtEnd(id, queue)) return false;
            Thread.sleep(MILLISECONDS_BETWEEN_QUEUE_SONGS);
        }
        return true;
    }

    /**
     * @return IDs of the songs found, in the order of the searches.
     */
    private static List<String> searchAll(List<String> queries) throws Exception {
        List<String> ids = new ArrayList<>();
        ExecutorService executor = Executors.newFixedThreadPool(PLAYLIST_SEARCH_THREADS);
        try {
            List<Future<String>> searches = new ArrayList<>();
            for (String query : queries) {
                searches.add(executor.submit(() -> search(query, ItemType.TRACK)));
            }
            for (Future<String> search : searches) {
                String id = search.get();
                if (id != null) ids.add(id);
            }
        } finally {
            executor.shutdownNow();
        }
        return ids;
    }

    /**
     * @return ID of a temporary playlist of the videos, or null if YouTube does not create one,
     *         such as for a connection it finds unusual (a VPN) that it redirects to a captcha page.
     */
    @Nullable
    private static String createTemporaryPlaylist(List<String> ids) throws Exception {
        String url = TEMPORARY_PLAYLIST_URL + String.join(",", ids);
        String location = retryOnce(() -> {
            HttpURLConnection connection = openConnection(url);
            connection.setInstanceFollowRedirects(false);
            String header = connection.getHeaderField("Location");
            connection.disconnect();
            if (header == null) throw new IOException("No temporary playlist for: " + ids);
            return header;
        });

        String playlistId = Uri.parse(location).getQueryParameter("list");
        if (playlistId == null) Logger.printInfo(() -> "No temporary playlist, redirected to: " + location);
        return playlistId;
    }

    /**
     * @return Video ID of the top song result, or null if there is none.
     */
    @Nullable
    public static String searchSong(String query) {
        return search(query, ItemType.TRACK);
    }

    /**
     * Plays songs that are already found in this order as the queue of YouTube Music.
     * Called on a background thread.
     *
     * @param ids   Video IDs of the songs. Only the first {@link #MAX_TEMPORARY_PLAYLIST_VIDEOS} play.
     * @param songs Songs that were looked for, including those not found, for the toasts.
     */
    public static void playVideos(Context context, List<String> ids, int songs) throws Exception {
        Target target = queueTarget(ids.subList(0, Math.min(ids.size(), MAX_TEMPORARY_PLAYLIST_VIDEOS)),
                List.of(), songs);
        if (target != null) Utils.runOnMainThread(() -> open(context, target));
    }

    /**
     * Opens a target in YouTube Music. Called on the main thread.
     */
    static void open(Context context, Target target) {
        Intent intent = target.intent();
        intent.setPackage(context.getPackageName());
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        // Only now, as the queue is not opened if the search was cancelled.
        addToQueueLater(target);
        context.startActivity(intent);
    }

    /**
     * @return ID of the top result, or null if there is none.
     */
    @Nullable
    private static String search(String query, ItemType type) {
        try {
            JSONObject request = new JSONObject()
                    .put("query", query)
                    .put("params", type.searchFilter);
            JSONObject results = retryOnce(() -> requestWebRemix(SEARCH_URL, request));
            List<JSONObject> rows = new ArrayList<>();
            collectRenderers(results, "musicResponsiveListItemRenderer", rows);
            if (rows.isEmpty()) return null;

            List<JSONObject> found = new ArrayList<>();
            collectRenderers(rows.get(0), type.renderer, found);
            String id = found.isEmpty() ? "" : found.get(0).optString(type.idKey);
            return id.isEmpty() ? null : id;
        } catch (Exception ex) {
            Logger.printInfo(() -> "Search failed: " + query, ex);
            return null;
        }
    }

    /**
     * @return First group of the first match of {@code data} on the page.
     */
    static String readPageData(String url, Pattern data) throws IOException {
        Matcher matcher = data.matcher(Requester.parseStringAndDisconnect(openConnection(url)));
        if (!matcher.find()) throw new IOException("No data on page: " + url);
        return matcher.group(1);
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
