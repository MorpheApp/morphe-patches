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
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsBracketSplitter;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.model.Word;
import app.morphe.extension.music.patches.lyrics.parsers.TTMLParser;
import app.morphe.extension.music.patches.lyrics.utils.HtmlEntities;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.utils.JsonUtils;

public final class LyricsPlusProvider implements LyricsProvider {

    /** The JSON of older mirrors, which is saved and read again as it holds more than an LRC file. */
    public static final String FORMAT_TYPE = "lyricsplus-json";

    /** The official server first, then the mirrors the official client lists. */
    static final String[] API_HOSTS = {
            "https://lyricsplus.prjktla.my.id",
            "https://lyricsplus.binimum.org",
            "https://lyricsplus.prjktla.workers.dev",
    };

    private static List<String> hosts() {
        return List.of(LyricsEndpoints.hosts(API_HOSTS, Settings.LYRICS_PLUS_ENDPOINT.get()));
    }

    private static final String BROWSER_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";

    @Nullable
    private static LyricsLine buildLineFromCandidates(
            List<WordCandidate> candidates,
            long lineStart,
            long lineEnd,
            long lineDuration,
            @Nullable String rawFallbackText,
            @Nullable String agentId,
            boolean isDuet,
            boolean isBackground,
            @Nullable String songPart
    ) {
        if (candidates.isEmpty()) {
            return null;
        }

        final boolean preserveBrackets = Settings.preserveBackgroundBrackets();
        final boolean stripBrackets = isBackground && !preserveBrackets;
        List<Word> words = new ArrayList<>(candidates.size());
        StringBuilder textBuf = new StringBuilder();

        for (WordCandidate candidate : candidates) {
            long startTime = candidate.syl.optLong("time");
            long duration = candidate.syl.optLong("duration");
            long endTime = startTime + duration;
            String text = HtmlEntities.decode(candidate.syl.optString("text", ""));
            boolean endsWithSpace = text.endsWith(" ") || text.endsWith("\t");

            String cleanWord = (stripBrackets ? LyricsBracketSplitter.stripAllBrackets(text) : text).trim();
            String cleanRoma = HtmlEntities.decode(candidate.romaji);
            if (stripBrackets && cleanRoma != null) {
                cleanRoma = LyricsBracketSplitter.stripAllBrackets(cleanRoma).trim();
            }

            if (!cleanWord.isEmpty()) {
                words.add(new Word(startTime, endTime, cleanWord, cleanRoma, endsWithSpace));
                textBuf.append(cleanWord);
                if (endsWithSpace) {
                    textBuf.append(' ');
                }
            }
        }

        String fullText = textBuf.toString().trim();

        // Join unspaced words in spaced scripts, except when the only spaces are before a
        // closing bracket, where words inside the brackets still need joining.
        if (words.size() > 1 && !TTMLParser.isContinuousCjk(firstWordText(words, preserveBrackets))
                && (fullText.indexOf(' ') < 0 || spacesOnlyBeforeClosingBracket(words, preserveBrackets))) {
            StringBuilder reconstructed = new StringBuilder();
            for (int i = 0; i < words.size(); i++) {
                Word word = words.get(i);
                reconstructed.append(word.text());
                boolean hasSpace = i < words.size() - 1;
                if (hasSpace && preserveBrackets) {
                    // A bracket can be a word of its own, and stays next to the text it surrounds.
                    String text = word.text();
                    hasSpace = !LyricsBracketSplitter.isOpen(text.charAt(text.length() - 1))
                            && !LyricsBracketSplitter.isClose(words.get(i + 1).text().charAt(0));
                }
                if (hasSpace) {
                    reconstructed.append(' ');
                }
                words.set(i, word.withEndsWithSpace(hasSpace));
            }
            fullText = reconstructed.toString();
        }

        // The last word ends the line, so it has no space after it.
        if (!words.isEmpty()) {
            Word lastWord = words.get(words.size() - 1);
            if (lastWord.endsWithSpace()) {
                words.set(words.size() - 1, lastWord.withEndsWithSpace(false));
            }
        }

        if (fullText.isEmpty() && rawFallbackText != null && !rawFallbackText.isEmpty()) {
            fullText = rawFallbackText.trim();
        }

        if (fullText.isEmpty() && words.isEmpty()) {
            return null;
        }

        long start = words.isEmpty() ? lineStart : words.get(0).startMs();
        long end = words.isEmpty() ? lineEnd : words.get(words.size() - 1).endMs();
        if (end < start && lineDuration > 0) {
            end = start + lineDuration;
        }

        return new LyricsLine(start, end, fullText, words, agentId, isDuet, isBackground, songPart);
    }

    /** Whether trailing spaces occur only before closing brackets, so bracketed words still need joining. */
    private static boolean spacesOnlyBeforeClosingBracket(List<Word> words, boolean preserveBrackets) {
        if (!preserveBrackets) {
            return false;
        }
        boolean sawSpacedWord = false;
        boolean sawUnspacedContentGap = false;
        for (int i = 0; i < words.size() - 1; i++) {
            Word word = words.get(i);
            Word next = words.get(i + 1);
            if (word.endsWithSpace()) {
                sawSpacedWord = true;
                if (!isBracketToken(next) || !LyricsBracketSplitter.isClose(next.text().charAt(0))) {
                    return false;
                }
            } else if (!isBracketToken(word) && !isBracketToken(next)) {
                sawUnspacedContentGap = true;
            }
        }
        return sawSpacedWord && sawUnspacedContentGap;
    }

    private static boolean isBracketToken(Word word) {
        String text = word.text();
        return text.length() == 1
                && (LyricsBracketSplitter.isOpen(text.charAt(0))
                || LyricsBracketSplitter.isClose(text.charAt(0)));
    }

    /** The text that tells the script of the line, which a bracket does not. */
    private static String firstWordText(List<Word> words, boolean preserveBrackets) {
        if (preserveBrackets) {
            for (Word word : words) {
                String text = LyricsBracketSplitter.stripAllBrackets(word.text());
                if (!text.isEmpty()) {
                    return text;
                }
            }
        }
        return words.get(0).text();
    }

    private static boolean isAgentDuet(@Nullable String agentId) {
        if (agentId == null || !agentId.matches("v\\d{1,6}")) {
            return false;
        }
        int num = Integer.parseInt(agentId.substring(1));
        return num > 0 && num % 2 == 0;
    }

    @Override
    public String name() {
        return "LyricsPlus";
    }

    @Override
    public boolean hasCandidates() {
        return true;
    }

    @Nullable
    @Override
    public FetchResult fetch(TrackInfo track) throws Exception {
        if (!track.hasTitleAndArtist()) {
            return null;
        }

        List<TrackInfo> queries = new ArrayList<>(2);
        queries.add(track);
        // A title with a video tag is asked again without it.
        String cleanTitle = track.title()
                .replace("(Official Video)", "")
                .replace("(Official Music Video)", "")
                .replace("(Official Audio)", "")
                .trim();
        if (!cleanTitle.equals(track.title())) {
            queries.add(new TrackInfo(cleanTitle, track.artist(), track.album(), track.durationSeconds()));
        }

        return LyricsRequests.firstResult(name(), queries, query -> {
            Lyrics lyrics = fetchFromApi(query);
            return lyrics == null || lyrics.lines().isEmpty() ? null : FetchResult.of(lyrics, query);
        });
    }

    @Nullable
    @Override
    public List<Lyrics.ScoredLyrics> fetchCandidates(TrackInfo track) throws Exception {
        List<JSONObject> results = JsonUtils.objects(searchCandidates(track));
        return Lyrics.sortScoredByScore(LyricsRequests.fetchCandidates(name(), results, item -> {
            Lyrics lyrics = fetchCandidateLyrics(item);
            if (lyrics == null || lyrics.lines().isEmpty()) {
                return null;
            }
            final long durationMs = item.optLong("durationMs", 0);
            final int score = LyricsRequests.scoreLyricsCandidate(
                    item.optString("title", ""), item.optString("artist", ""),
                    durationMs > 0 ? durationMs / 1000 : 0, lyrics, track);
            return score < LyricsRequests.SOFT_MIN ? null : new Lyrics.ScoredLyrics(score, lyrics);
        }));
    }

    @Nullable
    private Lyrics fetchFromApi(TrackInfo track) throws Exception {
        return LyricsRequests.firstMirrorResult(name(), hosts(), host -> fetchFromUrl(buildUrl(host, track)));
    }

    /** Look up a candidate by ISRC, then platform id, then title/artist. */
    @Nullable
    private Lyrics fetchCandidateLyrics(JSONObject item) throws Exception {
        String isrc = item.optString("isrc", "");
        if (!isrc.isEmpty()) {
            Lyrics l = fetchLyricsWithParam("isrc", isrc);
            if (l != null) return l;
        }
        JSONObject ids = item.optJSONObject("id");
        if (ids != null) {
            for (String key : new String[]{"spotify", "qq", "appleMusic", "apple", "deezer"}) {
                String pid = ids.optString(key, "");
                if (!pid.isEmpty()) {
                    Lyrics l = fetchLyricsWithParam("platformId", pid);
                    if (l != null) return l;
                }
            }
        }
        String title = item.optString("title", "");
        String artist = item.optString("artist", "");
        if (title.isEmpty() || artist.isEmpty()) {
            return null;
        }
        long durMs = item.optLong("durationMs", 0);
        TrackInfo candTrack = new TrackInfo(title, artist, "",
                durMs > 0 ? (int) (durMs / 1000) : 0);
        return fetchFromApi(candTrack);
    }

    @Nullable
    private Lyrics fetchLyricsWithParam(String param, String value) throws Exception {
        return LyricsRequests.firstMirrorResult(name(), hosts(),
                host -> fetchFromUrl(host + "/v1/ttml/get?" + param + "=" + encode(value)));
    }

    @Nullable
    private JSONArray searchCandidates(TrackInfo track) throws Exception {
        String q = (track.title() + " " + track.artist()).trim();
        if (q.isEmpty()) {
            return null;
        }
        return LyricsRequests.firstMirrorResult(name(), hosts(), host -> {
            JSONArray results = searchCandidatesFromHost(host, q);
            return results == null || results.length() == 0 ? null : results;
        });
    }

    @Nullable
    private JSONArray searchCandidatesFromHost(String host, String q)
            throws IOException, JSONException {
        String url = host + "/v1/songlist/search?q=" + encode(q);
        HttpURLConnection connection = null;
        try {
            connection = LyricsRequests.openConnection(url, Map.of(
                    "User-Agent", BROWSER_USER_AGENT,
                    "Accept", "application/json"));
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(8000);
            if (hasFailed(connection)) {
                return null;
            }
            JSONObject root = Requester.parseJSONObject(connection);
            return JsonUtils.findArray(root, "results");
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    @Nullable
    private Lyrics fetchFromUrl(String url) throws IOException, JSONException {
        HttpURLConnection connection = null;
        try {
            connection = LyricsRequests.openConnection(url, Map.of(
                    "User-Agent", BROWSER_USER_AGENT,
                    "Accept", "application/json"));
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(8000);
            if (hasFailed(connection)) {
                return null;
            }
            JSONObject root = Requester.parseJSONObject(connection);
            if (root == null) {
                return null;
            }
            String ttml = root.optString("ttml", "");
            if (ttml.isEmpty()) {
                // Older mirrors may only answer the v2 JSON shape.
                return parseLyricsJson(root);
            }

            JSONObject selected = JsonUtils.findObject(root, "processingTime", "selectedSongMetadata");
            String sourceName = selected != null ? selected.optString("source", "") : "";

            String providerName = name();
            if (!sourceName.isEmpty() && !isLyricsPlusSelfSource(sourceName)) {
                providerName = name() + " (via " + sourceName + ")";
            }
            return TTMLParser.ttmlToLyrics(ttml, providerName, null);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /**
     * The API explains a 404 with JSON. A mirror that was taken down answers everything with a web
     * page and a 404, which says nothing about the song.
     *
     * @throws JSONException If a 404 is not from the API.
     */
    private boolean hasFailed(HttpURLConnection connection) throws IOException, JSONException {
        if (connection.getResponseCode() == Requester.HTTP_STATUS_CODE_NOT_FOUND) {
            new JSONObject(Requester.parseErrorString(connection));
        }
        return LyricsRequests.hasFailed(name(), connection);
    }

    static String buildUrl(String host, TrackInfo track) {
        String base = host.endsWith("/") ? host.substring(0, host.length() - 1) : host;
        StringBuilder url = new StringBuilder(base).append("/v1/ttml/get");
        url.append("?title=").append(encode(track.title()));
        url.append("&artist=").append(encode(track.artist()));
        if (!track.album().isEmpty()) {
            url.append("&album=").append(encode(track.album()));
        }
        if (track.durationSeconds() > 0) {
            url.append("&duration=").append(track.durationSeconds());
        }
        return url.toString();
    }

    /** A space is encoded as {@code %20}, never the query-string {@code +}. */
    private static String encode(String value) {
        return LyricsRequests.encode(value).replace("+", "%20");
    }

    @Nullable
    public Lyrics parseLyricsJson(@Nullable JSONObject root) {
        if (root == null) {
            return null;
        }
        JSONArray lyricsArray = root.optJSONArray("lyrics");
        if (lyricsArray == null || lyricsArray.length() == 0) {
            return null;
        }

        JSONObject metadata = root.optJSONObject("metadata");
        String upstreamSource = metadata != null ? metadata.optString("source", "") : "";
        if (upstreamSource.isEmpty() || isLyricsPlusSelfSource(upstreamSource)) {
            upstreamSource = null;
        }
        List<String> songwriters = null;
        JSONArray songPartsJson = null;
        if (metadata != null) {
            JSONArray sw = metadata.optJSONArray("songWriters");
            if (sw != null && sw.length() > 0) {
                songwriters = new ArrayList<>();
                for (int i = 0; i < sw.length(); i++) {
                    String writer = HtmlEntities.decode(sw.optString(i));
                    if (!writer.isEmpty()) {
                        songwriters.add(writer);
                    }
                }
            }
            songPartsJson = metadata.optJSONArray("songParts");
        }

        List<LyricsLine> lines = new ArrayList<>();
        List<LyricsLine> romanization = new ArrayList<>();
        Map<String, List<LyricsLine>> translations = new HashMap<>();
        boolean hasAnyRomanization = false;

        for (JSONObject item : JsonUtils.objects(lyricsArray)) {
            long lineTime = item.optLong("time", LyricsLine.NO_TIME);
            long lineDuration = item.optLong("duration", 0);
            long lineEndTime = (lineTime != LyricsLine.NO_TIME && lineDuration > 0)
                    ? lineTime + lineDuration : LyricsLine.NO_TIME;
            String rawLineText = HtmlEntities.decode(item.optString("text", ""));

            JSONObject element = item.optJSONObject("element");
            String agentId = null;
            String songPart = null;
            if (element != null) {
                String singer = element.optString("singer");
                if (!singer.isEmpty()) agentId = singer;
                int songPartIndex = element.optInt("songPartIndex", -1);
                if (songPartsJson != null && songPartIndex >= 0 && songPartIndex < songPartsJson.length()) {
                    JSONObject sp = songPartsJson.optJSONObject(songPartIndex);
                    if (sp != null) {
                        String name = sp.has("name") ? sp.optString("name") : null;
                        if (name != null && !name.isEmpty()) songPart = name;
                    }
                }
            }
            boolean isDuet = isAgentDuet(agentId);

            JSONArray syllabus = item.optJSONArray("syllabus");
            JSONObject transliteration = item.optJSONObject("transliteration");
            String transText = item.has("translation") ? HtmlEntities.decode(item.optString("translation")) : null;

            JSONArray transSyls = JsonUtils.findArray(transliteration, "syllabus");
            String transliterationText = transliteration != null && transliteration.has("text")
                    ? HtmlEntities.decode(transliteration.optString("text")) : null;

            int addedLines = 0;
            if (syllabus != null && syllabus.length() > 0) {
                final boolean sameCountTrans = transSyls != null && transSyls.length() == syllabus.length();
                List<WordCandidate> mainSyls = new ArrayList<>();
                List<WordCandidate> bgSyls = new ArrayList<>();
                for (int s = 0; s < syllabus.length(); s++) {
                    JSONObject syl = syllabus.optJSONObject(s);
                    if (syl == null) continue;
                    String roma = null;
                    if (sameCountTrans) {
                        JSONObject tSyl = transSyls.optJSONObject(s);
                        if (tSyl != null) {
                            roma = tSyl.has("text") ? tSyl.optString("text") : null;
                            if (roma != null && roma.trim().isEmpty()) {
                                roma = null;
                            } else if (roma != null) {
                                hasAnyRomanization = true;
                            }
                        }
                    }
                    boolean isBg = syl.optBoolean("isBackground", false);
                    WordCandidate cand = new WordCandidate(syl, roma);
                    if (isBg) {
                        bgSyls.add(cand);
                    } else {
                        mainSyls.add(cand);
                    }
                }

                LyricsLine mainLine = buildLineFromCandidates(
                        mainSyls, lineTime, lineEndTime, lineDuration, rawLineText, agentId, isDuet, false, songPart);
                if (mainLine != null) {
                    lines.add(mainLine);
                    addedLines++;
                    String romaLine = transliterationText != null ? transliterationText.trim() : "";
                    if (!romaLine.isEmpty()) hasAnyRomanization = true;
                    romanization.add(new LyricsLine(LyricsLine.NO_TIME, romaLine));
                }

                LyricsLine bgLine = buildLineFromCandidates(
                        bgSyls, lineTime, lineEndTime, lineDuration, null, agentId, isDuet, true, songPart);
                if (bgLine != null) {
                    lines.add(bgLine);
                    addedLines++;
                    romanization.add(new LyricsLine(LyricsLine.NO_TIME, ""));
                }
            } else {
                // Line synced only, with no word timing.
                String text = rawLineText.trim();
                boolean isBg = false;
                if ((text.startsWith("(") && text.endsWith(")")) || (text.startsWith("（") && text.endsWith("）"))) {
                    isBg = true;
                    String inner = text.substring(1, text.length() - 1).trim();
                    if (inner.isEmpty() || !Settings.preserveBackgroundBrackets()) {
                        text = inner;
                    }
                }
                if (!text.isEmpty()) {
                    lines.add(new LyricsLine(lineTime, lineEndTime, text, List.of(), agentId, isDuet, isBg, songPart));
                    addedLines++;
                    String romaLine = transliterationText != null ? transliterationText.trim() : "";
                    if (!romaLine.isEmpty()) hasAnyRomanization = true;
                    romanization.add(new LyricsLine(LyricsLine.NO_TIME, romaLine));
                }
            }

            if (addedLines > 0) {
                String normalizedTrans = transText != null ? transText.trim() : "";
                List<LyricsLine> defaultTrans = translations.get("default");
                if (!normalizedTrans.isEmpty()) {
                    if (defaultTrans == null) {
                        defaultTrans = new ArrayList<>();
                        // Pad earlier emitted lines so translation indices always match `lines`.
                        for (int k = 0; k < lines.size() - addedLines; k++) {
                            defaultTrans.add(new LyricsLine(LyricsLine.NO_TIME, ""));
                        }
                        translations.put("default", defaultTrans);
                    }
                    defaultTrans.add(new LyricsLine(LyricsLine.NO_TIME, normalizedTrans));
                    for (int extra = 1; extra < addedLines; extra++) {
                        defaultTrans.add(new LyricsLine(LyricsLine.NO_TIME, ""));
                    }
                } else if (defaultTrans != null) {
                    for (int extra = 0; extra < addedLines; extra++) {
                        defaultTrans.add(new LyricsLine(LyricsLine.NO_TIME, ""));
                    }
                }
            }
        }

        if (lines.isEmpty()) {
            return null;
        }

        boolean isSynced = lines.get(0).startTimeMs() != LyricsLine.NO_TIME;
        String providerName = upstreamSource != null
                ? name() + " (via " + upstreamSource + ")" : name();
        return new Lyrics(lines, providerName, isSynced,
                hasAnyRomanization ? romanization : null,
                translations.isEmpty() ? null : translations,
                null,
                songwriters,
                root.toString(),
                FORMAT_TYPE,
                null);
    }

    private static boolean isLyricsPlusSelfSource(@Nullable String source) {
        if (source == null) return false;
        String normalized = source.toLowerCase(Locale.ROOT);
        if (normalized.startsWith("q")) {
            normalized = normalized.substring(1);
        }
        return "lyricsplus".equals(normalized);
    }

    private record WordCandidate(JSONObject syl, @Nullable String romaji) {
    }
}
