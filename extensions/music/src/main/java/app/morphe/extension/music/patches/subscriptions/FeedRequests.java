/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7098
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.subscriptions;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.IOException;
import java.io.StringReader;
import java.net.HttpURLConnection;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import app.morphe.extension.music.patches.subscriptions.FeedItem.Release;
import app.morphe.extension.music.patches.subscriptions.FeedItem.Video;
import app.morphe.extension.music.shared.WebRequests;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.utils.JsonUtils;

/**
 * Fetches the public pages and RSS feeds that tell what an artist published, and when.
 */
final class FeedRequests {

    /**
     * @param channelId Channel with the videos of the artist. This is not the channel the artist page is
     *                  opened with if YouTube created that one.
     * @param releases  The newest albums and the newest singles first.
     * @param complete  False if the server left out some of the page, such as the releases.
     */
    record ArtistPage(String name, String channelId, List<Release> releases, boolean complete) {
    }

    /**
     * @param released Release date of the song, or zero if there is none.
     */
    private record RssEntry(String videoId, String title, long published, long released) {
    }

    private static final String RSS_URL = "https://www.youtube.com/feeds/videos.xml?playlist_id=";

    private static final String ARTIST_URL = "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false&fields="
            + "header(musicImmersiveHeaderRenderer(title.runs.text,subscriptionButton.subscribeButtonRenderer.channelId),"
            + "musicVisualHeaderRenderer.title.runs.text),"
            + "contents.singleColumnBrowseResultsRenderer.tabs.tabRenderer.content.sectionListRenderer.contents"
            + "(musicShelfRenderer.title.runs.text,"
            + "musicCarouselShelfRenderer.contents.musicTwoRowItemRenderer(title.runs.text,subtitle.runs.text,"
            + "thumbnailRenderer.musicThumbnailRenderer.thumbnail.thumbnails.url,"
            + "navigationEndpoint.browseEndpoint.browseId,"
            + "thumbnailOverlay.musicItemThumbnailOverlayRenderer.content.musicPlayButtonRenderer"
            + ".playNavigationEndpoint.watchPlaylistEndpoint.playlistId))";

    private static final String CHANNEL_ID_PREFIX = "UC";

    /**
     * Prefix of the playlist with the videos of a channel, without Shorts and live streams.
     */
    private static final String VIDEOS_PLAYLIST_PREFIX = "UULF";

    private static final String RELEASE_BROWSE_ID_PREFIX = "MPREb_";

    private static final int CONNECT_TIMEOUT_MILLISECONDS = 5_000;
    private static final int READ_TIMEOUT_MILLISECONDS = 8_000;

    /**
     * Songs are uploaded up to some days after their release date. Songs uploaded later are older songs,
     * uploaded again or for the first time.
     */
    private static final long MAX_UPLOAD_DELAY_MILLISECONDS = 14 * 24 * 60 * 60 * 1000L;

    /**
     * Line in the description of the songs that YouTube uploads for the labels, which is always in English.
     */
    private static final Pattern RELEASED_ON = Pattern.compile("^Released on: (\\d{4}-\\d{2}-\\d{2})$",
            Pattern.MULTILINE);
    private static final Pattern YEAR = Pattern.compile("(?:19|20)\\d{2}");

    private FeedRequests() {
    }

    /**
     * @param channelId Id the artist page is opened with.
     */
    static ArtistPage fetchArtistPage(String channelId) throws Exception {
        JSONObject response = WebRequests.requestWebRemix(ARTIST_URL, new JSONObject().put("browseId", channelId));
        return parseArtistPage(response, channelId);
    }

    static ArtistPage parseArtistPage(JSONObject response, String channelId) throws JSONException {
        JSONObject artistHeader = JsonUtils.findObject(response, "header", "musicImmersiveHeaderRenderer");
        JSONObject header = artistHeader != null
                ? artistHeader
                : JsonUtils.findObject(response, "header", "musicVisualHeaderRenderer");
        String videosChannelId = JsonUtils.findString(artistHeader,
                "subscriptionButton", "subscribeButtonRenderer", "channelId");

        // The shelves with the albums and with the singles each start with the newest one.
        List<JSONObject> shelves = new ArrayList<>();
        WebRequests.collectRenderers(response, "musicCarouselShelfRenderer", shelves);
        List<List<Release>> shelfReleases = new ArrayList<>();
        boolean hasSimilarArtists = false;
        for (JSONObject shelf : shelves) {
            List<JSONObject> items = new ArrayList<>();
            WebRequests.collectRenderers(shelf, "musicTwoRowItemRenderer", items);
            hasSimilarArtists |= items.stream().anyMatch(item -> getBrowseId(item).startsWith(CHANNEL_ID_PREFIX));
            shelfReleases.add(items.stream()
                    .map(FeedRequests::parseRelease)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toList()));
        }

        // The server often leaves out the songs, releases and similar artists, always all of them.
        // Other channels have none of them.
        List<JSONObject> songs = new ArrayList<>();
        WebRequests.collectRenderers(response, "musicShelfRenderer", songs);
        final boolean complete = artistHeader == null || !songs.isEmpty() || hasSimilarArtists;

        return new ArtistPage(joinRuns(header, "title"), videosChannelId == null ? channelId : videosChannelId,
                interleave(shelfReleases), complete);
    }

    /**
     * @return The first element of each list, then the second element of each list, and so on.
     */
    static <T> List<T> interleave(List<List<T>> lists) {
        List<T> elements = new ArrayList<>();
        final int maxSize = lists.stream().mapToInt(List::size).max().orElse(0);
        for (int i = 0; i < maxSize; i++) {
            for (List<T> list : lists) {
                if (i < list.size()) elements.add(list.get(i));
            }
        }
        return elements;
    }

    /**
     * @return The release, or null if the item is something else, such as a video, a playlist or an artist.
     */
    @Nullable
    private static Release parseRelease(JSONObject item) {
        String browseId = getBrowseId(item);
        String playlistId = JsonUtils.findString(item, "thumbnailOverlay", "musicItemThumbnailOverlayRenderer",
                "content", "musicPlayButtonRenderer", "playNavigationEndpoint", "watchPlaylistEndpoint", "playlistId");
        JSONArray thumbnails = JsonUtils.findArray(item, "thumbnailRenderer", "musicThumbnailRenderer",
                "thumbnail", "thumbnails");
        // The last thumbnail is the largest one.
        JSONObject thumbnail = JsonUtils.findObject(thumbnails, thumbnails == null ? 0 : thumbnails.length() - 1);
        String title = joinRuns(item, "title");
        if (!browseId.startsWith(RELEASE_BROWSE_ID_PREFIX) || playlistId == null
                || thumbnail == null || title.isEmpty()) {
            return null;
        }

        // Such as "Single • 2026", and only the year for albums.
        String subtitle = joinRuns(item, "subtitle");
        Release.Type type = subtitle.startsWith("Single") ? Release.Type.SINGLE
                : subtitle.startsWith("EP") ? Release.Type.EP
                : Release.Type.ALBUM;
        Matcher year = YEAR.matcher(subtitle);
        return new Release(playlistId, browseId, title, type, year.find() ? Integer.parseInt(year.group()) : 0,
                thumbnail.optString("url"), 0);
    }

    private static String getBrowseId(JSONObject item) {
        String browseId = JsonUtils.findString(item, "navigationEndpoint", "browseEndpoint", "browseId");
        return browseId == null ? "" : browseId;
    }

    private static String joinRuns(@Nullable JSONObject json, String name) {
        StringBuilder text = new StringBuilder();
        for (JSONObject run : JsonUtils.objects(JsonUtils.findArray(json, name, "runs"))) {
            text.append(run.optString("text"));
        }
        return text.toString();
    }

    /**
     * @param channelId Channel of {@link ArtistPage}.
     * @return The last videos of the channel, without Shorts and live streams.
     */
    static List<Video> fetchVideos(String channelId) throws Exception {
        if (!channelId.startsWith(CHANNEL_ID_PREFIX)) return Collections.emptyList();
        String rss = fetchRss(VIDEOS_PLAYLIST_PREFIX + channelId.substring(CHANNEL_ID_PREFIX.length()));
        return rss == null ? Collections.emptyList() : parseVideos(rss);
    }

    static List<Video> parseVideos(String rss) throws Exception {
        List<Video> videos = new ArrayList<>();
        for (RssEntry entry : parseRss(rss)) {
            videos.add(new Video(entry.videoId, entry.title, entry.published));
        }
        return videos;
    }

    /**
     * @return When the album, EP or single was released, or zero if this is not known yet.
     */
    static long fetchReleaseTime(Release release) throws Exception {
        String rss = fetchRss(release.id());
        return rss == null ? 0 : parseReleaseTime(rss, release.year(), System.currentTimeMillis());
    }

    /**
     * @param year Year of the release shown by the server, or zero if there is none.
     */
    static long parseReleaseTime(String rss, int year, long now) throws Exception {
        // An album can have songs that were released earlier as singles.
        long published = 0;
        long released = 0;
        for (RssEntry entry : parseRss(rss)) {
            published = Math.max(published, entry.published);
            released = Math.max(released, entry.released);
        }
        if (published == 0) return 0;

        if (released == 0 && year != 0) {
            // Without a release date the song could be an old one, uploaded in a later year.
            released = startOfDay(LocalDate.of(year, 12, 31));
            if (published < released) return published;
        }
        // Songs are uploaded some days before their release, and shown as soon as it is released anywhere.
        if (released == 0 || released > now) return published;
        return published >= released && published - released <= MAX_UPLOAD_DELAY_MILLISECONDS
                ? published
                : released;
    }

    /**
     * @return The RSS feed of a playlist, or null if the playlist does not exist.
     */
    @Nullable
    private static String fetchRss(String playlistId) throws IOException {
        HttpURLConnection connection = Requester.openConnection(RSS_URL + playlistId);
        connection.setConnectTimeout(CONNECT_TIMEOUT_MILLISECONDS);
        connection.setReadTimeout(READ_TIMEOUT_MILLISECONDS);
        final int status = connection.getResponseCode();
        if (status == Requester.HTTP_STATUS_CODE_SUCCESS) {
            return Requester.parseString(connection);
        }

        connection.disconnect();
        // Such as a channel without videos.
        if (status == Requester.HTTP_STATUS_CODE_NOT_FOUND) return null;
        throw new IOException("RSS request failed with status: " + status);
    }

    private static List<RssEntry> parseRss(String rss) throws XmlPullParserException, IOException {
        XmlPullParser parser = XmlPullParserFactory.newInstance().newPullParser();
        parser.setInput(new StringReader(rss));

        List<RssEntry> entries = new ArrayList<>();
        String videoId = null;
        String title = "";
        long published = 0;
        long released = 0;
        for (int event; (event = parser.next()) != XmlPullParser.END_DOCUMENT; ) {
            String name = parser.getName();
            if (event == XmlPullParser.START_TAG) {
                switch (name) {
                    case "entry" -> {
                        videoId = null;
                        title = "";
                        published = 0;
                        released = 0;
                    }
                    case "yt:videoId" -> videoId = parser.nextText();
                    case "title" -> title = parser.nextText();
                    case "published" -> published = parseTime(parser.nextText());
                    case "media:description" -> released = parseReleaseDate(parser.nextText());
                }
            } else if (event == XmlPullParser.END_TAG && "entry".equals(name)
                    && videoId != null && published != 0) {
                entries.add(new RssEntry(videoId, title, published, released));
            }
        }
        return entries;
    }

    private static long parseTime(String text) {
        try {
            return OffsetDateTime.parse(text).toInstant().toEpochMilli();
        } catch (DateTimeException ex) {
            Logger.printException(() -> "Could not read time: " + text, ex);
            return 0;
        }
    }

    private static long parseReleaseDate(String description) {
        Matcher date = RELEASED_ON.matcher(description);
        try {
            return date.find() ? startOfDay(LocalDate.parse(date.group(1))) : 0;
        } catch (DateTimeException ex) {
            // The label can write any date.
            Logger.printInfo(() -> "Could not read release date: " + date.group(1), ex);
            return 0;
        }
    }

    private static long startOfDay(LocalDate date) {
        // Songs are released at midnight in the time zone of the listener.
        Instant start = date.atStartOfDay(ZoneId.systemDefault()).toInstant();
        return start.toEpochMilli();
    }
}
