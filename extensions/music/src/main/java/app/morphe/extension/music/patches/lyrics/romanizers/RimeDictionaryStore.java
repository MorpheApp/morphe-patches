/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3851
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import androidx.annotation.Nullable;

import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.utils.DaemonThreads;

/**
 * The word readings for the languages a Rime dictionary knows, taken from Rime word lists,
 * which know a word the {@link UniDictionaryStore} character tables do not. The character reading of a
 * Han character comes from {@link UniDictionaryStore}; this store only adds what a word is read as.
 *
 * <p>One table per language, named by the BCP-47 primary language tag. The language the user
 * asked to romanize picks the table, so a new language is one row in {@link #BUILTIN} or one line
 * of {@link Settings#LYRICS_RIME_CUSTOM_DICTS}.
 *
 * <p>Only Cantonese ships. Every other word list is added by the user, who supplies its URL
 * and therefore judges its license and freshness; the patch never bundles a list whose terms
 * it cannot vouch for. Downloaded rather than shipped, because the patch can only merge XML
 * resources and because a word list goes stale as soon as the source moves on.
 */
@SuppressWarnings({"unused", "ConstantValue"})
public final class RimeDictionaryStore {

    /** The character table a word table falls back to for the characters a word does not cover. */
    public static final int CHAR_SOURCE_AUTO = 0;
    public static final int CHAR_SOURCE_CANTONESE = 1;
    public static final int CHAR_SOURCE_PINYIN = 2;
    public static final int CHAR_SOURCE_NONE = 3;
    /** Progress on the character tables is the Local provider's row to report, not this one's. */
    public static final RomanizationDictionary.Listener SILENT = new RomanizationDictionary.Listener() {
        @Override
        public void onDownload(String fileName, int percent) {
        }

        @Override
        public void onBuilding(int percent) {
        }

        @Override
        public void onReady(int entries) {
        }

        @Override
        public void onFailed() {
        }
    };
    /** The Rime dictionaries read by this store, each the word list of one language. */
    private static final List<RimeLang> BUILTIN = List.of(
            // The commit is what names the version: the file is updated in place, and the table
            // has to be rebuilt when it changes.
            new RimeLang("yue",
                    "https://raw.githubusercontent.com/rime/rime-cantonese/"
                            + "259f0e48bba840c3a2e0d117539e96937f3d89bc/jyut6ping3.words.dict.yaml",
                    "cantonese_words.yaml",
                    "cantonese_words_259f0e48bba840c3a2e0d117539e96937f3d89bc_v2.bin",
                    "粤语",
                    new byte[]{'M', 'C', 'Y', 'W', '0', '0', '0', '2'},
                    1 << 20, CHAR_SOURCE_CANTONESE, false));
    /** The word table files, one per language, opened on first use. */
    private static final Map<String, WordTableFile> TABLES = new HashMap<>();
    private static final ExecutorService WORKER = DaemonThreads.newSingleThreadExecutor("lyrics-rime-dict");
    private static final AtomicBoolean RUNNING = new AtomicBoolean();
    /** Set while a saved choice is fetching its tables one after another. */
    private static final AtomicBoolean BATCHING = new AtomicBoolean();
    private static final RomanizationDictionary.Channel CHANNEL = new RomanizationDictionary.Channel();
    /** A word table of a few hundred thousand lines is already far past a useful size. */
    private static final int MAX_LINES = 4_000_000;
    /**
     * The characters read from one source. {@link #MAX_LINES} alone still lets a tiny archive
     * that unpacks to the same four million long lines cost minutes of reading, so the total
     * read is bounded as well. The largest real list seen is about twenty million characters.
     */
    private static final long MAX_SOURCE_CHARS = 64L << 20;
    /**
     * What a user-supplied word list may download as. The largest Rime list seen is twenty
     * megabytes of text; anything far past that is not a word list, and a zip could otherwise
     * be made to fill the disk.
     */
    private static final long MAX_SOURCE_BYTES = 64L << 20;
    /** Forwards progress only: a per-table "ready" would end the batch early. */
    private static final RomanizationDictionary.Listener BATCH_PROGRESS = new RomanizationDictionary.Listener() {
        @Override
        public void onDownload(String fileName, int percent) {
            CHANNEL.onDownload(fileName, percent);
        }

        @Override
        public void onBuilding(int percent) {
            CHANNEL.onBuilding(percent);
        }

        @Override
        public void onReady(int entries) {
        }

        @Override
        public void onFailed() {
        }
    };
    /** The size the built-in table is known to download at, shown before it is fetched. */
    private static final String FALLBACK_BUILTIN_MB = "3 MB";
    /**
     * A single line longer than this is not a word list, and reading it would cost the heap
     * far more than the entry could ever be worth.
     */
    private static final int MAX_LINE_LENGTH = 1 << 16;
    /**
     * The languages whose Han characters are read by a romanizer this build already has. These
     * are reserved even when the language list cannot be read: a word table under one of them
     * would shadow a reading that works.
     */
    private static final Set<String> HAN_READING_LANGUAGES = Set.of("ja", "zh", "yue");
    private static volatile Snapshot snapshot;
    /** The tags the romanization language list offers, read once. */
    private static volatile Set<String> shippedLanguages;

    private RimeDictionaryStore() {
    }

    /** Whether the language the user asked for has a word table here. */
    public static boolean isActive() {
        return lang() != null;
    }

    /**
     * Loads on first use; the character tables must be there too, or per-character readings
     * a word table does not cover would be missing.
     */
    public static boolean isReady() {
        RimeLang lang = lang();
        return lang != null && characterTablesReady(lang) && table(lang).open() != null;
    }

    /** Whether the chosen language needs a character table at all, and has it. */
    private static boolean characterTablesReady(RimeLang lang) {
        return effectiveCharSource(lang) == CHAR_SOURCE_NONE || UniDictionaryStore.isReady();
    }

    /** What {@code AUTO} resolves to: Cantonese for {@code yue}/Hakka, none for Hokkien/Min Dong
     * (their lists carry their own readings), pinyin otherwise. */
    static int effectiveCharSource(RimeLang lang) {
        return effectiveCharSource(lang.charSource, lang.code);
    }

    static int effectiveCharSource(int charSource, String code) {
        if (charSource != CHAR_SOURCE_AUTO) return charSource;
        return switch (code) {
            case "yue", "hak" -> CHAR_SOURCE_CANTONESE;
            case "nan", "cdo" -> CHAR_SOURCE_NONE;
            default -> CHAR_SOURCE_PINYIN;
        };
    }

    /**
     * Removes one language's word table, for when the user takes that list away. Must run while
     * the settings still name the language, since the file names come from that row.
     */
    public static void deleteTable(String code) {
        RimeLang lang = langs().get(code);
        // A reserved row, or a built-in table that is switched off, has left the table map but its
        // files are still named after it.
        if (lang == null) lang = storedLang(code);
        if (lang != null) {
            removeFiles(lang);
        }
    }

    /** The row of a language that parsed but is not a reading source right now. */
    @Nullable
    private static RimeLang storedLang(String code) {
        for (RimeLang lang : loaded().stored) {
            if (lang.code.equals(code)) return lang;
        }
        for (RimeLang lang : BUILTIN) {
            if (lang.code.equals(code)) return lang;
        }
        return null;
    }

    private static void removeFiles(RimeLang lang) {
        synchronized (TABLES) {
            WordTableFile table = TABLES.remove(lang.code);
            if (table != null) {
                table.clear();
            }
        }
        File directory = RomanizationDictionary.directory();
        if (directory == null) {
            return;
        }
        Utils.deleteQuietly(new File(directory, lang.tableName));
        RomanizationDictionary.deleteArchive(directory, lang.archive);
    }

    /** Forgets the cached tables and the parsed settings, so the next read sees a change. */
    public static void reset() {
        snapshot = null;
        synchronized (TABLES) {
            for (WordTableFile table : TABLES.values()) {
                table.clear();
            }
            TABLES.clear();
        }
    }

    /** The reading of a character, delegated to the shared character tables. */
    @Nullable
    public static String reading(char c) {
        return reading(c, lang());
    }

    /** Null leaves the line to be read a character at a time. */
    @Nullable
    public static WordReadingTable word() {
        RimeLang lang = lang();
        return lang == null ? null : table(lang).open();
    }

    /** Word table of a language by code, for the language picked for ruby, not for romanization. */
    @Nullable
    public static WordReadingTable word(String code) {
        RimeLang lang = langForCode(code);
        return lang == null ? null : table(lang).open();
    }

    public static boolean isReady(String code) {
        RimeLang lang = langForCode(code);
        return lang != null && characterTablesReady(lang) && table(lang).open() != null;
    }

    @Nullable
    public static String reading(char c, String code) {
        return reading(c, langForCode(code));
    }

    @Nullable
    private static String reading(char c, @Nullable RimeLang lang) {
        if (lang == null) return null;
        return switch (effectiveCharSource(lang)) {
            case CHAR_SOURCE_CANTONESE -> UniDictionaryStore.cantoneseReading(c);
            case CHAR_SOURCE_PINYIN -> UniDictionaryStore.pinyinReading(c);
            default -> null;
        };
    }

    @Nullable
    private static RimeLang langForCode(String code) {
        if (code == null) return null;
        String subtag = code.toLowerCase(Locale.ROOT).split("-", 2)[0];
        return langs().get(subtag);
    }

    /** Starts a fetch if the table is not loaded. Safe to call whenever the setting is on. */
    public static void ensure(RomanizationDictionary.Listener listener) {
        if (isReady()) {
            listener.onReady(entries());
            return;
        }
        // A saved choice is already fetching every ticked table, this one among them. Starting a
        // second build beside it would queue the same work twice behind the single worker.
        if (BATCHING.get()) {
            CHANNEL.attach(listener, false);
            return;
        }
        CHANNEL.attach(listener, RUNNING.get());
        if (!RUNNING.compareAndSet(false, true)) return;

        // The language is read once, here: a build that finished after the user switched
        // language must not report the table it built as the new language's.
        RimeLang lang = lang();
        if (lang == null) {
            // Nothing to fetch for this language; say so rather than leaving the listener
            // waiting, which would hold the settings row's progress at "downloading".
            RUNNING.set(false);
            CHANNEL.onReady(0);
            CHANNEL.detach();
            return;
        }
        WORKER.execute(() -> {
            try {
                build(lang, CHANNEL);
            } catch (Exception ex) {
                Logger.printDebug(() -> "Rime dictionary build failed", ex);
                CHANNEL.onFailed();
            } finally {
                RUNNING.set(false);
                CHANNEL.detach();
            }
        });
    }

    /**
     * Fetches every ticked table, one after another, so a Save downloads what the boxes promised
     * rather than only the table of the chosen language. Progress goes through the same listener
     * a single fetch uses, but only the end of the last table reports ready.
     *
     * <p>A fetch already on its way is not canceled: the worker is single threaded, so this
     * batch waits behind it and reattaches its listener when its turn comes.
     */
    public static void ensureSelected(RomanizationDictionary.Listener listener) {
        if (anySelectedNeedsCharacterTable()
                && !UniDictionaryStore.isRunning() && !UniDictionaryStore.isReady()) {
            UniDictionaryStore.ensure(SILENT);
        }
        List<RimeLang> targets = new ArrayList<>(langs().values());
        if (targets.isEmpty()) {
            listener.onReady(0);
            return;
        }
        BATCHING.set(true);
        CHANNEL.attach(listener, false);
        WORKER.execute(() -> {
            boolean failed = false;
            int entries = 0;
            try {
                // A one-off fetch may have run in between and let go of the channel.
                CHANNEL.attach(listener, false);
                for (RimeLang target : targets) {
                    try {
                        if (table(target).open() == null) {
                            build(target, BATCH_PROGRESS);
                        }
                        WordReadingTable open = table(target).open();
                        if (open != null) entries = open.size();
                    } catch (Exception ex) {
                        Logger.printDebug(() -> "Rime dictionary build failed: " + target.code, ex);
                        failed = true;
                    }
                }
                if (failed) {
                    CHANNEL.onFailed();
                } else {
                    CHANNEL.onReady(entries);
                }
            } finally {
                BATCHING.set(false);
                CHANNEL.detach();
            }
        });
    }

    /** The name shown under a reading, for the dictionary that supplied it. */
    @Nullable
    public static String dictionaryName() {
        RimeLang lang = lang();
        return lang == null ? null : lang.dictionaryName;
    }

    /** The languages the user added, for the settings row, in the order they were added. */
    public static List<String> customLanguages() {
        List<String> codes = new ArrayList<>();
        for (RimeLang lang : loaded().stored) {
            codes.add(lang.code);
        }
        return codes;
    }

    /** The built-in tables whose switch is on, read from the comma separated setting. */
    static Set<String> parseBuiltin(@Nullable String stored) {
        Set<String> on = new HashSet<>();
        if (stored == null || stored.isBlank()) return on;
        for (String token : stored.split(",")) {
            String code = token.trim().toLowerCase(Locale.ROOT);
            if (!code.isEmpty()) on.add(code);
        }
        return on;
    }

    /** Records whether a built-in table is ticked, so it is fetched only when asked for. */
    public static void setBuiltinSelected(String code, boolean selected) {
        String stored = Settings.LYRICS_RIME_BUILTIN_SELECTED.get();
        StringBuilder kept = new StringBuilder();
        if (stored != null && !stored.isBlank()) {
            for (String token : stored.split(",")) {
                String value = token.trim();
                if (value.isEmpty() || value.equalsIgnoreCase(code)) continue;
                if (Utils.isNotEmpty(kept)) kept.append(',');
                kept.append(value);
            }
        }
        if (selected) {
            if (Utils.isNotEmpty(kept)) kept.append(',');
            kept.append(code);
        }
        Settings.LYRICS_RIME_BUILTIN_SELECTED.save(kept.toString());
        reset();
    }

    /** Whether the switch of a built-in table is on, for the dialog to draw its box. */
    public static boolean isBuiltinRowSelected(String code) {
        return loaded().builtinOn.contains(code.toLowerCase(Locale.ROOT));
    }

    /**
     * The stored line of a user-added list, so a caller can rewrite the setting without
     * rebuilding the line from fields it would have to know the order of.
     */
    @Nullable
    public static String customRow(String code) {
        String stored = Settings.LYRICS_RIME_CUSTOM_DICTS.get();
        if (stored == null || stored.isBlank()) return null;
        for (String line : stored.split("\n")) {
            if (line.isBlank()) continue;
            String[] parts = line.split("\\|", 2);
            if (parts.length > 0 && parts[0].trim().equalsIgnoreCase(code)) {
                return line;
            }
        }
        return null;
    }

    /**
     * The tables that ship already added, in the order they are listed. Cantonese is the example:
     * it is what a user-added list is meant to look like, and it is already in the list rather
     * than something that has to be added.
     */
    public static List<String> builtinLanguages() {
        List<String> codes = new ArrayList<>();
        for (RimeLang lang : BUILTIN) {
            codes.add(lang.code);
        }
        return codes;
    }

    /** The name of a built-in table, or null when the language has none. */
    @Nullable
    public static String builtinLabel(String code) {
        for (RimeLang lang : BUILTIN) {
            if (lang.code.equalsIgnoreCase(code)) return lang.dictionaryName;
        }
        return null;
    }

    /** The name the user gave a language, or null when it is not one of theirs. */
    @Nullable
    public static String customLabel(String code) {
        for (RimeLang lang : loaded().stored) {
            if (lang.code.equalsIgnoreCase(code)) return lang.dictionaryName;
        }
        return null;
    }

    /**
     * Whether a user-supplied row names a language this build already reads, which is a row
     * that is kept but never used for reading.
     */
    public static boolean isReserved(String code) {
        return isShippedLanguage(code);
    }

    /**
     * The size and source shown under a row: the table's size on disk and the repository it came
     * from, as "~3 MB, rime/rime-cantonese". The size of a built-in table is known before it is
     * fetched, so it reads the same either way; an added list has no size until it is on disk,
     * and shows only its repository until then.
     *
     * @return the summary, or null when the row names no table.
     */
    @Nullable
    public static String summaryFor(String code) {
        RimeLang lang = storedLang(code);
        if (lang == null) return null;

        String repo = repositoryOf(lang.url);
        final long bytes = downloadedBytes(lang);
        String megabytes = bytes > 0
                ? Math.max(1, Math.round(bytes / (1024.0 * 1024.0))) + " MB"
                : (!lang.custom ? FALLBACK_BUILTIN_MB : null);
        if (megabytes == null) {
            return repo;
        }
        return repo == null ? "~" + megabytes : "~" + megabytes + ", " + repo;
    }

    /** The table file's size, or 0 when it has not been built. */
    private static long downloadedBytes(RimeLang lang) {
        File directory = RomanizationDictionary.directory();
        if (directory == null) return 0;
        File table = new File(directory, lang.tableName);
        return table.isFile() ? table.length() : 0;
    }

    /** The "owner/repo" a git URL names: the first two non-empty path segments. */
    @Nullable
    private static String repositoryOf(String url) {
        try {
            URL parsed = new URL(url);
            String path = parsed.getPath();
            if (path == null || path.isEmpty()) return null;
            // The owner/repo is the first two non-empty path segments; the file and its
            // branch live after them (e.g., raw.githubusercontent.com/owner/repo/branch/file).
            String[] parts = path.split("/");
            String owner = null, repo = null;
            for (String part : parts) {
                if (part.isEmpty()) continue;
                if (owner == null) owner = part;
                else if (repo == null) {
                    repo = part;
                    break;
                }
            }
            if (owner == null || repo == null) return null;
            return owner + "/" + repo;
        } catch (MalformedURLException ex) {
            Logger.printDebug(() -> "Not a repository url: " + url, ex);
            return null;
        }
    }

    /** Whether the table of the language in use needs the character tables beside it. */
    public static boolean needsCharacterTable() {
        RimeLang lang = lang();
        return lang != null && effectiveCharSource(lang) != CHAR_SOURCE_NONE;
    }

    /** Whether any ticked table reads characters through the character tables. */
    private static boolean anySelectedNeedsCharacterTable() {
        for (RimeLang lang : langs().values()) {
            if (effectiveCharSource(lang) != CHAR_SOURCE_NONE) return true;
        }
        return false;
    }

    /**
     * Starts the character tables and then the word table, for the Rime Wordlist provider. The word
     * table alone is not enough to read a line: the characters no word covers come from
     * {@link UniDictionaryStore}, so both are fetched before the table reports ready.
     */
    public static void ensureForProvider(RomanizationDictionary.Listener listener) {
        if (needsCharacterTable() && !UniDictionaryStore.isRunning() && !UniDictionaryStore.isReady()) {
            UniDictionaryStore.ensure(SILENT);
        }
        ensure(listener);
    }

    /**
     * Whether the language already has a table, the built-in one included. A built-in table that is
     * switched off still counts: a second list under the same code could never be read.
     */
    public static boolean hasLanguage(String code) {
        if (langs().containsKey(code)) return true;
        for (RimeLang lang : BUILTIN) {
            if (lang.code.equals(code)) return true;
        }
        return false;
    }

    /**
     * Whether the language is read through a table right now: a built-in table whose switch is on,
     * or one of the user's lists. A built-in table that is switched off is not a reading source.
     */
    public static boolean isSelected(String code) {
        return langs().containsKey(code);
    }

    /** Whether a language may get a user-supplied list: one this build does not already read. */
    public static boolean canAddLanguage(String code) {
        return !hasLanguage(code) && !isShippedLanguage(code);
    }

    private static int entries() {
        WordReadingTable words = word();
        return words == null ? 0 : words.size();
    }

    private static void build(RimeLang lang, RomanizationDictionary.Listener listener)
            throws IOException {
        File directory = RomanizationDictionary.requireDirectory();

        // A language taken away while the fetch ran has nothing to write and nothing to say.
        if (!langs().containsKey(lang.code)) return;

        WordTableFile table = table(lang);
        // A word list larger than the table it is read into cannot add anything the table
        // would keep, so a list past this size is not fetched at all.
        table.build(directory, lang.url, lang.archive,
                (archive, builder, buildListener) -> addWords(lang.url, lang.custom, archive, builder,
                        buildListener),
                listener, MAX_SOURCE_BYTES);
        WordReadingTable built = table.open();
        listener.onReady(built == null ? 0 : built.size());
    }

    /** How many dictionaries one list may pull in through {@code import_tables}, itself included. */
    private static final int MAX_IMPORTED_FILES = 32;
    /** Download bytes for one whole list, its imports included, however many files that spans. */
    private static final long MAX_TOTAL_DOWNLOAD_BYTES = 128L << 20;
    /** How long one whole list may take to fetch and read, imports included. */
    private static final long DOWNLOAD_DEADLINE_NANOS =
            java.util.concurrent.TimeUnit.SECONDS.toNanos(120);
    /** Entries one archive may carry before its main list is looked for no further. */
    private static final int MAX_ZIP_ENTRIES = 1024;
    /** Decompressed bytes one archive may expand to while being scanned or read. */
    private static final long MAX_ZIP_BYTES = 192L << 20;
    /** Column labels one header may declare; librime only ever reads four of them. */
    private static final int MAX_COLUMNS = 64;
    /** Characters of composed reading a codeless word may reach before it is left out. */
    private static final int MAX_COMPOSED_READING_CHARS = 512;

    /** The reading weight read from one column, with the column's own spelling still attached. */
    record ParsedWeight(float weight, boolean hasWeight, boolean percent) {
        static final ParsedWeight MISSING = new ParsedWeight(0f, false, false);
    }

    /**
     * Reads a word list and its header imports into the table. A zip is read from its entries,
     * never unpacked to disk; a plain list's imports are fetched from beside it under the same
     * bounds. Parsing follows librime (see {@link #collectFromStream}); words listed without a
     * reading are composed afterwards from the single-character readings.
     */
    static void addWords(String baseUrl, boolean custom, File archive,
                       WordReadingTable.Builder builder,
                                 RomanizationDictionary.Listener listener) throws IOException {
        CollectState state = new CollectState();
        state.downloadRemaining = Math.max(0,
                MAX_TOTAL_DOWNLOAD_BYTES - archive.length());
        Set<String> visited = new LinkedHashSet<>();
        // The address decides the name, but the bytes decide how to read it: an archive served
        // from an address without ".zip" at the end is still an archive, and reading it as text
        // would fill the table with the zip header instead of failing.
        if (!isArchive(archive)) {
            Header header;
            try (InputStream in = new BufferedInputStream(new FileInputStream(archive), 1 << 16)) {
                header = collectFromStream(in, builder, state, listener);
            }
            visited.add(canonicalImportKey(baseUrl));
            collectRemoteImports(baseUrl, header.imports, visited, state, builder, listener);
        } else {
            List<String> entries = zipEntryNames(archive);
            String main = firstEntry(entries, true);
            if (main == null) main = firstEntry(entries, false);
            if (main == null) {
                throw new IOException("no .dict.yaml inside " + archive.getName());
            }
            // Imports resolve from the main .dict.yaml, never from sibling zip entries.
            collectZipEntry(archive, main, builder, state, listener);
        }
        composeCodeless(state, builder);
        listener.onBuilding(100);
    }

    /** The first entry of the archive that is a word list, preferring {@code .dict.yaml} names. */
    @Nullable
    private static String firstEntry(List<String> entries, boolean dictOnly) {
        for (String entry : entries) {
            if (dictOnly ? isDictFile(entry) : isWordList(entry)) return entry;
        }
        return null;
    }

    /** Fetches and reads the dictionaries a plain list imports from beside it, recursively. */
    private static void collectRemoteImports(String baseUrl, List<String> imports,
                                             Set<String> visited, CollectState state,
                                             WordReadingTable.Builder builder,
                                             RomanizationDictionary.Listener listener) {
        for (String importName : imports) {
            for (String candidate : importCandidates(importName)) {
                if (visited.size() >= MAX_IMPORTED_FILES || state.budget.exhausted
                        || state.downloadRemaining <= 0) return;
                String resolved = resolveImportUrl(baseUrl, candidate);
                if (resolved == null || !visited.add(canonicalImportKey(resolved))) continue;
                if (collectRemoteFile(baseUrl, resolved, importName, visited, state, builder,
                        listener)) {
                    break;
                }
            }
        }
    }

    /** Downloads one imported list, reads it recursively, then removes it. @return whether it was read. */
    private static boolean collectRemoteFile(String baseUrl, String url, String importName,
                                             Set<String> visited, CollectState state,
                                             WordReadingTable.Builder builder,
                                             RomanizationDictionary.Listener listener) {
        File directory = RomanizationDictionary.directory();
        if (directory == null) return false;
        if (state.downloadRemaining <= 0) return false;
        File file = null;
        try {
            // Fresh temp name per import, so leftovers/collisions cannot fake its content.
            file = java.nio.file.Files.createTempFile(directory.toPath(),
                    "rime_import_", ".tmp").toFile();
            long cap = Math.min(MAX_SOURCE_BYTES, state.downloadRemaining);
            RomanizationDictionary.download(url, file, importName, listener, cap,
                    state.budget.deadlineNanos,
                    target -> isAllowedImportRedirect(baseUrl, target));
            state.downloadRemaining = Math.max(0, state.downloadRemaining - file.length());
            Header header;
            try (InputStream in = new BufferedInputStream(new FileInputStream(file), 1 << 16)) {
                header = collectFromStream(in, builder, state, listener);
            }
            // Removed before recursing, so import chains do not pile downloads on disk.
            Utils.deleteQuietly(file);
            file = null;
            collectRemoteImports(url, header.imports, visited, state, builder, listener);
            return true;
        } catch (IOException ex) {
            // A failed import leaves the main list's readings standing.
            Logger.printDebug(() -> "Rime import skipped: " + url, ex);
            return false;
        } finally {
            if (file != null) Utils.deleteQuietly(file);
        }
    }

    /** The file names an imported table name may resolve to, most specific first. */
    static List<String> importCandidates(String importName) {
        String name = importName.trim();
        if (name.isEmpty()) return List.of();
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".dict.yaml") || lower.endsWith(".dict.yml")
                || lower.endsWith(".yaml") || lower.endsWith(".yml")) {
            return List.of(name);
        }
        return List.of(name + ".dict.yaml", name + ".yaml", name);
    }

    /** The import's address beside {@code baseUrl}, or null if it would leave its https/host/directory. */
    @Nullable
    static String resolveImportUrl(String baseUrl, String candidate) {
        // Only a plain relative file name; nothing a server could reinterpret past the checks.
        if (candidate == null || candidate.isEmpty()
                || candidate.contains("%") || candidate.contains("?") || candidate.contains("#")
                || candidate.contains("\\")) {
            return null;
        }
        for (String segment : candidate.split("/")) {
            if (segment.equals("..") || segment.equals(".")) return null;
        }
        try {
            URI base = new URI(baseUrl);
            String basePath = base.getPath();
            if (basePath == null || base.getHost() == null) return null;
            int slash = basePath.lastIndexOf('/');
            if (slash < 0) return null;
            String directory = basePath.substring(0, slash + 1);
            URI resolved = base.resolve(candidate).normalize();
            if (!"https".equals(resolved.getScheme())) return null;
            if (!base.getHost().equalsIgnoreCase(resolved.getHost())) return null;
            String path = resolved.getPath();
            if (path == null || !path.startsWith(directory)) return null;
            return resolved.toString();
        } catch (Exception ex) {
            return null;
        }
    }

    /** Whether a redirect target stays inside the directory {@code baseUrl} lives in. */
    static boolean isAllowedImportRedirect(String baseUrl, String target) {
        try {
            URI base = new URI(baseUrl);
            URI dest = new URI(target);
            String basePath = base.getPath();
            if (basePath == null || base.getHost() == null || dest.getHost() == null) {
                return false;
            }
            if (!"https".equals(dest.getScheme())) return false;
            if (!base.getHost().equalsIgnoreCase(dest.getHost())) return false;
            int slash = basePath.lastIndexOf('/');
            if (slash < 0) return false;
            String path = dest.normalize().getPath();
            return path != null && path.startsWith(basePath.substring(0, slash + 1));
        } catch (Exception ex) {
            return false;
        }
    }

    /** Dedup identity of an import: scheme/host lowered, default port and query/fragment dropped. */
    static String canonicalImportKey(String url) {
        try {
            URI uri = new URI(url);
            StringBuilder key = new StringBuilder();
            key.append(uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT));
            key.append("://");
            if (uri.getHost() != null) {
                key.append(uri.getHost().toLowerCase(Locale.ROOT));
                if (uri.getPort() > 0 && uri.getPort() != 443) key.append(':').append(uri.getPort());
            } else {
                key.append(uri.getRawAuthority() == null ? "" : uri.getRawAuthority());
            }
            key.append(uri.getPath() == null ? "" : uri.getPath());
            return key.toString();
        } catch (Exception ex) {
            return url;
        }
    }

    /** Reads one named entry of the archive, returning its header, or null when it is absent. */
    @Nullable
    private static Header collectZipEntry(File archive, String entry,
                                          WordReadingTable.Builder builder, CollectState state,
                                          RomanizationDictionary.Listener listener)
            throws IOException {
        try (ZipInputStream zip = openZip(archive)) {
            long expanded = 0;
            ZipEntry current;
            while ((current = zip.getNextEntry()) != null) {
                if (current.getName().equals(entry)) {
                    return collectFromStream(zip, builder, state, listener);
                }
                expanded = consumeCounted(zip, expanded);
            }
        }
        return null;
    }

    private static List<String> zipEntryNames(File archive) throws IOException {
        List<String> names = new ArrayList<>();
        long expanded = 0;
        try (ZipInputStream zip = openZip(archive)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (!entry.isDirectory()) names.add(entry.getName());
                // Skipping an entry still decompresses it; count that work like reading it.
                expanded = consumeCounted(zip, expanded);
                if (names.size() > MAX_ZIP_ENTRIES) break;
            }
        }
        return names;
    }

    private static ZipInputStream openZip(File archive) throws IOException {
        return new ZipInputStream(new BufferedInputStream(
                new FileInputStream(archive), 1 << 16));
    }

    /** Reads and discards the current entry, returning the expanded total so far. */
    private static long consumeCounted(ZipInputStream zip, long expanded) throws IOException {
        byte[] scratch = new byte[1 << 13];
        int read;
        while ((read = zip.read(scratch)) != -1) {
            expanded += read;
            if (expanded > MAX_ZIP_BYTES) {
                throw new IOException("zip expands past " + MAX_ZIP_BYTES + " bytes");
            }
        }
        return expanded;
    }

    /** Reads codeless words from their single characters' readings; uncovered words are left out. */
    static void composeCodeless(CollectState state, WordReadingTable.Builder builder) {
        for (String text : state.codeless) {
            if (builder.contains(text)) continue;
            StringBuilder reading = new StringBuilder();
            boolean composed = true;
            for (int i = 0; i < text.length(); ) {
                int codePoint = text.codePointAt(i);
                i += Character.charCount(codePoint);
                WordReadingTable.Candidate entry =
                        state.charReadings.get(new String(Character.toChars(codePoint)));
                if (entry == null) {
                    composed = false;
                    break;
                }
                if (reading.length() > 0) reading.append(' ');
                reading.append(entry.reading());
                if (reading.length() > MAX_COMPOSED_READING_CHARS) {
                    composed = false;
                    break;
                }
            }
            if (composed && reading.length() > 0) {
                builder.put(text, reading.toString());
            }
        }
    }

    /** The shared budget and lookups of one whole list, its imports included. */
    static final class CollectState {
        final Budget budget = new Budget(System.nanoTime() + DOWNLOAD_DEADLINE_NANOS);
        /** Download bytes still available to this list's imports, main file already spent. */
        long downloadRemaining = MAX_TOTAL_DOWNLOAD_BYTES;
        /** The heaviest reading seen for each single character, for {@link #composeCodeless}. */
        final Map<String, WordReadingTable.Candidate> charReadings = new HashMap<>();
        /** Words listed without a reading, deduplicated, in the order the lists name them. */
        final Set<String> codeless = new LinkedHashSet<>();
    }

    /** The line and character budget of a whole list; an exhausted budget stops the read. */
    static final class Budget {
        int seen;
        long chars;
        boolean exhausted;
        private final long deadlineNanos;

        Budget(long deadlineNanos) {
            this.deadlineNanos = deadlineNanos;
        }

        /** Counts one line by the characters actually read for it; false when spent. */
        boolean count(long readChars) {
            if (++seen > MAX_LINES) exhausted = true;
            chars += readChars;
            if (chars > MAX_SOURCE_CHARS) exhausted = true;
            if (deadlineNanos > 0 && System.nanoTime() > deadlineNanos) exhausted = true;
            return !exhausted;
        }
    }

    /** Whether the file starts with the bytes a zip starts with. */
    private static boolean isArchive(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            return in.read() == 'P' && in.read() == 'K';
        }
    }

    /** One list's header: where its columns are, and which other lists it imports. */
    static final class Header {
        /** The declared column labels in order, or null when the header declares none. */
        List<String> columns;
        final List<String> imports = new ArrayList<>();
        int textColumn = 0;
        int codeColumn = 1;
        int weightColumn = 2;
        int stemColumn = -1;
        /** False when the declared columns name no text or code column: librime rejects the file. */
        boolean usable = true;

        /** Settles the column indices from the declaration, once the header has been read. */
        void applyColumns() {
            if (columns == null) return;
            textColumn = columns.indexOf("text");
            codeColumn = columns.indexOf("code");
            weightColumn = columns.indexOf("weight");
            stemColumn = columns.indexOf("stem");
            usable = textColumn >= 0 && codeColumn >= 0;
        }
    }

    /** Reads one list into the table, returning its header for the caller to resolve imports.
     * A data line before any {@code ...} separator ends the header there (headerless lists). */
    static Header collectFromStream(InputStream in, WordReadingTable.Builder builder,
                                            CollectState state,
                                            RomanizationDictionary.Listener listener)
            throws IOException {
        Header header = new Header();
        boolean dataMode = false;
        boolean enableComment = true;
        boolean inColumns = false;
        boolean inImports = false;
        boolean firstLine = true;

        try (LineReader reader = new LineReader(in)) {
            String raw;
            long readBefore = 0;
            while (!state.budget.exhausted && (raw = reader.readLine()) != null) {
                // Count bytes actually read, so overlong lines still spend budget.
                long readNow = reader.consumed();
                boolean within = state.budget.count(readNow - readBefore);
                readBefore = readNow;
                if (!within) break;
                String line = rtrim(raw);
                if (firstLine) {
                    line = stripBom(line);
                    firstLine = false;
                }
                String trimmed = line.trim();

                if (!dataMode) {
                    if (trimmed.equals("...")) {
                        header.applyColumns();
                        dataMode = true;
                        continue;
                    }
                    // Blank/comment lines inside a block list do not close the block.
                    if ((inColumns || inImports)
                            && (trimmed.isEmpty() || trimmed.startsWith("#"))) {
                        continue;
                    }
                    if (inColumns && trimmed.startsWith("-")) {
                        addDeclared(header.columns, cleanListItem(trimmed));
                        continue;
                    }
                    inColumns = false;
                    if (inImports && trimmed.startsWith("-")) {
                        addImport(header, cleanListItem(trimmed));
                        continue;
                    }
                    inImports = false;
                    if (trimmed.startsWith("columns:")) {
                        String rest = trimmed.substring("columns:".length()).trim();
                        if (rest.startsWith("[")) {
                            header.columns = parseInlineList(rest);
                        } else if (rest.isEmpty()) {
                            header.columns = new ArrayList<>();
                            inColumns = true;
                        } else {
                            header.columns = new ArrayList<>(List.of(cleanListItem(rest)));
                        }
                        continue;
                    }
                    if (trimmed.startsWith("import_tables:")) {
                        String rest = trimmed.substring("import_tables:".length()).trim();
                        if (rest.startsWith("[")) {
                            for (String item : parseInlineList(rest)) addImport(header, item);
                        } else if (rest.isEmpty()) {
                            inImports = true;
                        } else {
                            addImport(header, rest);
                        }
                        continue;
                    }
                    if (isHeaderLine(trimmed)) continue;
                    // The first data line before any separator: this list has no header end.
                    header.applyColumns();
                    dataMode = true;
                }

                if (line.isEmpty()) continue;
                if (enableComment && line.startsWith("#")) {
                    if (trimmed.equals("# no comment")) enableComment = false;
                    continue;
                }
                if (!header.usable) continue;
                processDataLine(line, header, state, builder);
                if (state.budget.seen % WordTableFile.PROGRESS_EVERY == 0) {
                    listener.onBuilding(Math.min(99,
                            state.budget.seen / WordTableFile.PROGRESS_EVERY));
                }
            }
            // Charge the unread tail (an overlong final line) to the budget too.
            long tail = reader.consumed() - readBefore;
            if (tail > 0) state.budget.count(tail);
        }
        return header;
    }

    private static void addDeclared(@Nullable List<String> columns, String item) {
        // A block under columns: can only follow the declaration that opened the list.
        if (columns != null && !item.isEmpty() && columns.size() < MAX_COLUMNS) {
            columns.add(item);
        }
    }

    private static void addImport(Header header, String item) {
        // Capped at build time, so a huge import list cannot blow up later dedup.
        if (!item.isEmpty() && header.imports.size() < MAX_IMPORTED_FILES
                && !header.imports.contains(item)) {
            header.imports.add(item);
        }
    }

    /** A {@code - item} list line without its dash, its comment, or its quotes. */
    private static String cleanListItem(String trimmed) {
        String item = trimmed.startsWith("-") ? trimmed.substring(1).trim() : trimmed;
        int comment = item.indexOf('#');
        if (comment >= 0) item = item.substring(0, comment).trim();
        if (item.length() >= 2 && item.startsWith("\"") && item.endsWith("\"")) {
            item = item.substring(1, item.length() - 1).trim();
        }
        return item;
    }

    /** The items of a flow list like {@code [text, code, weight]}. */
    static List<String> parseInlineList(String rest) {
        int end = rest.lastIndexOf(']');
        String inside = end >= 0 ? rest.substring(1, end) : rest.substring(1);
        List<String> out = new ArrayList<>();
        for (String part : inside.split(",")) {
            String item = cleanListItem(part.trim());
            if (!item.isEmpty()) out.add(item);
            if (out.size() >= MAX_COLUMNS) break;
        }
        return out;
    }

    /** Whether a header-mode line is header matter rather than the first data line. */
    private static boolean isHeaderLine(String trimmed) {
        return trimmed.isEmpty()
                || trimmed.startsWith("#")
                || trimmed.equals("---")
                || trimmed.matches("[A-Za-z_][A-Za-z0-9_-]*\\s*:.*");
    }

    /**
     * One data line: text, reading and weight out of the columns the header named, the stem
     * reading beside the reading when the header declares a stem column, and a word without a
     * reading set aside for {@link #composeCodeless}.
     */
    private static void processDataLine(String line, Header header, CollectState state,
                                WordReadingTable.Builder builder) {
        String[] fields = line.split("\t", -1);
        if (fields.length <= header.textColumn) return;
        String text = rtrim(fields[header.textColumn]);
        if (text.isEmpty()) return;

        String code = field(fields, header.codeColumn);
        // Bracketed shared readings: keep the first, ahead of any annotation.
        int cut = code.indexOf('[');
        if (cut >= 0) code = code.substring(0, cut);
        code = code.trim();
        if (code.isEmpty()) {
            // Longer forms are dropped by the builder anyway; do not collect them.
            if (text.length() <= WordReadingTable.MAX_WORD_LENGTH) {
                state.codeless.add(text);
            }
            return;
        }

        ParsedWeight weight = parseWeight(field(fields, header.weightColumn));
        builder.putWeighted(text, code, weight.weight(), weight.hasWeight(), weight.percent());
        noteCharReading(state, text, code, weight);
        String stem = field(fields, header.stemColumn).trim();
        cut = stem.indexOf('[');
        if (cut >= 0) stem = stem.substring(0, cut).trim();
        if (!stem.isEmpty() && !stem.equals(code)) {
            builder.putWeighted(text, stem, weight.weight(), weight.hasWeight(), weight.percent());
            noteCharReading(state, text, stem, weight);
        }
    }

    /** Remembers the heaviest reading of a single character, for {@link #composeCodeless}. */
    private static void noteCharReading(CollectState state, String text, String code,
                                        ParsedWeight weight) {
        if (text.codePointCount(0, text.length()) != 1) return;
        WordReadingTable.Candidate candidate = new WordReadingTable.Candidate(code,
                weight.weight(), weight.hasWeight(), weight.percent());
        WordReadingTable.Candidate kept = state.charReadings.get(text);
        if (kept == null
                || (candidate.hasWeight() ? candidate.weight() : 0f)
                        > (kept.hasWeight() ? kept.weight() : 0f)) {
            state.charReadings.put(text, candidate);
        }
    }

    private static String field(String[] fields, int column) {
        return column >= 0 && column < fields.length ? fields[column] : "";
    }

    /** Parses a weight as librime does: {@code %} = relative to one surface form; empty,
     * unparseable, negative or non-finite means no weight. */
    static ParsedWeight parseWeight(@Nullable String raw) {
        if (raw == null) return ParsedWeight.MISSING;
        String value = raw.trim();
        if (value.isEmpty()) return ParsedWeight.MISSING;
        boolean percent = value.endsWith("%");
        if (percent) value = value.substring(0, value.length() - 1).trim();
        try {
            double parsed = Double.parseDouble(value);
            if (!Double.isFinite(parsed) || parsed < 0) return ParsedWeight.MISSING;
            return new ParsedWeight((float) parsed, true, percent);
        } catch (NumberFormatException ex) {
            return ParsedWeight.MISSING;
        }
    }

    private static String rtrim(String line) {
        int end = line.length();
        while (end > 0 && Character.isWhitespace(line.charAt(end - 1))) end--;
        return end == line.length() ? line : line.substring(0, end);
    }

    private static String stripBom(String line) {
        return line.startsWith("\uFEFF") ? line.substring(1) : line;
    }

    /** A file named as a Rime dictionary, rather than some other YAML beside it. */
    private static boolean isDictFile(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".dict.yaml") || lower.endsWith(".dict.yml");
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private static boolean isWordList(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return isDictFile(lower) || lower.endsWith(".yaml") || lower.endsWith(".yml");
    }

    /** The table of the language, or a new one named by the row. */
    private static WordTableFile table(RimeLang lang) {
        synchronized (TABLES) {
            return TABLES.computeIfAbsent(lang.code,
                    k -> new WordTableFile(lang.tableName, lang.magic, lang.slotCount, 2, true));
        }
    }

    /** The language the user asked to romanize, as a BCP-47 primary subtag. */
    @Nullable
    private static RimeLang lang() {
        String language = Settings.LYRICS_ROMANIZE_LANGUAGE.get();
        if (language == null) return null;
        String subtag = language.toLowerCase(Locale.ROOT).split("-", 2)[0];
        return langs().get(subtag);
    }

    /** The built-in tables plus the user's, parsed once per settings value. */
    private static Map<String, RimeLang> langs() {
        return loaded().langs;
    }

    private static Snapshot loaded() {
        String stored = Settings.LYRICS_RIME_CUSTOM_DICTS.get();
        if (stored == null) stored = "";
        String builtinRaw = Settings.LYRICS_RIME_BUILTIN_SELECTED.get();
        if (builtinRaw == null) builtinRaw = "";

        Snapshot held = snapshot;
        if (held != null && held.raw.equals(stored) && held.builtinRaw.equals(builtinRaw)) {
            return held;
        }

        List<RimeLang> parsed = parseCustom(stored);
        Set<String> builtinOn = parseBuiltin(builtinRaw);
        Map<String, RimeLang> map = new LinkedHashMap<>();
        for (RimeLang lang : BUILTIN) {
            // A built-in table is read only while its switch is on, so an upgrade spends no data
            // on a table nobody asked for.
            if (builtinOn.contains(lang.code)) {
                map.put(lang.code, lang);
            }
        }
        for (RimeLang lang : parsed) {
            // The built-in table of a language is never replaced by a downloaded one, and a
            // language the build already reads keeps its reading: a word list under "ja" would
            // otherwise take Japanese away from the dictionary that ships with it. The row is
            // still kept in the setting, so it can be seen and removed rather than stranded.
            if (isShippedLanguage(lang.code)) continue;
            map.putIfAbsent(lang.code, lang);
        }
        map = Collections.unmodifiableMap(map);
        held = new Snapshot(stored, builtinRaw, Collections.unmodifiableList(parsed),
                Collections.unmodifiableSet(builtinOn), map);
        snapshot = held;
        return held;
    }

    /**
     * One line per list, as {@code subtag|label|url|charSource}. A malformed line is skipped
     * rather than taking the good ones down with it.
     */
    private static List<RimeLang> parseCustom(@Nullable String stored) {
        List<RimeLang> parsed = new ArrayList<>();
        if (stored == null || stored.isEmpty()) return parsed;

        for (String line : stored.split("\n")) {
            if (line.isBlank()) continue;
            String[] parts = line.split("\\|", 4);
            if (parts.length < 4) continue;

            String code = parts[0].trim().toLowerCase(Locale.ROOT);
            String label = parts[1].trim();
            String url = parts[2].trim();
            if (!isValidCode(code) || label.isEmpty() || !isSecure(url)) continue;

            // Two lines for one language would show the same row twice, and only the first could
            // ever supply a reading. The first line wins, as it does in the table map.
            boolean seen = false;
            for (RimeLang already : parsed) {
                if (already.code.equals(code)) {
                    seen = true;
                    break;
                }
            }
            if (seen) continue;

            parsed.add(new RimeLang(code, url, archiveName(code, url),
                    tableName(code, url), label, magicFor(code),
                    1 << 20, parseCharSource(parts[3]), true));
        }
        return parsed;
    }

    /** Whether the build already reads this language through its own list. */
    public static boolean isShippedLanguage(String code) {
        Set<String> cached = shippedLanguages;
        if (cached == null) {
            cached = readShippedLanguages();
            shippedLanguages = cached;
        }
        return cached.contains(code);
    }

    private static Set<String> readShippedLanguages() {
        try {
            Set<String> read = new HashSet<>();
            for (String value : ResourceUtils.getStringArray(
                    "morphe_music_lyrics_romanize_language_entry_values")) {
                if (value != null && !value.isBlank()) {
                    read.add(value.trim().toLowerCase(Locale.ROOT));
                }
            }
            if (!read.isEmpty()) return read;
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not read the romanization language list", ex);
        }
        // The list could not be read, so the languages that read Han are reserved by hand
        // rather than leaving them open to a list that would take their reading away.
        return HAN_READING_LANGUAGES;
    }

    /**
     * A BCP-47 primary tag this store can match: two or three lowercase letters. A region
     * suffix is not accepted, because the language is chosen by primary subtag and a row keyed
     * by a longer tag would never be selected. The tag ends up in a file name, so nothing else
     * may get through.
     */
    static boolean isValidCode(String code) {
        if (code.length() < 2 || code.length() > 3) return false;
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c < 'a' || c > 'z') return false;
        }
        return true;
    }

    /** Only a plain HTTPS address is fetched: the app carries no authority to vouch for more. */
    static boolean isSecure(String url) {
        return url.startsWith("https://") && url.length() > "https://".length();
    }

    /**
     * The stored names carry the address, so pointing a language at another list rebuilds it
     * instead of reusing the old table. The suffix follows the address, which is only a hint:
     * the reader tells a zip from a plain word list by its bytes.
     */
    static String archiveName(String code, String url) {
        String suffix = isZip(url) ? ".zip" : ".yaml";
        return "rime_" + code + "_" + Integer.toHexString(url.hashCode()) + suffix;
    }

    /**
     * The address's own name, ignoring a query string, as the only thing that says a zip was
     * asked for.
     */
    static boolean isZip(String url) {
        String path = url.split("[?#]", 2)[0];
        return path.toLowerCase(Locale.ROOT).endsWith(".zip");
    }

    static String tableName(String code, String url) {
        // The v2 suffix retires tables written in the single-reading layout.
        return "rime_" + code + "_" + Integer.toHexString(url.hashCode()) + "_v2.bin";
    }

    /**
     * Eight bytes naming the table's writer; a table built for another language or address
     * would not match and is rebuilt.
     */
    static byte[] magicFor(String code) {
        byte[] magic = {'M', 'R', 'I', 'M', 'E', 0, 0, 0};
        int hash = code.hashCode();
        magic[5] = (byte) hash;
        magic[6] = (byte) (hash >>> 8);
        magic[7] = (byte) (hash >>> 16);
        return magic;
    }

    static int parseCharSource(String value) {
        return switch (value.trim().toUpperCase(Locale.ROOT)) {
            case "CANTONESE" -> CHAR_SOURCE_CANTONESE;
            case "PINYIN" -> CHAR_SOURCE_PINYIN;
            case "NONE" -> CHAR_SOURCE_NONE;
            default -> CHAR_SOURCE_AUTO;
        };
    }

    /** One language's word table: where it is fetched from and what it is stored as. */
    @SuppressWarnings("SameParameterValue")
    private record RimeLang(String code, String url, String archive, String tableName,
                            String dictionaryName, byte[] magic, int slotCount,
                            int charSource, boolean custom) {
    }

    /**
     * The tables the user added, with the settings text they were parsed from. Kept as one
     * snapshot because {@link #lang()} runs for every character read, which is far too often to
     * parse the setting each time.
     *
     * @param raw        The custom-list setting this was parsed from.
     * @param builtinRaw The built-in switch setting this was parsed from, so ticking one is seen at once.
     * @param stored     Every row that parsed, including the ones whose language is reserved.
     * @param builtinOn  The built-in tables whose switch is on.
     * @param langs      The tables a language may actually be read with.
     */
    private record Snapshot(String raw, String builtinRaw, List<RimeLang> stored,
                            Set<String> builtinOn, Map<String, RimeLang> langs) {
    }

    /**
     * A line reader whose memory is bounded by the line length, not by the stream:
     * {@link java.io.BufferedReader#readLine()} would grow a line as long as a decompression
     * bomb says.
     */
    private static final class LineReader implements Closeable {
        private final Reader reader;
        private final char[] buffer = new char[1 << 13];
        private int at;
        private int end;
        /** Characters read from the stream, which is what bounds the work a source can ask for. */
        private long consumed;
        /** Set after a '\r', so the '\n' of a CRLF pair does not end a second, empty line. */
        private boolean afterCarriageReturn;

        LineReader(InputStream in) {
            reader = new InputStreamReader(in, StandardCharsets.UTF_8);
        }

        /** Characters read so far, whatever became of them. */
        long consumed() {
            return consumed;
        }

        /**
         * Null at the end of the stream. A line longer than {@link #MAX_LINE_LENGTH} is
         * consumed and comes back empty, which the caller skips like any other blank line.
         */
        @Nullable
        String readLine() throws IOException {
            StringBuilder line = new StringBuilder(64);
            boolean tooLong = false;

            while (true) {
                if (at >= end) {
                    end = reader.read(buffer);
                    at = 0;
                    if (end <= 0) {
                        return tooLong ? null : line.toString();
                    }
                }
                final char c = buffer[at++];
                consumed++;

                if (afterCarriageReturn) {
                    afterCarriageReturn = false;
                    if (c == '\n') continue;
                }
                if (c == '\r') {
                    afterCarriageReturn = true;
                    return tooLong ? "" : line.toString();
                }
                if (c == '\n') {
                    return tooLong ? "" : line.toString();
                }
                if (tooLong) continue;
                if (line.length() >= MAX_LINE_LENGTH) {
                    line.setLength(0);
                    tooLong = true;
                    continue;
                }
                line.append(c);
            }
        }

        @Override
        public void close() throws IOException {
            reader.close();
        }
    }

}
