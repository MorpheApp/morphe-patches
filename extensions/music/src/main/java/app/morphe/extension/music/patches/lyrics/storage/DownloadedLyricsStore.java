/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.storage;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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
    private static final String RAW_SUFFIX = ".raw";
    private static final String ROMBED_SUFFIX = ".rombed.txt";
    private static final String SECTIONS_SUFFIX = ".sec.txt";
    private static final String TRANS_SEGMENT = ".trans.";
    private static final String TXT_SUFFIX = ".txt";
    private static final String TEMP_SUFFIX = ".tmp";
    private static final String TTML_FORMAT_TYPE = "ttml";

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
            return new Lyrics(parsed, header.provider(), header.synced(),
                    rombed, translations, null, header.songwriters(), header.credits(),
                    rawFormat, header.formatType(), header.sourceUrl(),
                    header.about(), header.agentNames());
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not load downloaded lyrics for " + videoId, ex);
            return null;
        }
    }

    /** Saves base lyrics and any embedded romanization/translations for {@code videoId}. */
    public static void save(@Nullable String videoId, @Nullable Lyrics lyrics) {
        writeLyrics(videoId, lyrics, false);
    }

    /**
     * Replaces saved offline lyrics for {@code videoId}, removing stale sidecars only after the
     * new base file is written atomically so an I/O error cannot lose the previous offline copy.
     */
    public static void replace(@Nullable String videoId, @Nullable Lyrics lyrics) {
        writeLyrics(videoId, lyrics, true);
    }

    private static void writeLyrics(@Nullable String videoId, @Nullable Lyrics lyrics,
                                    boolean replaceSidecars) {
        if (videoId == null || videoId.isEmpty()
                || lyrics == null || lyrics == Lyrics.NOT_FOUND || lyrics.isEmpty()) {
            return;
        }
        File file = lyricsFile(videoId);
        if (file == null) {
            return;
        }
        try {
            List<String> fileLines = new ArrayList<>();
            LyricsCache.appendLyrics(fileLines, lyrics, videoId);
            writeAtomically(file, String.join("\n", fileLines).getBytes(StandardCharsets.UTF_8));
            LyricsCache.writeRaw(file, lyrics.rawFormat());
            if (replaceSidecars) {
                deleteSidecars(file);
            }
            writeEmbeddedSidecars(file, lyrics);
        } catch (IOException ex) {
            Logger.printDebug(() -> (replaceSidecars ? "Could not replace" : "Could not save")
                    + " downloaded lyrics for " + videoId, ex);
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

    private static void deleteSidecars(File file) {
        File dir = file.getParentFile();
        if (dir == null) {
            return;
        }
        String rawName = file.getName() + RAW_SUFFIX;
        String sidecarPrefix = file.getName() + ".";
        File[] files = dir.listFiles((d, name) ->
                name.startsWith(sidecarPrefix) && !name.equals(rawName));
        if (files == null) {
            return;
        }
        for (File sidecar : files) {
            if (sidecar.isFile()) {
                Utils.deleteQuietly(sidecar);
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

    private static void writeLineListSidecar(@Nullable String videoId, String suffix,
                                             @Nullable List<String> lines, String label) {
        if (videoId == null || videoId.isEmpty() || lines == null || lines.isEmpty()) {
            return;
        }
        File file = lyricsFile(videoId);
        if (file == null) {
            return;
        }
        File target = new File(file.getParentFile(), file.getName() + suffix);
        try {
            writeAtomically(target, String.join("\n", lines).getBytes(StandardCharsets.UTF_8));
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
        return sameLineTexts(stored.lines(), candidate.lines());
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
        if (stored == null || stored.lines().size() != expectedLines.size()) {
            return false;
        }
        List<LyricsLine> storedLines = stored.lines();
        for (int i = 0; i < storedLines.size(); i++) {
            String a = storedLines.get(i).text();
            String b = expectedLines.get(i);
            if (!(a == null ? "" : a).equals(b == null ? "" : b)) {
                return false;
            }
        }
        return true;
    }

    private static boolean sameLineTexts(List<LyricsLine> a, List<LyricsLine> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            String left = a.get(i).text();
            String right = b.get(i).text();
            if (!(left == null ? "" : left).equals(right == null ? "" : right)) {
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

    private static void writeAtomically(File target, byte[] data) throws IOException {
        File temp = new File(target.getParentFile(), target.getName() + TEMP_SUFFIX);
        Files.write(temp.toPath(), data);
        try {
            Files.move(temp.toPath(), target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException atomicUnsupported) {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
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
        return new Lyrics(base.lines(), base.providerName(), base.synced(),
                rombed, translations, base.romanizations(), base.songwriters(),
                credits != null ? credits : base.credits(),
                base.rawFormat(), base.formatType(), base.sourceUrl(),
                about != null ? about : base.about(), base.agentNames());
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
}
