/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6700
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.storage;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import app.morphe.extension.music.patches.lyrics.LyricsDirectories;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.LyricsMerge;
import app.morphe.extension.music.patches.lyrics.model.Word;
import app.morphe.extension.music.patches.lyrics.parsers.LRCParser;
import app.morphe.extension.music.patches.lyrics.parsers.TTMLParser;
import app.morphe.extension.music.patches.lyrics.storage.LyricsCache.BucketStats;
import app.morphe.extension.music.patches.lyrics.storage.LyricsCache.Header;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Persistent lyrics store for downloaded songs, isolated from the streaming cache so neither
 * cache trimming nor Clear Cache removes lyrics saved for offline playback.
 */
public final class DownloadedLyricsStore {

    private static final String LRC_SUFFIX = ".lrc";
    private static final String ROMBED_SUFFIX = ".rombed.txt";
    private static final String SECTIONS_SUFFIX = ".sec.txt";
    private static final String TRANS_SEGMENT = ".trans.";
    private static final String TXT_SUFFIX = ".txt";
    private static final String CARD_AI_SEGMENT = ".cardai.";
    private static final String DERIVED_SUFFIX = ".derived.json";
    private static final String TTML_FORMAT_TYPE = "ttml";
    private static final Object DERIVED_LOCK = new Object();

    /** Where a saved translation came from. Its lines are in the translation file of its language. */
    public record DerivedTranslation(String language, boolean fromGoogle, boolean fromAI,
                                     @Nullable String model) {
    }

    /** A saved romanization with its word timings, and where it came from. */
    public record DerivedRomanization(List<LyricsLine> lines, @Nullable String language,
                                      boolean perWord, boolean fromGoogle, boolean fromAI,
                                      boolean fromEmbedded, @Nullable String model,
                                      @Nullable String localDictionary) {
    }

    /** What was made for the saved lyrics, bound to them by a fingerprint. */
    public record DerivedState(@Nullable DerivedTranslation translation,
                               @Nullable DerivedRomanization romanization) {
    }

    private DownloadedLyricsStore() {
    }

    /** Returns whether saved offline lyrics exist for the given video id. */
    public static boolean contains(@Nullable String videoId) {
        File file = lyricsFile(videoId);
        return file != null && file.isFile();
    }

    /**
     * Loads saved offline lyrics and any promoted sidecars for {@code videoId}.
     * Enforces provider TTL rules (e.g. SpicyLyrics 30-day limit) on read.
     */
    @Nullable
    public static Lyrics load(@Nullable String videoId) {
        File file = lyricsFile(videoId);
        if (file == null || !file.isFile()) {
            return null;
        }
        try {
            List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
            if (lines.isEmpty()) {
                return null;
            }
            Header header = LyricsCache.parseHeaders(lines, 0);
            if (header.notFound()) {
                return null;
            }
            if (header.fetchedAt() > 0
                    && LyricsCache.needsProviderTtl(header.provider())
                    && System.currentTimeMillis() - header.fetchedAt() > LyricsCache.PROVIDER_TTL_MS) {
                delete(videoId);
                return null;
            }

            String content = String.join("\n",
                    lines.subList(header.contentStart(), lines.size()));
            String rawFormat = LyricsCache.readRaw(file);
            if (TTML_FORMAT_TYPE.equals(header.formatType())
                    && rawFormat != null && !rawFormat.isEmpty()) {
                Lyrics reread = TTMLParser.ttmlToLyrics(rawFormat, header.provider(),
                        header.sourceUrl());
                if (reread != null && !reread.isEmpty()) {
                    return attachSidecars(file, reread, header.credits(), header.about());
                }
            }

            List<LyricsLine> parsed = header.synced()
                    ? LRCParser.parseSynced(content)
                    : LRCParser.parsePlain(content);
            if (parsed.isEmpty()) {
                return null;
            }

            List<LyricsLine> rombed = alignedSidecar(readRombed(file), parsed.size());
            Map<String, List<LyricsLine>> translations =
                    alignedSidecarMap(readTranslations(file), parsed.size());
            Lyrics base = new Lyrics(parsed, header.provider(), header.synced(),
                    rombed, translations, null, header.songwriters(), header.credits(),
                    rawFormat, header.formatType(), header.sourceUrl(),
                    header.about(), header.agentNames());
            return applyDerived(file, base);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not load downloaded lyrics for " + videoId, ex);
            return null;
        }
    }

    /** Saves base lyrics and any embedded romanization/translations for {@code videoId}. */
    public static void save(@Nullable String videoId, @Nullable Lyrics lyrics) {
        writeLyrics(videoId, lyrics);
    }

    /**
     * Replaces saved offline lyrics for {@code videoId}. The base file is written atomically,
     * and only then are the line sidecars that no longer align with the new lyrics removed, so an
     * I/O error cannot lose the previous offline copy.
     */
    public static void replace(@Nullable String videoId, @Nullable Lyrics lyrics) {
        if (!writeLyrics(videoId, lyrics)) {
            return;
        }
        File file = lyricsFile(videoId);
        File dir = file == null ? null : file.getParentFile();
        if (dir == null) {
            return;
        }
        final String prefix = file.getName() + ".";
        File[] sidecars = dir.listFiles((d, name) -> name.startsWith(prefix)
                && (name.endsWith(ROMBED_SUFFIX) || name.endsWith(SECTIONS_SUFFIX)
                || name.endsWith(DERIVED_SUFFIX)
                || name.startsWith(file.getName() + TRANS_SEGMENT)));
        if (sidecars == null) {
            return;
        }
        final int lineCount = lyrics.lines().size();
        for (File sidecar : sidecars) {
            if (sidecar.getName().endsWith(DERIVED_SUFFIX)) {
                // Bound to the lyrics by a fingerprint instead of a line count.
                if (readDerived(file, lyrics) == null) {
                    Utils.deleteQuietly(sidecar);
                }
                continue;
            }
            List<LyricsLine> lines = readLineList(sidecar);
            if (lines == null || lines.size() != lineCount) {
                Utils.deleteQuietly(sidecar);
            }
        }
    }

    /**
     * @return If the lyrics were written.
     */
    private static boolean writeLyrics(@Nullable String videoId, @Nullable Lyrics lyrics) {
        if (videoId == null || videoId.isEmpty()
                || lyrics == null || lyrics == Lyrics.NOT_FOUND || lyrics.isEmpty()) {
            return false;
        }
        File file = lyricsFile(videoId);
        if (file == null) {
            return false;
        }
        try {
            List<String> fileLines = new ArrayList<>();
            LyricsCache.appendLyrics(fileLines, lyrics, videoId);
            ImportedLyricsStore.writeAtomically(file, String.join("\n", fileLines).getBytes(StandardCharsets.UTF_8));
            LyricsCache.writeRaw(file, lyrics.rawFormat());
            writeEmbeddedSidecars(file, lyrics);
            if (LyricsMerge.hasText(lyrics.romanization())) {
                writeDerived(file, lyrics, new DerivedState(null, new DerivedRomanization(
                        lyrics.romanization(), null,
                        LyricsMerge.anyWordHasRomaji(lyrics.romanization()),
                        false, false, true, null, null)));
            }
            return true;
        } catch (IOException ex) {
            Logger.printDebug(() -> "Could not save downloaded lyrics for " + videoId, ex);
            return false;
        }
    }

    private static void writeEmbeddedSidecars(File file, Lyrics lyrics) {
        if (LyricsMerge.hasText(lyrics.romanization())) {
            File rombed = new File(file.getParentFile(), file.getName() + ROMBED_SUFFIX);
            LyricsCache.writeLyricsLineList(rombed, lyrics.romanization());
        }
        Map<String, List<LyricsLine>> translations = lyrics.translations();
        if (translations != null) {
            for (Map.Entry<String, List<LyricsLine>> entry : translations.entrySet()) {
                if (!LyricsMerge.hasText(entry.getValue())) {
                    continue;
                }
                String lang = LyricsCache.sanitizeFileComponent(entry.getKey());
                File transFile = new File(file.getParentFile(),
                        file.getName() + TRANS_SEGMENT + lang + TXT_SUFFIX);
                LyricsCache.writeLyricsLineList(transFile, entry.getValue());
            }
        }
    }

    /**
     * Atomically saves a translation list for {@code videoId} and {@code language} into the
     * downloaded store so {@code LyricsTranslator} can serve it synchronously while offline.
     */
    public static void saveTranslation(@Nullable String videoId, @Nullable String language,
                                       @Nullable List<String> lines) {
        if (language == null || language.isEmpty()) {
            return;
        }
        String sanitizedLang = LyricsCache.sanitizeFileComponent(language);
        writeLineListSidecar(videoId, TRANS_SEGMENT + sanitizedLang + TXT_SUFFIX, lines,
                "translation");
    }

    /** Atomically saves promoted AI section labels for {@code videoId}. */
    public static void saveSections(@Nullable String videoId, @Nullable List<String> sections) {
        writeLineListSidecar(videoId, SECTIONS_SUFFIX, sections, "sections");
    }

    /**
     * Saves a share card AI result (keyword or story JSON) beside the downloaded lyrics.
     *
     * @param kind The kind of result, including anything else it depends on such as the language.
     */
    public static void saveCardAi(@Nullable String videoId, String kind, @Nullable String json) {
        if (json == null || json.isEmpty()) {
            return;
        }
        writeTextSidecar(videoId, cardAiSuffix(kind), json, "card AI");
    }

    /**
     * Reads a share card AI result saved by {@link #saveCardAi}.
     */
    @Nullable
    public static String loadCardAi(@Nullable String videoId, String kind) {
        File file = lyricsFile(videoId);
        if (file == null) {
            return null;
        }
        File cardFile = new File(file.getParentFile(), file.getName() + cardAiSuffix(kind));
        if (!cardFile.isFile()) {
            return null;
        }
        try {
            String text = new String(Files.readAllBytes(cardFile.toPath()), StandardCharsets.UTF_8).trim();
            return text.isEmpty() ? null : text;
        } catch (IOException ex) {
            Logger.printDebug(() -> "Could not read downloaded card AI for " + videoId, ex);
            return null;
        }
    }

    private static String cardAiSuffix(String kind) {
        return CARD_AI_SEGMENT + LyricsCache.sanitizeFileComponent(kind) + TXT_SUFFIX;
    }

    /**
     * Saves a romanization beside the downloaded lyrics, if they are the lyrics it was made for.
     *
     * @param sourceLines The lines the romanization was made from.
     */
    public static void saveRomanization(@Nullable String videoId,
                                        @Nullable List<LyricsLine> romanizedLines,
                                        List<String> sourceLines) {
        if (!LyricsMerge.hasText(romanizedLines) || romanizedLines.size() != sourceLines.size()
                || !matchesLines(videoId, sourceLines)) {
            return;
        }
        File file = lyricsFile(videoId);
        if (file != null) {
            LyricsCache.writeLyricsLineList(
                    new File(file.getParentFile(), file.getName() + ROMBED_SUFFIX), romanizedLines);
        }
    }

    private static void writeLineListSidecar(@Nullable String videoId, String suffix,
                                             @Nullable List<String> lines, String label) {
        if (lines != null && !lines.isEmpty()) {
            writeTextSidecar(videoId, suffix, String.join("\n", lines), label);
        }
    }

    /**
     * Writes a sidecar file atomically, if lyrics are saved for the video.
     */
    private static void writeTextSidecar(@Nullable String videoId, String suffix,
                                         String text, String label) {
        File file = lyricsFile(videoId);
        if (file == null || !file.isFile()) {
            return;
        }
        File target = new File(file.getParentFile(), file.getName() + suffix);
        try {
            ImportedLyricsStore.writeAtomically(target, text.getBytes(StandardCharsets.UTF_8));
        } catch (IOException ex) {
            Logger.printDebug(() -> "Could not save downloaded " + label + " for " + videoId, ex);
        }
    }

    /**
     * Loads promoted AI section labels for {@code videoId} if present and aligned with
     * {@code expectedLines}.
     */
    @Nullable
    public static List<String> loadSections(@Nullable String videoId, int expectedLines) {
        File file = lyricsFile(videoId);
        if (file == null || expectedLines <= 0) {
            return null;
        }
        File sectionsFile = new File(file.getParentFile(), file.getName() + SECTIONS_SUFFIX);
        if (!sectionsFile.isFile()) {
            return null;
        }
        try {
            List<String> lines = Files.readAllLines(sectionsFile.toPath(), StandardCharsets.UTF_8);
            return lines.size() == expectedLines ? lines : null;
        } catch (IOException ex) {
            Logger.printDebug(() -> "Could not read downloaded sections for " + videoId, ex);
            return null;
        }
    }

    /**
     * Returns whether downloaded lyrics exist for {@code videoId} with the same provider, sync
     * flag, and exact line texts as {@code candidate}.
     */
    public static boolean matchesContent(@Nullable String videoId, @Nullable Lyrics candidate) {
        if (videoId == null || videoId.isEmpty()
                || candidate == null || candidate == Lyrics.NOT_FOUND || candidate.isEmpty()) {
            return false;
        }
        Lyrics stored = load(videoId);
        if (stored == null
                || stored.synced() != candidate.synced()
                || !String.valueOf(stored.providerName()).equals(String.valueOf(candidate.providerName()))) {
            return false;
        }
        return sameLineTexts(stored.lines(), lineTexts(candidate.lines()));
    }

    /**
     * Returns whether downloaded lyrics exist for {@code videoId} and their line texts exactly
     * match {@code expectedLines}, preventing stale background results from overwriting newer
     * lyrics after a refresh.
     */
    public static boolean matchesLines(@Nullable String videoId,
                                       @Nullable List<String> expectedLines) {
        return loadMatching(videoId, expectedLines) != null;
    }

    @Nullable
    private static Lyrics loadMatching(@Nullable String videoId, @Nullable List<String> expectedLines) {
        if (videoId == null || videoId.isEmpty()
                || expectedLines == null || expectedLines.isEmpty()) {
            return null;
        }
        Lyrics stored = load(videoId);
        return stored != null && sameLineTexts(stored.lines(), expectedLines) ? stored : null;
    }

    private static List<String> lineTexts(List<LyricsLine> lines) {
        List<String> texts = new ArrayList<>(lines.size());
        for (LyricsLine line : lines) {
            texts.add(line.text());
        }
        return texts;
    }

    private static boolean sameLineTexts(List<LyricsLine> lines, List<String> texts) {
        if (lines.size() != texts.size()) {
            return false;
        }
        for (int i = 0; i < lines.size(); i++) {
            if (!Objects.toString(lines.get(i).text(), "").equals(Objects.toString(texts.get(i), ""))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Copies existing cached romanization and translation sidecars from {@link LyricsCache}
     * into the downloaded store without issuing any network requests.
     */
    public static void promoteSidecars(@Nullable String videoId, @Nullable String sourceCacheKey) {
        if (videoId == null || videoId.isEmpty()
                || sourceCacheKey == null || sourceCacheKey.isEmpty()) {
            return;
        }
        File dir = directory();
        if (dir == null) {
            return;
        }
        LyricsCache.copySidecarsForKey(sourceCacheKey, dir, fileName(videoId));
    }

    /** Deletes saved lyrics, raw sidecar, and any promoted sidecars for {@code videoId}. */
    public static boolean delete(@Nullable String videoId) {
        File dir = directory();
        if (dir == null || videoId == null || videoId.isEmpty()) {
            return false;
        }
        String baseName = fileName(videoId);
        String sidecarPrefix = baseName + ".";
        File[] files = dir.listFiles((d, name) ->
                name.equals(baseName) || name.startsWith(sidecarPrefix));
        if (files == null || files.length == 0) {
            return false;
        }
        boolean deletedAny = false;
        for (File f : files) {
            if (f.isFile() && f.delete()) {
                deletedAny = true;
            }
        }
        return deletedAny;
    }

    /** Computes byte size across all files and track count (counting `.lrc` files only). */
    public static BucketStats stats() {
        File dir = directory();
        File[] files = dir == null ? null : dir.listFiles();
        if (files == null) {
            return new BucketStats(0, 0);
        }
        long bytes = 0;
        int items = 0;
        for (File f : files) {
            if (!f.isFile()) {
                continue;
            }
            bytes += f.length();
            if (f.getName().endsWith(LRC_SUFFIX)) {
                items++;
            }
        }
        return new BucketStats(bytes, items);
    }

    /** Deletes all files in the downloaded lyrics directory and returns bytes freed. */
    public static long clear() {
        File dir = directory();
        File[] files = dir == null ? null : dir.listFiles();
        if (files == null) {
            return 0;
        }
        long freed = 0;
        for (File f : files) {
            if (!f.isFile()) {
                continue;
            }
            long len = f.length();
            Utils.deleteQuietly(f);
            if (!f.exists()) {
                freed += len;
            }
        }
        return freed;
    }

    @Nullable
    private static File directory() {
        return LyricsDirectories.directory(LyricsDirectories.DOWNLOADED);
    }

    @Nullable
    private static File lyricsFile(@Nullable String videoId) {
        if (videoId == null || videoId.isEmpty()) {
            return null;
        }
        File dir = directory();
        return dir == null ? null : new File(dir, fileName(videoId));
    }

    private static String fileName(String videoId) {
        return LyricsCache.sanitizeFileComponent(videoId) + LRC_SUFFIX;
    }

    private static Lyrics attachSidecars(File lrcFile, Lyrics base,
                                         @Nullable List<String> credits,
                                         @Nullable String about) {
        List<LyricsLine> rombed = base.romanization();
        if (!LyricsMerge.hasText(rombed)) {
            rombed = alignedSidecar(readRombed(lrcFile), base.lines().size());
        }
        Map<String, List<LyricsLine>> translations = base.translations();
        Map<String, List<LyricsLine>> promotedTranslations =
                alignedSidecarMap(readTranslations(lrcFile), base.lines().size());
        if (promotedTranslations != null && !promotedTranslations.isEmpty()) {
            Map<String, List<LyricsLine>> merged = new HashMap<>();
            if (translations != null) {
                merged.putAll(translations);
            }
            for (Map.Entry<String, List<LyricsLine>> entry : promotedTranslations.entrySet()) {
                merged.putIfAbsent(entry.getKey(), entry.getValue());
            }
            translations = merged;
        }
        Lyrics merged = new Lyrics(base.lines(), base.providerName(), base.synced(),
                rombed, translations, base.romanizations(), base.songwriters(),
                credits != null ? credits : base.credits(),
                base.rawFormat(), base.formatType(), base.sourceUrl(),
                about != null ? about : base.about(), base.agentNames());
        return applyDerived(lrcFile, merged);
    }

    @Nullable
    private static List<LyricsLine> readRombed(File lrcFile) {
        File file = new File(lrcFile.getParentFile(), lrcFile.getName() + ROMBED_SUFFIX);
        return readLineList(file);
    }

    @Nullable
    private static Map<String, List<LyricsLine>> readTranslations(File lrcFile) {
        File dir = lrcFile.getParentFile();
        if (dir == null) {
            return null;
        }
        String prefix = lrcFile.getName() + TRANS_SEGMENT;
        File[] files = dir.listFiles((d, name) ->
                name.startsWith(prefix) && name.endsWith(TXT_SUFFIX));
        if (files == null || files.length == 0) {
            return null;
        }
        Map<String, List<LyricsLine>> map = new HashMap<>();
        for (File file : files) {
            List<LyricsLine> lines = readLineList(file);
            if (lines == null) {
                continue;
            }
            String name = file.getName();
            String lang = name.substring(prefix.length(), name.length() - TXT_SUFFIX.length());
            map.put(lang, lines);
        }
        return map.isEmpty() ? null : map;
    }

    @Nullable
    private static List<LyricsLine> readLineList(File file) {
        if (!file.isFile()) {
            return null;
        }
        try {
            List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
            if (lines.isEmpty()) {
                return null;
            }
            List<LyricsLine> parsed = new ArrayList<>(lines.size());
            for (String line : lines) {
                parsed.add(new LyricsLine(LyricsLine.NO_TIME, line));
            }
            return parsed;
        } catch (IOException ex) {
            Logger.printDebug(() -> "Could not read downloaded lyrics sidecar: " + file.getName(), ex);
            return null;
        }
    }

    @Nullable
    private static List<LyricsLine> alignedSidecar(@Nullable List<LyricsLine> sidecar,
                                                     int expectedLines) {
        return (sidecar != null && sidecar.size() == expectedLines) ? sidecar : null;
    }

    @Nullable
    private static Map<String, List<LyricsLine>> alignedSidecarMap(
            @Nullable Map<String, List<LyricsLine>> sidecars, int expectedLines) {
        if (sidecars == null || sidecars.isEmpty()) {
            return null;
        }
        Map<String, List<LyricsLine>> aligned = new HashMap<>();
        for (Map.Entry<String, List<LyricsLine>> entry : sidecars.entrySet()) {
            List<LyricsLine> list = alignedSidecar(entry.getValue(), expectedLines);
            if (list != null) {
                aligned.put(entry.getKey(), list);
            }
        }
        return aligned.isEmpty() ? null : aligned;
    }

    /**
     * Saves a translation and where it came from, if the saved lyrics are the ones it was made for.
     *
     * @param lyrics The lyrics that were translated.
     */
    public static void saveDerivedTranslation(@Nullable String videoId, Lyrics lyrics,
                                              String language, List<String> lines,
                                              boolean fromGoogle, boolean fromAI,
                                              @Nullable String model) {
        Lyrics saved = loadMatching(videoId, lineTexts(lyrics.lines()));
        if (saved == null || lines.size() != saved.lines().size()) {
            return;
        }
        saveTranslation(videoId, language, lines);
        writeDerived(lyricsFile(videoId), saved, new DerivedState(
                new DerivedTranslation(language, fromGoogle, fromAI, model), null));
    }

    /**
     * Saves a romanization with its word timings and where it came from, if the saved lyrics are
     * the ones it was made for.
     *
     * @param lyrics The lyrics that were romanized.
     */
    public static void saveDerivedRomanization(@Nullable String videoId, Lyrics lyrics,
                                               DerivedRomanization romanization) {
        List<String> sourceLines = lineTexts(lyrics.lines());
        Lyrics saved = loadMatching(videoId, sourceLines);
        if (saved == null || romanization.lines().size() != saved.lines().size()
                || !LyricsMerge.hasText(romanization.lines())) {
            return;
        }
        saveRomanization(videoId, romanization.lines(), sourceLines);
        writeDerived(lyricsFile(videoId), saved, new DerivedState(null, romanization));
    }

    /** What was made for the saved lyrics, or null if there is nothing or it is for other lyrics. */
    @Nullable
    public static DerivedState loadDerivedState(@Nullable String videoId, Lyrics saved) {
        File file = lyricsFile(videoId);
        return file == null ? null : readDerived(file, saved);
    }

    /** The romanization file has only the text of each line, so the one with word timings is used. */
    private static Lyrics applyDerived(File baseFile, Lyrics base) {
        DerivedState derived = readDerived(baseFile, base);
        if (derived == null || derived.romanization() == null
                || derived.romanization().lines().size() != base.lines().size()) {
            return base;
        }
        return new Lyrics(base.lines(), base.providerName(), base.synced(),
                derived.romanization().lines(), base.translations(), base.romanizations(),
                base.songwriters(), base.credits(), base.rawFormat(), base.formatType(),
                base.sourceUrl(), base.about(), base.agentNames());
    }

    /** Writes the parts that are set, and keeps the other part if it was made for the same lyrics. */
    private static void writeDerived(@Nullable File baseFile, Lyrics base, DerivedState update) {
        if (baseFile == null || !baseFile.isFile()) {
            return;
        }
        synchronized (DERIVED_LOCK) {
            try {
                DerivedState existing = readDerived(baseFile, base);
                DerivedTranslation translation = update.translation() != null || existing == null
                        ? update.translation() : existing.translation();
                DerivedRomanization romanization = update.romanization() != null || existing == null
                        ? update.romanization() : existing.romanization();
                JSONObject root = new JSONObject();
                root.put("fingerprint", fingerprint(base));
                if (translation != null) {
                    root.put("translation", translationToJson(translation));
                }
                if (romanization != null) {
                    root.put("romanization", romanizationToJson(romanization));
                }
                ImportedLyricsStore.writeAtomically(derivedFile(baseFile),
                        root.toString().getBytes(StandardCharsets.UTF_8));
            } catch (IOException | JSONException ex) {
                Logger.printDebug(() -> "Could not save derived lyrics beside " + baseFile.getName(), ex);
            }
        }
    }

    @Nullable
    private static DerivedState readDerived(File baseFile, Lyrics base) {
        File file = derivedFile(baseFile);
        if (!file.isFile()) {
            return null;
        }
        try {
            JSONObject root = new JSONObject(
                    new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
            if (!fingerprint(base).equals(root.getString("fingerprint"))) {
                return null;
            }
            JSONObject translation = root.optJSONObject("translation");
            JSONObject romanization = root.optJSONObject("romanization");
            return new DerivedState(
                    translation == null ? null : new DerivedTranslation(
                            textOrNull(translation, "language"),
                            translation.optBoolean("fromGoogle"), translation.optBoolean("fromAI"),
                            textOrNull(translation, "model")),
                    romanization == null ? null : new DerivedRomanization(
                            parseLines(romanization.getJSONArray("lines")),
                            textOrNull(romanization, "language"),
                            romanization.optBoolean("perWord"), romanization.optBoolean("fromGoogle"),
                            romanization.optBoolean("fromAI"), romanization.optBoolean("fromEmbedded"),
                            textOrNull(romanization, "model"),
                            textOrNull(romanization, "localDictionary")));
        } catch (IOException | JSONException ex) {
            Logger.printDebug(() -> "Could not read derived lyrics beside " + baseFile.getName(), ex);
            return null;
        }
    }

    private static File derivedFile(File baseFile) {
        return new File(baseFile.getParentFile(), baseFile.getName() + DERIVED_SUFFIX);
    }

    /** Identifies lyrics by their provider, if they are synced, and the text of their lines. */
    private static String fingerprint(Lyrics base) {
        StringBuilder text = new StringBuilder();
        text.append(base.providerName()).append('|').append(base.synced()).append('\n');
        for (LyricsLine line : base.lines()) {
            text.append(Objects.toString(line.text(), "").trim().replaceAll("\\s+", " ")).append('\n');
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(text.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException ex) {
            // Every Android version has SHA-256.
            throw new IllegalStateException(ex);
        }
    }

    // A null value is left out of the file, because Android reads a saved null as the text "null".

    private static JSONObject translationToJson(DerivedTranslation translation) throws JSONException {
        return new JSONObject()
                .put("language", translation.language())
                .put("fromGoogle", translation.fromGoogle())
                .put("fromAI", translation.fromAI())
                .put("model", translation.model());
    }

    private static JSONObject romanizationToJson(DerivedRomanization romanization) throws JSONException {
        JSONArray lines = new JSONArray();
        for (LyricsLine line : romanization.lines()) {
            lines.put(lineToJson(line));
        }
        return new JSONObject()
                .put("language", romanization.language())
                .put("perWord", romanization.perWord())
                .put("fromGoogle", romanization.fromGoogle())
                .put("fromAI", romanization.fromAI())
                .put("fromEmbedded", romanization.fromEmbedded())
                .put("model", romanization.model())
                .put("localDictionary", romanization.localDictionary())
                .put("lines", lines);
    }

    private static JSONObject lineToJson(LyricsLine line) throws JSONException {
        JSONArray words = new JSONArray();
        for (Word word : line.words()) {
            words.put(new JSONObject()
                    .put("start", word.startMs())
                    .put("end", word.endMs())
                    .put("text", word.text())
                    .put("romaji", word.romaji())
                    .put("endsWithSpace", word.endsWithSpace())
                    .put("ruby", word.ruby()));
        }
        return new JSONObject()
                .put("start", line.startTimeMs())
                .put("end", line.endTimeMs())
                .put("text", line.text())
                .put("agentId", line.agentId())
                .put("isDuet", line.isDuet())
                .put("isBG", line.isBG())
                .put("songPart", line.songPart())
                .put("words", words);
    }

    private static List<LyricsLine> parseLines(JSONArray array) throws JSONException {
        List<LyricsLine> lines = new ArrayList<>(array.length());
        for (int i = 0; i < array.length(); i++) {
            JSONObject line = array.getJSONObject(i);
            JSONArray wordArray = line.getJSONArray("words");
            List<Word> words = new ArrayList<>(wordArray.length());
            for (int j = 0; j < wordArray.length(); j++) {
                JSONObject word = wordArray.getJSONObject(j);
                words.add(new Word(word.getLong("start"), word.getLong("end"),
                        word.optString("text"), textOrNull(word, "romaji"),
                        word.optBoolean("endsWithSpace"), textOrNull(word, "ruby")));
            }
            lines.add(new LyricsLine(line.getLong("start"), line.getLong("end"),
                    line.optString("text"), words, textOrNull(line, "agentId"),
                    line.optBoolean("isDuet"), line.optBoolean("isBG"), textOrNull(line, "songPart")));
        }
        return lines;
    }

    @Nullable
    private static String textOrNull(JSONObject object, String name) throws JSONException {
        return object.isNull(name) ? null : object.getString(name);
    }
}
