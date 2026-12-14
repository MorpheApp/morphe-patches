/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6001
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.animatedartwork;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URLEncoder;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.requests.Requester;

/**
 * Searches the Yandex Music catalog for the video shot of a song: a short looping portrait
 * video without sound, like a Spotify Canvas. No account is needed, but Yandex Music
 * blocks the search (HTTP 451) in some countries.
 */
final class YandexMusicCatalog {

    private static final String SEARCH_URL = "https://api.music.yandex.net/search";
    private static final String USER_AGENT = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36";

    /**
     * Response code of the search in the countries where Yandex Music blocks it.
     */
    private static final int HTTP_REGION_BLOCKED = 451;

    private static final int CONNECT_TIMEOUT_MILLISECONDS = 10_000;
    private static final int READ_TIMEOUT_MILLISECONDS = 20_000;

    /**
     * Only the first results are checked, the others are usually covers and karaoke versions.
     */
    private static final int MAX_CHECKED_RESULTS = 10;

    private static final int SCORE_EXACT_TITLE = 20;
    private static final int SCORE_PARTIAL_TITLE = 8;
    private static final int SCORE_ALBUM = 10;

    private static final Pattern ARTIST_SEPARATOR_PATTERN = Pattern.compile(
            "(?i)\\s*,\\s*|\\s*&\\s*|\\s+×\\s+|\\s+x\\s+|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bfeaturing\\b|\\bwith\\b");
    private static final Pattern DIACRITIC_PATTERN = Pattern.compile("\\p{Mn}+");
    /**
     * Keeps letters of all scripts, as many songs of Yandex Music have Cyrillic titles.
     */
    private static final Pattern NON_ALPHANUMERIC_PATTERN = Pattern.compile("[^\\p{L}\\p{N}]+");

    /**
     * If Yandex Music blocked the search in this country. It is not searched again until the app restarts.
     */
    private static volatile boolean searchBlocked;

    private YandexMusicCatalog() {
    }

    /**
     * @return The MP4 url of the video shot of a song, or null if it has none.
     */
    @Nullable
    static String findVideoShot(String title, String artist, @Nullable String album,
                                long expectedDurationMs)
            throws IOException, JSONException {
        if (searchBlocked) return null;

        String query = normalize(title).contains(normalize(artist)) ? title : artist + " " + title;
        String url = SEARCH_URL + "?type=track&page=0&text=" + URLEncoder.encode(query, "UTF-8");

        HttpURLConnection connection = Requester.openConnection(url);
        connection.setConnectTimeout(CONNECT_TIMEOUT_MILLISECONDS);
        connection.setReadTimeout(READ_TIMEOUT_MILLISECONDS);
        connection.setRequestProperty("User-Agent", USER_AGENT);
        final int responseCode = connection.getResponseCode();
        if (responseCode / 100 != 2) {
            connection.disconnect();
            if (responseCode == HTTP_REGION_BLOCKED) {
                Logger.printInfo(() -> "Yandex Music is not available in this country, not searching again until the app restarts");
                searchBlocked = true;
                return null;
            }
            throw new IOException("HTTP " + responseCode + ": " + url);
        }

        JSONObject result = new JSONObject(Requester.parseStringAndDisconnect(connection)).optJSONObject("result");
        JSONObject tracks = result == null ? null : result.optJSONObject("tracks");
        JSONArray results = tracks == null ? null : tracks.optJSONArray("results");
        if (results == null) {
            Logger.printDebug(() -> "No Yandex Music search results for: " + query);
            return null;
        }

        String bestUrl = null;
        int bestScore = 0;
        for (int i = 0, length = Math.min(results.length(), MAX_CHECKED_RESULTS); i < length; i++) {
            JSONObject track = results.getJSONObject(i);
            if (!ArtworkDuration.matches(expectedDurationMs, track.optLong("durationMs"))) continue;

            final int score = getScore(track, title, artist, album);
            if (score <= bestScore) continue;

            // The best match decides, even if it has no video shot. Another version
            // of the song may have a video shot of something else.
            bestScore = score;
            String videoUrl = track.optString("backgroundVideoUri");
            bestUrl = videoUrl.startsWith("https://") ? videoUrl : null;
        }

        final int score = bestScore;
        String videoUrl = bestUrl;
        Logger.printDebug(() -> "Yandex Music search: " + query + " best score: " + score + " video shot: " + videoUrl);
        return videoUrl;
    }

    /**
     * @return How well a search result matches the played song, or 0 if it is another song or artist.
     */
    private static int getScore(JSONObject track, String title, String artist, @Nullable String album) {
        if (!track.optBoolean("available", true) || !artistMatches(artist, track.optJSONArray("artists"))) {
            return 0;
        }

        String name = track.optString("title");
        String version = track.optString("version");
        String normalizedTitle = normalize(title);
        String normalizedName = normalize(name);
        String normalizedFullName = version.isEmpty() ? normalizedName : normalize(name + " " + version);

        int score;
        if (normalizedFullName.equals(normalizedTitle)) {
            score = SCORE_EXACT_TITLE;
        } else if (!normalizedName.isEmpty() && (normalizedTitle.contains(normalizedName)
                || normalizedName.contains(normalizedTitle))) {
            score = SCORE_PARTIAL_TITLE;
        } else {
            return 0;
        }

        if (album != null) {
            JSONArray albums = track.optJSONArray("albums");
            JSONObject firstAlbum = albums == null ? null : albums.optJSONObject(0);
            if (firstAlbum != null && normalize(firstAlbum.optString("title")).equals(normalize(album))) {
                score += SCORE_ALBUM;
            }
        }
        return score;
    }

    private static boolean artistMatches(String requested, @Nullable JSONArray artists) {
        if (artists == null) return false;

        List<String> foundArtists = new ArrayList<>();
        for (int i = 0, length = artists.length(); i < length; i++) {
            JSONObject found = artists.optJSONObject(i);
            if (found != null) {
                foundArtists.addAll(splitArtists(found.optString("name")));
            }
        }

        List<String> requestedArtists = splitArtists(requested);
        return !requestedArtists.isEmpty() && foundArtists.containsAll(requestedArtists);
    }

    private static List<String> splitArtists(String artists) {
        List<String> list = new ArrayList<>();
        for (String artist : ARTIST_SEPARATOR_PATTERN.split(artists)) {
            String normalized = normalize(artist);
            if (!normalized.isEmpty()) {
                list.add(normalized);
            }
        }
        return list;
    }

    /**
     * @return The text in lowercase letters and digits without accents, with single spaces between words.
     */
    private static String normalize(String text) {
        String decomposed = Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFKD);
        String withoutDiacritics = DIACRITIC_PATTERN.matcher(decomposed).replaceAll("");
        return NON_ALPHANUMERIC_PATTERN.matcher(withoutDiacritics).replaceAll(" ").trim();
    }
}
