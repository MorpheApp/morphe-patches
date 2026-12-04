/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5669
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.musiclinks;

import android.text.Html;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.music.patches.musiclinks.MusicLinks.Item;
import app.morphe.extension.music.patches.musiclinks.MusicLinks.ItemType;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.requests.Requester;

/**
 * Spotify links. Short links are followed to the open.spotify.com link. The title comes from the
 * oEmbed endpoint of Spotify and the artist from the description of the Spotify page.
 */
final class SpotifyLinks {

    /** Short links, which redirect to an open.spotify.com link. */
    private static final Pattern SHORT_LINK = Pattern.compile("https?://(?:spotify\\.link|spotify\\.app\\.link)/.*");

    /**
     * An open.spotify.com song, album or artist link, with an optional "/intl-fr/" language prefix.
     * Spotify IDs are 22 letters and digits.
     */
    private static final Pattern ITEM_LINK = Pattern.compile(
            "https?://open\\.spotify\\.com/(?:intl-[a-zA-Z-]+/)?(track|album|artist)/([A-Za-z0-9]{22})");

    /** Any open.spotify.com link. */
    private static final Pattern OPEN_SPOTIFY_LINK = Pattern.compile("https?://open\\.spotify\\.com/.*");

    /**
     * "Queen · A Night At The Opera · Song · 1975" for a song,
     * "Queen · album · 1975 · 12 songs" for an album. The artist comes first.
     */
    private static final Pattern PAGE_DESCRIPTION = Pattern.compile(
            "<meta[^>]+property=\"og:description\"[^>]+content=\"([^\"]*)\"");
    private static final String DESCRIPTION_SEPARATOR = " \u00b7 ";

    private static final String OEMBED_URL = "https://open.spotify.com/oembed?url=";

    /**
     * Spotify pages need a mobile browser, a desktop one gets the web player without the description.
     */
    private static final String MOBILE_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36";

    private SpotifyLinks() {
    }

    /**
     * @return Type, title and artist of the link. Null if it is not a Spotify song, album or artist link.
     */
    @Nullable
    static Item read(String link) throws Exception {
        if (!OPEN_SPOTIFY_LINK.matcher(link).matches() && !SHORT_LINK.matcher(link).matches()) return null;

        Matcher item = MusicLinks.followToItem(link, ITEM_LINK, OPEN_SPOTIFY_LINK);
        if (item == null) return null;

        ItemType type = ItemType.fromPath(item.group(1));
        String spotifyUrl = "https://open.spotify.com/" + item.group(1) + "/" + item.group(2);

        String title = readTitle(spotifyUrl);
        // The title of an artist page is already the artist.
        return Item.of(type, title, type == ItemType.ARTIST ? null : readArtist(spotifyUrl));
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
}
