/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7441
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.discordrpc;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.utils.JsonUtils;

/**
 * Finds out if the artist of a song or the channel of a video is excluded from the presence.
 * <p>
 * An artist can have several channels: the official channel, the topic channel with the songs and a
 * channel with the music videos. YouTube shows all of them as the official channel, so the official
 * channels are compared.
 */
final class ExcludedAuthors {

    private static final String YOUTUBE_URL = "https://www.youtube.com/";
    private static final String CHANNEL_ID_REGEX = "UC[0-9A-Za-z_-]{22}";
    private static final Pattern CHANNEL_ID = Pattern.compile(CHANNEL_ID_REGEX);
    /**
     * A link of a channel, a handle or a channel id. A handle can have letters of any language.
     * Must match all of the text, since a name can contain the same characters, such as "M@STER".
     */
    private static final Pattern CHANNEL = Pattern.compile(
            "(?:.*(?i:youtube\\.com)/(?:channel/|browse/)?)?"
                    + "(@[^/?#\\s]+|" + CHANNEL_ID_REGEX + "|(?<=\\.(?i:com)/)(?:c|user)/[^/?#\\s]+)"
                    + "(?:[/?#]\\S*)?");
    private static final Pattern BROWSE_ID = Pattern.compile("\"browseId\":\"(" + CHANNEL_ID_REGEX + ")\"");
    private static final String TOPIC_CHANNEL_SUFFIX = " - Topic";

    private static final String VIDEO_OWNER_URL = YOUTUBE_URL + "youtubei/v1/next?prettyPrint=false"
            + "&fields=contents.twoColumnWatchNextResults.results.results.contents"
            + ".videoSecondaryInfoRenderer.owner.videoOwnerRenderer";
    private static final String RESOLVE_URL = YOUTUBE_URL + "youtubei/v1/navigation/resolve_url?prettyPrint=false"
            + "&fields=endpoint.browseEndpoint.browseId";
    private static final String ARTIST_PAGE_URL = "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false"
            + "&fields=header.*.subscriptionButton.subscribeButtonRenderer.channelId";

    private static final int MAX_CACHED_VIDEOS = 64;
    /**
     * Video id -> official channel ids of the video.
     */
    private static final Map<String, Set<String>> videoChannels = Collections.synchronizedMap(
            Utils.createSizeRestrictedMap(MAX_CACHED_VIDEOS));
    /**
     * Channel id or path of the setting -> official channel id, or empty if there is no such channel.
     */
    private static final Map<String, String> officialChannels = new ConcurrentHashMap<>();

    private ExcludedAuthors() {
    }

    /**
     * @param excluded        Value of the setting. Lines that are not a name do not match.
     * @param author          Name of the channel, or of the artists of a song.
     * @param severalArtists  If the author can be several artists, such as "A, B & C".
     */
    static boolean isNameExcluded(String excluded, String author, boolean severalArtists) {
        String authorName = removeTopicSuffix(author);
        for (String line : excluded.split("\n")) {
            String name = removeTopicSuffix(line);
            if (name.isEmpty()) continue;
            if (name.equalsIgnoreCase(authorName)) return true;
            // The name itself can have a separator, so the author is not split into names.
            if (severalArtists && Pattern.compile("(?:^|[,&]\\s*)" + Pattern.quote(name) + "(?:\\s*[,&]|$)",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(authorName).find()) {
                return true;
            }
        }
        return false;
    }

    private static String removeTopicSuffix(String name) {
        String trimmed = name.trim();
        return trimmed.endsWith(TOPIC_CHANNEL_SUFFIX)
                ? trimmed.substring(0, trimmed.length() - TOPIC_CHANNEL_SUFFIX.length()).trim()
                : trimmed;
    }

    /**
     * @param excluded Value of the setting. Lines that are a name are ignored.
     * @return Channel ids, and paths of the channels without an id.
     */
    static Set<String> parseChannels(String excluded) {
        Set<String> channels = new LinkedHashSet<>();
        for (String line : excluded.split("\n")) {
            Matcher channel = CHANNEL.matcher(line.trim());
            if (channel.matches()) {
                channels.add(channel.group(1));
            }
        }
        return channels;
    }

    /**
     * Blocks while the channels are looked up. What is found is kept until the app is closed.
     *
     * @param channels Result of {@link #parseChannels(String)}.
     * @throws IOException If it is not known, because a lookup failed.
     */
    static boolean isVideoExcluded(String videoId, Set<String> channels) throws IOException, JSONException {
        Utils.verifyOffMainThread();
        Set<String> authors = videoChannels.get(videoId);
        if (authors == null) {
            authors = findChannels(YouTubeApi.requestYouTube(VIDEO_OWNER_URL,
                    new JSONObject().put("videoId", videoId)));
            videoChannels.put(videoId, authors);
        }
        // Only a private video or an uploaded song has no public channel.
        if (authors.isEmpty()) return false;
        if (!Collections.disjoint(authors, channels)) return true;

        for (String channel : channels) {
            String official = officialChannels.get(channel);
            if (official == null) {
                official = fetchOfficialChannel(channel);
                officialChannels.put(channel, official);
            }
            if (authors.contains(official)) return true;
        }
        return false;
    }

    /**
     * @return Ids of all channels of the response. A video made together by several channels has more than one.
     */
    static Set<String> findChannels(@Nullable JSONObject response) {
        Set<String> channels = new HashSet<>();
        if (response != null) {
            Matcher browseId = BROWSE_ID.matcher(response.toString());
            while (browseId.find()) {
                channels.add(browseId.group(1));
            }
        }
        return channels;
    }

    private static String fetchOfficialChannel(String channel) throws IOException, JSONException {
        String channelId = channel;
        if (!CHANNEL_ID.matcher(channel).matches()) {
            channelId = JsonUtils.findString(YouTubeApi.requestYouTube(RESOLVE_URL,
                    new JSONObject().put("url", YOUTUBE_URL + channel)), "endpoint", "browseEndpoint", "browseId");
            if (channelId == null) return "";
        }

        // YouTube Music subscribes to the official channel, and has a page for every channel.
        Matcher official = CHANNEL_ID.matcher(String.valueOf(YouTubeApi.requestMusic(ARTIST_PAGE_URL,
                new JSONObject().put("browseId", channelId))));
        return official.find() ? official.group() : channelId;
    }
}
