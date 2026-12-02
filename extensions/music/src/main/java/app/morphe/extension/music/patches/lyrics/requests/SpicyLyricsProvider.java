/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2625
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.requests;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.music.patches.lyrics.model.CreditLink;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.model.Word;
import app.morphe.extension.music.patches.lyrics.parsers.LRCParser;
import app.morphe.extension.music.patches.lyrics.parsers.TTMLParser;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;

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

    private static final String DISPLAY_NAME = "Spicy Lyrics";
    private static final String DISPLAY_NAME_VIA = "Spicy Lyrics (via %s)";

    private static final int READ_TIMEOUT_MS = 20_000;
    private static final int HIGH_MATCH_SCORE = 10;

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

    /**
     * Public iTunes search, scored with the shared match scale. The official API also accepts an
     * Apple Music track id, so the same search feeds both the keyed and the keyless path.
     */
    private static List<JSONObject> searchItunesCandidates(TrackInfo track) {
        HttpURLConnection connection = null;
        try {
            String term = LyricsRequests.encode(track.title() + " " + track.artist());
            String url = LyricsRequests.ITUNES_SEARCH_URL + "?term=" + term + "&entity=song&limit=5";
            connection = LyricsRequests.openConnection(url);
            final int code = connection.getResponseCode();
            if (code != 200) {
                return new ArrayList<>();
            }
            JSONObject root = LyricsRequests.parseGzipJsonObject(connection);
            JSONArray results = root.optJSONArray("results");
            if (results == null || results.length() == 0) {
                return new ArrayList<>();
            }

            final String title = track.title().toLowerCase(Locale.ROOT).trim();
            final String artist = track.artist().toLowerCase(Locale.ROOT).trim();

            List<ScoredItem> scored = new ArrayList<>();
            for (int i = 0; i < results.length(); i++) {
                JSONObject item = results.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                final long trackId = item.optLong("trackId", 0);
                if (trackId == 0) {
                    continue;
                }
                String itemTitle = item.optString("trackName", "");
                String itemArtist = item.optString("artistName", "");
                int score = LyricsRequests.scoreTrackCandidate(itemTitle, itemArtist,
                        item.optLong("trackTimeMillis", 0) / 1000, track);
                if (score < LyricsRequests.SOFT_MIN) {
                    continue;
                }
                boolean exact = !title.isEmpty() && !artist.isEmpty()
                        && itemTitle.toLowerCase(Locale.ROOT).contains(title)
                        && itemArtist.toLowerCase(Locale.ROOT).contains(artist);
                scored.add(new ScoredItem(item, score, exact));
            }

            scored.sort((a, b) -> {
                if (a.exact != b.exact) {
                    return a.exact ? -1 : 1;
                }
                return Integer.compare(b.score, a.score);
            });

            List<JSONObject> ordered = new ArrayList<>(scored.size());
            for (ScoredItem entry : scored) {
                ordered.add(entry.item);
            }
            return ordered;
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not search iTunes for SpicyLyrics candidates", ex);
            return new ArrayList<>();
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    @Nullable
    private static JSONObject fetchJson(String url, @Nullable String key) {
        HttpURLConnection connection = null;
        try {
            connection = LyricsRequests.openConnection(url);
            if (key != null) {
                connection.setRequestProperty("Authorization", "Bearer " + key);
            }
            connection.setRequestProperty("Accept", "application/json");
            connection.setReadTimeout(READ_TIMEOUT_MS);
            final int code = connection.getResponseCode();
            if (code != 200) {
                if (code != 404) {
                    Logger.printDebug(() -> "SpicyLyrics request failed: " + code + " for " + url);
                }
                return null;
            }
            return LyricsRequests.parseGzipJsonObject(connection);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not fetch lyrics from " + url, ex);
            return null;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /** The official response, or null when the key is missing or the API has no lyrics. */
    @Nullable
    private static Lyrics fetchOfficial(long trackId, @Nullable String key) {
        if (key == null || key.isEmpty()) {
            return null;
        }
        JSONObject root = fetchJson(API_BASE + trackId, key);
        JSONObject body = root == null ? null : root.optJSONObject("Body");
        return body == null ? null : buildOfficialLyrics(body);
    }

    @Nullable
    private static JSONObject fetchRmmJson(long trackId) {
        return fetchJson(RMM_LYRICS + trackId, null);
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
        JSONObject contributor = attribution == null ? null : attribution.optJSONObject(field);
        if (contributor == null) {
            return null;
        }
        String name = contributor.optString("username", "").trim();
        return name.isEmpty() ? null : name;
    }

    @Nullable
    private static String contributorUrl(@Nullable JSONObject attribution, String field) {
        JSONObject contributor = attribution == null ? null : attribution.optJSONObject(field);
        return contributor == null ? null : usableUrl(
                LyricsRequests.optString(contributor, "url"));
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
    private static List<String> officialSongwriters(JSONObject body) {
        JSONArray array = body.optJSONArray("SongWriters");
        if (array == null || array.length() == 0) {
            return null;
        }
        List<String> names = new ArrayList<>(array.length());
        for (int i = 0; i < array.length(); i++) {
            String name = array.optString(i, "").trim();
            if (!name.isEmpty()) {
                names.add(name);
            }
        }
        return names.isEmpty() ? null : names;
    }

    /** Turns one syllable into a word; consecutive syllables marked as a word are joined. */
    private static void appendSyllable(List<Word> words, StringBuilder text, JSONObject syllable,
                                       boolean joinsNext) {
        final String syllableText = syllable.optString("Text", "");
        if (syllableText.isEmpty()) {
            return;
        }
        final long start = Math.round(syllable.optDouble("StartTime", -1) * 1000);
        final long end = Math.round(syllable.optDouble("EndTime", -1) * 1000);
        final String romaji = LyricsRequests.optString(syllable, "TransliteratedText");
        if (!words.isEmpty() && words.get(words.size() - 1).endsWithSpace()) {
            final Word previous = words.remove(words.size() - 1);
            words.add(new Word(previous.startMs(), previous.endMs(),
                    previous.text() + syllableText,
                    previous.romaji() == null ? romaji : previous.romaji() + (romaji == null ? "" : romaji),
                    joinsNext, previous.ruby()));
        } else {
            words.add(new Word(start, end < start ? LyricsLine.NO_TIME : end,
                    syllableText, romaji, joinsNext));
        }
        text.append(syllableText);
    }

    @Nullable
    private static LyricsLine parseVocal(@Nullable JSONObject lead, boolean background) {
        if (lead == null) {
            return null;
        }
        final JSONArray syllables = lead.optJSONArray("Syllables");
        final List<Word> words = new ArrayList<>();
        final StringBuilder text = new StringBuilder();
        if (syllables != null) {
            for (int i = 0; i < syllables.length(); i++) {
                JSONObject syllable = syllables.optJSONObject(i);
                if (syllable == null) {
                    continue;
                }
                // IsPartOfWord means the next syllable continues this word.
                final boolean joinsNext = syllable.optBoolean("IsPartOfWord", false)
                        && i + 1 < syllables.length();
                appendSyllable(words, text, syllable, joinsNext);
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
        return new LyricsLine(start, end, text.toString(), words, null, false, background, null);
    }

    /** Parses the official {@code Body.Content} array into lines with word timing. */
    static List<LyricsLine> parseContent(@Nullable JSONArray content) {
        List<LyricsLine> lines = new ArrayList<>();
        if (content == null) {
            return lines;
        }
        for (int i = 0; i < content.length(); i++) {
            JSONObject entry = content.optJSONObject(i);
            if (entry == null) {
                continue;
            }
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
        final List<LyricsLine> lines = parseContent(body.optJSONArray("Content"));
        if (lines.isEmpty()) {
            return null;
        }
        final String source = LyricsRequests.optString(body, "source");
        final String providerName = providerName(source);
        final JSONObject attribution = body.optJSONObject("UploadAttribution");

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
                officialSongwriters(body),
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
        JSONObject uploader = attribution == null ? null : attribution.optJSONObject("Uploader");
        if (uploader == null) {
            return null;
        }
        String username = uploader.optString("username", "").trim();
        if (username.isEmpty()) {
            return null;
        }
        return new Uploader(username, LyricsRequests.optString(uploader, "url"));
    }

    @Nullable
    private static List<String> parseJsonSongwriters(JSONObject root) {
        JSONArray array = root.optJSONArray("songWriters");
        if (array == null || array.length() == 0) {
            return null;
        }
        List<String> names = new ArrayList<>(array.length());
        for (int i = 0; i < array.length(); i++) {
            String name = array.optString(i, "").trim();
            if (!name.isEmpty()) {
                names.add(name);
            }
        }
        return names.isEmpty() ? null : names;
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
        for (int i = 0; i < array.length(); i++) {
            JSONObject entry = array.optJSONObject(i);
            if (entry == null) {
                continue;
            }
            String text = entry.optString("text", "").trim();
            if (text.isEmpty()) {
                continue;
            }
            double seconds = entry.optDouble("time", -1);
            if (seconds < 0) {
                continue;
            }
            String agent = LyricsRequests.optString(entry, "speakerLabel");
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
        String providerName = uploader != null ? "RMM Revival (via SpicyLyrics)" : "RMM Revival";
        String sourceUrl = uploader != null ? usableUrl(uploader.url()) : null;

        List<String> jsonSongwriters = parseJsonSongwriters(root);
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
    private static Lyrics fetchLyrics(long trackId, @Nullable String key) {
        Lyrics official = fetchOfficial(trackId, key);
        if (official != null) {
            return official;
        }
        JSONObject fallback = fetchRmmJson(trackId);
        return fallback == null ? null : buildFallbackLyrics(fallback);
    }

    @Override
    public String name() {
        return "SpicyLyrics";
    }

    @Override
    public boolean hasCandidates() {
        return true;
    }

    @Nullable
    @Override
    public FetchResult fetch(TrackInfo track) {
        List<JSONObject> candidates = searchItunesCandidates(track);
        if (candidates.isEmpty()) {
            return null;
        }
        JSONObject best = candidates.get(0);
        final long trackId = best.optLong("trackId", 0);
        if (trackId == 0) {
            return null;
        }
        Lyrics lyrics = fetchLyrics(trackId, Settings.SPICYLIRICS_KEY.get());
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
    public List<Lyrics.ScoredLyrics> fetchCandidates(TrackInfo track) {
        List<JSONObject> candidates = searchItunesCandidates(track);
        List<Lyrics.ScoredLyrics> scored = new ArrayList<>();
        final String key = Settings.SPICYLIRICS_KEY.get();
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

    private record ScoredItem(JSONObject item, int score, boolean exact) {
    }

    /** The community uploader, when the keyless response is a community sync. */
    private record Uploader(String username, @Nullable String url) {
    }
}
