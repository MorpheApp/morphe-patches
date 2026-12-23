/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2625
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
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.LyricsMerge;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.model.Word;
import app.morphe.extension.music.patches.lyrics.utils.HtmlEntities;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.utils.JsonUtils;

public final class MusixmatchProvider extends ScoredSongProvider {

    private static final String API_BASE = "https://apic.musixmatch.com/ws/1.1/";
    private static final String TOKEN_URL = API_BASE + "token.get";
    private static final String SEARCH_URL = API_BASE + "track.search";
    private static final String MACRO_URL = API_BASE + "macro.subtitles.get";
    private static final String APP_ID = "android-player-v1.0";
    private static final String USER_AGENT = "Dalvik/2.1.0 (Linux; U; Android 17)";
    private static final String COOKIE = "AWSELB=0; AWSELBCORS=0";

    private static final long MIN_WORD_MS = 100;
    private static final long BRIDGING_THRESHOLD_MS = 2500;
    private static final long UNKNOWN_WORD_END_MS = 150;
    private static final long REQUEST_THROTTLE_MS = 500;

    private static final AtomicLong lastRequestTime = new AtomicLong(0);
    private static final Object TOKEN_LOCK = new Object();
    private static final Pattern LRC_LINE_PATTERN =
            Pattern.compile("\\[(\\d{2}):(\\d{2})\\.\\d{2}]\\s?(.*)");
    private static String cachedToken = null;
    private static String rejectedUserToken = null;

    @Nullable
    private static String extractCopyright(JSONObject macro) {
        String copyright = copyrightOf(JsonUtils.findObject(macro, "track.lyrics.get", "message", "body", "lyrics"));
        if (copyright == null) {
            copyright = copyrightOf(firstSubtitle(JsonUtils.findObject(macro, "track.subtitles.get", "message", "body")));
        }
        if (copyright == null) {
            copyright = copyrightOf(JsonUtils.findObject(macro, "track.richsync.get", "message", "body", "richsync"));
        }
        return copyright;
    }

    @Nullable
    private static String copyrightOf(@Nullable JSONObject lyrics) {
        String copyright = JsonUtils.findString(lyrics, "lyrics_copyright");
        return copyright == null ? null : copyright.trim();
    }

    @Nullable
    private static JSONObject firstSubtitle(@Nullable JSONObject body) {
        return JsonUtils.findObject(JsonUtils.findObject(JsonUtils.findArray(body, "subtitle_list"), 0), "subtitle");
    }

    /**
     * @param call A call that the macro request made, such as "track.lyrics.get".
     * @return The body of its response, or null if the call failed.
     */
    @Nullable
    private static JSONObject callBody(JSONObject macroCalls, String call) {
        JSONObject message = JsonUtils.findObject(macroCalls, call, "message");
        JSONObject header = JsonUtils.findObject(message, "header");
        return header != null && header.optInt("status_code", 0) == 200
                ? JsonUtils.findObject(message, "body")
                : null;
    }

    @Nullable
    private static String extractBacklinkUrl(JSONObject macro) {
        JSONObject lyricsBody = JsonUtils.findObject(macro, "track.lyrics.get", "message", "body", "lyrics");
        if (lyricsBody != null) {
            String url = JsonUtils.findString(lyricsBody, "backlink_url");
            if (url != null && !url.isEmpty()) {
                return stripTrackingParams(url);
            }
        }
        return null;
    }

    @Nullable
    private static Lyrics appendCopyright(@Nullable Lyrics lyrics, @Nullable String copyright) {
        if (lyrics == null || copyright == null || copyright.isEmpty()) {
            return lyrics;
        }
        return LyricsMerge.addCredit(lyrics, "Copyright: " + copyright);
    }

    private static String stripTrackingParams(String url) {
        final int queryStart = url.indexOf('?');
        if (queryStart < 0) return url;
        String base = url.substring(0, queryStart);
        String query = url.substring(queryStart + 1);
        StringBuilder filtered = new StringBuilder();
        for (String param : query.split("&")) {
            if (!param.toLowerCase(Locale.ROOT).startsWith("utm")) {
                if (Utils.isNotEmpty(filtered)) filtered.append('&');
                filtered.append(param);
            }
        }
        return Utils.isNotEmpty(filtered) ? base + "?" + filtered : base;
    }

    private static String requestId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private static void rejectToken(String hint) {
        synchronized (TOKEN_LOCK) {
            if ("renew".equalsIgnoreCase(hint)
                    && cachedToken != null
                    && cachedToken.equals(Settings.MUSIXMATCH_TOKEN.get())) {
                rejectedUserToken = cachedToken;
            }
            cachedToken = null;
        }
    }

    public static void invalidateToken() {
        synchronized (TOKEN_LOCK) {
            cachedToken = null;
            rejectedUserToken = null;
        }
    }

    private static boolean isUsableToken(String token) {
        if (token == null || token.isEmpty() || "null".equals(token)) {
            return false;
        }
        for (int i = 0; i < token.length(); i++) {
            if (token.charAt(i) != '0') {
                return true;
            }
        }
        return false;
    }

    private static int headerStatus(JSONObject root) {
        JSONObject header = JsonUtils.findObject(root, "message", "header");
        return header == null ? 200 : header.optInt("status_code", 200);
    }

    @Nullable
    private static String headerHint(JSONObject root) {
        return JsonUtils.findString(root, "message", "header", "hint");
    }

    public static boolean validateToken(String token) {
        if (!isUsableToken(token)) return false;
        try {
            String url = SEARCH_URL
                    + "?page_size=1&page=1&q_track=a&q_artist=a"
                    + "&usertoken=" + LyricsRequests.encode(token)
                    + "&format=json"
                    + "&app_id=" + APP_ID
                    + "&t=" + requestId();
            HttpURLConnection connection = LyricsRequests.openConnection(url);
            connection.setRequestProperty("User-Agent", USER_AGENT);
            connection.setRequestProperty("Cookie", COOKIE);
            final int httpCode = connection.getResponseCode();
            if (httpCode != 200) {
                connection.disconnect();
                return false;
            }
            JSONObject root = Requester.parseJSONObject(connection);
            final int status = headerStatus(root);
            String hint = headerHint(root);
            connection.disconnect();
            return status != 401 || !"renew".equalsIgnoreCase(hint);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not validate Musixmatch token", ex);
            return true;
        }
    }

    @Override
    public String name() {
        return "Musixmatch";
    }

    @Override
    protected List<ScoredSong> fetchScoredSongs(TrackInfo track) throws Exception {
        String token = ensureToken();
        if (token == null) {
            return Collections.emptyList();
        }

        List<JSONObject> trackObjs;
        try {
            trackObjs = searchTracks(track, token);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not search Musixmatch tracks", ex);
            return Collections.emptyList();
        }
        if (trackObjs.isEmpty()) {
            return Collections.emptyList();
        }

        List<ScoredSong> scored = new ArrayList<>();
        ScoredSong firstAccepted = null;
        for (JSONObject trackObj : trackObjs) {
            final int trackId = trackObj.optInt("track_id", -1);
            if (trackId <= 0) continue;
            Lyrics lyrics;
            try {
                lyrics = fetchLyricsByTrackId(trackId, token);
            } catch (Exception ex) {
                Logger.printDebug(() -> "Could not fetch Musixmatch lyrics by track ID", ex);
                continue;
            }
            if (lyrics != null) {
                String title = trackObj.optString("track_name", "");
                String artist = trackObj.optString("artist_name", "");
                long durationSec = trackObj.optInt("track_length", 0);
                int score = LyricsRequests.scoreLyricsCandidate(
                        title, artist, durationSec, lyrics, track);
                ScoredSong candidate = new ScoredSong(score, lyrics, title, artist, durationSec);
                if (firstAccepted == null) {
                    firstAccepted = candidate;
                }
                if (score >= LyricsRequests.SOFT_MIN + LyricsRequests.syncRank(lyrics)) {
                    scored.add(candidate);
                    break;
                }
            }
        }
        if (scored.isEmpty() && firstAccepted != null) {
            scored.add(firstAccepted);
        }

        return scored;
    }

    @Nullable
    private String ensureToken() throws IOException, JSONException {
        synchronized (TOKEN_LOCK) {
            String userToken = Settings.MUSIXMATCH_TOKEN.get();
            if (!userToken.trim().isEmpty() && isUsableToken(userToken)
                    && !userToken.equals(rejectedUserToken)) {
                cachedToken = userToken;
                return cachedToken;
            }

            if (cachedToken != null && !cachedToken.isEmpty()) {
                return cachedToken;
            }

            String url = TOKEN_URL
                    + "?user_language=en"
                    + "&app_id=" + APP_ID
                    + "&t=" + requestId();

            HttpURLConnection connection = openApi(url);
            try {
                final int httpCode = connection.getResponseCode();
                if (httpCode != 200) {
                    return null;
                }

                JSONObject root = Requester.parseJSONObject(connection);
                final int status = headerStatus(root);
                if (status != 200) {
                    return null;
                }

                JSONObject body = JsonUtils.findObject(root, "message", "body");
                if (body != null) {
                    String t = JsonUtils.findString(body, "user_token");
                    if (isUsableToken(t)) {
                        cachedToken = t;
                    }
                }
                return cachedToken;
            } finally {
                connection.disconnect();
            }
        }
    }

    private List<JSONObject> searchTracks(TrackInfo track, String token)
            throws IOException, JSONException {
        final double durationSec = track.durationSeconds() > 0
                ? (double) track.durationSeconds() : 0;

        StringBuilder url = new StringBuilder(SEARCH_URL)
                .append("?page_size=10&page=1&s_track_rating=desc")
                .append("&q_track=").append(LyricsRequests.encode(track.title()))
                .append("&q_artist=").append(LyricsRequests.encode(track.artist()))
                .append("&usertoken=").append(LyricsRequests.encode(token))
                .append("&format=json")
                .append("&app_id=" + APP_ID).append("&t=").append(requestId());

        if (durationSec > 0) {
            url.append("&q_duration=").append((int) durationSec);
        }

        LyricsRequests.throttle(lastRequestTime, REQUEST_THROTTLE_MS);
        HttpURLConnection connection = openApi(url.toString());
        try {
            final int httpCode = connection.getResponseCode();
            if (httpCode != 200) {
                return Collections.emptyList();
            }

            JSONObject root = Requester.parseJSONObject(connection);
            final int status = headerStatus(root);
            String hint = headerHint(root);
            if (status == 401) {
                rejectToken(hint);
                return Collections.emptyList();
            }
            if (status != 200) {
                return Collections.emptyList();
            }

            JSONArray trackList = JsonUtils.findArray(root, "message", "body", "track_list");
            if (trackList == null || trackList.length() == 0) {
                return Collections.emptyList();
            }

            List<JSONObject> result = new ArrayList<>();
            for (JSONObject item : JsonUtils.objects(trackList)) {
                JSONObject trackObj = JsonUtils.findObject(item, "track");
                if (trackObj != null) {
                    final int id = trackObj.optInt("track_id", -1);
                    if (id > 0) {
                        result.add(trackObj);
                    }
                }
            }
            return result;
        } finally {
            connection.disconnect();
        }
    }

    @Nullable
    private Lyrics fetchLyricsByTrackId(int trackId, String token)
            throws IOException, JSONException {

        String url = MACRO_URL
                + "?namespace=lyrics_richsynched"
                + "&optional_calls=track.richsync"
                + "&subtitle_format=lrc"
                + "&track_id=" + trackId
                + "&f_subtitle_length_max_deviation=40"
                + "&usertoken=" + LyricsRequests.encode(token)
                + "&format=json"
                + "&app_id=" + APP_ID
                + "&t=" + requestId();

        LyricsRequests.throttle(lastRequestTime, REQUEST_THROTTLE_MS);
        HttpURLConnection connection = openApi(url);
        try {
            final int httpCode = connection.getResponseCode();
            if (httpCode != 200) {
                return null;
            }

            JSONObject root = Requester.parseJSONObject(connection);
            final int status = headerStatus(root);
            String hint = headerHint(root);
            if (status == 401) {
                rejectToken(hint);
                return null;
            }
            if (status != 200) {
                return null;
            }

            JSONObject macroCalls = JsonUtils.findObject(root, "message", "body", "macro_calls");
            if (macroCalls == null) {
                return null;
            }

            String copyright = extractCopyright(macroCalls);
            String sourceUrl = extractBacklinkUrl(macroCalls);

            String richsync = JsonUtils.findString(
                    callBody(macroCalls, "track.richsync.get"), "richsync", "richsync_body");
            if (richsync != null) {
                return appendCopyright(parseRichsync(richsync, sourceUrl), copyright);
            }

            String subtitles = JsonUtils.findString(
                    firstSubtitle(callBody(macroCalls, "track.subtitles.get")), "subtitle_body");
            if (subtitles != null) {
                return appendCopyright(parseSubtitles(subtitles, sourceUrl), copyright);
            }

            String plainLyrics = JsonUtils.findString(
                    callBody(macroCalls, "track.lyrics.get"), "lyrics", "lyrics_body");
            if (plainLyrics != null) {
                return appendCopyright(parseLyrics(plainLyrics, sourceUrl), copyright);
            }

            return null;
        } finally {
            connection.disconnect();
        }
    }

    /**
     * @return The end of a word, which is held until the next word unless there is a long pause between them.
     */
    static long wordEnd(long start, long nextStart) {
        return nextStart > start
                ? Math.min(nextStart, start + BRIDGING_THRESHOLD_MS)
                : start + MIN_WORD_MS;
    }

    /**
     * @return The end of a word that no other word follows.
     */
    static long lastWordEnd(long start, long lineEnd) {
        return lineEnd <= start
                ? start + UNKNOWN_WORD_END_MS
                : Math.max(start + MIN_WORD_MS, Math.min(lineEnd, start + BRIDGING_THRESHOLD_MS));
    }

    @Nullable
    private Lyrics parseRichsync(String body, @Nullable String sourceUrl)
            throws JSONException {
        JSONArray lines = new JSONArray(body);
        if (lines.length() == 0) {
            return null;
        }
        List<LyricsLine> result = new ArrayList<>();
        for (JSONObject line : JsonUtils.objects(lines)) {
            final double lineTs = line.optDouble("ts", 0);
            final double lineTe = line.optDouble("te", lineTs);
            final long lineStartMs = (long) (lineTs * 1000);
            final long lineEndMs = (long) (lineTe * 1000);
            String x = HtmlEntities.decode(JsonUtils.findString(line, "x"));

            List<Word> words = null;
            JSONArray lArr = line.optJSONArray("l");
            if (lArr != null && lArr.length() > 0) {
                words = new ArrayList<>();
                int xCursor = 0;
                for (int j = 0; j < lArr.length(); j++) {
                    JSONObject w = lArr.optJSONObject(j);
                    if (w == null) {
                        continue;
                    }
                    String rawChunk = HtmlEntities.decode(JsonUtils.findString(w, "c"));
                    if (rawChunk == null || rawChunk.isEmpty()) {
                        continue;
                    }
                    final double offset = w.optDouble("o", 0);
                    final long ws = (long) ((lineTs + offset) * 1000);

                    JSONObject nextWord = lArr.optJSONObject(j + 1);
                    final long we = nextWord == null
                            ? lastWordEnd(ws, lineEndMs)
                            : wordEnd(ws, (long) ((lineTs + nextWord.optDouble("o", offset)) * 1000));

                    boolean endsWithSpace = rawChunk.endsWith(" ") || rawChunk.endsWith("\t");
                    String chunk = endsWithSpace ? rawChunk.stripTrailing() : rawChunk;

                    if (x != null && !x.isEmpty()) {
                        while (xCursor < x.length() && Character.isWhitespace(x.charAt(xCursor))) {
                            xCursor++;
                        }
                        if (xCursor < x.length()) {
                            int matchLen = chunk.length();
                            if (xCursor + matchLen <= x.length()
                                    && x.regionMatches(true, xCursor, chunk, 0, matchLen)) {
                                chunk = x.substring(xCursor, xCursor + matchLen);
                                int afterMatch = xCursor + matchLen;
                                endsWithSpace = (afterMatch < x.length() && Character.isWhitespace(x.charAt(afterMatch)));
                                xCursor = afterMatch;
                            }
                        }
                    }

                    words.add(new Word(ws, we, chunk, null, endsWithSpace));
                }
            }

            String text;
            if (words != null && !words.isEmpty()) {
                text = Word.join(words);
            } else {
                text = x == null ? "" : x;
            }
            if (text.isEmpty()) {
                continue;
            }
            result.add(new LyricsLine(lineStartMs, text, words == null ? new ArrayList<>() : words));
        }
        if (result.isEmpty()) {
            return null;
        }
        return new Lyrics(result, name(), true, null, null, null, null, body, "mxm.json",
                sourceUrl);
    }

    @Nullable
    private Lyrics parseSubtitles(String body, @Nullable String sourceUrl)
            throws JSONException {
        String trimmed = body.trim();
        if (trimmed.startsWith("[") && trimmed.length() > 1
                && Character.isDigit(trimmed.charAt(1))) {
            return parseSubtitlesLrc(body, sourceUrl);
        }
        return parseSubtitlesJson(body, sourceUrl);
    }

    @Nullable
    private Lyrics parseSubtitlesLrc(String body, @Nullable String sourceUrl) {
        List<LyricsLine> result = new ArrayList<>();
        for (String raw : body.split("\\n")) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            Matcher m = LRC_LINE_PATTERN.matcher(line);
            if (!m.matches()) continue;
            final int min = Integer.parseInt(Objects.requireNonNull(m.group(1)));
            final int sec = Integer.parseInt(Objects.requireNonNull(m.group(2)));
            String text = HtmlEntities.decode(m.group(3));
            if (text == null || text.isEmpty()) continue;
            final long startMs = min * 60_000L + sec * 1_000L;
            result.add(new LyricsLine(startMs, text));
        }
        if (result.isEmpty()) return null;
        return new Lyrics(result, name(), true, null, null, null, null, body, "lrc", sourceUrl);
    }

    @Nullable
    private Lyrics parseSubtitlesJson(String body, @Nullable String sourceUrl)
            throws JSONException {
        JSONArray lines = new JSONArray(body);
        if (lines.length() == 0) {
            return null;
        }
        List<LyricsLine> result = new ArrayList<>();
        for (JSONObject line : JsonUtils.objects(lines)) {
            JSONObject time = line.optJSONObject("time");
            final double total = time != null ? time.optDouble("total", 0) : 0;
            final long startMs = (long) (total * 1000);
            String text = HtmlEntities.decode(line.optString("text", "♪"));
            if (text == null || text.isEmpty()) {
                text = "♪";
            }
            result.add(new LyricsLine(startMs, text));
        }
        if (result.isEmpty()) {
            return null;
        }
        return new Lyrics(result, name(), true, null, null, null, null, body, "mxm.json",
                sourceUrl);
    }

    @Nullable
    private Lyrics parseLyrics(String body, @Nullable String sourceUrl) {
        List<LyricsLine> result = LyricsRequests.parsePlainTextLines(body);
        if (result.isEmpty()) {
            return null;
        }
        return new Lyrics(result, name(), false, null, null, null, null, body, "txt", sourceUrl);
    }

    private HttpURLConnection openApi(String url) throws IOException {
        HttpURLConnection connection = LyricsRequests.openConnection(url);
        connection.setRequestProperty("User-Agent", USER_AGENT);
        connection.setRequestProperty("Cookie", COOKIE);
        return connection;
    }
}
