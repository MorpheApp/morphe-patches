/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2269
 * https://github.com/MorpheApp/morphe-patches/pull/2625
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.requests;

import android.os.SystemClock;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.parsers.LRCParser;
import app.morphe.extension.music.patches.lyrics.parsers.LyricsFileParser;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.utils.JsonUtils;

/**
 * LRCLIB, the open lyrics database used by Metrolist, InnerTune and ViMusic.
 *
 * @see <a href="https://lrclib.net/docs">API documentation</a>
 */
public final class LRCLIBProvider implements LyricsProvider {

    private static final String BASE_URL = "https://lrclib.net/api/";

    private static String baseUrl() {
        return LyricsEndpoints.directory(BASE_URL, Settings.LRCLIB_ENDPOINT.get());
    }

    /**
     * Public ID of the registered client application, which gets higher rate limits.
     * It is not a secret.
     *
     * @see <a href="https://lrclib.net/developers/authorizations/HLyf7QYkIJfl4wcObeD-caHjBZPnGhv0Vuvx2UiIFKk">API authorization</a>
     */
    private static final String APP_ID = "HLyf7QYkIJfl4wcObeD-caHjBZPnGhv0Vuvx2UiIFKk";

    private static final Map<String, String> HEADERS = Map.of("Lrclib-App-Id", APP_ID);

    /** How long to wait after a rate limited request if the response does not say it. */
    private static final long DEFAULT_RATE_LIMIT_WAIT_MS = 60 * 1000;

    /** {@link SystemClock#elapsedRealtime()} before which nothing is requested. */
    private static volatile long nextRequestTime;

    private static final class RateLimitedException extends IOException {
        RateLimitedException() {
            super("LRCLIB rate limit reached");
        }
    }

    /**
     * Opens a connection, unless LRCLIB rate limits the requests. All lookups share the limit.
     *
     * @throws RateLimitedException If rate limited. Returning no result instead would save the track
     *                              as one that has no lyrics.
     */
    private static HttpURLConnection openConnection(String url) throws IOException {
        if (SystemClock.elapsedRealtime() < nextRequestTime) {
            throw new RateLimitedException();
        }
        HttpURLConnection connection = LyricsRequests.openConnection(url, HEADERS);
        if (connection.getResponseCode() == Requester.HTTP_STATUS_CODE_TOO_MANY_REQUESTS) {
            final long waitMs = rateLimitWaitMs(connection);
            nextRequestTime = SystemClock.elapsedRealtime() + waitMs;
            connection.disconnect();
            Logger.printDebug(() -> "LRCLIB rate limit reached, next request in " + waitMs + "ms");
            throw new RateLimitedException();
        }
        return connection;
    }

    /**
     * LRCLIB can ban clients that do not wait as long as it asks for, so the wait has no upper limit.
     * It also asks to add up to 30%, so that clients do not all return at the same time.
     *
     * @see <a href="https://lrclib.net/docs">Rate Limiting in the API documentation</a>
     */
    private static long rateLimitWaitMs(HttpURLConnection connection) {
        long waitMs = DEFAULT_RATE_LIMIT_WAIT_MS;
        String retryAfter = connection.getHeaderField("Retry-After");
        if (retryAfter != null) {
            try {
                final int seconds = Integer.parseInt(retryAfter.trim());
                if (seconds > 0) {
                    waitMs = seconds * 1000L;
                }
            } catch (NumberFormatException ex) {
                Logger.printDebug(() -> "LRCLIB sent a Retry-After that is not seconds: " + retryAfter, ex);
            }
        }
        return waitMs + ThreadLocalRandom.current().nextLong(waitMs * 3 / 10 + 1);
    }

    private static int scoreCandidate(JSONObject item, TrackInfo track) {
        String title = item.optString("trackName", "");
        String artist = item.optString("artistName", "");
        return LyricsRequests.scoreTrackCandidate(title, artist,
                item.optInt("duration", 0), track);
    }

    @Override
    public String name() {
        return "LRCLIB";
    }

    @Override
    public boolean hasCandidates() {
        return true;
    }

    @Nullable
    @Override
    public FetchResult fetch(TrackInfo track) throws Exception {
        // The exact endpoint matches on duration as well, which gives the best timings,
        // but it fails for any track whose duration differs from the database entry.
        // Synced always wins over plain, so a plain exact match only stands when no search
        // result has timings either.
        FetchResult exact = null;
        IOException exactFailure = null;
        try {
            exact = fetchExact(track);
        } catch (IOException ex) {
            // After a rate limit the search fails too, without a request.
            Logger.printDebug(() -> "Searching without the exact match", ex);
            exactFailure = ex;
        }
        final boolean exactFound = exact != null && !exact.lyrics().isEmpty();
        if (exactFound && LyricsRequests.syncRank(exact.lyrics()) > 0) {
            return exact;
        }
        FetchResult searched;
        try {
            searched = fetchSearch(track);
        } catch (IOException ex) {
            if (!exactFound) {
                throw ex;
            }
            Logger.printDebug(() -> "Using the exact match without a search", ex);
            return exact;
        }
        final boolean searchedFound = searched != null && !searched.lyrics().isEmpty();
        if (!exactFound) {
            if (searched == null && exactFailure != null) {
                throw exactFailure;
            }
            // An instrumental entry only counts if no other entry has lyrics.
            return searchedFound || exact == null ? searched : exact;
        }
        if (searchedFound
                && LyricsRequests.syncRank(searched.lyrics()) > LyricsRequests.syncRank(exact.lyrics())) {
            return searched;
        }
        return exact;
    }

    @Override
    public List<Lyrics.ScoredLyrics> fetchCandidates(TrackInfo track) throws Exception {
        List<Lyrics.ScoredLyrics> scored = new ArrayList<>();

        FetchResult exact = null;
        try {
            exact = fetchExact(track);
        } catch (IOException ex) {
            Logger.printDebug(() -> "Searching without the exact match", ex);
        }
        if (exact != null) {
            Lyrics exactLyrics = exact.lyrics();
            scored.add(new Lyrics.ScoredLyrics(
                    LyricsRequests.scoreSingleResult(exactLyrics), exactLyrics));
        }

        String url = baseUrl() + "search?track_name=" + LyricsRequests.encode(track.title())
                + "&artist_name=" + LyricsRequests.encode(track.artist());
        HttpURLConnection connection;
        try {
            connection = openConnection(url);
        } catch (IOException ex) {
            if (exact == null) {
                throw ex;
            }
            Logger.printDebug(() -> "Could not search for more candidates", ex);
            return scored;
        }
        if (connection.getResponseCode() != Requester.HTTP_STATUS_CODE_SUCCESS) {
            return Lyrics.sortScoredByScore(scored);
        }

        JSONArray searchResults = Requester.parseJSONArray(connection);
        if (searchResults.length() == 0) {
            return Lyrics.sortScoredByScore(scored);
        }

        List<JSONObject> candidates = JsonUtils.objects(searchResults);
        candidates.sort((a, b) -> {
            final int scoreA = scoreCandidate(a, track);
            final int scoreB = scoreCandidate(b, track);
            if (scoreA != scoreB) {
                return scoreB - scoreA;
            }
            if (track.durationSeconds() <= 0) {
                return 0;
            }
            final int deltaA = Math.abs(a.optInt("duration", 0) - track.durationSeconds());
            final int deltaB = Math.abs(b.optInt("duration", 0) - track.durationSeconds());
            return deltaA - deltaB;
        });

        for (JSONObject candidate : LyricsRequests.passingOrFirst(candidates, item -> scoreCandidate(item, track))) {
            Lyrics lyrics = toLyrics(candidate);
            if (lyrics != null && !lyrics.isEmpty()) {
                int score = LyricsRequests.scoreLyricsCandidate(
                        candidate.optString("trackName", ""),
                        candidate.optString("artistName", ""),
                        candidate.optInt("duration", 0),
                        lyrics, track);
                scored.add(new Lyrics.ScoredLyrics(score, lyrics));
            }
        }

        List<Lyrics.ScoredLyrics> ordered = LyricsRequests.syncedFirst(scored);
        return LyricsRequests.firstCandidates(ordered);
    }

    @Nullable
    private FetchResult fetchExact(TrackInfo track) throws Exception {
        StringBuilder url = new StringBuilder(baseUrl());
        url.append("get?track_name=").append(LyricsRequests.encode(track.title()));
        url.append("&artist_name=").append(LyricsRequests.encode(track.artist()));
        if (!track.album().isEmpty()) {
            url.append("&album_name=").append(LyricsRequests.encode(track.album()));
        }
        if (track.durationSeconds() > 0) {
            url.append("&duration=").append(track.durationSeconds());
        }

        JSONObject response = getJsonObject(url.toString());
        if (response == null) {
            return null;
        }
        Lyrics lyrics = toLyrics(response);
        if (lyrics == null) {
            return null;
        }
        return FetchResult.of(lyrics,
                response.optString("trackName", ""),
                response.optString("artistName", ""),
                response.optLong("duration", 0), track);
    }

    @Nullable
    private FetchResult fetchSearch(TrackInfo track) throws Exception {
        String url = baseUrl() + "search?track_name=" + LyricsRequests.encode(track.title())
                + "&artist_name=" + LyricsRequests.encode(track.artist());

        HttpURLConnection connection = openConnection(url);
        if (LyricsRequests.hasFailed(name(), connection)) {
            return null;
        }

        JSONArray results = Requester.parseJSONArray(connection);
        final int resultsLength = results.length();
        if (resultsLength == 0) {
            return null;
        }

        FetchResult best = null;
        int bestRank = -2;
        int bestCombined = -1;
        for (int i = 0; i < resultsLength; i++) {
            JSONObject candidate = results.optJSONObject(i);
            if (candidate == null) {
                continue;
            }
            try {
                Lyrics candidateLyrics = toLyrics(candidate);
                if (candidateLyrics != null && candidateLyrics != Lyrics.NOT_FOUND) {
                    int combined = LyricsRequests.scoreLyricsCandidate(
                            candidate.optString("trackName", ""),
                            candidate.optString("artistName", ""),
                            candidate.optInt("duration", 0),
                            candidateLyrics, track);
                    final int syncRank = LyricsRequests.syncRank(candidateLyrics);
                    final int rank = candidateLyrics == Lyrics.INSTRUMENTAL ? -1 : syncRank;
                    int trackScore = combined - syncRank;
                    // Any synced match beats any plain one, and that beats an instrumental entry.
                    // The score only breaks ties between results with the same kind of timings.
                    if (trackScore >= LyricsRequests.SOFT_MIN
                            && (rank > bestRank || (rank == bestRank && combined > bestCombined))) {
                        bestRank = rank;
                        bestCombined = combined;
                        best = FetchResult.of(candidateLyrics,
                                candidate.optString("trackName", ""),
                                candidate.optString("artistName", ""),
                                candidate.optInt("duration", 0), track);
                    }
                }
            } catch (Exception ex) {
                Logger.printDebug(() -> "Failed to process LrcLib candidate", ex);
            }
        }
        return best;
    }

    @Nullable
    Lyrics toLyrics(JSONObject response) {
        boolean instrumental = response.optBoolean("instrumental", false);

        final int id = response.optInt("id", -1);
        String sourceUrl = id > 0 ? "https://lrclib.net/tracks/" + id : null;

        String lyricsFile = JsonUtils.findString(response, "lyricsFile");
        if (lyricsFile == null) {
            lyricsFile = JsonUtils.findString(response, "lyricsfile");
        }
        if (lyricsFile != null) {
            Lyrics fromFile = LyricsFileParser.parse(lyricsFile, name(), sourceUrl);
            if (fromFile != null && !fromFile.isEmpty()) {
                return fromFile;
            }
            instrumental |= fromFile == Lyrics.INSTRUMENTAL;
        }

        String synced = JsonUtils.findString(response, "syncedLyrics");
        if (synced != null) {
            LRCParser.LrcParseResult result = LRCParser.parseSyncedWithCreditLines(synced);
            if (!result.lines.isEmpty()) {
                return new Lyrics(result.lines, name(), true, null, null, null,
                        null, result.creditLines.isEmpty() ? null : result.creditLines,
                        synced, "lrc", sourceUrl, null, null);
            }
        }

        String plain = JsonUtils.findString(response, "plainLyrics");
        if (plain != null) {
            List<LyricsLine> lines = LRCParser.parsePlain(plain);
            if (!lines.isEmpty()) {
                return new Lyrics(lines, name(), false, null, null, null, null, plain, "lrc",
                        sourceUrl);
            }
        }

        return instrumental ? Lyrics.INSTRUMENTAL : null;
    }

    @Nullable
    private JSONObject getJsonObject(String url) throws IOException, JSONException {
        HttpURLConnection connection = openConnection(url);
        if (LyricsRequests.hasFailed(name(), connection)) {
            return null;
        }
        return Requester.parseJSONObject(connection);
    }
}
