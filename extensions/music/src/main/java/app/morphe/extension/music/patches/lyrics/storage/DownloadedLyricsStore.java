/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6700
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.storage;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import app.morphe.extension.music.patches.lyrics.model.Word;

import app.morphe.extension.music.patches.lyrics.LyricsDirectories;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.LyricsMerge;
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

    /** A derived translation with the same provenance the foreground display state carries. */
    public record DerivedTranslation(List<String> lines, @Nullable String language,
                                     boolean fromGoogle, boolean fromAI,
                                     @Nullable String model) {
    }

    /** A derived romanization kept at full fidelity: per-word timings, romaji and ruby included. */
    public record DerivedRomanization(List<LyricsLine> lines, @Nullable String language,
                                      boolean perWord, boolean fromGoogle, boolean fromAI,
                                      boolean fromEmbedded, @Nullable String model,
                                      @Nullable String localDictionary) {
    }

    /** The derived state saved beside a downloaded base lyric, bound to it by a fingerprint. */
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
            // The derived record is bound to the new base by its fingerprint instead of a
            // line count, and may have just been written for it above.
            if (sidecar.getName().endsWith(DERIVED_SUFFIX)) {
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
            persistDerivedFromEmbedded(videoId, lyrics);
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
        if (videoId == null || videoId.isEmpty()
                || expectedLines == null || expectedLines.isEmpty()) {
            return false;
        }
        Lyrics stored = load(videoId);
        return stored != null && sameLineTexts(stored.lines(), expectedLines);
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

    // ---- Derived state (translation / romanization with provenance) ----

    /** Saves a foreground or background translation beside the downloaded base it was made for. */
    public static void saveDerivedTranslation(@Nullable String videoId, @Nullable Lyrics base,
                                              @Nullable String language,
                                              @Nullable List<String> lines,
                                              boolean fromGoogle, boolean fromAI,
                                              @Nullable String model) {
        if (videoId == null || base == null || lines == null || lines.isEmpty()) {
            return;
        }
        writeDerived(videoId, base, new DerivedState(
                new DerivedTranslation(new ArrayList<>(lines), language, fromGoogle, fromAI, model),
                null));
    }

    /** Saves a romanization at full fidelity, including per-word romaji and ruby. */
    public static void saveDerivedRomanization(@Nullable String videoId, @Nullable Lyrics base,
                                               @Nullable List<LyricsLine> lines,
                                               @Nullable String language, boolean perWord,
                                               boolean fromGoogle, boolean fromAI,
                                               boolean fromEmbedded, @Nullable String model,
                                               @Nullable String localDictionary) {
        if (videoId == null || base == null || lines == null || lines.isEmpty()) {
            return;
        }
        writeDerived(videoId, base, new DerivedState(null, new DerivedRomanization(
                new ArrayList<>(lines), language, perWord, fromGoogle, fromAI, fromEmbedded,
                model, localDictionary)));
    }

    /** Reads the derived state bound to {@code base}, or null when absent or bound elsewhere. */
    @Nullable
    public static DerivedState loadDerivedState(@Nullable String videoId, @Nullable Lyrics base) {
        File file = lyricsFile(videoId);
        return file == null || base == null ? null : readDerived(file, base);
    }

    private static void persistDerivedFromEmbedded(String videoId, Lyrics lyrics) {
        if (LyricsMerge.hasText(lyrics.romanization())) {
            saveDerivedRomanization(videoId, lyrics, lyrics.romanization(), null,
                    LyricsMerge.anyWordHasRomaji(lyrics.romanization()),
                    false, false, true, null, null);
        }
        Map<String, List<LyricsLine>> translations = lyrics.translations();
        if (translations != null) {
            for (Map.Entry<String, List<LyricsLine>> entry : translations.entrySet()) {
                if (entry.getKey().startsWith(LyricsMerge.BACKGROUND_TRACK_PREFIX)
                        || !LyricsMerge.hasText(entry.getValue())) {
                    continue;
                }
                List<String> texts = new ArrayList<>(entry.getValue().size());
                for (LyricsLine line : entry.getValue()) {
                    texts.add(line.text());
                }
                saveDerivedTranslation(videoId, lyrics, entry.getKey(), texts,
                        false, false, null);
            }
        }
    }

    private static Lyrics applyDerived(File baseFile, Lyrics base) {
        DerivedState derived = readDerived(baseFile, base);
        if (derived == null) {
            return base;
        }
        List<LyricsLine> romanization = base.romanization();
        Map<String, List<LyricsLine>> romanizations = base.romanizations();
        if (derived.romanization() != null
                && alignedSidecar(derived.romanization().lines(), base.lines().size()) != null) {
            romanization = derived.romanization().lines();
            String lang = derived.romanization().language();
            if (lang != null && !lang.isEmpty()) {
                Map<String, List<LyricsLine>> merged = new HashMap<>();
                if (romanizations != null) {
                    merged.putAll(romanizations);
                }
                merged.put(lang, romanization);
                romanizations = merged;
            }
        }
        Map<String, List<LyricsLine>> translations = base.translations();
        if (derived.translation() != null && derived.translation().language() != null
                && derived.translation().lines().size() == base.lines().size()) {
            List<LyricsLine> lines = new ArrayList<>(derived.translation().lines().size());
            for (String text : derived.translation().lines()) {
                lines.add(new LyricsLine(LyricsLine.NO_TIME, text == null ? "" : text));
            }
            Map<String, List<LyricsLine>> merged = new HashMap<>();
            if (translations != null) {
                merged.putAll(translations);
            }
            merged.put(derived.translation().language(), lines);
            translations = merged;
        }
        if (romanization == base.romanization() && translations == base.translations()
                && romanizations == base.romanizations()) {
            return base;
        }
        return new Lyrics(base.lines(), base.providerName(), base.synced(),
                romanization, translations, romanizations, base.songwriters(), base.credits(),
                base.rawFormat(), base.formatType(), base.sourceUrl(), base.about(),
                base.agentNames());
    }

    private static void writeDerived(String videoId, Lyrics base, DerivedState update) {
        File baseFile = lyricsFile(videoId);
        if (baseFile == null || !baseFile.isFile()) {
            return;
        }
        synchronized (DERIVED_LOCK) {
            try {
                DerivedState existing = readDerived(baseFile, base);
                JSONObject root = existing == null ? new JSONObject()
                        : derivedToJson(existing);
                root.put("version", 1);
                root.put("fingerprint", fingerprint(base));
                if (update.translation() != null) {
                    root.put("translation", translationToJson(update.translation()));
                }
                if (update.romanization() != null) {
                    root.put("romanization", romanizationToJson(update.romanization()));
                }
                File target = derivedFile(baseFile);
                ImportedLyricsStore.writeAtomically(target,
                        root.toString().getBytes(StandardCharsets.UTF_8));
            } catch (Exception ex) {
                Logger.printDebug(() -> "Could not save derived lyrics for " + videoId, ex);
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
            String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            JSONObject root = new JSONObject(text);
            if (!fingerprint(base).equals(root.optString("fingerprint", ""))) {
                return null;
            }
            DerivedTranslation translation = null;
            JSONObject transObj = root.optJSONObject("translation");
            if (transObj != null) {
                JSONArray arr = transObj.optJSONArray("lines");
                List<String> lines = new ArrayList<>();
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        lines.add(arr.optString(i, ""));
                    }
                }
                translation = new DerivedTranslation(lines,
                        emptyToNull(transObj.optString("language", "")),
                        transObj.optBoolean("fromGoogle"), transObj.optBoolean("fromAI"),
                        emptyToNull(transObj.optString("model", "")));
            }
            DerivedRomanization romanization = null;
            JSONObject romaObj = root.optJSONObject("romanization");
            if (romaObj != null) {
                romanization = new DerivedRomanization(
                        parseLines(romaObj.optJSONArray("lines")),
                        emptyToNull(romaObj.optString("language", "")),
                        romaObj.optBoolean("perWord"), romaObj.optBoolean("fromGoogle"),
                        romaObj.optBoolean("fromAI"), romaObj.optBoolean("fromEmbedded"),
                        emptyToNull(romaObj.optString("model", "")),
                        emptyToNull(romaObj.optString("localDictionary", "")));
            }
            return translation == null && romanization == null
                    ? null : new DerivedState(translation, romanization);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not read derived lyrics beside " + baseFile.getName(), ex);
            return null;
        }
    }

    private static File derivedFile(File baseFile) {
        return new File(baseFile.getParentFile(), baseFile.getName() + DERIVED_SUFFIX);
    }

    /** Binds derived state to a base lyric: provider, sync flag and normalized line texts. */
    static String fingerprint(Lyrics base) {
        StringBuilder sb = new StringBuilder();
        sb.append(base.providerName()).append('|').append(base.synced()).append('\n');
        for (LyricsLine line : base.lines()) {
            sb.append(line.text() == null ? "" : line.text().trim().replaceAll("\\s+", " "))
                    .append('\n');
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (Exception ex) {
            return Integer.toHexString(sb.toString().hashCode());
        }
    }

    private static JSONObject derivedToJson(DerivedState state) throws Exception {
        JSONObject root = new JSONObject();
        if (state.translation() != null) {
            root.put("translation", translationToJson(state.translation()));
        }
        if (state.romanization() != null) {
            root.put("romanization", romanizationToJson(state.romanization()));
        }
        return root;
    }

    private static JSONObject translationToJson(DerivedTranslation translation) throws Exception {
        JSONObject obj = new JSONObject();
        obj.put("language", translation.language() == null ? JSONObject.NULL : translation.language());
        obj.put("fromGoogle", translation.fromGoogle());
        obj.put("fromAI", translation.fromAI());
        obj.put("model", translation.model() == null ? JSONObject.NULL : translation.model());
        JSONArray arr = new JSONArray();
        for (String line : translation.lines()) {
            arr.put(line == null ? "" : line);
        }
        obj.put("lines", arr);
        return obj;
    }

    private static JSONObject romanizationToJson(DerivedRomanization romanization) throws Exception {
        JSONObject obj = new JSONObject();
        obj.put("language", romanization.language() == null ? JSONObject.NULL : romanization.language());
        obj.put("perWord", romanization.perWord());
        obj.put("fromGoogle", romanization.fromGoogle());
        obj.put("fromAI", romanization.fromAI());
        obj.put("fromEmbedded", romanization.fromEmbedded());
        obj.put("model", romanization.model() == null ? JSONObject.NULL : romanization.model());
        obj.put("localDictionary",
                romanization.localDictionary() == null ? JSONObject.NULL : romanization.localDictionary());
        JSONArray arr = new JSONArray();
        for (LyricsLine line : romanization.lines()) {
            arr.put(lineToJson(line));
        }
        obj.put("lines", arr);
        return obj;
    }

    private static JSONObject lineToJson(LyricsLine line) throws Exception {
        JSONObject obj = new JSONObject();
        obj.put("start", line.startTimeMs());
        obj.put("end", line.endTimeMs());
        obj.put("text", line.text() == null ? "" : line.text());
        obj.put("agentId", line.agentId() == null ? JSONObject.NULL : line.agentId());
        obj.put("isDuet", line.isDuet());
        obj.put("isBG", line.isBG());
        obj.put("songPart", line.songPart() == null ? JSONObject.NULL : line.songPart());
        JSONArray words = new JSONArray();
        for (Word word : line.words()) {
            JSONObject w = new JSONObject();
            w.put("s", word.startMs());
            w.put("e", word.endMs());
            w.put("t", word.text() == null ? "" : word.text());
            w.put("r", word.romaji() == null ? JSONObject.NULL : word.romaji());
            w.put("sp", word.endsWithSpace());
            w.put("ruby", word.ruby() == null ? JSONObject.NULL : word.ruby());
            words.put(w);
        }
        obj.put("words", words);
        return obj;
    }

    private static List<LyricsLine> parseLines(@Nullable JSONArray arr) {
        List<LyricsLine> out = new ArrayList<>();
        if (arr == null) {
            return out;
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            if (obj == null) {
                continue;
            }
            List<Word> words = new ArrayList<>();
            JSONArray wordArr = obj.optJSONArray("words");
            if (wordArr != null) {
                for (int j = 0; j < wordArr.length(); j++) {
                    JSONObject w = wordArr.optJSONObject(j);
                    if (w == null) {
                        continue;
                    }
                    words.add(new Word(w.optLong("s", LyricsLine.NO_TIME),
                            w.optLong("e", LyricsLine.NO_TIME), w.optString("t", ""),
                            emptyToNull(w.optString("r", "")), w.optBoolean("sp"),
                            emptyToNull(w.optString("ruby", ""))));
                }
            }
            out.add(new LyricsLine(obj.optLong("start", LyricsLine.NO_TIME),
                    obj.optLong("end", LyricsLine.NO_TIME), obj.optString("text", ""), words,
                    emptyToNull(obj.optString("agentId", "")), obj.optBoolean("isDuet"),
                    obj.optBoolean("isBG"), emptyToNull(obj.optString("songPart", ""))));
        }
        return out;
    }

    @Nullable
    private static String emptyToNull(@Nullable String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
