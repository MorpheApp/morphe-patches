/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2269
 * https://github.com/MorpheApp/morphe-patches/pull/2625
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.requests;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.ToIntFunction;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsFilterDefaults;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.model.Word;
import app.morphe.extension.music.patches.lyrics.utils.CharactersConverter;
import app.morphe.extension.music.patches.lyrics.utils.HtmlEntities;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.metadata.MetadataRules;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.requests.UrlEncoding;
import app.morphe.extension.shared.utils.JsonUtils;

/**
 * Shared HTTP helpers for the lyrics providers.
 */
public final class LyricsRequests {

    public static final String SIMPLIFIED_CHINESE = "zh-Hans";
    /**
     * For the endpoints that turn away an unrecognized client. Providers that answer only
     * to a mobile agent keep one of their own.
     */
    public static final String CHROME_DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/127.0.0.0 Safari/537.36";
    /** Open to anyone, in need of no token. */
    public static final int SOFT_MIN = 2;
    public static final int VIDEO_ID_TRUST = 10;
    public static final int NEUTRAL = 6;
    static final int MAX_CANDIDATES = 5;
    private static final int CONNECT_TIMEOUT_MILLISECONDS = 5 * 1000;
    private static final int READ_TIMEOUT_MILLISECONDS = 5 * 1000;
    private static final int LONG_CONNECT_TIMEOUT_MILLISECONDS = 10 * 1000;
    private static final int LONG_READ_TIMEOUT_MILLISECONDS = 15 * 1000;
    /** A lookup is over a few seconds later, so a request is not sent again after a longer wait. */
    private static final long MAX_RETRY_WAIT_MS = 3 * 1000;
    private static volatile boolean customMatchMode;
    private static volatile String decorationRegexSource;
    private static volatile Pattern decorationPattern;

    private LyricsRequests() {
    }

    public static boolean isCustomMatchMode() {
        return customMatchMode;
    }

    public static void setCustomMatchMode(boolean on) {
        customMatchMode = on;
    }

    static String userAgent() {
        return "Morphe/" + Utils.getAppVersionName()
                + " (" + Utils.getPatchesReleaseVersion() + ")"
                + " https://github.com/MorpheApp/morphe-patches";
    }

    public static String deviceLanguage() {
        Locale locale = Requester.getAppLocale();
        String lang = locale.getLanguage().toLowerCase(Locale.ROOT);
        switch (lang) {
            case "iw":
                return "he";
            case "in":
                return "id";
            case "ji":
                return "yi";
            case "fil":
                return "tl";
            case "kmr":
                return "ku";
            default:
                break;
        }
        if ("zh".equals(lang)) {
            String script = locale.getScript();
            if ("Hant".equalsIgnoreCase(script)) {
                return "zh-TW";
            }
            if ("Hans".equalsIgnoreCase(script)) {
                return "zh-CN";
            }
            String country = locale.getCountry().toUpperCase(Locale.ROOT);
            if ("TW".equals(country) || "HK".equals(country) || "MO".equals(country)) {
                return "zh-TW";
            }
            return "zh-CN";
        }
        if ("pt".equals(lang)) {
            String country = locale.getCountry().toUpperCase(Locale.ROOT);
            if ("PT".equals(country)) {
                return "pt-PT";
            }
            return "pt-BR";
        }
        return lang;
    }

    public static String translationLanguage() {
        String language = Settings.LYRICS_TRANSLATION_LANGUAGE.get();
        return "DEFAULT".equalsIgnoreCase(language)
                ? deviceLanguage()
                : language.toLowerCase(Locale.ROOT);
    }

    /** "Automatic" resolves to the device language, the way {@link #translationLanguage()} does. */
    public static String romanizationLanguage() {
        String language = Settings.LYRICS_ROMANIZE_LANGUAGE.get();
        return "DEFAULT".equalsIgnoreCase(language)
                ? deviceLanguage()
                : language.toLowerCase(Locale.ROOT);
    }

    /** The resolved ruby language for reading/ruby prompts. */
    public static String rubyLanguage() {
        String language = Settings.LYRICS_RUBY_LANGUAGE.get();
        return "DEFAULT".equalsIgnoreCase(language)
                ? deviceLanguage()
                : language.toLowerCase(Locale.ROOT);
    }

    /** Whether the user turned the romanization off, which leaves only the ruby. */
    public static boolean isRomanizationOff() {
        return "NONE".equalsIgnoreCase(Settings.LYRICS_ROMANIZE_LANGUAGE.get());
    }

    /** Whether romanization is left on "Automatic", which reads the lyrics instead. */
    public static boolean isDefaultRomanizationLanguage() {
        return "DEFAULT".equalsIgnoreCase(Settings.LYRICS_ROMANIZE_LANGUAGE.get());
    }

    /** The leading subtag of a BCP-47 tag, which is what two spellings of one language share. */
    public static String primarySubtag(@Nullable String language) {
        if (language == null) {
            return "";
        }
        int idx = language.indexOf('-');
        String subtag = (idx >= 0 ? language.substring(0, idx) : language).toLowerCase(Locale.ROOT);
        return switch (subtag) {
            case "iw" -> "he";
            case "in" -> "id";
            case "ji" -> "yi";
            case "fil" -> "tl";
            case "kmr" -> "ku";
            default -> subtag;
        };
    }

    public static String resolvedScript(@Nullable String language) {
        String declared = declaredScript(language);
        if (!declared.isEmpty()) {
            return declared;
        }
        if (!"zh".equals(primarySubtag(language))) {
            return "";
        }
        String region = chineseScriptOfRegion(regionSubtag(language));
        if (!region.isEmpty()) {
            return region;
        }
        Locale device = Requester.getAppLocale();
        String script = device.getScript();
        if (!script.isEmpty()) {
            return script;
        }
        String country = chineseScriptOfRegion(device.getCountry());
        // Chinese with no region settles is read as the mainland writes it.
        return country.isEmpty() ? "Hans" : country;
    }

    /** Whether the user reads Chinese as the mainland writes it. */
    public static boolean isSimplifiedChinese() {
        return "Hans".equals(resolvedScript(translationLanguage()));
    }

    static String declaredScript(@Nullable String language) {
        if (language == null) {
            return "";
        }
        for (String part : language.split("[-_]")) {
            // Tags arrive spelled both ways round, so the shape counts, not the casing.
            if (part.length() == 4 && isScriptSpelling(part)) {
                return Character.toUpperCase(part.charAt(0))
                        + part.substring(1).toLowerCase(Locale.ROOT);
            }
        }
        return "";
    }

    static boolean isScriptSpelling(String part) {
        for (int i = 0; i < part.length(); i++) {
            if (!Character.isLetter(part.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    static String regionSubtag(@Nullable String language) {
        if (language == null) {
            return "";
        }
        // The leading subtag is the language, so it is skipped.
        String[] parts = language.split("[-_]");
        for (int i = 1; i < parts.length; i++) {
            String part = parts[i];
            if (part.length() == 2 && Character.isLetter(part.charAt(0))
                    && Character.isLetter(part.charAt(1))) {
                return part.toUpperCase(Locale.ROOT);
            }
        }
        return "";
    }

    static String chineseScriptOfRegion(@Nullable String region) {
        if (region == null) {
            return "";
        }
        if ("TW".equals(region) || "HK".equals(region) || "MO".equals(region)) {
            return "Hant";
        }
        if ("CN".equals(region) || "SG".equals(region) || "MY".equals(region)) {
            return "Hans";
        }
        return "";
    }

    public static long fractionToMs(String fraction) {
        if (fraction == null || fraction.isEmpty()) {
            throw new NumberFormatException("Empty LRC fraction");
        }
        if (fraction.length() == 1) {
            return Long.parseLong(fraction) * 100L;
        }
        if (fraction.length() == 2) {
            return Long.parseLong(fraction) * 10L;
        }
        return Long.parseLong(fraction.substring(0, 3));
    }

    public static List<LyricsLine> applyOffset(List<LyricsLine> lines, long offsetMs) {
        if (lines == null) {
            return null;
        }
        if (lines.isEmpty()) {
            return List.of();
        }
        // Always return a new list so the caller never shares a mutable reference with the input.
        if (offsetMs == 0L) {
            List<LyricsLine> copy = new ArrayList<>(lines.size());
            copy.addAll(lines);
            return copy;
        }
        List<LyricsLine> adjusted = new ArrayList<>(lines.size());
        for (LyricsLine line : lines) {
            long newStart = line.startTimeMs() + offsetMs;
            long newEnd = line.endTimeMs() != LyricsLine.NO_TIME
                    ? line.endTimeMs() + offsetMs : LyricsLine.NO_TIME;
            List<Word> adjustedWords = new ArrayList<>(line.words().size());
            for (Word word : line.words()) {
                adjustedWords.add(new Word(
                        word.startMs() + offsetMs,
                        word.endMs() + offsetMs,
                        word.text(),
                        word.romaji(),
                        word.endsWithSpace(),
                        word.ruby()));
            }
            adjusted.add(new LyricsLine(newStart, newEnd, line.text(), adjustedWords,
                    line.agentId(), line.isDuet(), line.isBG(), line.songPart()));
        }
        return adjusted;
    }

    /**
     * Opens a GET connection.
     */
    static HttpURLConnection openConnection(String url) throws IOException {
        return openConnection(url, "GET", CONNECT_TIMEOUT_MILLISECONDS, READ_TIMEOUT_MILLISECONDS, null);
    }

    /**
     * Opens a GET connection with extra headers, and with more time for the answer.
     */
    static HttpURLConnection openConnection(String url, Map<String, String> headers) throws IOException {
        return openConnection(url, "GET", LONG_CONNECT_TIMEOUT_MILLISECONDS, LONG_READ_TIMEOUT_MILLISECONDS, headers);
    }

    /**
     * LRCLIB asks clients to identify themselves in the User-Agent header, and rate limits requests that do not.
     */
    private static HttpURLConnection openConnection(String url, String method, int connectTimeout, int readTimeout,
                                                    @Nullable Map<String, String> headers) throws IOException {
        // A canceled lookup may still be finishing one blocking request.
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedIOException("Lyrics lookup cancelled");
        }
        HttpURLConnection connection = Requester.openConnection(url);
        connection.setRequestMethod(method);
        connection.setConnectTimeout(connectTimeout);
        connection.setReadTimeout(readTimeout);
        connection.setRequestProperty("User-Agent", userAgent());
        if (headers != null) {
            headers.forEach(connection::setRequestProperty);
        }
        return connection;
    }

    /**
     * Opens a POST connection with a JSON body. The caller reads the response with
     * one of the {@link app.morphe.extension.shared.requests.Requester} parse helpers.
     */
    static HttpURLConnection postJson(String url, String json) throws IOException {
        return postConnection(url, json, "application/json; charset=utf-8", null);
    }

    static HttpURLConnection postJson(String url, String json, Map<String, String> headers) throws IOException {
        return postConnection(url, json, "application/json; charset=utf-8", headers);
    }

    /**
     * Opens a POST connection with an {@code application/x-www-form-urlencoded} body.
     */
    static HttpURLConnection postForm(String url, String form) throws IOException {
        return postConnection(url, form, "application/x-www-form-urlencoded; charset=utf-8", null);
    }

    /**
     * Like {@link #postForm(String, String)} but with extra request headers, applied
     * before the body is written so they are sent.
     */
    static HttpURLConnection postForm(String url, String form, Map<String, String> headers) throws IOException {
        return postConnection(url, form, "application/x-www-form-urlencoded; charset=utf-8", headers);
    }

    private static HttpURLConnection postConnection(String url, String body, String contentType,
                                                    @Nullable Map<String, String> headers) throws IOException {
        HttpURLConnection connection = openConnection(
                url, "POST", CONNECT_TIMEOUT_MILLISECONDS, READ_TIMEOUT_MILLISECONDS, headers);
        connection.setRequestProperty("Content-Type", contentType);
        connection.setDoOutput(true);
        Requester.writeBody(connection, body.getBytes(StandardCharsets.UTF_8));
        return connection;
    }

    /**
     * Checks the response to a request for a song or its lyrics. The connection is closed if the
     * request was not successful.
     *
     * @return If the provider has nothing for the request, which it answers with a 404.
     * @throws IOException For any other error, such as a rate limit. Returning no result instead
     *                     would save the track as one that has no lyrics.
     */
    static boolean hasFailed(String provider, HttpURLConnection connection) throws IOException {
        if (connection.getResponseCode() == Requester.HTTP_STATUS_CODE_NOT_FOUND) {
            connection.disconnect();
            return true;
        }
        requireSuccess(provider, connection);
        return false;
    }

    /**
     * Checks the response to a request that is not for a song, such as one for a token, where a 404
     * is an error like any other.
     */
    static void requireSuccess(String provider, HttpURLConnection connection) throws IOException {
        final int code = connection.getResponseCode();
        if (code != Requester.HTTP_STATUS_CODE_SUCCESS) {
            connection.disconnect();
            throw new IOException(provider + " HTTP " + code);
        }
    }

    static void logFailure(String provider, HttpURLConnection connection) {
        try {
            final int code = connection.getResponseCode();
            String message = connection.getResponseMessage();
            Logger.printDebug(() -> provider + " request failed: " + code + " " + message);
        } catch (IOException ex) {
            Logger.printDebug(() -> provider + " request failed", ex);
        } finally {
            connection.disconnect();
        }
    }

    static String encode(String value) {
        return UrlEncoding.encode(value);
    }

    static String parseGzipString(HttpURLConnection connection) throws IOException {
        InputStream raw = connection.getInputStream();
        InputStream stream = "gzip".equalsIgnoreCase(connection.getContentEncoding())
                ? new GZIPInputStream(raw) : raw;
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append('\n');
            }
            return sb.toString();
        }
    }

    static JSONObject parseGzipJsonObject(HttpURLConnection connection)
            throws org.json.JSONException, IOException {
        return new JSONObject(parseGzipString(connection));
    }

    static List<LyricsLine> parsePlainTextLines(String text) {
        List<LyricsLine> lines = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return lines;
        }
        for (String line : text.split("\\r?\\n")) {
            String trimmed = HtmlEntities.decode(line.trim());
            if (!trimmed.isEmpty()) {
                lines.add(new LyricsLine(LyricsLine.NO_TIME, trimmed));
            }
        }
        return lines;
    }

    interface ConnectionOpener {
        HttpURLConnection open() throws IOException;
    }

    /**
     * Sends a request, and sends it once more if the server is busy or the connection breaks.
     *
     * @return The connection of the last request. The server can still be busy.
     */
    static HttpURLConnection openWithRetry(String provider, ConnectionOpener opener)
            throws IOException, InterruptedException {
        long waitMs = MAX_RETRY_WAIT_MS;
        HttpURLConnection connection = opener.open();
        try {
            final int code = connection.getResponseCode();
            if (code != Requester.HTTP_STATUS_CODE_TOO_MANY_REQUESTS && code < 500) {
                return connection;
            }
            waitMs = retryAfterMs(connection);
            if (waitMs > MAX_RETRY_WAIT_MS) {
                return connection;
            }
            logFailure(provider, connection);
        } catch (InterruptedIOException ex) {
            // Canceled, or a timeout that left no time to ask again.
            connection.disconnect();
            throw ex;
        } catch (IOException ex) {
            Logger.printDebug(() -> provider + " request failed", ex);
            connection.disconnect();
        }

        Thread.sleep(waitMs);
        return opener.open();
    }

    /**
     * @return How long a busy server asks to wait, or the default if it does not say.
     */
    static long retryAfterMs(HttpURLConnection connection) {
        String header = connection.getHeaderField("Retry-After");
        if (header != null) {
            try {
                double seconds = Double.parseDouble(header.trim());
                if (Double.isFinite(seconds)) {
                    if (seconds <= 0) return 0L;
                    return seconds > Long.MAX_VALUE / 1000.0
                            ? Long.MAX_VALUE : (long) (seconds * 1000);
                }
            } catch (NumberFormatException ignored) {
                // The header can also be a date.
            }
        }
        final long date = connection.getHeaderFieldDate("Retry-After", 0);
        return date == 0 ? MAX_RETRY_WAIT_MS : Math.max(0, date - System.currentTimeMillis());
    }

    static void throttle(AtomicLong lastRequestTime, long minIntervalMs) {
        final long now = System.currentTimeMillis();
        final long elapsed = now - lastRequestTime.get();
        if (elapsed < minIntervalMs) {
            try {
                Thread.sleep(minIntervalMs - elapsed);
            } catch (InterruptedException ex) {
                Logger.printDebug(() -> "Interrupted during throttle sleep", ex);
                // Sleeping cleared the flag, so it is restored to keep the cancellation
                // visible to the lookup that is being abandoned.
                Thread.currentThread().interrupt();
            }
        }
        lastRequestTime.set(System.currentTimeMillis());
    }

    public static PreparedTrack prepare(TrackInfo track) {
        return new PreparedTrack(track);
    }

    /**
     * Normalizes a string for matching: NFKC, lowercase, canonical Chinese spelling, decoration strip,
     * fullwidth punctuation fold and whitespace collapse. Semantic decorations
     * (years, part numbers, live/acoustic/feat, ...) are kept so that distinct
     * versions do not collapse into a false EQUAL.
     */
    public static String normalizeForMatch(@Nullable String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        if (s.isEmpty()) {
            return "";
        }
        s = Normalizer.normalize(s, Normalizer.Form.NFKC);
        s = s.toLowerCase(Locale.ROOT);
        // Providers spell metadata Traditional or Simplified, so both are compared. ICU does
        // not map 妳 to 你, so that observed title variant is folded explicitly.
        s = CharactersConverter.toSimplified(s).replace('妳', '你');
        s = stripDecorations(s);
        s = foldPunctuation(s);
        return MetadataRules.collapseWhitespace(s);
    }

    static String stripDecorations(String s) {
        String regex = LyricsFilterDefaults.LYRICS_CUSTOM_REGEX.get();
        if (regex.trim().isEmpty()) {
            return s;
        }
        Pattern pattern = decorationPattern;
        if (pattern == null || !regex.equals(decorationRegexSource)) {
            try {
                pattern = Pattern.compile(regex);
            } catch (Exception ex) {
                Logger.printDebug(() -> "Invalid lyrics decoration regex", ex);
                return s;
            }
            decorationPattern = pattern;
            decorationRegexSource = regex;
        }
        return pattern.matcher(s).replaceAll("");
    }

    static String foldPunctuation(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0xFF01 && c <= 0xFF5E) {
                c = (char) (c - 0xFEE0);
            }
            if (c == '·' || c == '•' || c == '・') {
                continue;
            }
            sb.append(c);
        }
        return sb.toString();
    }

    public static boolean containsEither(String a, String b) {
        if (a.isEmpty() || b.isEmpty()) {
            return false;
        }
        if (a.contains(b) || b.contains(a)) {
            String shorter = a.length() <= b.length() ? a : b;
            String longer = a.length() <= b.length() ? b : a;
            if (shorter.length() < 4 && !isCjk(shorter.charAt(0))) {
                return longer.length() <= shorter.length() + 6;
            }
            if (shorter.length() < 2 && isCjk(shorter.charAt(0))) {
                return longer.length() <= shorter.length() + 4;
            }
            return true;
        }
        return false;
    }

    static boolean splitArtistHits(String candidateArtist, String queryArtist) {
        String[] parts = candidateArtist.split("\\s*(?:和|&|feat\\.?|ft\\.?|,|/|×)\\s*");
        for (String part : parts) {
            String p = part.trim();
            if (p.isEmpty()) {
                continue;
            }
            if (p.equals(queryArtist)) {
                return true;
            }
            if (p.length() >= 2 || queryArtist.length() < 4) {
                if (containsEither(p, queryArtist)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static boolean isCjk(char c) {
        return Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN;
    }

    static double jaccard(String a, String b) {
        Set<String> ta = tokens(a);
        Set<String> tb = tokens(b);
        if (ta.isEmpty() || tb.isEmpty()) {
            return 0;
        }
        int inter = 0;
        for (String t : ta) {
            if (tb.contains(t)) {
                inter++;
            }
        }
        final int union = ta.size() + tb.size() - inter;
        return union == 0 ? 0 : (double) inter / union;
    }

    static java.util.Set<String> tokens(String s) {
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < s.length(); ) {
            final int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isLetterOrDigit(cp)) {
                cur.appendCodePoint(cp);
            } else {
                if (Utils.isNotEmpty(cur)) {
                    out.add(cur.toString());
                    cur.setLength(0);
                }
            }
        }
        if (Utils.isNotEmpty(cur)) {
            out.add(cur.toString());
        }
        return out;
    }

    /** Whether a metadata verdict has no counter-evidence against the track. */
    static boolean isMetadataConsistent(MatchVerdict v) {
        if (v.artist() == Evidence.MISMATCH) {
            return false;
        }
        if (v.title() == Evidence.NONE || v.title() == Evidence.MISMATCH) {
            return false;
        }
        return v.duration() != Evidence.MISMATCH || v.artist() == Evidence.MATCH;
    }

    /**
     * High-match gate for first display / fallback eligibility.
     * Channel A: aggregate score >= 7; Channel B: exact title with no counter-evidence.
     * Artist mismatch is a hard veto.
     */
    public static boolean isHighMatch(MatchVerdict v) {
        if (customMatchMode) {
            return true;
        }
        if (v.title() == Evidence.NONE || v.title() == Evidence.MISSING) {
            return false;
        }
        if (v.artist() == Evidence.MISMATCH) {
            return false;
        }
        if (v.score() >= 7) {
            return v.duration() != Evidence.MISMATCH || v.artist() == Evidence.MATCH;
        }
        return v.title() == Evidence.EQUAL
                && v.duration() != Evidence.MISMATCH
                && v.album() != Evidence.MISMATCH;
    }

    public static MatchVerdict evaluate(String title, String artist, long durationSec,
                                        TrackInfo track) {
        return prepare(track).evaluate(title, artist, durationSec, null);
    }

    /**
     * @return The candidates that match well enough with the best first, see {@link #passingOrFirst}.
     */
    public static <T> List<T> rankCandidates(Collection<T> candidates, ToIntFunction<T> score) {
        List<T> sorted = new ArrayList<>(candidates);
        sorted.sort(Comparator.comparingInt(score).reversed());
        return passingOrFirst(sorted, score);
    }

    /**
     * @param sorted Candidates with the best first.
     * @return The candidates that match well enough, or only the best one if none does.
     */
    public static <T> List<T> passingOrFirst(List<T> sorted, ToIntFunction<T> score) {
        List<T> passed = new ArrayList<>();
        for (T candidate : sorted) {
            if (score.applyAsInt(candidate) >= SOFT_MIN) {
                passed.add(candidate);
            }
        }
        return passed.isEmpty() && !sorted.isEmpty() ? List.of(sorted.get(0)) : passed;
    }

    public static int scoreTrackCandidate(String title, String artist, long durationSec,
                                          TrackInfo track) {
        return scoreTrackCandidate(title, artist, durationSec, null, track);
    }

    public static int scoreTrackCandidate(String title, String artist, long durationSec,
                                          @Nullable String album, TrackInfo track) {
        // Evaluated before adapters swap the candidate metadata for the query metadata
        // through FetchResult.of(lyrics, track), so a counter-matching title is still rejected.
        MatchVerdict verdict = prepare(track).evaluate(title, artist, durationSec, album);
        if (customMatchMode) {
            return rankScore(verdict);
        }
        return isHighMatch(verdict) ? verdict.score() : -1;
    }

    static int rankScore(MatchVerdict v) {
        if (v.artist() == Evidence.MISMATCH) {
            return 2;
        }
        return Math.max(v.score(), 5);
    }

    /** The first {@link #MAX_CANDIDATES} of the candidates, the best first. */
    static <T> List<T> firstCandidates(List<T> candidates) {
        return candidates.size() > MAX_CANDIDATES
                ? new ArrayList<>(candidates.subList(0, MAX_CANDIDATES))
                : candidates;
    }

    interface CandidateFetcher<T, R> {
        /** The result for the candidate, or null to skip it. */
        @Nullable
        R fetch(T candidate) throws Exception;
    }

    /**
     * Fetches one candidate after another, until {@link #MAX_CANDIDATES} of them have a result.
     * A candidate that fails is skipped.
     */
    static <T, R> List<R> fetchCandidates(String providerName, List<T> candidates,
                                          CandidateFetcher<T, R> fetcher) {
        return fetchCandidates(providerName, candidates, fetcher, MAX_CANDIDATES, new ArrayList<>());
    }

    /**
     * Same as {@link #fetchCandidates}, but for a lookup where no result means that the provider has
     * no lyrics.
     *
     * @throws Exception If no candidate has a result and at least one of them failed.
     */
    static <T, R> List<R> fetchCandidatesOrThrow(String providerName, List<T> candidates,
                                                 CandidateFetcher<T, R> fetcher) throws Exception {
        return fetchCandidatesOrThrow(providerName, candidates, fetcher, MAX_CANDIDATES);
    }

    private static <T, R> List<R> fetchCandidatesOrThrow(String providerName, List<T> candidates,
                                                         CandidateFetcher<T, R> fetcher,
                                                         int maxResults) throws Exception {
        List<Exception> failures = new ArrayList<>();
        List<R> results = fetchCandidates(providerName, candidates, fetcher, maxResults, failures);
        if (results.isEmpty() && !failures.isEmpty()) {
            throw failures.get(0);
        }
        return results;
    }

    /**
     * Asks different sources, such as two searches with other terms, until one has a result.
     *
     * @return The first result, or null if no source has one.
     * @throws Exception If no source has a result and at least one of them failed.
     */
    @Nullable
    static <T, R> R firstResult(String providerName, List<T> sources,
                                CandidateFetcher<T, R> fetcher) throws Exception {
        List<R> results = fetchCandidatesOrThrow(providerName, sources, fetcher, 1);
        return results.isEmpty() ? null : results.get(0);
    }

    /**
     * Asks mirrors, which all know the same songs, until one has a result. If any of them has
     * nothing then that is the answer, even if others are down.
     *
     * @return The first result, or null if no mirror has one.
     * @throws Exception If all mirrors failed.
     */
    @Nullable
    static <T, R> R firstMirrorResult(String providerName, List<T> mirrors,
                                      CandidateFetcher<T, R> fetcher) throws Exception {
        List<Exception> failures = new ArrayList<>();
        List<R> results = fetchCandidates(providerName, mirrors, fetcher, 1, failures);
        if (!results.isEmpty()) {
            return results.get(0);
        }
        if (!failures.isEmpty() && failures.size() == mirrors.size()) {
            throw failures.get(0);
        }
        return null;
    }

    /**
     * @param failures Receives the exception of each candidate that failed.
     */
    private static <T, R> List<R> fetchCandidates(String providerName, List<T> candidates,
                                                  CandidateFetcher<T, R> fetcher, int maxResults,
                                                  List<Exception> failures) {
        List<R> results = new ArrayList<>();
        for (T candidate : candidates) {
            // A lookup is cancelled by interrupting its thread.
            if (results.size() >= maxResults || Thread.currentThread().isInterrupted()) {
                break;
            }
            try {
                R result = fetcher.fetch(candidate);
                if (result != null) {
                    results.add(result);
                }
            } catch (Exception ex) {
                Logger.printDebug(() -> "Could not fetch " + providerName + " lyrics for a candidate", ex);
                failures.add(ex);
            }
        }
        return results;
    }

    /** A title and artist search hit, with its metadata match score. */
    interface ScoredSearchHit {
        String title();

        String artist();

        int score();

        long durationSec();
    }

    /**
     * @return The lyrics of the first search hit that has any, or null if none has.
     * @throws Exception If no search hit has lyrics and at least one of them failed.
     */
    @Nullable
    static <T extends ScoredSearchHit> LyricsProvider.FetchResult firstSearchHitLyrics(
            String providerName, List<T> hits, CandidateFetcher<T, Lyrics> fetcher,
            TrackInfo track) throws Exception {
        return firstResult(providerName, hits, hit -> {
            Lyrics lyrics = fetcher.fetch(hit);
            return lyrics == null || lyrics.isEmpty() ? null
                    : LyricsProvider.FetchResult.of(lyrics, hit.title(), hit.artist(),
                    hit.durationSec(), track);
        });
    }

    /**
     * @return The lyrics of the search hits, scored against the track, the best first.
     */
    static <T extends ScoredSearchHit> List<Lyrics.ScoredLyrics> scoreSearchHitLyrics(
            String providerName, List<T> hits, CandidateFetcher<T, Lyrics> fetcher, TrackInfo track) {
        return Lyrics.sortScoredByScore(fetchCandidates(providerName, hits, hit -> {
            Lyrics lyrics = fetcher.fetch(hit);
            if (lyrics == null || lyrics.isEmpty()) {
                return null;
            }
            int score = scoreLyricsCandidate(
                    hit.title(), hit.artist(), hit.durationSec(), lyrics, track);
            if (score < 0) {
                // A search hit kept only as a fallback has no passing metadata score.
                score = hit.score() + syncRank(lyrics);
            }
            return new Lyrics.ScoredLyrics(score, lyrics);
        }));
    }

    interface SearchHitFactory<T> {
        T create(JSONObject entry, String videoId, String title, String artist, long durationSec, int score);
    }

    /**
     * Ranks the entries of a search response by the shared match score, and then by the duration
     * closest to the track. Entries without a video id are left out.
     *
     * @return The best of the entries that passed the match score, or only the closest one if none did.
     */
    static <T extends ScoredSearchHit> List<T> rankSearchHits(
            List<JSONObject> entries, String titleKey, String artistKey, String durationKey,
            TrackInfo track, SearchHitFactory<T> factory) {
        List<T> gated = new ArrayList<>();
        T fallback = null;
        int fallbackScore = Integer.MIN_VALUE;
        for (JSONObject entry : entries) {
            String videoId = JsonUtils.findString(entry, "videoId");
            if (videoId == null) {
                continue;
            }
            String title = Objects.requireNonNullElse(JsonUtils.findString(entry, titleKey), "");
            String artist = Objects.requireNonNullElse(JsonUtils.findString(entry, artistKey), "");
            final long durationSec = entry.optLong(durationKey, 0);
            final int score = scoreTrackCandidate(title, artist, durationSec, track);
            if (score >= 0) {
                gated.add(factory.create(entry, videoId, title, artist, durationSec, score));
                continue;
            }
            final int raw = evaluate(title, artist, durationSec, track).score();
            if (raw > fallbackScore) {
                fallbackScore = raw;
                fallback = factory.create(entry, videoId, title, artist, durationSec, score);
            }
        }
        if (gated.isEmpty()) {
            return fallback == null ? Collections.emptyList() : List.of(fallback);
        }

        final long trackDuration = track.durationSeconds();
        gated.sort((a, b) -> {
            if (a.score() != b.score()) {
                return b.score() - a.score();
            }
            if (trackDuration <= 0) {
                return 0;
            }
            return Long.compare(Math.abs(a.durationSec() - trackDuration),
                    Math.abs(b.durationSec() - trackDuration));
        });
        return firstCandidates(gated);
    }

    /** A lyric a provider has for the video id, with the votes its users gave it. */
    private record VotedLyrics(int votes, Lyrics lyrics) {
    }

    /**
     * Candidates found by video id, which match the track equally, so they are scored like any
     * video id match. The best synced and then the most voted of them are kept.
     *
     * @param votesKey Name of the vote count of an entry.
     * @param parse    Returns the lyrics of an entry, or null if it has none.
     */
    static List<Lyrics.ScoredLyrics> videoIdCandidates(List<JSONObject> entries, String votesKey,
                                                       Function<JSONObject, Lyrics> parse) {
        List<VotedLyrics> found = new ArrayList<>();
        for (JSONObject entry : entries) {
            Lyrics lyrics = parse.apply(entry);
            if (lyrics != null && !lyrics.isEmpty()) {
                found.add(new VotedLyrics(entry.optInt(votesKey, 0), lyrics));
            }
        }
        found.sort(Comparator.comparingInt((VotedLyrics v) -> syncRank(v.lyrics()))
                .thenComparingInt(VotedLyrics::votes).reversed());
        List<Lyrics.ScoredLyrics> scored = new ArrayList<>();
        for (VotedLyrics voted : found.subList(0, Math.min(found.size(), MAX_CANDIDATES))) {
            scored.add(new Lyrics.ScoredLyrics(VIDEO_ID_TRUST + syncRank(voted.lyrics()),
                    voted.lyrics()));
        }
        return scored;
    }

    public static int syncRank(Lyrics lyrics) {
        for (LyricsLine line : lyrics.lines()) {
            if (line.hasWordTimings()) {
                return 2;
            }
        }
        return lyrics.synced() ? 1 : 0;
    }

    /**
     * Orders candidates so every synced one comes before every plain one, by score within
     * each group. Word timings rank above line timings.
     */
    static List<Lyrics.ScoredLyrics> syncedFirst(List<Lyrics.ScoredLyrics> scored) {
        List<Lyrics.ScoredLyrics> ordered = new ArrayList<>(scored);
        ordered.sort((a, b) -> b.score() - a.score());
        // List.sort is stable, so the score order survives within each timing rank.
        ordered.sort((a, b) -> syncRank(b.lyrics()) - syncRank(a.lyrics()));
        return ordered;
    }

    public static int scoreLyricsCandidate(String title, String artist, long durationSec,
                                           Lyrics lyrics, TrackInfo track) {
        int score = scoreTrackCandidate(title, artist, durationSec, track);
        return score < 0 ? score : score + syncRank(lyrics);
    }

    /**
     * Queue composite: match score dominates; sync rank breaks ties;
     * a query-variant penalty keeps original metadata ahead of derived variants.
     */
    public static int composite(int matchScore, Lyrics lyrics, int variantPenalty) {
        return matchScore * 10 + syncRank(lyrics) - variantPenalty;
    }

    public static int scoreSingleResult(Lyrics lyrics) {
        return 6 + syncRank(lyrics);
    }

    public enum Evidence {
        EQUAL,
        MATCH,
        PARTIAL,
        MISSING,
        MISMATCH,
        NONE
    }

    public static final class MusicBrainzClient {

        private static final String BASE_URL = "https://musicbrainz.org/ws/2/";

        private static final long REQUEST_THROTTLE_MS = 1100;

        private static final int RESULT_LIMIT = 10;

        private static final AtomicLong lastRequestTime = new AtomicLong();

        private MusicBrainzClient() {
        }

        /** Recording titles matching {@code query}, most relevant first, de-duplicated. */
        public static List<String> suggestTitles(String query) {
            String clause = phrase("recording", query);
            if (clause == null) {
                return List.of();
            }
            String url = BASE_URL + "recording?query=" + clause
                    + "&fmt=json&limit=" + RESULT_LIMIT;
            try {
                JSONArray recordings = search(url).optJSONArray("recordings");
                return List.copyOf(new LinkedHashSet<>(JsonUtils.strings(recordings, "title")));
            } catch (Exception ex) {
                Logger.printDebug(() -> "MusicBrainz title suggestions failed", ex);
                return List.of();
            }
        }

        /** Artist names and aliases matching {@code query}, de-duplicated. */
        public static List<String> suggestArtists(String query) {
            String clause = phrase("artist", query);
            if (clause == null) {
                return List.of();
            }
            String url = BASE_URL + "artist?query=" + clause
                    + "&fmt=json&limit=" + RESULT_LIMIT;
            try {
                LinkedHashSet<String> names = new LinkedHashSet<>();
                for (JSONObject artist : JsonUtils.objects(search(url).optJSONArray("artists"))) {
                    String name = JsonUtils.findString(artist, "name");
                    if (name != null) names.add(name.trim());
                    names.addAll(JsonUtils.strings(artist.optJSONArray("aliases"), "name"));
                }
                return List.copyOf(names);
            } catch (Exception ex) {
                Logger.printDebug(() -> "MusicBrainz artist suggestions failed", ex);
                return List.of();
            }
        }

        /** Release date, writers and sampling relations for the best recording match. */
        public static String fetchRecordingFacts(String artist, String title) {
            String clause = phrase("recording", artist + " " + title);
            if (clause == null) {
                return "";
            }
            try {
                String url = BASE_URL + "recording?query=" + clause
                        + "&fmt=json&limit=1&inc=artist-credits+work-rels+artist-rels";
                JSONArray recordings = search(url).optJSONArray("recordings");
                JSONObject recording = recordings != null && recordings.length() > 0
                        ? recordings.optJSONObject(0) : null;
                if (recording == null) {
                    return "";
                }
                List<String> parts = new ArrayList<>();
                String date = recording.optString("first-release-date", "").trim();
                if (!date.isEmpty()) {
                    parts.add("Released " + date.substring(0, Math.min(4, date.length())));
                }
                JSONArray relations = recording.optJSONArray("relations");
                if (relations != null) {
                    List<String> writerNames = new ArrayList<>();
                    List<String> samples = new ArrayList<>();
                    for (JSONObject rel : JsonUtils.objects(relations)) {
                        String type = rel.optString("type", "");
                        JSONObject target = rel.optJSONObject("artist") != null
                                ? rel.optJSONObject("artist") : rel.optJSONObject("work");
                        if (target == null) continue;
                        String name = target.optString("name", "").trim();
                        if (name.isEmpty()) continue;
                        if ("writer".equals(type) || "composer".equals(type)
                                || "lyricist".equals(type)) {
                            if (!writerNames.contains(name)) writerNames.add(name);
                        } else if ("samples from".equals(type)
                                || "sampling".equals(type)
                                || "sampled from".equals(type)) {
                            if (!samples.contains(name)) samples.add(name);
                        }
                    }
                    if (!writerNames.isEmpty()) {
                        parts.add("Written by " + String.join(", ", writerNames));
                    }
                    if (!samples.isEmpty()) {
                        parts.add("Samples " + String.join(", ", samples));
                    }
                }
                return String.join(" · ", parts);
            } catch (Exception ex) {
                Logger.printDebug(() -> "MusicBrainz recording facts failed", ex);
                return "";
            }
        }

        private static JSONObject search(String url) throws Exception {
            throttle(lastRequestTime, REQUEST_THROTTLE_MS);
            HttpURLConnection connection = openConnection(url);
            try {
                if (connection.getResponseCode() != Requester.HTTP_STATUS_CODE_SUCCESS) {
                    return new JSONObject();
                }
                return parseGzipJsonObject(connection);
            } finally {
                connection.disconnect();
            }
        }

        /**
         * The Lucene {@code field:"phrase"} clause for the query, URL encoded, or null when the
         * query says nothing or cannot be encoded. Only quotes and backslashes would end a quoted
         * phrase, so everything else in the typed term is kept as it is.
         */
        @Nullable
        private static String phrase(String field, String query) {
            String trimmed = query == null ? "" : query.trim();
            String cleaned = trimmed.replace("\\", " ").replace("\"", " ").trim();
            if (cleaned.isEmpty()) {
                return null;
            }
            try {
                return encode(field + ":\"" + cleaned + "\"");
            } catch (Exception ex) {
                Logger.printDebug(() -> "MusicBrainz query encoding failed", ex);
                return null;
            }
        }
    }

    /**
     * Result of evaluating a candidate's metadata against a prepared track.
     *
     * @param score    0-11 ranking score (title 0-5 + artist 0-3 + duration 0-2 + album 0-1)
     * @param title    title evidence
     * @param artist   artist evidence
     * @param duration duration evidence (MISSING when either side unknown)
     * @param album    album evidence
     */
    public record MatchVerdict(int score, Evidence title, Evidence artist,
                               Evidence duration, Evidence album) {

        public static MatchVerdict videoIdTrust() {
            return new MatchVerdict(VIDEO_ID_TRUST, Evidence.MATCH, Evidence.MISSING,
                    Evidence.MISSING, Evidence.MISSING);
        }
    }

    public static final class PreparedTrack {
        final String title;
        final String artist;
        final String album;
        final int durationSec;
        final boolean titleValid;

        PreparedTrack(TrackInfo track) {
            this.title = normalizeForMatch(track.title());
            this.artist = normalizeForMatch(track.artist());
            this.album = normalizeForMatch(track.album());
            this.durationSec = track.durationSeconds();
            this.titleValid = !this.title.isEmpty();
        }

        public MatchVerdict evaluate(@Nullable String title, @Nullable String artist,
                                     long durationSec, @Nullable String album) {
            String t = normalizeForMatch(title);
            String a = normalizeForMatch(artist);
            String al = normalizeForMatch(album);

            Evidence titleEv;
            int titleScore;
            if (!titleValid) {
                titleEv = Evidence.MISSING;
                titleScore = 0;
            } else if (t.isEmpty()) {
                titleEv = Evidence.NONE;
                titleScore = 0;
            } else if (t.equals(this.title)) {
                titleEv = Evidence.EQUAL;
                titleScore = 5;
            } else if (containsEither(t, this.title)) {
                titleEv = Evidence.MATCH;
                titleScore = 3;
            } else {
                final double j = jaccard(t, this.title);
                if (j >= 0.6) {
                    titleEv = Evidence.PARTIAL;
                    titleScore = 2;
                } else if (j >= 0.35) {
                    titleEv = Evidence.PARTIAL;
                    titleScore = 1;
                } else {
                    titleEv = Evidence.NONE;
                    titleScore = 0;
                }
            }

            Evidence artistEv;
            int artistScore;
            if (a.isEmpty()) {
                artistEv = Evidence.MISSING;
                artistScore = 0;
            } else if (this.artist.isEmpty()) {
                artistEv = Evidence.MISSING;
                artistScore = 0;
            } else if (a.equals(this.artist)) {
                artistEv = Evidence.MATCH;
                artistScore = 3;
            } else if (containsEither(a, this.artist)) {
                artistEv = Evidence.MATCH;
                artistScore = 3;
            } else if (splitArtistHits(a, this.artist)) {
                artistEv = Evidence.PARTIAL;
                artistScore = 1;
            } else {
                artistEv = Evidence.MISMATCH;
                artistScore = 0;
            }

            Evidence durationEv;
            int durationScore;
            if (durationSec <= 0 || this.durationSec <= 0) {
                durationEv = Evidence.MISSING;
                durationScore = 0;
            } else {
                final long delta = Math.abs(durationSec - this.durationSec);
                if (delta > 15) {
                    durationEv = Evidence.MISMATCH;
                    durationScore = 0;
                } else if (delta <= 2) {
                    durationEv = Evidence.MATCH;
                    durationScore = 2;
                } else if (delta <= 5) {
                    durationEv = Evidence.PARTIAL;
                    durationScore = 1;
                } else {
                    durationEv = Evidence.PARTIAL;
                    durationScore = 0;
                }
            }

            Evidence albumEv;
            int albumScore;
            if (al.isEmpty() || this.album.isEmpty()) {
                albumEv = Evidence.MISSING;
                albumScore = 0;
            } else if (al.equals(this.album) || containsEither(al, this.album)) {
                albumEv = Evidence.MATCH;
                albumScore = 1;
            } else {
                albumEv = Evidence.MISMATCH;
                albumScore = 0;
            }

            return new MatchVerdict(titleScore + artistScore + durationScore + albumScore,
                    titleEv, artistEv, durationEv, albumEv);
        }
    }
}
