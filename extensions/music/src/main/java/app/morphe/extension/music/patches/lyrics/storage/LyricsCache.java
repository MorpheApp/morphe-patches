/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2269
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.storage;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import app.morphe.extension.music.patches.lyrics.LyricsDirectories;
import app.morphe.extension.music.patches.lyrics.LyricsMatch;
import app.morphe.extension.music.patches.lyrics.derive.LyricsAiEndpointConfig;
import app.morphe.extension.music.patches.lyrics.derive.LyricsAiEndpointConfig.Feature;
import app.morphe.extension.music.patches.lyrics.derive.OpenAIClient;
import app.morphe.extension.music.patches.lyrics.derive.ProcessingProviders;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.LyricsMerge;
import app.morphe.extension.music.patches.lyrics.model.LyricsPreference;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.model.Word;
import app.morphe.extension.music.patches.lyrics.parsers.LRCParser;
import app.morphe.extension.music.patches.lyrics.parsers.TTMLParser;
import app.morphe.extension.music.patches.lyrics.requests.LyricsPlusProvider;
import app.morphe.extension.music.patches.lyrics.requests.LyricsRequests;
import app.morphe.extension.music.patches.lyrics.romanizers.ScriptDetector;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.utils.Folders;
import app.morphe.extension.shared.utils.StreamUtils;

/**
 * Two level lyrics store: an in memory map for the current session, and on disk so that replaying
 * a track needs no network and works when there is none. The disk half is trimmed to a fixed
 * number of entries.
 */
public final class LyricsCache {

    private static final String TTML_FORMAT_TYPE = "ttml";
    private static final int MEMORY_MAX_ENTRIES = 500;

    private static final int DISK_ENTRIES = 5000;

    private static final int TRIM_EVERY_WRITES = 64;
    private static final String HEADER_PROVIDER = "#provider=";
    private static final String HEADER_FETCHED = "#fetched=";
    private static final String HEADER_SYNCED = "#synced=";
    private static final String HEADER_SOURCE_URL = "#sourceUrl=";
    private static final String HEADER_FORMAT_TYPE = "#formatType=";
    /** Named for what it held before writers were split from credits, so old entries still read. */
    private static final String HEADER_CREDITS = "#songwriters=";
    private static final String HEADER_WRITERS = "#writers=";
    private static final String HEADER_ABOUT = "#about=";
    /** Agent ID to display name map, {@code id=name} pairs split by ␟; restored on read. */
    private static final String HEADER_AGENT_NAMES = "#agentNames=";
    /** Separator inside cache headers; no header value may hold a newline. */
    private static final String HEADER_LIST_SEPARATOR = "␟";
    private static final String HEADER_QUERY_TITLE = "#queryTitle=";
    private static final String HEADER_QUERY_ARTIST = "#queryArtist=";
    private static final String HEADER_QUEUE = "#queue=";
    private static final String HEADER_FINGERPRINT = "#fp=";
    private static final String HEADER_VIDEO_ID = "#videoId=";
    private static final String HEADER_TRACK = "#track=";
    private static final String HEADER_CHOSEN = "#chosen=";
    private static final String NOT_FOUND_MARKER = "#notfound";
    private static final String INSTRUMENTAL_MARKER = "#instrumental";
    private static final String RAW_SUFFIX = ".raw";
    /** Story background facts go stale; expire them after seven days. */
    private static final long STORY_TTL_MS = 7L * 24 * 60 * 60 * 1000;
    /** Community lyrics licences require cached responses to be refetched or dropped in 30 days. */
    static final long PROVIDER_TTL_MS = 30L * 24 * 60 * 60 * 1000;
    private static final Map<String, Lyrics> memoryCache = Collections.synchronizedMap(
            Utils.createSizeRestrictedMap(MEMORY_MAX_ENTRIES, true));
    /**
     * The video each entry was stored for, per cache key, mirroring {@link #memoryCache}. Null
     * means the entry was written without one and stays valid for whatever plays next.
     */
    private static final Map<String, String> videoIdByKey =
            Collections.synchronizedMap(new HashMap<>());
    /** When the cached entry was fetched, for providers whose licence caps cache lifetime. */
    private static final Map<String, Long> fetchedAtByKey =
            Collections.synchronizedMap(new HashMap<>());
    private static int writesSinceTrim;

    private LyricsCache() {
    }

    @Nullable
    public static Lyrics get(TrackInfo track, String source, @Nullable String videoId) {
        String key = key(track, source);
        if (needsProviderTtl(source)) {
            Long fetchedAt = fetchedAtByKey.get(key);
            if (fetchedAt != null && System.currentTimeMillis() - fetchedAt > PROVIDER_TTL_MS) {
                memoryCache.remove(key);
                fetchedAtByKey.remove(key);
                File file = cacheFile(key);
                if (file != null && !file.delete()) {
                    Logger.printDebug(() -> "Could not drop expired lyrics cache entry: " + file);
                }
                return null;
            }
        }
        Lyrics lyrics = memoryCache.get(key);
        if (lyrics == null) {
            lyrics = readFromDisk(key);
            if (lyrics != null) {
                memoryCache.put(key, lyrics);
            }
        }
        return sameVideo(videoIdByKey.get(key), videoId) ? lyrics : null;
    }

    public static void put(TrackInfo track, String source, Lyrics lyrics,
                           @Nullable String videoId) {
        String key = key(track, source);
        if (videoId != null && !videoId.isEmpty()) {
            videoIdByKey.put(key, videoId);
        } else {
            videoIdByKey.remove(key);
        }
        memoryCache.put(key, lyrics);
        fetchedAtByKey.put(key, System.currentTimeMillis());
        writeToDisk(key, lyrics);
        discardEmbedded(key);
        writeEmbedded(key, lyrics);
    }

    /** Drops the parsed lyrics, so they are read from disk again with the current settings. */
    public static void clearMemory() {
        memoryCache.clear();
    }

    /** Only SpicyLyrics' terms cap how long a fetched response may be kept (30 days). */
    static boolean needsProviderTtl(@Nullable String provider) {
        return LyricsMatch.isSpicyLyricsName(provider);
    }

    /**
     * Whether an entry stored for {@code storedVideoId} may answer the video that plays now.
     * The same metadata is served by more than one upload, and the providers keyed by video id
     * would otherwise hand back the lyrics of the one that stopped playing.
     */
    private static boolean sameVideo(@Nullable String storedVideoId,
                                     @Nullable String videoId) {
        if (videoId == null || videoId.isEmpty()) {
            return true;
        }
        return storedVideoId == null || storedVideoId.equals(videoId);
    }

    private static void writeEmbedded(String key, Lyrics lyrics) {
        if (LyricsMerge.hasText(lyrics.romanization())) {
            writeLyricsLineList(embeddedRomanizationFile(key), lyrics.romanization());
        }
        writeEmbeddedTranslations(key, lyrics.translations());
    }

    /**
     * Drops the sidecars a previous write left under the key. They describe the lines that
     * write held, so one that survives into a different set of lines would be read back as
     * if it belonged to it.
     */
    private static void discardEmbedded(String key) {
        discardEmbeddedFile(embeddedRomanizationFile(key));
        for (String language : embeddedTranslationLanguages(key)) {
            discardEmbeddedFile(embeddedTranslationsFile(key, language));
        }
    }

    private static void discardEmbeddedFile(@Nullable File file) {
        if (file != null && file.exists()) {
            discard(file);
        }
    }

    /** Removes the saved preference and its sidecars for both the video and track keys. */
    public static void deletePreference(@Nullable String videoId, TrackInfo track) {
        File videoFile = preferenceFile(videoId, track);
        File trackFile = preferenceFile(null, track);
        discardEmbedded(preferenceKey(videoId, track));
        final boolean separate = trackFile != null && !trackFile.equals(videoFile);
        if (separate) {
            discardEmbedded(preferenceKey(null, track));
        }
        if (videoFile != null) {
            Utils.deleteQuietly(videoFile);
        }
        if (separate && trackFile != null) {
            Utils.deleteQuietly(trackFile);
        }
        noteCacheWrite();
    }

    /**
     * The lyric the user landed on for this track, the order the remaining candidates were
     * left in, and the custom search terms that produced them. Read on a background thread.
     */
    @Nullable
    public static LyricsPreference getPreference(@Nullable String videoId, TrackInfo track) {
        File videoFile = preferenceFile(videoId, track);
        File trackFile = preferenceFile(null, track);
        File file = (videoFile != null && videoFile.exists()) ? videoFile : trackFile;
        if (file == null || !file.exists()) {
            Logger.printInfo(() -> "LyricsPref read miss: videoId=" + videoId
                    + " videoFile=" + name(videoFile) + " trackFile=" + name(file));
            return null;
        }
        File source = file;
        Logger.printInfo(() -> "LyricsPref read: " + source.getName());

        LyricsPreference preference = readPreferenceFile(source,
                source.equals(trackFile) ? preferenceKey(null, track) : preferenceKey(videoId, track));
        if (preference == null || !sameVideo(preference.videoId(), videoId)) {
            return null;
        }
        String expectedKey = trackKey(track);
        if (preference.trackKey() != null && !preference.trackKey().equals(expectedKey)) {
            if (!source.equals(videoFile) || trackFile == null || !trackFile.exists()
                    || trackFile.equals(videoFile)) {
                return null;
            }
            preference = readPreferenceFile(trackFile, preferenceKey(null, track));
            if (preference == null || !sameVideo(preference.videoId(), videoId)) {
                return null;
            }
            if (preference.trackKey() != null && !preference.trackKey().equals(expectedKey)) {
                return null;
            }
        }
        return preference;
    }

    @Nullable
    private static LyricsPreference readPreferenceFile(File file, String prefKey) {
        try {
            List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
            if (lines.isEmpty()) {
                return null;
            }

            String queryTitle = null;
            String queryArtist = null;
            String fingerprint = null;
            String storedTrackKey = null;
            String videoId = null;
            Boolean chosen = null;
            List<String> queue = new ArrayList<>();
            int contentStart = 0;

            for (String line : lines) {
                if (line.equals(NOT_FOUND_MARKER)) {
                    return null;
                }
                if (line.startsWith(HEADER_QUERY_TITLE)) {
                    queryTitle = emptyToNull(line.substring(HEADER_QUERY_TITLE.length()));
                } else if (line.startsWith(HEADER_QUERY_ARTIST)) {
                    queryArtist = emptyToNull(line.substring(HEADER_QUERY_ARTIST.length()));
                } else if (line.startsWith(HEADER_QUEUE)) {
                    String value = emptyToNull(line.substring(HEADER_QUEUE.length()));
                    if (value != null) {
                        queue.add(value);
                    }
                } else if (line.startsWith(HEADER_FINGERPRINT)) {
                    fingerprint = emptyToNull(line.substring(HEADER_FINGERPRINT.length()));
                } else if (line.startsWith(HEADER_VIDEO_ID)) {
                    videoId = emptyToNull(line.substring(HEADER_VIDEO_ID.length()));
                } else if (line.startsWith(HEADER_TRACK)) {
                    storedTrackKey = emptyToNull(line.substring(HEADER_TRACK.length()));
                } else if (line.startsWith(HEADER_CHOSEN)) {
                    chosen = Boolean.valueOf(line.substring(HEADER_CHOSEN.length()));
                } else {
                    // The lyric's own headers and its content start here.
                    break;
                }
                contentStart++;
            }

            Lyrics preferred = parseContent(file, lines, contentStart, prefKey);
            if (preferred == null || preferred == Lyrics.NOT_FOUND) {
                return null;
            }
            if (chosen == null) {
                // Older files do not say it. Without search terms and other candidates there was
                // nothing to pick from.
                chosen = queryTitle != null || !queue.isEmpty();
            }
            return new LyricsPreference(queryTitle, queryArtist, preferred,
                    List.copyOf(queue), fingerprint, storedTrackKey, videoId, chosen);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not read the lyrics preference", ex);
            return null;
        }
    }

    /**
     * Stores what the user picked for this track, read and written on a background thread. The
     * lyric is written under the video id, which one playback never changes, and again under the
     * track alone, which answers before the video id is known. Both name the video they were
     * written for, so neither answers a different upload of the same metadata.
     */
    public static void putPreference(@Nullable String videoId, TrackInfo track,
                                     @Nullable String queryTitle,
                                     @Nullable String queryArtist, Lyrics preferred,
                                     List<String> queue, @Nullable String fingerprint,
                                     boolean chosenByUser) {
        File file = preferenceFile(videoId, track);
        File fileByTrack = preferenceFile(null, track);
        if ((file == null && fileByTrack == null) || preferred == null
                || preferred == Lyrics.NOT_FOUND || preferred.isEmpty()) {
            return;
        }

        try {
            List<String> fileLines = new ArrayList<>();
            fileLines.add(HEADER_TRACK + trackKey(track));
            if (queryTitle != null && !queryTitle.isEmpty()) {
                fileLines.add(HEADER_QUERY_TITLE + queryTitle);
            }
            if (queryArtist != null && !queryArtist.isEmpty()) {
                fileLines.add(HEADER_QUERY_ARTIST + queryArtist);
            }
            for (String queueEntry : queue) {
                fileLines.add(HEADER_QUEUE + queueEntry);
            }
            if (fingerprint != null && !fingerprint.isEmpty()) {
                fileLines.add(HEADER_FINGERPRINT + fingerprint);
            }
            fileLines.add(HEADER_CHOSEN + chosenByUser);
            appendLyrics(fileLines, preferred, videoId);

            writePreference(videoId, track, file, fileLines, preferred);
            if (fileByTrack != null && !fileByTrack.equals(file)) {
                writePreference(null, track, fileByTrack, fileLines, preferred);
            }
            noteCacheWrite();
        } catch (Exception ex) {
            Logger.printInfo(() -> "Could not write the lyrics preference", ex);
        }
    }

    private static void appendVideoId(List<String> fileLines, @Nullable String videoId) {
        if (videoId != null && !videoId.isEmpty()) {
            fileLines.add(HEADER_VIDEO_ID + videoId);
        }
    }

    /**
     * Writes the preference file and the translations and romanization that go with it. The
     * sidecars are dropped first. If writing stops after the file, the content is left without
     * them instead of with the ones of an older, differently filtered lyric.
     */
    private static void writePreference(@Nullable String videoId, TrackInfo track,
                                        @Nullable File file, List<String> fileLines,
                                        Lyrics preferred) throws IOException {
        if (file == null) {
            return;
        }
        String prefKey = preferenceKey(videoId, track);
        discardEmbedded(prefKey);
        writePreferenceFile(file, fileLines);
        writeRaw(file, preferred.rawFormat());
        writeEmbedded(prefKey, preferred);
    }

    private static void writePreferenceFile(@Nullable File file, List<String> fileLines)
            throws IOException {
        if (file == null) {
            return;
        }
        Files.write(file.toPath(), fileLines, StandardCharsets.UTF_8);
        Logger.printInfo(() -> "LyricsPref wrote: " + file.getName()
                + " lines=" + fileLines.size());
    }

    /** Appends the lyrics of a track to a cache file, provider headers first. */
    static void appendLyrics(List<String> fileLines, Lyrics lyrics,
                             @Nullable String videoId) {
        appendVideoId(fileLines, videoId);
        fileLines.add(HEADER_PROVIDER + lyrics.providerName());
        fileLines.add(HEADER_FETCHED + System.currentTimeMillis());
        fileLines.add(HEADER_SYNCED + lyrics.synced());
        if (lyrics.sourceUrl() != null) {
            fileLines.add(HEADER_SOURCE_URL + lyrics.sourceUrl());
        }
        if (lyrics.formatType() != null) {
            fileLines.add(HEADER_FORMAT_TYPE + lyrics.formatType());
        }
        if (lyrics.songwriters() != null && !lyrics.songwriters().isEmpty()) {
            fileLines.add(HEADER_WRITERS + String.join("␟", lyrics.songwriters()));
        }
        if (lyrics.credits() != null && !lyrics.credits().isEmpty()) {
            fileLines.add(HEADER_CREDITS + String.join("␟", lyrics.credits()));
        }
        // Paragraphs split on a character no line can hold: an unescaped newline would end
        // the headers and the description would read back as lyrics.
        if (lyrics.about() != null && !lyrics.about().isEmpty()) {
            fileLines.add(HEADER_ABOUT + lyrics.about().replace("\n", "␟"));
        }
        // TTML restores agents from raw, but LRC/non-TTML rebuilds would drop the map; persist it.
        String agentNames = formatAgentNames(lyrics.agentNames());
        if (agentNames != null) {
            fileLines.add(HEADER_AGENT_NAMES + agentNames);
        }
        // Unsynced lyrics are bare text and the section label is not part of it: the parser
        // moved it into LyricsLine.songPart(), so it is written back as its own heading line
        // before each section's first line, the shape parsePlain reads.
        String pendingPart = null;
        for (LyricsLine line : lyrics.lines()) {
            if (lyrics.synced()) {
                fileLines.add(LRCParser.formatLine(line));
                continue;
            }
            String songPart = line.songPart();
            if (songPart != null && !songPart.isEmpty() && !songPart.equals(pendingPart)) {
                fileLines.add("[" + songPart + "]");
                pendingPart = songPart;
            }
            fileLines.add(line.text());
        }
    }

    private static String name(@Nullable File file) {
        return file == null ? "null" : file.getName();
    }

    @Nullable
    private static List<String> sanitizeTranslationList(@Nullable List<String> list, @Nullable File file) {
        if (list == null) return null;
        boolean anyMeaningful = false;
        List<String> sanitized = new ArrayList<>(list.size());
        for (String s : list) {
            if (s == null || OpenAIClient.isSkipToken(s)) {
                sanitized.add("");
            } else {
                sanitized.add(s);
                anyMeaningful = true;
            }
        }
        if (!anyMeaningful) {
            if (file != null) discard(file);
            return null;
        }
        return sanitized;
    }

    @Nullable
    public static List<String> getTranslation(TrackInfo track,
                                              String source,
                                              String language,
                                              List<String> sourceLines) {
        File file = translationFile(track, source, language, sourceLines);
        List<String> raw = readStringList(file, sourceLines);
        return sanitizeTranslationList(raw, file);
    }

    public static void putTranslation(TrackInfo track,
                                      String source,
                                      String language,
                                      List<String> sourceLines,
                                      List<String> lines) {
        File file = translationFile(track, source, language, sourceLines);
        List<String> clean = sanitizeTranslationList(lines, null);
        if (clean != null) {
            writeStringList(file, clean);
        } else if (file != null) {
            discard(file);
        }
    }

    @Nullable
    public static List<String> getTranslationAI(TrackInfo track, String source,
                                                String language, List<String> sourceLines, @Nullable String provider) {
        File file = aiTranslationFile(track, source, language, sourceLines, provider);
        List<String> raw = readStringList(file, sourceLines);
        return sanitizeTranslationList(raw, file);
    }

    public static void putTranslationAI(TrackInfo track, String source,
                                        String language, List<String> sourceLines, List<String> lines,
                                        @Nullable String provider) {
        File file = aiTranslationFile(track, source, language, sourceLines, provider);
        List<String> clean = sanitizeTranslationList(lines, null);
        if (clean != null) {
            writeStringList(file, clean);
        } else if (file != null) {
            discard(file);
        }
    }

    @Nullable
    public static List<String> getSectionAI(TrackInfo track, String source,
                                            List<String> sourceLines) {
        return readStringList(aiSectionFile(track, source, sourceLines), sourceLines);
    }

    public static void putSectionAI(TrackInfo track, String source,
                                    List<String> sourceLines, List<String> sections) {
        writeStringList(aiSectionFile(track, source, sourceLines), sections);
    }

    @Nullable
    public static String getCardAi(TrackInfo track, String kind, String language,
                                   String prompt, List<String> sourceLines) {
        File file = cardAiFile(track, kind, language, prompt, sourceLines);
        if (file == null || !file.isFile()) {
            return null;
        }
        try (BufferedReader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            String json = reader.readLine();
            if (json == null || json.trim().isEmpty()) {
                return null;
            }
            json = json.trim();
            if ("story".equals(kind)) {
                long ts = new org.json.JSONObject(json).optLong("ts", 0L);
                if (ts > 0 && System.currentTimeMillis() - ts > STORY_TTL_MS) {
                    return null;
                }
            }
            return json;
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not read card AI cache", ex);
            return null;
        }
    }

    public static void putCardAi(TrackInfo track, String kind, String language,
                                 String prompt, List<String> sourceLines, String json) {
        File file = cardAiFile(track, kind, language, prompt, sourceLines);
        if (file == null || json == null) {
            return;
        }
        try (java.io.BufferedWriter writer = Files.newBufferedWriter(
                file.toPath(), StandardCharsets.UTF_8)) {
            writer.write(json);
        } catch (IOException ex) {
            Logger.printDebug(() -> "Could not write card AI cache", ex);
        }
    }

    @Nullable
    private static File cardAiFile(TrackInfo track, String kind, String language,
                                   String prompt, List<String> sourceLines) {
        File directory = offlineDirectory();
        if (directory == null) {
            return null;
        }
        LyricsAiEndpointConfig.Endpoint endpoint =
                LyricsAiEndpointConfig.effective(Feature.SHARE);
        String config = endpoint.model() + '\n'
                + endpoint.baseUrl() + '\n'
                + (language == null ? "" : language) + '\n'
                + (prompt == null ? "" : prompt);
        return new File(directory,
                Integer.toHexString(key(track, "cardai-" + kind).hashCode())
                        + "-" + Integer.toHexString(config.hashCode())
                        + "-" + contentKey(sourceLines)
                        + ".cardai.txt");
    }

    @Nullable
    public static List<LyricsLine> getRomanization(TrackInfo track,
                                                   String source,
                                                   List<String> sourceLines) {
        return readLyricsLineList(romanizationFile(track, source, sourceLines), sourceLines);
    }

    public static void putRomanization(TrackInfo track,
                                       String source,
                                       List<String> sourceLines,
                                       List<LyricsLine> lines) {
        writeLyricsLineList(romanizationFile(track, source, sourceLines), lines);
    }

    /** Reads cached word-synced Google romanization lines (line text + per-word readings). */
    @Nullable
    public static List<LyricsLine> getWordRomanization(TrackInfo track,
                                                       String source,
                                                       List<String> sourceLines,
                                                       List<LyricsLine> origLines) {
        File file = wordRomanizationFile(track, source, sourceLines);
        List<String> raw = readStringList(file, sourceLines);
        if (raw == null || raw.size() != origLines.size()) {
            return null;
        }
        List<LyricsLine> restored = new ArrayList<>(origLines.size());
        for (int i = 0; i < origLines.size(); i++) {
            LyricsLine orig = origLines.get(i);
            String row = raw.get(i);
            int tab = row.indexOf('\t');
            String lineText = tab >= 0 ? row.substring(0, tab) : row;
            List<Word> origWords = orig.words();
            if (origWords.isEmpty()) {
                restored.add(orig.withText(lineText, Collections.emptyList()));
                continue;
            }
            if (tab < 0) {
                discard(file);
                return null;
            }
            String[] wordRomajis = row.substring(tab + 1).split("␟", -1);
            if (wordRomajis.length != origWords.size()) {
                discard(file);
                return null;
            }
            List<Word> words = new ArrayList<>(origWords.size());
            for (int w = 0; w < origWords.size(); w++) {
                Word ow = origWords.get(w);
                words.add(ow.withRomaji(wordRomajis[w]));
            }
            restored.add(orig.withText(lineText, words));
        }
        return restored;
    }

    /** Writes word-synced Google romanization lines so replays skip extra network lookups. */
    public static void putWordRomanization(TrackInfo track,
                                           String source,
                                           List<String> sourceLines,
                                           List<LyricsLine> lines) {
        File file = wordRomanizationFile(track, source, sourceLines);
        if (file == null || lines.size() != sourceLines.size()) {
            return;
        }
        List<String> rows = new ArrayList<>(lines.size());
        for (LyricsLine line : lines) {
            StringBuilder row = new StringBuilder();
            row.append(sanitizeSingleLine(line.text()).replace('\t', ' '));
            List<Word> words = line.words();
            if (!words.isEmpty()) {
                row.append('\t');
                for (int w = 0; w < words.size(); w++) {
                    if (w > 0) row.append('␟');
                    String rom = words.get(w).romaji();
                    row.append(sanitizeSingleLine(rom).replace('\t', ' ').replace('␟', ' '));
                }
            }
            rows.add(row.toString());
        }
        writeStringList(file, rows);
    }

    @Nullable
    public static List<LyricsLine> getRomanizationAI(TrackInfo track, String source,
                                                     List<String> sourceLines, @Nullable String provider) {
        return readLyricsLineList(
                aiRomanizationFile(track, source, sourceLines, provider), sourceLines);
    }

    public static void putRomanizationAI(TrackInfo track, String source,
                                         List<String> sourceLines, List<LyricsLine> lines, @Nullable String provider) {
        writeLyricsLineList(
                aiRomanizationFile(track, source, sourceLines, provider), lines);
    }

    @Nullable
    public static List<String> getRubyAI(TrackInfo track, String source,
                                         List<String> sourceLines, @Nullable String provider) {
        return readStringList(aiRubyFile(track, source, sourceLines, provider), sourceLines);
    }

    public static void putRubyAI(TrackInfo track, String source,
                                 List<String> sourceLines, List<String> lines,
                                 @Nullable String provider) {
        writeStringList(aiRubyFile(track, source, sourceLines, provider), lines);
    }

    @Nullable
    private static List<String> readStringList(@Nullable File file, List<String> sourceLines) {
        return readCachedLines(file, sourceLines.size(),
                "Could not read string list from cache", Function.identity());
    }

    private static String sanitizeSingleLine(@Nullable String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        if (value.indexOf('\n') < 0 && value.indexOf('\r') < 0) {
            return value;
        }
        return value.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ');
    }

    private static void writeStringList(@Nullable File file, List<String> lines) {
        if (file == null) {
            return;
        }
        try {
            List<String> clean = new ArrayList<>(lines.size());
            for (String line : lines) {
                clean.add(sanitizeSingleLine(line));
            }
            Files.write(file.toPath(), clean, StandardCharsets.UTF_8);
            noteCacheWrite();
        } catch (IOException ex) {
            Logger.printInfo(() -> "Could not write cache", ex);
        }
    }

    @Nullable
    private static List<LyricsLine> readLyricsLineList(@Nullable File file,
                                                       List<String> sourceLines) {
        return readCachedLines(file, sourceLines.size(),
                "Could not read lyrics line list from cache",
                line -> new LyricsLine(LyricsLine.NO_TIME, line));
    }

    /**
     * Reads a derived list that must line up with the lyrics it was computed for, dropping
     * the entry when the file holds a different number of lines.
     */
    @Nullable
    private static <T> List<T> readCachedLines(@Nullable File file, int expectedCount,
                                               String logTag, Function<String, T> mapper) {
        if (file == null || !file.exists()) {
            return null;
        }
        try {
            List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
            if (lines.size() != expectedCount) {
                discard(file);
                return null;
            }
            List<T> result = new ArrayList<>(lines.size());
            for (String line : lines) {
                result.add(mapper.apply(line));
            }
            return result;
        } catch (Exception ex) {
            Logger.printDebug(() -> logTag, ex);
            return null;
        }
    }

    /** Removes a derived entry that no longer matches the lyrics it was computed for. */
    private static void discard(File file) {
        if (file.delete()) {
            Logger.printDebug(() -> "Dropped a stale lyrics cache entry: " + file);
        }
    }

    static void writeLyricsLineList(@Nullable File file, List<LyricsLine> lines) {
        if (file == null) {
            return;
        }
        try {
            List<String> fileLines = new ArrayList<>(lines.size());
            for (LyricsLine line : lines) {
                fileLines.add(sanitizeSingleLine(line.text()));
            }
            Files.write(file.toPath(), fileLines, StandardCharsets.UTF_8);
            noteCacheWrite();
        } catch (IOException ex) {
            Logger.printDebug(() -> "Could not write cache", ex);
        }
    }

    @Nullable
    private static File translationFile(TrackInfo track, String source, String language,
                                        List<String> sourceLines) {
        return derivedCacheFile(track, source, "." + language + ".txt", sourceLines);
    }

    @Nullable
    private static File romanizationFile(TrackInfo track, String source, List<String> sourceLines) {
        return romanizationFile(track, source, ".rom", sourceLines);
    }

    @Nullable
    private static File wordRomanizationFile(TrackInfo track, String source, List<String> sourceLines) {
        return romanizationFile(track, source, ".wrom", sourceLines);
    }

    @Nullable
    private static File romanizationFile(TrackInfo track, String source, String suffix, List<String> sourceLines) {
        // Only a chosen language changes the result, so "automatic" keeps the file it had.
        String language = LyricsRequests.isDefaultRomanizationLanguage()
                ? "" : "." + Settings.LYRICS_ROMANIZE_LANGUAGE.get().toLowerCase(Locale.ROOT);
        return derivedCacheFile(track, source, suffix + language + ".txt", sourceLines);
    }

    @Nullable
    private static File aiTranslationFile(TrackInfo track, String source, String language,
                                          List<String> sourceLines, @Nullable String provider) {
        // A result cached from one provider must not be read back as another provider's answer.
        String providerPrefix = provider == null ? "" : provider + ".";
        return derivedCacheFile(track, source,
                ".ai." + providerPrefix
                        + aiConfigKey(Feature.TRANSLATION, Settings.LYRICS_AI_TRANSLATION_PROMPT.get(),
                                provider)
                        + "." + language + ".txt", sourceLines);
    }

    @Nullable
    private static File aiSectionFile(TrackInfo track, String source,
                                      List<String> sourceLines) {
        return derivedCacheFile(track, source,
                ".ai." + aiConfigKey(Feature.SECTION, Settings.LYRICS_AI_SECTION_PROMPT.get()) + ".sec.txt",
                sourceLines);
    }

    @Nullable
    private static File aiRomanizationFile(TrackInfo track, String source,
                                           List<String> sourceLines, @Nullable String provider) {
        // The prompt names the target language, so one file per language is needed. The
        // provider is in the name because each provider answers with its own model.
        String providerPrefix = provider == null ? "" : provider + ".";
        return derivedCacheFile(track, source,
                ".ai." + providerPrefix
                        + aiConfigKey(Feature.ROMANIZATION, Settings.LYRICS_AI_ROMANIZATION_PROMPT.get(),
                                provider)
                        + ".rom." + LyricsRequests.romanizationLanguage() + ".txt", sourceLines);
    }

    @Nullable
    private static File aiRubyFile(TrackInfo track, String source,
                                   List<String> sourceLines, @Nullable String provider) {
        String providerPrefix = provider == null ? "" : provider + ".";
        return derivedCacheFile(track, source,
                ".ai." + providerPrefix
                        + aiConfigKey(Feature.ROMANIZATION, Settings.LYRICS_AI_RUBY_PROMPT.get())
                        + ".ruby." + LyricsRequests.rubyLanguage() + ".txt", sourceLines);
    }

    private static String aiConfigKey(Feature feature, String prompt) {
        return aiConfigKey(feature, prompt, null);
    }

    private static String aiConfigKey(Feature feature, String prompt, @Nullable String provider) {
        String config;
        if (ProcessingProviders.GEMINI_NANO.equals(provider)) {
            // On-device results must not change key when the user edits a cloud endpoint that
            // they never used for this provider. The provider prefix already isolates the file.
            config = "gemini_nano\n" + prompt;
        } else {
            LyricsAiEndpointConfig.Endpoint endpoint = LyricsAiEndpointConfig.effective(feature);
            config = endpoint.baseUrl() + '\n'
                    + endpoint.model() + '\n'
                    + (endpoint.protocol() == null ? "openai_compatible" : endpoint.protocol().persistedId) + '\n'
                    + prompt;
        }
        return Integer.toHexString(config.hashCode());
    }

    @Nullable
    private static File derivedCacheFile(TrackInfo track, String source, String suffix,
                                         List<String> sourceLines) {
        File directory = offlineDirectory();
        if (directory == null) {
            return null;
        }
        return new File(directory,
                Integer.toHexString(key(track, source).hashCode())
                        + "-" + contentKey(sourceLines) + suffix);
    }

    private static String contentKey(List<String> sourceLines) {
        long hash = 0xcbf29ce484222325L;
        for (String line : sourceLines) {
            if (line != null) {
                for (int i = 0; i < line.length(); i++) {
                    hash = (hash ^ line.charAt(i)) * 0x100000001b3L;
                }
            }
            hash = (hash ^ '\n') * 0x100000001b3L;
        }
        return Long.toHexString(hash);
    }

    @Nullable
    private static File embeddedRomanizationFile(String key) {
        File directory = offlineDirectory();
        if (directory == null) {
            return null;
        }
        return new File(directory, Integer.toHexString(key.hashCode()) + ".rombed.txt");
    }

    @Nullable
    private static File embeddedTranslationsFile(String key, String language) {
        File directory = offlineDirectory();
        if (directory == null) {
            return null;
        }
        return new File(directory, Integer.toHexString(key.hashCode())
                + ".trans." + sanitizeFileComponent(language) + ".txt");
    }

    static String sanitizeFileComponent(String value) {
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            sb.append(Character.isLetterOrDigit(c) || c == '-' ? c : '_');
        }
        return Utils.isEmpty(sb) ? "und" : sb.toString();
    }

    @Nullable
    private static Map<String, List<LyricsLine>> readEmbeddedTranslations(String key) {
        Map<String, List<LyricsLine>> result = new HashMap<>();
        for (String language : embeddedTranslationLanguages(key)) {
            File file = embeddedTranslationsFile(key, language);
            List<LyricsLine> lines = readUntimedLines(file);
            if (lines != null) {
                result.put(language, lines);
            }
        }
        return result.isEmpty() ? null : result;
    }

    private static List<String> embeddedTranslationLanguages(String key) {
        File directory = offlineDirectory();
        if (directory == null) {
            return List.of();
        }
        String prefix = Integer.toHexString(key.hashCode()) + ".trans.";
        List<String> languages = new ArrayList<>();
        for (File file : Folders.list(directory, name -> name.startsWith(prefix) && name.endsWith(".txt"))) {
            String name = file.getName();
            languages.add(name.substring(prefix.length(), name.length() - ".txt".length()));
        }
        return languages;
    }

    private static void writeEmbeddedTranslations(String key,
                                                  @Nullable Map<String, List<LyricsLine>> translations) {
        if (translations == null) {
            return;
        }
        for (Map.Entry<String, List<LyricsLine>> entry : translations.entrySet()) {
            List<LyricsLine> lines = entry.getValue();
            if (!LyricsMerge.hasText(lines)) {
                continue;
            }
            writeLyricsLineList(embeddedTranslationsFile(key, entry.getKey()), lines);
        }
    }

    @Nullable
    private static List<LyricsLine> readEmbeddedRomanization(String key) {
        return readUntimedLines(embeddedRomanizationFile(key));
    }

    /**
     * The lines of a file that holds a translation or romanization saved along with its lyrics,
     * or null if there is none.
     */
    @Nullable
    static List<LyricsLine> readUntimedLines(@Nullable File file) {
        if (file == null || !file.isFile()) {
            return null;
        }
        try {
            List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
            if (lines.isEmpty()) {
                return null;
            }
            List<LyricsLine> result = new ArrayList<>(lines.size());
            for (String line : lines) {
                result.add(new LyricsLine(LyricsLine.NO_TIME, line));
            }
            return result;
        } catch (IOException ex) {
            Logger.printDebug(() -> "Could not read lyrics lines: " + file.getName(), ex);
            return null;
        }
    }

    /**
     * Cache key that also captures the chosen lyrics source, so that switching
     * the source (for example to QQ or NetEase) forces a fresh fetch instead of
     * returning lyrics cached under a different source.
     */
    private static String key(TrackInfo track, String source) {
        // Retry YouTube Music lookups that failed when the request included account headers.
        String revision = "YTMusic".equals(source) ? "|2" : "";
        return track.cacheKey() + "|" + source + revision;
    }

    private static String trackKey(TrackInfo track) {
        return track.artist() + "␟" + track.title();
    }

    @Nullable
    private static Lyrics readFromDisk(String key) {
        File file = cacheFile(key);
        if (file == null || !file.exists()) {
            return null;
        }

        try {
            List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
            if (lines.isEmpty()) {
                return null;
            }

            Header header = parseHeaders(lines, 0);
            if (header.fetchedAt() > 0) {
                fetchedAtByKey.put(key, header.fetchedAt());
                if (needsProviderTtl(header.provider())
                        && System.currentTimeMillis() - header.fetchedAt() > PROVIDER_TTL_MS) {
                    discard(file);
                    fetchedAtByKey.remove(key);
                    return null;
                }
            }
            if (header.videoId() != null) {
                videoIdByKey.put(key, header.videoId());
            }
            if (header.notFound()) {
                return lines.get(header.contentStart()).equals(INSTRUMENTAL_MARKER)
                        ? Lyrics.INSTRUMENTAL : Lyrics.NOT_FOUND;
            }

            String content = String.join("\n",
                    lines.subList(header.contentStart(), lines.size()));
            Lyrics lyrics = parseContentLines(content, header.synced(), header.provider(),
                    header.songwriters(), header.credits(), header.sourceUrl(), header.formatType(), readRaw(file),
                    key, header.about(), header.agentNames());
            if (lyrics != null && isCorruptedPetitLyrics(header.provider(), lyrics)) {
                discard(file);
                return null;
            }
            return lyrics;
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not read lyrics from disk cache", ex);
            return null;
        }
    }

    private static boolean isCorruptedPetitLyrics(@Nullable String provider, Lyrics lyrics) {
        if (provider == null || (!provider.equalsIgnoreCase("PetitLyrics") && !provider.toLowerCase(Locale.ROOT).contains("petitlyrics"))) {
            return false;
        }
        int singleLetterTokens = 0;
        int totalTokens = 0;
        for (LyricsLine line : lyrics.lines()) {
            if (line.words() != null && !line.words().isEmpty()) {
                for (Word w : line.words()) {
                    String wt = w.text();
                    if (wt != null && !wt.isEmpty()) {
                        totalTokens++;
                        if (wt.length() == 1 && Character.isLetter(wt.charAt(0))
                                && !ScriptDetector.containsUnspaced(wt)) {
                            singleLetterTokens++;
                        }
                    }
                }
            }
        }
        return totalTokens >= 8 && ((float) singleLetterTokens / totalTokens) > 0.35f;
    }

    @Nullable
    private static Lyrics parseContent(File file, List<String> lines, int contentStart,
                                       String sidecarKey) {
        Header header = parseHeaders(lines, contentStart);
        String content = String.join("\n",
                lines.subList(header.contentStart(), lines.size()));
        return parseContentLines(content, header.synced(), header.provider(),
                header.songwriters(), header.credits(), header.sourceUrl(), header.formatType(), readRaw(file),
                sidecarKey, header.about(), header.agentNames());
    }

    static Header parseHeaders(List<String> lines, int from) {
        String provider = "";
        boolean synced = false;
        String sourceUrl = null;
        String formatType = null;
        List<String> songwriters = null;
        List<String> credits = null;
        String about = null;
        Map<String, String> agentNames = null;
        String videoId = null;
        long fetchedAt = -1;
        int contentStart = from;
        boolean notFound = false;

        for (int i = from; i < lines.size(); i++) {
            String line = lines.get(i);
            if (isNoLyricsMarker(line)) {
                notFound = true;
                contentStart = i;
                break;
            }
            if (line.startsWith(HEADER_PROVIDER)) {
                provider = line.substring(HEADER_PROVIDER.length());
            } else if (line.startsWith(HEADER_FETCHED)) {
                try {
                    fetchedAt = Long.parseLong(line.substring(HEADER_FETCHED.length()).trim());
                } catch (NumberFormatException ex) {
                    Logger.printDebug(() -> "Unreadable fetch time in lyrics cache: " + line, ex);
                }
            } else if (line.startsWith(HEADER_SYNCED)) {
                synced = Boolean.parseBoolean(line.substring(HEADER_SYNCED.length()));
            } else if (line.startsWith(HEADER_VIDEO_ID)) {
                videoId = emptyToNull(line.substring(HEADER_VIDEO_ID.length()));
            } else if (line.startsWith(HEADER_SOURCE_URL)) {
                sourceUrl = emptyToNull(line.substring(HEADER_SOURCE_URL.length()));
            } else if (line.startsWith(HEADER_FORMAT_TYPE)) {
                formatType = emptyToNull(line.substring(HEADER_FORMAT_TYPE.length()));
            } else if (line.startsWith(HEADER_WRITERS)) {
                songwriters = parseListHeader(line.substring(HEADER_WRITERS.length()));
            } else if (line.startsWith(HEADER_CREDITS)) {
                credits = parseListHeader(line.substring(HEADER_CREDITS.length()));
            } else if (line.startsWith(HEADER_ABOUT)) {
                String value = line.substring(HEADER_ABOUT.length());
                if (!value.isEmpty()) {
                    about = value.replace('␟', '\n');
                }
            } else if (line.startsWith(HEADER_AGENT_NAMES)) {
                agentNames = parseAgentNames(line.substring(HEADER_AGENT_NAMES.length()));
            } else {
                contentStart = i;
                break;
            }
            contentStart = i + 1;
        }
        return new Header(notFound, provider, synced, sourceUrl, formatType, songwriters, credits,
                about, agentNames, videoId, fetchedAt, contentStart);
    }

    @Nullable
    private static List<String> parseListHeader(String value) {
        List<String> entries = new ArrayList<>();
        for (String entry : value.split("␟")) {
            if (!entry.isEmpty()) {
                entries.add(entry);
            }
        }
        return entries.isEmpty() ? null : entries;
    }

    /**
     * Encodes an agent ID to display name map as {@code id=name} pairs split by ␟.
     * Keys and values are single-line and cannot hold ␟ or {@code =}; keys are agent IDs,
     * which TTML xml:id and LRC agent markers already keep free of those.
     */
    @Nullable
    private static String formatAgentNames(@Nullable Map<String, String> agentNames) {
        if (agentNames == null || agentNames.isEmpty()) {
            return null;
        }
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, String> entry : agentNames.entrySet()) {
            String key = sanitizeAgentName(entry.getKey());
            if (key.isEmpty()) {
                continue;
            }
            if (out.length() > 0) {
                out.append(HEADER_LIST_SEPARATOR);
            }
            out.append(key).append('=').append(sanitizeAgentName(entry.getValue()));
        }
        return out.length() == 0 ? null : out.toString();
    }

    /** Reads back {@link #formatAgentNames}; unknown/old entries are simply absent. */
    @Nullable
    private static Map<String, String> parseAgentNames(String value) {
        Map<String, String> agentNames = null;
        for (String entry : value.split(HEADER_LIST_SEPARATOR, -1)) {
            if (entry.isEmpty()) {
                continue;
            }
            int eq = entry.indexOf('=');
            String key = eq >= 0 ? entry.substring(0, eq) : entry;
            String name = eq >= 0 ? entry.substring(eq + 1) : "";
            if (key.isEmpty()) {
                continue;
            }
            if (agentNames == null) {
                agentNames = new java.util.LinkedHashMap<>();
            }
            agentNames.put(key, name);
        }
        return agentNames;
    }

    private static String sanitizeAgentName(@Nullable String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        return value.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ')
                .replace(HEADER_LIST_SEPARATOR, " ").replace("=", " ").trim();
    }

    /** Whether {@link #parseRawFormat} reads the format, which holds the translations as well. */
    private static boolean isRawFormatParsed(@Nullable String formatType) {
        return TTML_FORMAT_TYPE.equals(formatType) || LyricsPlusProvider.FORMAT_TYPE.equals(formatType);
    }

    /**
     * An LRC line cannot hold a reading on the word or the reading keyed by language, and both are
     * gone for good once written as one. Reading what the provider sent brings them back.
     *
     * @return Null if the lyrics have to be read from the LRC lines.
     */
    @Nullable
    static Lyrics parseRawFormat(@Nullable String rawFormat, @Nullable String formatType,
                                 String provider, @Nullable String sourceUrl) {
        if (rawFormat == null || rawFormat.isEmpty() || !isRawFormatParsed(formatType)) {
            return null;
        }
        try {
            Lyrics lyrics = TTML_FORMAT_TYPE.equals(formatType)
                    ? TTMLParser.ttmlToLyrics(rawFormat, provider, sourceUrl)
                    : new LyricsPlusProvider().parseLyricsJson(new JSONObject(rawFormat));
            return lyrics == null || lyrics.isEmpty() ? null : lyrics;
        } catch (JSONException ex) {
            Logger.printDebug(() -> "Could not read the saved response of " + provider, ex);
            return null;
        }
    }

    @Nullable
    private static Lyrics parseContentLines(String content, boolean synced, String provider,
                                            @Nullable List<String> songwriters,
                                            @Nullable List<String> credits,
                                            @Nullable String sourceUrl,
                                            @Nullable String formatType,
                                            @Nullable String rawFormat, String key,
                                            @Nullable String about,
                                            @Nullable Map<String, String> agentNames) {
        Lyrics reread = parseRawFormat(rawFormat, formatType, provider, sourceUrl);
        if (reread != null) {
            return withStoredInfo(reread, credits, about);
        }

        List<LyricsLine> parsed = synced
                ? LRCParser.parseSynced(content, false)
                : LRCParser.parsePlain(content, false);
        if (parsed.isEmpty()) {
            return null;
        }
        return new Lyrics(parsed, provider, synced,
                alignedSidecar(readEmbeddedRomanization(key), parsed.size()),
                alignedSidecarMap(readEmbeddedTranslations(key), parsed.size()),
                null, songwriters, credits, rawFormat, formatType, sourceUrl, about, agentNames);
    }

    /**
     * The description was never in the file, and neither are the credits a provider added to the
     * ones in the file, so they are carried over rather than dropped.
     */
    private static Lyrics withStoredInfo(Lyrics lyrics, @Nullable List<String> credits,
                                         @Nullable String about) {
        if (about == null && credits == null) {
            return lyrics;
        }
        return new Lyrics(lyrics.lines(), lyrics.providerName(), lyrics.synced(),
                lyrics.romanization(), lyrics.translations(), lyrics.romanizations(),
                lyrics.songwriters(), credits != null ? credits : lyrics.credits(),
                lyrics.rawFormat(), lyrics.formatType(), lyrics.sourceUrl(),
                about != null ? about : lyrics.about(), lyrics.agentNames());
    }

    /**
     * A sidecar is read by line index, so one that does not hold an entry for every line
     * describes a different write and would put a reading under the wrong line. It is dropped
     * instead, which leaves the lyric to be fetched again rather than shown one line off.
     */
    @Nullable
    static List<LyricsLine> alignedSidecar(@Nullable List<LyricsLine> lines, int lineCount) {
        return lines != null && lines.size() == lineCount ? lines : null;
    }

    @Nullable
    private static Map<String, List<LyricsLine>> alignedSidecarMap(
            @Nullable Map<String, List<LyricsLine>> byLang, int lineCount) {
        if (byLang == null || byLang.isEmpty()) {
            return byLang;
        }
        Map<String, List<LyricsLine>> result = null;
        for (Map.Entry<String, List<LyricsLine>> entry : byLang.entrySet()) {
            List<LyricsLine> lines = alignedSidecar(entry.getValue(), lineCount);
            if (lines == null) {
                Logger.printDebug(() -> "Dropped a cached translation that no longer fits: "
                        + entry.getKey());
                continue;
            }
            if (result == null) {
                result = new HashMap<>(byLang.size());
            }
            result.put(entry.getKey(), lines);
        }
        return result;
    }

    @Nullable
    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    private static void writeToDisk(String key, Lyrics lyrics) {
        File file = cacheFile(key);
        if (file == null) {
            return;
        }

        try {
            List<String> fileLines = new ArrayList<>();
            String videoId = videoIdByKey.get(key);
            if (lyrics == Lyrics.NOT_FOUND || lyrics.isEmpty()) {
                // The marker ends the headers, so the video has to be named before it.
                appendVideoId(fileLines, videoId);
                fileLines.add(lyrics == Lyrics.INSTRUMENTAL ? INSTRUMENTAL_MARKER : NOT_FOUND_MARKER);
            } else {
                appendLyrics(fileLines, lyrics, videoId);
            }

            Files.write(file.toPath(), fileLines, StandardCharsets.UTF_8);
            writeRaw(file, lyrics.rawFormat());
            noteCacheWrite();
        } catch (IOException ex) {
            Logger.printDebug(() -> "Could not write the lyrics cache", ex);
        }
    }

    private static File rawFile(File file) {
        return new File(file.getParentFile(), file.getName() + RAW_SUFFIX);
    }

    static void writeRaw(@Nullable File file, @Nullable String raw) {
        if (file == null) {
            return;
        }
        File sidecar = rawFile(file);
        try {
            if (raw == null || raw.isEmpty()) {
                Files.deleteIfExists(sidecar.toPath());
                return;
            }
            StreamUtils.writeText(sidecar, raw);
        } catch (IOException ex) {
            Logger.printDebug(() -> "Could not write the lyrics raw cache", ex);
        }
    }

    @Nullable
    static String readRaw(File file) {
        File sidecar = rawFile(file);
        if (!sidecar.exists()) {
            return null;
        }
        try {
            String raw = StreamUtils.readText(sidecar);
            return raw.isEmpty() ? null : raw;
        } catch (IOException ex) {
            Logger.printDebug(() -> "Could not read the lyrics raw cache", ex);
            return null;
        }
    }

    /**
     * Deletes the oldest files once the cache grows past {@link #DISK_ENTRIES}. Providers are
     * queried in parallel, so trims can overlap: a sort needs keys that hold still, and a file
     * written or deleted meanwhile changes its modification time, so each time is read once
     * before sorting. Trims run one at a time, so two never delete the files the other is ordering.
     */
    private static synchronized void noteCacheWrite() {
        if (++writesSinceTrim < TRIM_EVERY_WRITES) {
            return;
        }
        writesSinceTrim = 0;
        trimDiskCache();
    }

    private static synchronized void trimDiskCache() {
        File directory = offlineDirectory();
        List<File> mains = new ArrayList<>();
        for (File file : Folders.list(directory)) {
            String name = file.getName();
            if (name.endsWith(RAW_SUFFIX)) {
                if (!new File(directory, name.substring(0, name.length() - RAW_SUFFIX.length()))
                        .exists()) {
                    discard(file);
                }
                continue;
            }
            mains.add(file);
        }
        if (mains.size() <= DISK_ENTRIES) {
            return;
        }

        long[] modified = new long[mains.size()];
        Integer[] oldestFirst = new Integer[mains.size()];
        for (int i = 0; i < mains.size(); i++) {
            modified[i] = mains.get(i).lastModified();
            oldestFirst[i] = i;
        }
        Arrays.sort(oldestFirst, Comparator.comparingLong(i -> modified[i]));

        final int deleteCount = mains.size() - DISK_ENTRIES;
        for (int i = 0; i < deleteCount; i++) {
            File file = mains.get(oldestFirst[i]);
            File sidecar = rawFile(file);
            if (sidecar.exists() && !sidecar.delete()) {
                Logger.printDebug(() -> "Could not delete a cached lyrics file: " + sidecar);
            }
            if (!file.delete()) {
                Logger.printDebug(() -> "Could not delete a cached lyrics file: " + file);
            }
        }
    }

    @Nullable
    private static File cacheFile(String key) {
        File directory = offlineDirectory();
        if (directory == null) {
            return null;
        }
        // Track titles contain characters that are not valid in file names.
        return new File(directory, Integer.toHexString(key.hashCode()) + ".lrc");
    }

    /**
     * The preference of a video id, or of the track alone while the video id is not known yet.
     * The playing track is rebuilt from two sources that can describe it differently, so the
     * track alone cannot be the name a later playback answers from.
     */
    @Nullable
    private static File preferenceFile(@Nullable String videoId, TrackInfo track) {
        File directory = offlineDirectory();
        if (directory == null) {
            return null;
        }
        return new File(directory, preferenceFileName(videoId, track));
    }

    private static String preferenceFileName(@Nullable String videoId, TrackInfo track) {
        return Integer.toHexString(preferenceKey(videoId, track).hashCode()) + ".pref";
    }

    /**
     * The key the preference of this track is stored under. Its sidecars are keyed by it too,
     * which is what keeps them apart from the ones the main cache entry carries: the preference
     * holds the filtered lyric and the main entry the one the provider returned, so the two
     * have a different number of lines and cannot share a file.
     */
    private static String preferenceKey(@Nullable String videoId, TrackInfo track) {
        return (videoId == null || videoId.isEmpty())
                ? key(track, "PREF")
                : "VID|" + videoId + "|PREF";
    }

    public enum CacheBucket {
        LYRICS,
        TRANSLATION,
        TRANSLITERATION,
        AI_SECTION,
        CARD_AI,
        OFFSET,
        ALL
    }

    public record BucketStats(long bytes, int items) {
    }

    public record CacheStats(BucketStats lyrics, BucketStats translation,
                             BucketStats transliteration, BucketStats aiSection,
                             BucketStats cardAi, BucketStats offset) {
        public BucketStats total() {
            return new BucketStats(
                    lyrics.bytes() + translation.bytes() + transliteration.bytes()
                            + aiSection.bytes() + cardAi.bytes() + offset.bytes(),
                    lyrics.items() + translation.items() + transliteration.items()
                            + aiSection.items() + cardAi.items() + offset.items());
        }

        public BucketStats forBucket(CacheBucket bucket) {
            return switch (bucket) {
                case LYRICS -> lyrics;
                case TRANSLATION -> translation;
                case TRANSLITERATION -> transliteration;
                case AI_SECTION -> aiSection;
                case CARD_AI -> cardAi;
                case OFFSET -> offset;
                case ALL -> total();
            };
        }
    }

    /**
     * Empties all stored lyrics and derived caches while keeping downloaded dictionaries intact.
     *
     * @return how many bytes were freed.
     */
    public static long clear() {
        return clear(CacheBucket.ALL);
    }

    /** Empties one cache bucket (or {@link CacheBucket#ALL}) and returns how many bytes were freed. */
    public static long clear(CacheBucket bucket) {
        if (bucket == CacheBucket.OFFSET || bucket == CacheBucket.ALL) {
            TrackOffsetStore.clear();
            LyricsDeviceOffsetStore.clear();
        }
        if (bucket == CacheBucket.OFFSET) {
            return 0;
        }
        long freed = 0;
        for (File file : Folders.list(offlineDirectory())) {
            if (file.isDirectory()) {
                continue;
            }
            if (shouldDeleteForBucket(file, bucket)) {
                long len = file.length();
                Utils.deleteQuietly(file);
                if (!file.exists()) {
                    freed += len;
                }
            }
        }
        memoryCache.clear();
        if (bucket == CacheBucket.LYRICS || bucket == CacheBucket.ALL) {
            videoIdByKey.clear();
        }
        return freed;
    }

    private static boolean shouldDeleteForBucket(File file, CacheBucket bucket) {
        String name = file.getName();
        if (bucket == CacheBucket.ALL || classifyFile(name) == bucket) {
            return true;
        }
        if (bucket == CacheBucket.LYRICS) {
            return name.endsWith(".rombed.txt")
                    || (name.contains(".trans.") && name.endsWith(".txt"))
                    || name.endsWith(RAW_SUFFIX);
        }
        if (bucket == CacheBucket.TRANSLATION) {
            return isParsedOrOrphanRaw(file);
        }
        return false;
    }

    private static boolean isParsedOrOrphanRaw(File rawFile) {
        String name = rawFile.getName();
        if (!name.endsWith(RAW_SUFFIX)) {
            return false;
        }
        File parent = rawFile.getParentFile();
        if (parent == null) {
            return false;
        }
        File companion = new File(parent, name.substring(0, name.length() - RAW_SUFFIX.length()));
        if (!companion.isFile()) {
            return true;
        }
        try (BufferedReader reader = Files.newBufferedReader(companion.toPath(), StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith(HEADER_FORMAT_TYPE)) {
                    return isRawFormatParsed(line.substring(HEADER_FORMAT_TYPE.length()));
                }
                if (!line.startsWith("#")) {
                    return false;
                }
            }
            return false;
        } catch (IOException ex) {
            Logger.printDebug(() -> "Could not read cached lyrics: " + rawFile, ex);
            return false;
        }
    }

    /** How many bytes the stored lyrics occupy, measured the same way {@link #clear()} frees. */
    public static long size() {
        return stats().total().bytes();
    }

    /** Computes per-bucket byte sizes and item counts for the offline lyrics cache directory. */
    public static CacheStats stats() {
        long lyricsBytes = 0;
        int lyricsItems = 0;
        long translationBytes = 0;
        int translationItems = 0;
        long transliterationBytes = 0;
        int transliterationItems = 0;
        long aiSectionBytes = 0;
        int aiSectionItems = 0;
        long cardAiBytes = 0;
        int cardAiItems = 0;
        Set<String> seenPrefKeys = new HashSet<>();

        for (File file : Folders.list(offlineDirectory())) {
            if (file.isDirectory()) {
                continue;
            }
            String name = file.getName();
            final long len = file.length();
            switch (classifyFile(name)) {
                case LYRICS -> {
                    lyricsBytes += len;
                    if (name.endsWith(".lrc")) {
                        if (!isNotFoundFile(file)) {
                            lyricsItems++;
                        }
                    } else if (name.endsWith(".pref")) {
                        String prefDedupKey = readPrefDedupKey(file);
                        if (prefDedupKey != null
                                && (prefDedupKey.isEmpty() || seenPrefKeys.add(prefDedupKey))) {
                            lyricsItems++;
                        }
                    }
                }
                case TRANSLATION -> {
                    translationBytes += len;
                    translationItems++;
                }
                case TRANSLITERATION -> {
                    transliterationBytes += len;
                    transliterationItems++;
                }
                case AI_SECTION -> {
                    aiSectionBytes += len;
                    aiSectionItems++;
                }
                case CARD_AI -> {
                    cardAiBytes += len;
                    cardAiItems++;
                }
                default -> {
                }
            }
        }
        return new CacheStats(
                new BucketStats(lyricsBytes, lyricsItems),
                new BucketStats(translationBytes, translationItems),
                new BucketStats(transliterationBytes, transliterationItems),
                new BucketStats(aiSectionBytes, aiSectionItems),
                new BucketStats(cardAiBytes, cardAiItems),
                // Offsets live in preferences, so they take no space of their own here.
                new BucketStats(0, TrackOffsetStore.count() + LyricsDeviceOffsetStore.count()));
    }

    /** Whether the line ends the headers of an entry that has no lyrics. */
    private static boolean isNoLyricsMarker(String line) {
        return line.equals(NOT_FOUND_MARKER) || line.equals(INSTRUMENTAL_MARKER);
    }

    private static boolean isNotFoundFile(File file) {
        try (BufferedReader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (isNoLyricsMarker(line)) {
                    return true;
                }
                if (!line.startsWith("#")) {
                    return false;
                }
            }
            return false;
        } catch (IOException ex) {
            Logger.printDebug(() -> "Could not read cached lyrics: " + file, ex);
            return false;
        }
    }

    @Nullable
    private static String readPrefDedupKey(File file) {
        try (BufferedReader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            String track = null;
            String videoId = null;
            String line;
            while ((line = reader.readLine()) != null) {
                if (NOT_FOUND_MARKER.equals(line)) {
                    return null;
                }
                if (line.startsWith(HEADER_TRACK)) {
                    track = emptyToNull(line.substring(HEADER_TRACK.length()));
                } else if (line.startsWith(HEADER_VIDEO_ID)) {
                    videoId = emptyToNull(line.substring(HEADER_VIDEO_ID.length()));
                } else if (!line.startsWith("#")) {
                    break;
                }
            }
            if (track == null) {
                return "";
            }
            return videoId != null ? track + '\0' + videoId : track;
        } catch (IOException ex) {
            Logger.printDebug(() -> "Could not read cached lyrics: " + file, ex);
            return null;
        }
    }

    static CacheBucket classifyFile(String name) {
        if (name.endsWith(".cardai.txt")) {
            return CacheBucket.CARD_AI;
        }
        if (name.endsWith(".rombed.txt")
                || name.endsWith(".rom.txt")
                || name.endsWith(".wrom.txt")
                || name.contains(".rom.")
                || name.contains(".wrom.")
                || name.contains(".ruby.")) {
            return CacheBucket.TRANSLITERATION;
        }
        if (name.endsWith(".sec.txt")) {
            return CacheBucket.AI_SECTION;
        }
        if (name.contains(".trans.") || name.endsWith(".txt")) {
            return CacheBucket.TRANSLATION;
        }
        return CacheBucket.LYRICS;
    }

    @Nullable
    private static File offlineDirectory() {
        return LyricsDirectories.directory(LyricsDirectories.OFFLINE);
    }

    /**
     * The header lines of a cached lyrics file and the index its content starts at.
     *
     * @param notFound If the entry has a marker in place of lyrics, at the content start.
     */
    record Header(boolean notFound, String provider, boolean synced,
                  @Nullable String sourceUrl, @Nullable String formatType,
                  @Nullable List<String> songwriters, @Nullable List<String> credits,
                  @Nullable String about, @Nullable Map<String, String> agentNames,
                  @Nullable String videoId, long fetchedAt, int contentStart) {
    }

    /** Result of locating the best already-cached entry for promotion into downloaded storage. */
    public record CachedEntry(String cacheKey, String providerName, Lyrics lyrics) {
    }

    /**
     * Finds the best valid cached lyrics matching {@code track}/{@code videoId} across the given
     * providers, preferring word-synced lyrics when {@code wantWordSync} is true.
     */
    @Nullable
    public static CachedEntry findBestCached(TrackInfo track, @Nullable String videoId,
                                             List<String> providerNames, boolean wantWordSync) {
        CachedEntry fallback = null;
        for (String providerName : providerNames) {
            Lyrics cached = get(track, providerName, videoId);
            if (cached == null || cached == Lyrics.NOT_FOUND || cached.isEmpty()) {
                continue;
            }
            if (!wantWordSync || LyricsRequests.syncRank(cached) == 2) {
                return new CachedEntry(key(track, providerName), providerName, cached);
            }
            if (fallback == null) {
                fallback = new CachedEntry(key(track, providerName), providerName, cached);
            }
        }
        return fallback;
    }

    /**
     * Finds any already-cached derived translation for {@code track}/{@code language} across
     * Google Translate, DeepL, Gemini Nano, and Cloud AI without making network calls.
     */
    @Nullable
    public static List<String> findCachedTranslation(TrackInfo track, String source,
                                                     String language, List<String> sourceLines) {
        List<String> google = getTranslation(track, source, language, sourceLines);
        if (hasDifferentText(google, sourceLines)) {
            return google;
        }
        String[] aiProviders = {
                ProcessingProviders.DEEPL,
                ProcessingProviders.GEMINI_NANO,
                ProcessingProviders.OPENAI_COMPATIBLE
        };
        for (String provider : aiProviders) {
            List<String> cached = getTranslationAI(track, source, language, sourceLines, provider);
            if (hasDifferentText(cached, sourceLines)) {
                return cached;
            }
        }
        return null;
    }

    private static boolean hasDifferentText(@Nullable List<String> candidate,
                                            List<String> sourceLines) {
        if (candidate == null || candidate.size() != sourceLines.size()) {
            return false;
        }
        for (int i = 0; i < candidate.size(); i++) {
            String t = candidate.get(i);
            String s = sourceLines.get(i);
            if (t != null && !t.isEmpty() && !t.equals(s)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Copies any existing embedded or cached romanization and translation sidecars for
     * {@code sourceCacheKey} into {@code targetDirectory} using {@code targetPrefix}, without
     * issuing network requests.
     */
    static void copySidecarsForKey(String sourceCacheKey, File targetDirectory,
                                   String targetPrefix) {
        File rombed = embeddedRomanizationFile(sourceCacheKey);
        if (rombed != null) {
            copyIfExists(rombed, new File(targetDirectory, targetPrefix + ".rombed.txt"));
        }
        for (String language : embeddedTranslationLanguages(sourceCacheKey)) {
            File translation = embeddedTranslationsFile(sourceCacheKey, language);
            if (translation != null) {
                copyIfExists(translation, new File(targetDirectory,
                        targetPrefix + ".trans." + language + ".txt"));
            }
        }
    }

    private static void copyIfExists(File source, File target) {
        if (!source.isFile()) {
            return;
        }
        try {
            Files.copy(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ex) {
            Logger.printDebug(() -> "Could not promote lyrics sidecar: " + source.getName(), ex);
        }
    }
}
