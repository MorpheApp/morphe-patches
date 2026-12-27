/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2625
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.requests;

import androidx.annotation.GuardedBy;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.music.patches.lyrics.LyricsAvailability;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.parsers.LRCParser;
import app.morphe.extension.music.patches.lyrics.parsers.TTMLParser;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.utils.JsonUtils;

public final class AppleMusicProvider implements LyricsProvider {

    private static final String BROWSE_URL = "https://music.apple.com";
    private static final String API_BASE = "https://amp-api.music.apple.com/v1/catalog/";
    private static final String LYRICALLY_BASE = "https://lyrics.paxsenix.org";
    // Lyrically is a small community service with no published quota, so this fallback stays
    // well inside any reasonable limit: at most one request per second, transient failures
    // retried twice at most. Local to this fallback; no shared provider setting changes.
    private static final long LYRICALLY_THROTTLE_MS = 1_000;
    private static final int LYRICALLY_MAX_RETRIES = 2;
    private static final long LYRICALLY_DEFAULT_RETRY_AFTER_MS = 3_000;
    private static final long LYRICALLY_MAX_RETRY_AFTER_MS = 30_000;
    private static final long LYRICALLY_RETRY_BUDGET_MS = 45_000;
    private static final AtomicLong LYRICALLY_LAST_REQUEST_TIME = new AtomicLong(0);

    private static final String BROWSER_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";

    private static final Pattern JS_BUNDLE =
            Pattern.compile("/assets/index~[^/\"'\\s]+\\.js");
    private static final Pattern JWT =
            Pattern.compile("eyJ[A-Za-z0-9\\-_=]+\\.[A-Za-z0-9\\-_=]+\\.[A-Za-z0-9\\-_=]+");

    private static final Object TOKEN_LOCK = new Object();
    @Nullable
    @GuardedBy("TOKEN_LOCK")
    private static String cachedDevToken;
    @Nullable
    @GuardedBy("TOKEN_LOCK")
    private static String cachedStorefront;
    @Nullable
    @GuardedBy("TOKEN_LOCK")
    private static String cachedLanguage;
    @Nullable
    @GuardedBy("TOKEN_LOCK")
    private static String[] cachedSupportedLanguages;

    private static String titleFromSong(JSONObject song) {
        JSONObject attributes = song.optJSONObject("attributes");
        return attributes != null ? attributes.optString("name", "") : "";
    }

    private static String artistFromSong(JSONObject song) {
        JSONObject attributes = song.optJSONObject("attributes");
        return attributes != null ? attributes.optString("artistName", "") : "";
    }

    private static long durationFromSong(JSONObject song) {
        JSONObject attributes = song.optJSONObject("attributes");
        if (attributes == null) return 0;
        final long durationMs = attributes.optLong("durationInMillis", 0);
        return durationMs > 0 ? durationMs / 1000 : 0;
    }

    private static int scoreCandidate(JSONObject item, TrackInfo track) {
        JSONObject attributes = item.optJSONObject("attributes");
        if (attributes == null) {
            return 0;
        }
        String title = attributes.optString("name", "");
        String artist = attributes.optString("artistName", "");
        String album = attributes.optString("collectionName", "");
        final long durationMs = attributes.optLong("durationInMillis", 0);
        return LyricsRequests.scoreTrackCandidate(title, artist,
                durationMs > 0 ? durationMs / 1000 : 0, album, track);
    }

    public static boolean validateToken(String userToken) {
        synchronized (TOKEN_LOCK) {
            if (cachedDevToken == null) {
                cachedDevToken = fetchDevToken();
            }
        }
        if (cachedDevToken == null) {
            return false;
        }

        HttpURLConnection connection = null;
        try {
            connection = openApi("https://amp-api.music.apple.com/v1/me/storefront", userToken);
            final int code = connection.getResponseCode();
            if (code != 200) {
                return false;
            }
            JSONObject root = LyricsRequests.parseGzipJsonObject(connection);
            JSONArray data = root.optJSONArray("data");
            return data != null && data.length() > 0;
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not validate Apple Music user token", ex);
            return false;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    @Nullable
    private static String fetchDevToken() {
        try {
            HttpURLConnection browseConn = LyricsRequests.openConnection(BROWSE_URL);
            browseConn.setRequestProperty("User-Agent", BROWSER_USER_AGENT);
            final int browseCode = browseConn.getResponseCode();
            if (browseCode != 200) {
                return null;
            }
            String html = LyricsRequests.parseGzipString(browseConn);

            Matcher jsMatcher = JS_BUNDLE.matcher(html);
            if (jsMatcher.find()) {
                String jsPath = jsMatcher.group(0);
                String js = fetchJsBundle(BROWSE_URL + jsPath);
                if (js != null) {
                    return extractJwt(js);
                }
            }

            return null;
        } catch (IOException ex) {
            Logger.printDebug(() -> "Could not fetch Apple Music dev token", ex);
            return null;
        }
    }

    @Nullable
    private static String fetchJsBundle(String jsUrl) {
        try {
            HttpURLConnection jsConn = LyricsRequests.openConnection(jsUrl);
            jsConn.setRequestProperty("User-Agent", BROWSER_USER_AGENT);
            return LyricsRequests.parseGzipString(jsConn);
        } catch (IOException ex) {
            Logger.printDebug(() -> "Could not fetch Apple Music JS bundle", ex);
            return null;
        }
    }

    @Nullable
    private static String extractJwt(String text) {
        if (text == null) {
            return null;
        }
        Matcher m = JWT.matcher(text);
        return m.find() ? m.group(0) : null;
    }

    @Nullable
    private static String lyricsLanguageParam() {
        String target = LyricsAvailability.translationLanguage();
        String matched = matchSupportedLanguage(Locale.forLanguageTag(target.replace('_', '-')));
        return matched != null ? matched : matchSupportedLanguage(Requester.getAppLocale());
    }

    @Nullable
    private static String matchSupportedLanguage(Locale locale) {
        synchronized (TOKEN_LOCK) {
            if (locale == null || cachedSupportedLanguages == null) {
                return null;
            }
            String lang = locale.getLanguage();
            String country = locale.getCountry();
            if (lang.isEmpty()) {
                return null;
            }
            String prefix = lang + "-";
            String languageMatch = null;
            for (String tag : cachedSupportedLanguages) {
                if (tag.startsWith(prefix) || tag.equals(lang)) {
                    if (!country.isEmpty() && tag.contains(country)) {
                        return tag;
                    }
                    if (languageMatch == null) {
                        languageMatch = tag;
                    }
                }
            }
            return languageMatch;
        }
    }

    private static int rankOfLyrics(@Nullable Lyrics lyrics) {
        if (lyrics == null) {
            return 0;
        }
        int totalWords = 0;
        int linesWithWords = 0;
        for (LyricsLine line : lyrics.lines()) {
            if (line.hasWords()) {
                linesWithWords++;
                totalWords += line.words().size();
            }
        }
        if (totalWords > linesWithWords) {
            return 2;
        }
        return lyrics.synced() ? 1 : 0;
    }

    @Nullable
    private static String extractTtmlFromAttributes(@Nullable JSONObject attributes) {
        if (attributes == null) {
            return null;
        }
        String ttml = JsonUtils.findString(attributes, "ttmlLocalizations");
        if (ttml == null || ttml.isEmpty()) {
            ttml = JsonUtils.findString(attributes, "ttml");
        }
        return (ttml == null || ttml.isEmpty()) ? null : ttml;
    }

    /**
     * The first entry of a response's {@code data} array, which is the song or storefront a
     * single-object endpoint answers with. Null when the array is missing, empty or its first
     * element is not an object.
     */
    @Nullable
    private static JSONObject firstEntry(JSONObject response) {
        JSONArray data = response.optJSONArray("data");
        if (data == null || data.length() == 0) {
            return null;
        }
        return data.optJSONObject(0);
    }

    @Nullable
    private static String extractTtmlFromRelationship(@Nullable JSONObject relationship) {
        if (relationship != null) {
            JSONObject item = firstEntry(relationship);
            if (item != null) {
                return extractTtmlFromAttributes(item.optJSONObject("attributes"));
            }
        }
        return null;
    }

    private static HttpURLConnection openApi(String url, String userToken) throws IOException {
        HttpURLConnection connection = LyricsRequests.openConnection(url);
        String language;
        synchronized (TOKEN_LOCK) {
            language = cachedLanguage != null ? cachedLanguage : "en-US";
        }
        connection.setRequestProperty("User-Agent", BROWSER_USER_AGENT);
        connection.setRequestProperty("Authorization", "Bearer " + cachedDevToken);
        connection.setRequestProperty("media-user-token", userToken);
        connection.setRequestProperty("content-type", "application/json;charset=utf-8");
        connection.setRequestProperty("origin", "https://music.apple.com");
        connection.setRequestProperty("referer", "https://music.apple.com/");
        connection.setRequestProperty("accept", "application/json");
        connection.setRequestProperty("accept-encoding", "gzip, deflate");
        connection.setRequestProperty("accept-language", language + ",en;q=0.9");
        connection.setRequestProperty("Cookie", "media-user-token=" + userToken);
        return connection;
    }

    private static void sleepInterruptibly(long waitMs) throws InterruptedIOException {
        if (waitMs <= 0) {
            return;
        }
        try {
            Thread.sleep(waitMs);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted during Lyrically wait");
        }
    }

    /** The wait Lyrically asks for, capped so a hostile header cannot stall the lookup. */
    static long parseRetryAfterMs(HttpURLConnection connection) {
        final String value = connection.getHeaderField("Retry-After");
        if (value != null) {
            final String trimmed = value.trim();
            try {
                final long seconds = Long.parseLong(trimmed);
                if (seconds >= 0) {
                    if (seconds > LYRICALLY_MAX_RETRY_AFTER_MS / 1000) {
                        return LYRICALLY_MAX_RETRY_AFTER_MS;
                    }
                    return seconds * 1000;
                }
            } catch (NumberFormatException ex) {
                // Retry-After may be an HTTP date instead of seconds.
                try {
                    final Instant when = ZonedDateTime.parse(trimmed,
                            DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
                    final long waitMs = when.toEpochMilli() - System.currentTimeMillis();
                    return waitMs <= 0 ? 0 : Math.min(waitMs, LYRICALLY_MAX_RETRY_AFTER_MS);
                } catch (RuntimeException dateEx) {
                    Logger.printDebug(() -> "Lyrically sent an unreadable Retry-After: " + value);
                }
            }
        }
        return LYRICALLY_DEFAULT_RETRY_AFTER_MS;
    }

    private static boolean isRetryableLyricallyStatus(int code) {
        return code == 429 || code == 500 || code == 502 || code == 503 || code == 504;
    }

    private static long defaultRetryBackoffMs(int attempt) {
        final long shifted = LYRICALLY_DEFAULT_RETRY_AFTER_MS << Math.min(attempt, 3);
        return Math.min(shifted, LYRICALLY_MAX_RETRY_AFTER_MS);
    }

    /**
     * One logical Lyrically request for a track: a plain cached lookup (never a cache-busting
     * parameter), retried only for transient statuses or IO failures, honoring
     * {@code Retry-After} within a total budget, and throttled before every attempt. A null
     * result is a definitive miss (for example HTTP 404); a transient failure that exhausts its
     * retries fails with {@link IOException} instead, so it is not cached as not-found.
     */
    @Nullable
    private static Lyrics fetchLyrically(String trackId, String providerName,
                                         String sourceUrl) throws IOException {
        final String url = LYRICALLY_BASE + "/apple-music/lyrics?id="
                + LyricsRequests.encode(trackId);
        final long startedMs = System.currentTimeMillis();
        for (int attempt = 0; ; attempt++) {
            LyricsRequests.throttle(LYRICALLY_LAST_REQUEST_TIME, LYRICALLY_THROTTLE_MS);
            long waitBeforeRetryMs = -1;
            IOException failure = null;
            HttpURLConnection connection = null;
            try {
                connection = LyricsRequests.openConnection(url,
                        Map.of("Accept", "application/json"));
                final int code = connection.getResponseCode();
                if (code == 200) {
                    JSONObject root = LyricsRequests.parseGzipJsonObject(connection);
                    return lyricsFromLyricallyResponse(root, providerName, sourceUrl);
                }
                if (code == 400 || code == Requester.HTTP_STATUS_CODE_NOT_FOUND) {
                    Logger.printDebug(() -> "Lyrically returned HTTP " + code
                            + " for track " + trackId);
                    return null;
                }
                failure = new IOException("Lyrically HTTP " + code);
                if (isRetryableLyricallyStatus(code)) {
                    waitBeforeRetryMs = parseRetryAfterMs(connection);
                } else {
                    // Only 404/400 are definitive misses; anything else must fail the lookup,
                    // not return null (null would be cached as not-found and never retried).
                    LyricsRequests.logFailure("Lyrically", connection);
                    connection = null;
                }
            } catch (InterruptedIOException ex) {
                throw ex;
            } catch (Exception ex) {
                if (failure == null) {
                    failure = ex instanceof IOException
                            ? (IOException) ex
                            : new IOException("Could not fetch Lyrically lyrics", ex);
                    waitBeforeRetryMs = defaultRetryBackoffMs(attempt);
                }
                Logger.printDebug(() -> "Could not fetch Lyrically lyrics", ex);
            } finally {
                if (connection != null) {
                    connection.disconnect();
                }
            }
            if (waitBeforeRetryMs < 0 || attempt >= LYRICALLY_MAX_RETRIES
                    || System.currentTimeMillis() - startedMs + waitBeforeRetryMs
                    > LYRICALLY_RETRY_BUDGET_MS) {
                throw failure;
            }
            final long waitMs = waitBeforeRetryMs;
            Logger.printDebug(() -> "Retrying Lyrically request for track " + trackId
                    + " in " + waitMs + "ms");
            sleepInterruptibly(waitMs);
        }
    }

    /**
     * The Lyrically response in the richest synced format it carries: TTML first (it has word
     * timing, agents and translations), then enhanced or plain LRC through the LRC parser,
     * which keeps the {@code [by:]} attribution as a credit.
     */
    @Nullable
    private static Lyrics lyricsFromLyricallyResponse(JSONObject root, String providerName,
                                                      String sourceUrl) {
        final String ttml = root.optString("ttmlContent", "");
        if (!ttml.isEmpty()) {
            Lyrics parsed = TTMLParser.ttmlToLyrics(ttml, providerName, sourceUrl);
            if (parsed != null && !parsed.isEmpty()) {
                return parsed;
            }
        }

        String syncedText = root.optString("elrcMultiPerson", "");
        if (syncedText.isEmpty()) {
            syncedText = root.optString("elrc", "");
        }
        if (syncedText.isEmpty()) {
            syncedText = root.optString("lrc", "");
        }
        if (!syncedText.isEmpty()) {
            LRCParser.LrcParseResult parsed = LRCParser.parseSyncedWithCreditLines(syncedText);
            if (!parsed.lines.isEmpty()) {
                boolean synced = parsed.lines.stream()
                        .anyMatch(line -> line.startTimeMs() != LyricsLine.NO_TIME);
                return new Lyrics(parsed.lines, providerName, synced, null, null, null, null,
                        parsed.creditLines.isEmpty() ? null : parsed.creditLines,
                        syncedText, "lrc", sourceUrl, null, null);
            }
        }
        return null;
    }

    @Nullable
    private ResolvedContext resolveContext() {
        String userToken = Settings.APPLE_MUSIC_TOKEN.get();
        if (userToken.isEmpty()) {
            return null;
        }

        synchronized (TOKEN_LOCK) {
            if (cachedDevToken == null) {
                cachedDevToken = fetchDevToken();
                cachedStorefront = null;
                cachedLanguage = null;
                cachedSupportedLanguages = null;
            }
            if (cachedDevToken == null) {
                return null;
            }
            if (cachedStorefront == null) {
                resolveStorefront(userToken);
            }

            String storefront = cachedStorefront != null ? cachedStorefront : "us";
            String language = cachedLanguage != null ? cachedLanguage : "en-US";
            return new ResolvedContext(userToken, storefront, language);
        }
    }

    @Override
    public String name() {
        return "Apple";
    }

    @Override
    public boolean hasCandidates() {
        return true;
    }

    @Nullable
    @Override
    public FetchResult fetch(TrackInfo track) throws IOException {
        ResolvedContext ctx = resolveContext();
        if (ctx == null) {
            return fetchViaLyrically(track);
        }

        List<JSONObject> songs = searchAllSongs(track, ctx.userToken, ctx.storefront);
        if (songs.isEmpty()) {
            return null;
        }
        JSONObject song = songs.get(0);
        String songId = song.optString("id");
        if (songId.isEmpty()) {
            return null;
        }
        Lyrics lyrics = fetchLyrics(ctx.userToken, ctx.storefront, ctx.language, songId);
        if (lyrics == null) {
            return null;
        }
        return FetchResult.of(lyrics,
                titleFromSong(song),
                artistFromSong(song),
                durationFromSong(song),
                track);
    }

    @Override
    public List<Lyrics.ScoredLyrics> fetchCandidates(TrackInfo track) throws IOException {
        ResolvedContext ctx = resolveContext();
        if (ctx == null) {
            FetchResult single = fetchViaLyrically(track);
            List<Lyrics.ScoredLyrics> results = new ArrayList<>();
            if (single != null && single.lyrics() != null) {
                results.add(new Lyrics.ScoredLyrics(
                        LyricsRequests.scoreSingleResult(single.lyrics()), single.lyrics()));
            }
            return results;
        }

        List<JSONObject> songs = searchAllSongs(track, ctx.userToken, ctx.storefront);
        if (songs.isEmpty()) {
            return new ArrayList<>();
        }

        return Lyrics.sortScoredByScore(LyricsRequests.fetchCandidates(name(), songs, song -> {
            String songId = song.optString("id");
            Lyrics lyrics = songId.isEmpty()
                    ? null
                    : fetchLyrics(ctx.userToken, ctx.storefront, ctx.language, songId);
            if (lyrics == null) {
                return null;
            }
            final int score = LyricsRequests.scoreLyricsCandidate(
                    titleFromSong(song), artistFromSong(song),
                    durationFromSong(song), lyrics, track);
            return new Lyrics.ScoredLyrics(score, lyrics);
        }));
    }

    private List<JSONObject> searchAllSongs(TrackInfo track, String userToken, String storefront) {
        HttpURLConnection connection = null;
        try {
            String term = LyricsRequests.encode(track.title() + " " + track.artist());
            String url = API_BASE + storefront + "/search?term=" + term
                    + "&types=songs&limit=5";
            connection = openApi(url, userToken);
            final int code = connection.getResponseCode();
            if (code != 200) {
                return new ArrayList<>();
            }
            JSONObject root = LyricsRequests.parseGzipJsonObject(connection);
            JSONObject results = root.optJSONObject("results");
            if (results == null) {
                return new ArrayList<>();
            }
            JSONObject songs = results.optJSONObject("songs");
            if (songs == null) {
                return new ArrayList<>();
            }
            JSONArray items = songs.optJSONArray("data");
            if (items == null || items.length() == 0) {
                return new ArrayList<>();
            }

            final int length = items.length();
            List<JSONObject> scored = new ArrayList<>(length);
            for (int i = 0; i < length; i++) {
                JSONObject item = items.optJSONObject(i);
                if (item != null) {
                    scored.add(item);
                }
            }
            return LyricsRequests.rankCandidates(scored, item -> scoreCandidate(item, track));
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not search Apple Music candidates", ex);
            return new ArrayList<>();
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private void resolveStorefront(String userToken) {
        HttpURLConnection connection = null;
        try {
            connection = openApi("https://amp-api.music.apple.com/v1/me/storefront", userToken);
            final int code = connection.getResponseCode();
            if (code == 200) {
                JSONObject storefront = firstEntry(LyricsRequests.parseGzipJsonObject(connection));
                if (storefront != null) {
                    synchronized (TOKEN_LOCK) {
                        cachedStorefront = JsonUtils.findString(storefront, "id");
                        JSONObject attributes = storefront.optJSONObject("attributes");
                        if (attributes != null) {
                            String lang = JsonUtils.findString(attributes, "defaultLanguageTag");
                            if (lang != null) {
                                cachedLanguage = lang;
                            }
                        }
                    }
                }
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not resolve the Apple Music language", ex);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }

        synchronized (TOKEN_LOCK) {
            if (cachedStorefront == null) {
                Locale sysLocale = Requester.getAppLocale();
                String country = sysLocale.getCountry();
                if (!country.isEmpty()) {
                    cachedStorefront = country.toLowerCase(Locale.ROOT);
                } else {
                    cachedStorefront = "us";
                }
                if (cachedLanguage == null) {
                    String lang = sysLocale.getLanguage();
                    if (!lang.isEmpty()) {
                        cachedLanguage = lang;
                    }
                }
            }
        }

        fetchAllSupportedLanguages(userToken);
    }

    private void fetchAllSupportedLanguages(String userToken) {
        LinkedHashSet<String> merged = new LinkedHashSet<>();
        HttpURLConnection connection = null;
        try {
            connection = openApi("https://amp-api.music.apple.com/v1/storefronts", userToken);
            final int code = connection.getResponseCode();
            if (code == 200) {
                JSONObject root = LyricsRequests.parseGzipJsonObject(connection);
                JSONArray data = root.optJSONArray("data");
                for (JSONObject sf : JsonUtils.objects(data)) {
                    JSONObject attrs = sf.optJSONObject("attributes");
                    if (attrs == null) continue;
                    JSONArray tags = attrs.optJSONArray("supportedLanguageTags");
                    if (tags == null) continue;
                    for (int j = 0; j < tags.length(); j++) {
                        String tag = tags.optString(j, null);
                        if (tag != null && !tag.isEmpty()) {
                            merged.add(tag);
                        }
                    }
                }
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not read the Apple Music lyrics tags", ex);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
        if (!merged.isEmpty()) {
            synchronized (TOKEN_LOCK) {
                cachedSupportedLanguages = merged.toArray(new String[0]);
            }
        }
    }

    @Nullable
    private Lyrics fetchLyrics(String userToken, String storefront, String language, String songId) {
        String sourceUrl = "https://music.apple.com/song/" + songId;

        String languageParam = lyricsLanguageParam();
        if (languageParam == null) {
            languageParam = language;
        }

        Lyrics syllableResult = fetchLyricsFromEndpoint(userToken, storefront, languageParam,
                songId, sourceUrl, "syllable-lyrics");
        final int syllableRank = rankOfLyrics(syllableResult);

        Lyrics dedicatedResult = fetchLyricsFromEndpoint(userToken, storefront, languageParam,
                songId, sourceUrl, "lyrics");
        final int dedicatedRank = rankOfLyrics(dedicatedResult);

        Lyrics includeResult = fetchLyricsInclude(userToken, storefront, languageParam, songId, sourceUrl);
        final int includeRank = rankOfLyrics(includeResult);

        return syllableRank >= dedicatedRank && syllableRank >= includeRank
                ? syllableResult
                : dedicatedRank >= includeRank ? dedicatedResult : includeResult;
    }

    @Nullable
    private Lyrics fetchLyricsFromEndpoint(String userToken, String storefront, String languageParam,
                                           String songId, String sourceUrl, String endpoint) {
        HttpURLConnection connection = null;
        try {
            String url = API_BASE + storefront + "/songs/" + songId + "/" + endpoint
                    + "?l=" + LyricsRequests.encode(languageParam) + "&extend=ttmlLocalizations";
            connection = openApi(url, userToken);
            final int code = connection.getResponseCode();
            if (code != 200) {
                return null;
            }
            JSONObject song = firstEntry(LyricsRequests.parseGzipJsonObject(connection));
            if (song == null) {
                return null;
            }
            String ttml = extractTtmlFromAttributes(song.optJSONObject("attributes"));
            if (ttml == null) {
                return null;
            }
            return TTMLParser.ttmlToLyrics(ttml, name(), sourceUrl);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not fetch Apple Music lyrics from: " + endpoint, ex);
            return null;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    @Nullable
    private Lyrics fetchLyricsInclude(String userToken, String storefront, String languageParam,
                                      String songId, String sourceUrl) {
        HttpURLConnection connection = null;
        try {
            String url = API_BASE + storefront + "/songs/" + songId
                    + "?include[songs]=albums,lyrics,syllable-lyrics&l=" + LyricsRequests.encode(languageParam);
            connection = openApi(url, userToken);
            final int code = connection.getResponseCode();
            if (code != 200) {
                return null;
            }
            JSONObject song = firstEntry(LyricsRequests.parseGzipJsonObject(connection));
            if (song == null) {
                return null;
            }
            JSONObject relationships = song.optJSONObject("relationships");
            if (relationships == null) {
                return null;
            }
            String ttml = extractTtmlFromRelationship(relationships.optJSONObject("syllable-lyrics"));
            if (ttml == null) {
                ttml = extractTtmlFromRelationship(relationships.optJSONObject("lyrics"));
            }
            if (ttml == null) {
                return null;
            }
            return TTMLParser.ttmlToLyrics(ttml, name(), sourceUrl);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not fetch Apple Music included lyrics", ex);
            return null;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /**
     * The no-token Apple fallback: find the Apple track on iTunes, then ask Lyrically for its
     * lyrics. A transient Lyrically failure propagates as {@link IOException} (after its bounded
     * retries) rather than being reported as a miss.
     */
    @Nullable
    private FetchResult fetchViaLyrically(TrackInfo track) throws IOException {
        if (!track.hasTitleAndArtist()) {
            return null;
        }
        final List<JSONObject> songs;
        try {
            songs = ITunesSearch.search(track);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not fetch lyrics via Lyrically", ex);
            return null;
        }
        if (songs.isEmpty()) {
            return null;
        }
        JSONObject item = songs.get(0);
        final long trackIdValue = item.optLong("trackId", 0);
        if (trackIdValue == 0) {
            return null;
        }
        String trackId = String.valueOf(trackIdValue);
        String sourceUrl = "https://music.apple.com/song/" + trackId;
        // Keep the "(via Lyrically)" qualifier on the shown name so fallback lyrics are not
        // mistaken for the direct Apple path; the cache strips it back to this provider.
        Lyrics lyrics = fetchLyrically(trackId, name() + " (via Lyrically)", sourceUrl);
        if (lyrics == null) {
            return null;
        }
        return FetchResult.of(lyrics,
                item.optString("trackName", ""),
                item.optString("artistName", ""),
                item.optLong("trackTimeMillis", 0) / 1000, track);
    }

    private record ResolvedContext(String userToken, String storefront, String language) {
    }
}
