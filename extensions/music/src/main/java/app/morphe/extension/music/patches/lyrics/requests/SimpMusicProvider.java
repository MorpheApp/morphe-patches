/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.requests;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.LyricsMerge;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.parsers.LRCParser;
import app.morphe.extension.music.patches.lyrics.romanizers.ScriptDetector;
import app.morphe.extension.music.patches.lyrics.utils.HtmlEntities;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.utils.JsonUtils;

public final class SimpMusicProvider implements LyricsProvider {

    private static final String BASE_URL = "https://api-lyrics.simpmusic.org/v1/";

    private static String baseUrl() {
        return LyricsEndpoints.directory(BASE_URL, Settings.SIMPMUSIC_ENDPOINT.get());
    }

    private static final String CLIENT_USER_AGENT = "SimpMusicLyrics/1.0";

    private static final String NAME = "SimpMusic";

    private static final int SEARCH_LIMIT = 10;

    /** Several space kinds arrive in a body; only one is drawn, so they all fold to it. */
    private static final Pattern WHITESPACE =
            Pattern.compile("[\\s\\u00A0\\u2000-\\u200A\\u202F\\u3000]+");

    static String sourceUrl(String videoId) {
        return "https://lyrics.simpmusic.org/#/video/" + videoId;
    }

    static String sanitizeLrc(String lrc, long[] offsetHolder) {
        String[] rawLines = lrc.split("\\r?\\n");
        StringBuilder sb = new StringBuilder(lrc.length());

        for (String rawLine : rawLines) {
            String trimmed = rawLine.trim();
            if (trimmed.startsWith("[offset:")) {
                int close = trimmed.indexOf(']');
                if (close > 0) {
                    String val = trimmed.substring(8, close).trim();
                    try {
                        offsetHolder[0] = (long) (Double.parseDouble(val) * 1000);
                    } catch (NumberFormatException ex) {
                        Logger.printDebug(() -> "Could not parse offset in SimpMusic LRC", ex);
                    }
                }
                continue;
            }
            sb.append(rawLine).append('\n');
        }

        String result = HtmlEntities.decode(sb.toString());
        // The whitespace next to a tag marks a word boundary, so it is left for the parser
        // to read; only runs of spaces inside the text are folded here.
        result = result.replaceAll("[ \t]{2,}", " ");
        return result.trim();
    }

    /** A CJK word boundary is carried by the timings, so the spaces its richSync writes between words are noise in the drawn text. */
    static List<LyricsLine> normalizeLines(List<LyricsLine> lines) {
        List<LyricsLine> result = new ArrayList<>(lines.size());
        for (LyricsLine line : lines) {
            String text = removeCjkSpaces(WHITESPACE.matcher(line.text()).replaceAll(" ").trim());
            if (!text.equals(line.text())) {
                result.add(line.withText(text, line.words()));
            } else {
                result.add(line);
            }
        }
        return result;
    }

    static String removeCjkSpaces(String text) {
        final int length = text.length();
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            final char c = text.charAt(i);
            if (c != ' ') {
                sb.append(c);
                continue;
            }
            final boolean left = i > 0 && ScriptDetector.isHanOrKana(text.codePointBefore(i));
            final boolean right = i + 1 < length && ScriptDetector.isHanOrKana(text.codePointAt(i + 1));
            if (!(left && right)) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    static Lyrics withContributor(@Nullable Lyrics lyrics, @Nullable String contributor) {
        return LyricsMerge.addCredit(lyrics,
                contributor == null ? null : "Submitted by " + contributor);
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public boolean hasCandidates() {
        return true;
    }

    @Nullable
    @Override
    public FetchResult fetch(TrackInfo track) throws IOException, JSONException {
        return fetch(track, RequestContext.none());
    }

    @Nullable
    @Override
    public FetchResult fetch(TrackInfo track, RequestContext context) throws IOException, JSONException {
        String videoId = context.videoId();
        if (videoId == null || videoId.isEmpty()) {
            return null;
        }
        return FetchResult.of(fetchByVideoId(videoId));
    }

    @Override
    public List<Lyrics.ScoredLyrics> fetchCandidates(TrackInfo track) throws IOException, JSONException {
        return fetchCandidates(track, RequestContext.none());
    }

    @Override
    public List<Lyrics.ScoredLyrics> fetchCandidates(TrackInfo track, RequestContext context)
            throws IOException, JSONException {
        String videoId = context.videoId();
        JSONArray data = videoId == null || videoId.isEmpty() ? null : fetchEntries(videoId);
        if (data == null) {
            return Collections.emptyList();
        }
        return LyricsRequests.videoIdCandidates(JsonUtils.objects(data), "vote",
                entry -> parseEntry(entry, videoId));
    }

    /**
     * Searches by the user's title and artist; automatic lookups stay keyed by video id.
     */
    @Nullable
    @Override
    public FetchResult fetchBySearch(TrackInfo track) throws Exception {
        return LyricsRequests.firstSearchHitLyrics(name(), searchHits(track),
                hit -> fetchByVideoId(hit.videoId()), track);
    }

    @Override
    public List<Lyrics.ScoredLyrics> fetchCandidatesBySearch(TrackInfo track) throws IOException, JSONException {
        return LyricsRequests.scoreSearchHitLyrics(name(), searchHits(track),
                hit -> fetchByVideoId(hit.videoId()), track);
    }

    /** The search hits worth asking for lyrics, the best first. */
    private List<SearchHit> searchHits(TrackInfo track) throws IOException, JSONException {
        if (!track.hasTitleAndArtist()) {
            return Collections.emptyList();
        }
        return rankSearchHits(fetchSearchResults(track.title() + " " + track.artist()), track);
    }

    /**
     * Ranks hits by the shared match score, keeping one fallback when none passes.
     */
    static List<SearchHit> rankSearchHits(@Nullable JSONArray data, TrackInfo track) {
        return LyricsRequests.rankSearchHits(JsonUtils.objects(data), "songTitle", "artistName", "durationSeconds",
                track, (entry, videoId, title, artist, durationSec, score) ->
                        new SearchHit(videoId, title, artist, durationSec, score));
    }

    /** Metadata-only search; each hit's lyric is fetched by its video id. */
    @Nullable
    private JSONArray fetchSearchResults(String query) throws IOException, JSONException {
        return fetchData("search?q=" + LyricsRequests.encode(query) + "&limit=" + SEARCH_LIMIT);
    }

    /**
     * @param path Path of the API request, relative to the base url.
     * @return The data of the response, or null if the API has none.
     */
    @Nullable
    private JSONArray fetchData(String path) throws IOException, JSONException {
        HttpURLConnection connection = LyricsRequests.openConnection(baseUrl() + path);
        try {
            connection.setRequestProperty("User-Agent", CLIENT_USER_AGENT);
            connection.setRequestProperty("Accept", "application/json");

            if (LyricsRequests.hasFailed(name(), connection)) {
                return null;
            }

            JSONObject root = Requester.parseJSONObject(connection);
            if (!root.optBoolean("success", false)) {
                return null;
            }
            return root.optJSONArray("data");
        } finally {
            connection.disconnect();
        }
    }

    /** One metadata-only search hit, before its lyric is fetched. */
    record SearchHit(String videoId, String title, String artist, long durationSec, int score)
            implements LyricsRequests.ScoredSearchHit {
    }

    @Nullable
    private Lyrics fetchByVideoId(String videoId) throws IOException, JSONException {
        JSONArray data = fetchEntries(videoId);
        return data == null ? null : pickBestEntry(data, videoId);
    }

    /** Every lyric the API has for the video, or null when it has none. */
    @Nullable
    private JSONArray fetchEntries(String videoId) throws IOException, JSONException {
        JSONArray data = fetchData(LyricsRequests.encode(videoId));
        return data == null || data.length() == 0 ? null : data;
    }

    @Nullable
    private Lyrics pickBestEntry(JSONArray data, String videoId) {
        Lyrics best = null;
        int bestVote = Integer.MIN_VALUE;
        for (JSONObject entry : JsonUtils.objects(data)) {
            final int vote = entry.optInt("vote", 0);
            if (vote < bestVote) {
                continue;
            }
            Lyrics lyrics = parseEntry(entry, videoId);
            if (lyrics != null && !lyrics.isEmpty()) {
                best = lyrics;
                bestVote = vote;
            }
        }
        return best;
    }

    @Nullable
    private Lyrics parseEntry(JSONObject entry, String videoId) {
        String contributor = JsonUtils.findString(entry, "contributor");
        String richSync = JsonUtils.findString(entry, "richSyncLyrics");
        if (richSync != null) {
            return withContributor(parseLrc(richSync, videoId), contributor);
        }
        String synced = JsonUtils.findString(entry, "syncedLyrics");
        if (synced != null) {
            return withContributor(parseLrc(synced, videoId), contributor);
        }
        String plain = JsonUtils.findString(entry, "plainLyric");
        if (plain != null) {
            List<LyricsLine> lines = normalizeLines(LRCParser.parsePlain(plain));
            if (!lines.isEmpty()) {
                return withContributor(new Lyrics(lines, name(), false,
                        null, null, null, null, plain, "plain", sourceUrl(videoId)), contributor);
            }
        }
        return null;
    }

    @Nullable
    static Lyrics parseLrc(String lrc, String videoId) {
        long[] offsetHolder = {0};
        String sanitized = sanitizeLrc(lrc, offsetHolder);
        LRCParser.LrcParseResult result = LRCParser.parseSyncedWithCreditLines(sanitized, false);
        if (result.lines.isEmpty()) {
            return null;
        }
        List<LyricsLine> lines = normalizeLines(result.lines);
        if (offsetHolder[0] != 0) {
            lines = LyricsRequests.applyOffset(lines, offsetHolder[0]);
        }
        return new Lyrics(lines, NAME, true,
                null, null, null,
                null, result.creditLines.isEmpty() ? null : result.creditLines,
                sanitized, "lrc", sourceUrl(videoId), null, null);
    }
}
