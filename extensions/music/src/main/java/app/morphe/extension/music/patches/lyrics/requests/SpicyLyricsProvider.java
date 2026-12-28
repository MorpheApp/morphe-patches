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
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicLong;

import app.morphe.extension.music.patches.lyrics.model.CreditLink;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.model.Word;
import app.morphe.extension.music.patches.lyrics.parsers.LRCParser;
import app.morphe.extension.music.patches.lyrics.parsers.TTMLParser;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.utils.JsonUtils;

/**
 * SpicyLyrics, the community synced lyrics database.
 *
 * <p>The official API needs a publishable key the user obtains from an app template. When no key
 * is stored, or an official request fails, the provider falls back to the same keyless RMM Revival
 * endpoint it used before - the way Apple Music falls back to Lyrically without a token.</p>
 *
 * @see <a href="https://developers.spicylyrics.org/docs">API documentation</a>
 */
public final class SpicyLyricsProvider implements LyricsProvider {

    private static final String API_BASE = "https://api.spicylyrics.org/v1/lyrics/";
    private static final String RMM_LYRICS = "https://lyrics.rmmreviv.al/lyrics?id=";

    private static final String PROVIDER_ID = "SpicyLyrics";
    private static final String DISPLAY_NAME = "Spicy Lyrics";
    private static final String DISPLAY_NAME_VIA = DISPLAY_NAME + " (via %s)";
    private static final String RMM_DISPLAY_NAME = "RMM Revival";

    private static final int READ_TIMEOUT_MS = 20_000;
    private static final int HIGH_MATCH_SCORE = 10;

    /** RMM Revival does not say how often it can be asked. */
    private static final long RMM_THROTTLE_MS = 1000;
    /**
     * The wait RMM Revival asks for while it is busy. A lookup is over a few seconds later, so it
     * is not asked again if it wants a longer one.
     */
    private static final int RMM_RETRY_SECONDS = 3;
    static final AtomicLong lastRmmRequestTime = new AtomicLong();

    static String lrcFormat(List<LyricsLine> lines) {
        StringBuilder sb = new StringBuilder();
        for (LyricsLine line : lines) {
            sb.append(LRCParser.formatLine(line)).append('\n');
        }
        return sb.toString();
    }

    /** A publishable key is the only key type a client may ship. */
    public static boolean validateKey(String key) {
        return key.startsWith("sl_pk_") && key.length() > 12;
    }

    @Nullable
    private static JSONObject fetchJson(String url, @Nullable String key) throws IOException, JSONException {
        HttpURLConnection connection = LyricsRequests.openConnection(url);
        try {
            if (key != null) {
                connection.setRequestProperty("Authorization", "Bearer " + key);
            }
            connection.setRequestProperty("Accept", "application/json");
            connection.setReadTimeout(READ_TIMEOUT_MS);
            if (LyricsRequests.hasFailed("SpicyLyrics", connection)) {
                return null;
            }
            return LyricsRequests.parseGzipJsonObject(connection);
        } finally {
            connection.disconnect();
        }
    }

    /** The official response, or null when the key is missing or the API has no lyrics. */
    @Nullable
    private static Lyrics fetchOfficial(long trackId, @Nullable String key) throws IOException, JSONException {
        if (key == null || key.isEmpty()) {
            return null;
        }
        JSONObject root = fetchJson(API_BASE + trackId, key);
        JSONObject body = JsonUtils.findObject(root, "Body");
        return body == null ? null : buildOfficialLyrics(body);
    }

    /** The response that needs no key, or null when it has no lyrics. */
    @Nullable
    private static Lyrics fetchFallback(long trackId) throws Exception {
        HttpURLConnection connection = openRmmWithRetry(trackId);
        try {
            final int code = connection.getResponseCode();
            if (code == Requester.HTTP_STATUS_CODE_NOT_FOUND) {
                return null;
            }
            if (LyricsRequests.hasFailed(RMM_DISPLAY_NAME, connection)) {
                throw new IOException("RMM Revival request failed: " + code);
            }
            JSONObject root = LyricsRequests.parseGzipJsonObject(connection);
            return root == null ? null : buildFallbackLyrics(root);
        } finally {
            connection.disconnect();
        }
    }

    private static HttpURLConnection openRmm(long trackId) throws IOException {
        LyricsRequests.throttle(lastRmmRequestTime, RMM_THROTTLE_MS);
        HttpURLConnection connection = LyricsRequests.openConnection(RMM_LYRICS + trackId);
        connection.setRequestProperty("Accept", "application/json");
        connection.setReadTimeout(READ_TIMEOUT_MS);
        return connection;
    }

    /**
     * Opens an RMM Revival request, asking once more when the service is busy or the first
     * attempt dies on the way. The wait is the one the service asks for, capped at the few
     * seconds a lookup has left, and a second connection failure is handed back to the
     * caller as the failure it is instead of being retold as a missing lyric.
     */
    private static HttpURLConnection openRmmWithRetry(long trackId) throws Exception {
        HttpURLConnection connection;
        int code;
        try {
            connection = openRmm(trackId);
            code = connection.getResponseCode();
        } catch (IOException first) {
            sleepRmm(RMM_RETRY_SECONDS * 1000L);
            return openRmm(trackId);
        }
        if (code == Requester.HTTP_STATUS_CODE_TOO_MANY_REQUESTS || code >= 500) {
            long waitMs = retryAfterMs(connection);
            if (waitMs <= RMM_RETRY_SECONDS * 1000L) {
                LyricsRequests.logFailure(RMM_DISPLAY_NAME, connection);
                connection.disconnect();
                sleepRmm(waitMs);
                return openRmm(trackId);
            }
        }
        return connection;
    }

    /**
     * How long RMM Revival asks to wait before asking again. Uncapped on purpose: a wait
     * longer than a lookup has left means not asking again at all, which the caller
     * decides by comparing against its cap. A date in the past is no wait.
     */
    static long retryAfterMs(HttpURLConnection connection) {
        String header = connection.getHeaderField("Retry-After");
        if (header == null || header.isBlank()) {
            return RMM_RETRY_SECONDS * 1000L;
        }
        header = header.trim();
        try {
            long seconds = Long.parseLong(header);
            return Math.max(0, seconds * 1000L);
        } catch (NumberFormatException ignored) {
            // HTTP-date form: wait until that moment.
        }
        try {
            java.text.SimpleDateFormat format = new java.text.SimpleDateFormat(
                    "EEE, dd MMM yyyy HH:mm:ss zzz", java.util.Locale.US);
            long at = format.parse(header).getTime();
            return Math.max(0, at - System.currentTimeMillis());
        } catch (Exception ex) {
            return RMM_RETRY_SECONDS * 1000L;
        }
    }

    private static void sleepRmm(long waitMs) throws InterruptedException {
        if (waitMs > 0) Thread.sleep(waitMs);
    }

    /** SpicyLyrics hands urls over without a scheme, which nothing can open. */
    @Nullable
    static String usableUrl(@Nullable String url) {
        if (url == null) {
            return null;
        }
        String trimmed = url.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.startsWith("//")) {
            return "https:" + trimmed;
        }
        int schemeEnd = trimmed.indexOf("://");
        if (schemeEnd <= 0) {
            return "https://" + trimmed;
        }
        return trimmed;
    }

    @Nullable
    private static String contributorName(@Nullable JSONObject attribution, String field) {
        JSONObject contributor = JsonUtils.findObject(attribution, field);
        if (contributor == null) {
            return null;
        }
        String name = contributor.optString("username", "").trim();
        return name.isEmpty() ? null : name;
    }

    @Nullable
    private static String contributorUrl(@Nullable JSONObject attribution, String field) {
        JSONObject contributor = JsonUtils.findObject(attribution, field);
        return contributor == null ? null : usableUrl(
                JsonUtils.findString(contributor, "url"));
    }

    static String creditWithOptionalLink(String text, @Nullable String url) {
        return url == null || url.isEmpty() ? text : CreditLink.withUrl(text, url);
    }

    /** Names the source as the API does; the name is part of the required attribution. */
    private static String providerName(@Nullable String source) {
        if (source == null || source.isEmpty() || "spicy_lyrics".equals(source)) {
            return DISPLAY_NAME;
        }
        String label = switch (source) {
            case "apple_music" -> "Apple Music";
            case "spotify" -> "Spotify";
            case "tidal" -> "Tidal";
            case "youtube" -> "YouTube Music";
            default -> source.replace('_', ' ');
        };
        return String.format(DISPLAY_NAME_VIA, label);
    }

    @Nullable
    private static List<String> songwriters(@Nullable JSONArray array) {
        List<String> names = JsonUtils.strings(array);
        return names.isEmpty() ? null : names;
    }

    /**
     * Adds one syllable as a word. Syllables of one word are kept apart, like the spans of a
     * TTML word, and a space follows the last syllable of each word.
     */
    private static void appendSyllable(List<Word> words, StringBuilder text, JSONObject syllable,
                                       boolean endsWord) {
        String syllableText = syllable.optString("Text", "");
        if (syllableText.isEmpty()) {
            return;
        }
        final long start = Math.round(syllable.optDouble("StartTime", -1) * 1000);
        final long end = Math.round(syllable.optDouble("EndTime", -1) * 1000);
        String romaji = JsonUtils.findString(syllable, "TransliteratedText");
        words.add(new Word(start, end < start ? LyricsLine.NO_TIME : end,
                syllableText, romaji, endsWord));
        text.append(syllableText);
        if (endsWord && !Character.isWhitespace(syllableText.charAt(syllableText.length() - 1))) {
            text.append(' ');
        }
    }

    @Nullable
    private static LyricsLine parseVocal(@Nullable JSONObject lead, boolean background) {
        if (lead == null) {
            return null;
        }
        JSONArray syllables = lead.optJSONArray("Syllables");
        List<Word> words = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        if (syllables != null) {
            for (int i = 0; i < syllables.length(); i++) {
                JSONObject syllable = syllables.optJSONObject(i);
                if (syllable == null) {
                    continue;
                }
                // IsPartOfWord means the next syllable continues this word.
                final boolean endsWord = !syllable.optBoolean("IsPartOfWord", false)
                        && i + 1 < syllables.length();
                appendSyllable(words, text, syllable, endsWord);
            }
        }
        if (words.isEmpty()) {
            String plain = lead.optString("Text", "").trim();
            if (plain.isEmpty()) {
                plain = text.toString().trim();
            }
            if (plain.isEmpty()) {
                return null;
            }
            long start = Math.round(lead.optDouble("StartTime", -1) * 1000);
            long end = Math.round(lead.optDouble("EndTime", -1) * 1000);
            return new LyricsLine(start >= 0 ? start : LyricsLine.NO_TIME,
                    end >= 0 ? end : LyricsLine.NO_TIME, plain, List.of(),
                    null, false, background, null);
        }
        long start = Math.round(lead.optDouble("StartTime", -1) * 1000);
        long end = Math.round(lead.optDouble("EndTime", -1) * 1000);
        if (start < 0) {
            start = words.get(0).startMs();
        }
        if (end < 0) {
            end = words.get(words.size() - 1).endMs();
        }
        return new LyricsLine(start, end, text.toString().trim(), words, null, false, background, null);
    }

    /** Parses the official {@code Body.Content} array into lines with word timing. */
    static List<LyricsLine> parseContent(@Nullable JSONArray content) {
        List<LyricsLine> lines = new ArrayList<>();
        if (content == null) {
            return lines;
        }
        for (JSONObject entry : JsonUtils.objects(content)) {
            LyricsLine lead = parseVocal(entry.optJSONObject("Lead"), false);
            if (lead != null && !lead.text().trim().isEmpty()) {
                lines.add(lead);
            }
            JSONArray background = entry.optJSONArray("Background");
            if (background != null) {
                for (int j = 0; j < background.length(); j++) {
                    LyricsLine bg = parseVocal(background.optJSONObject(j), true);
                    if (bg != null && !bg.text().trim().isEmpty()) {
                        lines.add(bg);
                    }
                }
            }
        }
        lines.sort((a, b) -> Long.compare(a.startTimeMs(), b.startTimeMs()));
        return lines;
    }

    @Nullable
    private static Lyrics buildOfficialLyrics(JSONObject body) {
        List<LyricsLine> lines = parseContent(body.optJSONArray("Content"));
        if (lines.isEmpty()) {
            return null;
        }
        String source = JsonUtils.findString(body, "source");
        String providerName = providerName(source);
        JSONObject attribution = body.optJSONObject("UploadAttribution");

        List<String> credits = new ArrayList<>();
        String sourceUrl = null;
        if (attribution != null) {
            String uploader = contributorName(attribution, "Uploader");
            String uploaderUrl = contributorUrl(attribution, "Uploader");
            String maker = contributorName(attribution, "Maker");
            String makerUrl = contributorUrl(attribution, "Maker");
            if (uploader != null) {
                credits.add(creditWithOptionalLink("Uploaded by " + uploader, uploaderUrl));
                if (sourceUrl == null) sourceUrl = uploaderUrl;
            }
            if (maker != null && !maker.equals(uploader)) {
                credits.add(creditWithOptionalLink("Made by " + maker, makerUrl));
                if (sourceUrl == null) sourceUrl = makerUrl;
            }
        }

        return new Lyrics(lines, providerName, true, null, null, null,
                songwriters(body.optJSONArray("SongWriters")),
                credits.isEmpty() ? null : credits,
                lrcFormat(lines), "lrc", sourceUrl, null, null);
    }

    @Nullable
    private static Uploader parseUploader(@Nullable JSONObject root) {
        if (root == null) {
            return null;
        }
        JSONObject attribution = root.optJSONObject("uploadAttribution");
        if (attribution == null) {
            attribution = root.optJSONObject("UploadAttribution");
        }
        JSONObject uploader = JsonUtils.findObject(attribution, "Uploader");
        if (uploader == null) {
            return null;
        }
        String username = uploader.optString("username", "").trim();
        if (username.isEmpty()) {
            return null;
        }
        return new Uploader(username, JsonUtils.findString(uploader, "url"));
    }

    /** Whoever uploaded the sync is a credit, not a songwriter. */
    @Nullable
    private static String uploaderCredit(@Nullable Uploader uploader) {
        return uploader == null ? null : "Uploaded by " + uploader.username();
    }

    @Nullable
    private static List<LyricsLine> parseLineLyrics(JSONObject root) {
        JSONArray array = root.optJSONArray("lineLyrics");
        if (array == null || array.length() == 0) {
            return null;
        }
        List<LyricsLine> lines = new ArrayList<>(array.length());
        for (JSONObject entry : JsonUtils.objects(array)) {
            String text = entry.optString("text", "").trim();
            if (text.isEmpty()) {
                continue;
            }
            double seconds = entry.optDouble("time", -1);
            if (seconds < 0) {
                continue;
            }
            String agent = JsonUtils.findString(entry, "speakerLabel");
            lines.add(new LyricsLine(Math.round(seconds * 1000), text, List.of(),
                    agent, false, false));
        }
        return lines.isEmpty() ? null : lines;
    }

    /** The keyless RMM Revival response, used when the official API cannot answer. */
    @Nullable
    private static Lyrics buildFallbackLyrics(JSONObject root) {
        if (!root.optBoolean("hasLyrics", false)) {
            return null;
        }

        Uploader uploader = parseUploader(root);
        String providerName = uploader != null
                ? RMM_DISPLAY_NAME + " (via " + PROVIDER_ID + ")"
                : RMM_DISPLAY_NAME;
        String sourceUrl = uploader != null ? usableUrl(uploader.url()) : null;

        List<String> jsonSongwriters = songwriters(root.optJSONArray("songWriters"));
        String uploaderCredit = uploaderCredit(uploader);
        List<String> credits = uploaderCredit == null ? null : List.of(uploaderCredit);

        String ttml = root.optString("ttml", "");
        if (!ttml.isEmpty()) {
            Lyrics parsed = TTMLParser.ttmlToLyrics(ttml, providerName, sourceUrl);
            if (parsed != null && !parsed.isEmpty()) {
                if (uploaderCredit == null) {
                    return parsed;
                }
                List<String> mergedCredits = new ArrayList<>();
                if (parsed.credits() != null) {
                    mergedCredits.addAll(parsed.credits());
                }
                if (!mergedCredits.contains(uploaderCredit)) {
                    mergedCredits.add(uploaderCredit);
                }
                return new Lyrics(parsed.lines(), providerName, parsed.synced(),
                        parsed.romanization(), parsed.translations(), parsed.romanizations(),
                        parsed.songwriters(), mergedCredits, parsed.rawFormat(),
                        parsed.formatType(), sourceUrl,
                        parsed.about(), parsed.agentNames());
            }
        }

        List<LyricsLine> lineLevel = parseLineLyrics(root);
        if (lineLevel != null) {
            String raw = lrcFormat(lineLevel);
            return new Lyrics(lineLevel, providerName, true, null, null, null,
                    jsonSongwriters, credits, raw, "lrc", sourceUrl, null, null);
        }

        String syncedLyrics = root.optString("syncedLyrics", "");
        if (!syncedLyrics.isEmpty()) {
            List<LyricsLine> lines = LRCParser.parseSynced(syncedLyrics);
            if (!lines.isEmpty()) {
                return new Lyrics(lines, providerName, true, null, null, null,
                        jsonSongwriters, credits, syncedLyrics, "lrc", sourceUrl, null, null);
            }
        }

        String plainLyrics = root.optString("lyrics", "");
        if (!plainLyrics.isEmpty()) {
            List<LyricsLine> lines = LRCParser.parsePlain(plainLyrics);
            if (!lines.isEmpty()) {
                return new Lyrics(lines, providerName, false, null, null, null,
                        jsonSongwriters, credits, plainLyrics, "txt", sourceUrl, null, null);
            }
        }

        return null;
    }

    @Nullable
    private static Lyrics fetchLyrics(long trackId, @Nullable String key) throws Exception {
        List<Callable<Lyrics>> sources = List.of(
                () -> fetchOfficial(trackId, key),
                () -> fetchFallback(trackId));
        return LyricsRequests.firstResult("SpicyLyrics", sources, Callable::call);
    }

    @Override
    public String name() {
        return PROVIDER_ID;
    }

    @Override
    public boolean hasCandidates() {
        return true;
    }

    @Nullable
    @Override
    public FetchResult fetch(TrackInfo track) throws Exception {
        List<JSONObject> candidates = ITunesSearch.search(track);
        if (candidates.isEmpty()) {
            return null;
        }
        JSONObject best = candidates.get(0);
        final long trackId = best.optLong("trackId", 0);
        if (trackId == 0) {
            return null;
        }
        Lyrics lyrics = fetchLyrics(trackId, Settings.SPICY_LYRICS_KEY.get());
        if (lyrics == null) {
            return null;
        }
        return FetchResult.of(lyrics,
                best.optString("trackName", ""),
                best.optString("artistName", ""),
                best.optLong("trackTimeMillis", 0) / 1000,
                track);
    }

    @Override
    public List<Lyrics.ScoredLyrics> fetchCandidates(TrackInfo track) throws Exception {
        List<JSONObject> candidates = ITunesSearch.search(track);
        List<Lyrics.ScoredLyrics> scored = new ArrayList<>();
        String key = Settings.SPICY_LYRICS_KEY.get();
        for (JSONObject item : candidates) {
            if (scored.size() >= LyricsRequests.MAX_CANDIDATES) {
                break;
            }
            final long trackId = item.optLong("trackId", 0);
            if (trackId == 0) {
                continue;
            }
            try {
                Lyrics lyrics = fetchLyrics(trackId, key);
                if (lyrics == null) {
                    continue;
                }
                int score = LyricsRequests.scoreLyricsCandidate(
                        item.optString("trackName", ""),
                        item.optString("artistName", ""),
                        item.optLong("trackTimeMillis", 0) / 1000,
                        lyrics, track);
                scored.add(new Lyrics.ScoredLyrics(score, lyrics));
                if (score >= HIGH_MATCH_SCORE) {
                    break;
                }
            } catch (Exception ex) {
                Logger.printDebug(() -> "Could not fetch SpicyLyrics lyrics for a candidate", ex);
            }
        }
        return Lyrics.sortScoredByScore(scored);
    }

    /** The community uploader, when the keyless response is a community sync. */
    private record Uploader(String username, @Nullable String url) {
    }
}
