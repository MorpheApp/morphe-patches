/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3851
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.MalformedURLException;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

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
    private static final int SLOT_COUNT = 1 << 20;
    /** Three quarters of the slots, as finding a free one takes long in a table that is fuller. */
    private static final int MAX_WORDS = SLOT_COUNT / 4 * 3;
    /** The Rime dictionaries read by this store, each the word list of one language. */
    private static final List<RimeLang> BUILTIN = List.of(
            // The commit is what names the version: the file is updated in place, and the table
            // has to be rebuilt when it changes.
            new RimeLang("yue",
                    "https://raw.githubusercontent.com/rime/rime-cantonese/"
                            + "259f0e48bba840c3a2e0d117539e96937f3d89bc/jyut6ping3.words.dict.yaml",
                    "cantonese_words.yaml",
                    "cantonese_words_259f0e48bba840c3a2e0d117539e96937f3d89bc.bin",
                    "粤语",
                    new byte[]{'M', 'C', 'Y', 'W', '0', '0', '0', '1'},
                    SLOT_COUNT, CHAR_SOURCE_CANTONESE, false));
    /** The word table files, one per language, opened on first use. */
    private static final Map<String, WordTableFile> TABLES = new HashMap<>();
    private static final ExecutorService WORKER = DaemonThreads.newSingleThreadExecutor("lyrics-rime-dict");
    private static final AtomicBoolean RUNNING = new AtomicBoolean();
    /** Set while a saved choice is fetching its tables one after another. */
    private static final AtomicBoolean BATCHING = new AtomicBoolean();
    private static final RomanizationDictionary.Channel CHANNEL = new RomanizationDictionary.Channel();
    /**
     * What a user-supplied word list may download as. The largest Rime list seen is twenty
     * megabytes of text; anything far past that is not a word list, and a zip could otherwise
     * be made to fill the disk.
     */
    private static final long MAX_SOURCE_BYTES = 64L << 20;
    /** Download bytes for one whole list, its imports included. */
    private static final long MAX_TOTAL_DOWNLOAD_BYTES = 128L << 20;
    /** Entries one archive may carry before its main list is looked for no further. */
    private static final int MAX_ZIP_ENTRIES = 1024;
    /** How long a failed list is left alone before it is fetched again. */
    private static final long FAILURE_COOLDOWN_NANOS =
            java.util.concurrent.TimeUnit.MINUTES.toNanos(10);
    /** When each language last failed to build, so a broken list is not fetched on every load. */
    private static final java.util.Map<String, Long> LAST_FAILURES = new java.util.HashMap<>();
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
        return lang != null && characterTablesReady(lang) && isCurrentTable(lang);
    }

    /**
     * Whether the built table is one this build's reader wrote. Tables from before weights
     * were kept carry no weights, so their readings lack everything the reader has learned
     * since (imports, columns, weights); they are rebuilt once instead of trusted forever.
     */
    private static boolean isCurrentTable(RimeLang lang) {
        WordReadingTable table = table(lang).open();
        return table != null && table.weighted();
    }

    /** Whether the chosen language needs a character table at all, and has it. */
    private static boolean characterTablesReady(RimeLang lang) {
        return lang.charSource == CHAR_SOURCE_NONE || UniDictionaryStore.isReady();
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
        File table = new File(directory, lang.tableName);
        Utils.deleteQuietly(table);
        Utils.deleteQuietly(RomanizationDictionary.buildingFile(table));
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
        return lang != null && characterTablesReady(lang) && isCurrentTable(lang);
    }

    @Nullable
    public static String reading(char c, String code) {
        return reading(c, langForCode(code));
    }

    @Nullable
    private static String reading(char c, @Nullable RimeLang lang) {
        if (lang == null) return null;
        return switch (lang.charSource) {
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
        // Automatic fetches wait out the cooldown after a failure; an explicit Save goes
        // through ensureSelected instead, which always tries again.
        synchronized (LAST_FAILURES) {
            Long failedAt = LAST_FAILURES.get(lang.code);
            if (failedAt != null && System.nanoTime() - failedAt < FAILURE_COOLDOWN_NANOS) {
                RUNNING.set(false);
                CHANNEL.onFailed();
                CHANNEL.detach();
                return;
            }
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
            int failedCount = 0;
            int entries = 0;
            try {
                // A one-off fetch may have run in between and let go of the channel.
                CHANNEL.attach(listener, false);
                for (RimeLang target : targets) {
                    try {
                        if (!isCurrentTable(target)) {
                            build(target, BATCH_PROGRESS);
                        }
                        WordReadingTable open = table(target).open();
                        if (open != null) {
                            entries += open.size();
                        } else {
                            failedCount++;
                        }
                    } catch (Exception ex) {
                        Logger.printDebug(() -> "Rime dictionary build failed: " + target.code, ex);
                        failedCount++;
                    }
                }
                if (failedCount == 0) {
                    CHANNEL.onReady(entries);
                } else if (failedCount < targets.size()) {
                    CHANNEL.onPartial(entries, failedCount);
                } else {
                    CHANNEL.onFailed();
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
        return lang != null && lang.charSource != CHAR_SOURCE_NONE;
    }

    /** Whether any ticked table reads characters through the character tables. */
    private static boolean anySelectedNeedsCharacterTable() {
        for (RimeLang lang : langs().values()) {
            if (lang.charSource != CHAR_SOURCE_NONE) return true;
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
        if (!isCurrent(lang)) return;

        WordTableFile table = table(lang);
        WordReadingTable existing = table.open();
        if (existing != null && !existing.weighted()) {
            table.delete();
        }
        // A word list larger than the table it is read into cannot add anything the table
        // would keep, so a list past this size is not fetched at all.
        try {
            table.build(directory, lang.url, lang.archive,
                    (archive, builder, buildListener) -> addWords(lang.url, archive, builder,
                            buildListener),
                    listener, MAX_SOURCE_BYTES);
        } catch (IOException | RuntimeException ex) {
            synchronized (LAST_FAILURES) {
                if (LAST_FAILURES.size() > 128) LAST_FAILURES.clear();
                LAST_FAILURES.put(lang.code, System.nanoTime());
            }
            throw ex;
        }
        synchronized (LAST_FAILURES) {
            LAST_FAILURES.remove(lang.code);
        }
        if (!isCurrent(lang)) {
            // Taken away while it was built, and nothing else would delete the table anymore.
            removeFiles(lang);
            return;
        }
        WordReadingTable built = table.open();
        listener.onReady(built == null ? 0 : built.size());
    }

    /** Whether a language is still read with the list it was read with before. */
    private static boolean isCurrent(RimeLang lang) {
        RimeLang current = langs().get(lang.code);
        return current != null && current.tableName.equals(lang.tableName);
    }

    /**
     * Reads a word list into the table. A list may arrive as the YAML itself or as a zip holding
     * it; the zip is read from its entries rather than unpacked, so nothing it names can be written
     * outside the dictionary directory. The lists it imports are the files beside it.
     */
    static void addWords(String url, File archive, WordReadingTable.Builder builder,
                         RomanizationDictionary.Listener listener) throws IOException {
        RimeDictionaryReader reader = new RimeDictionaryReader(builder, MAX_WORDS, listener);
        DownloadBudget budget = new DownloadBudget(
                Math.max(0, MAX_TOTAL_DOWNLOAD_BYTES - archive.length()));
        // The address decides the name, but the bytes decide how to read it: an archive served
        // from an address without ".zip" at the end is still an archive, and reading it as text
        // would fill the table with the zip header instead of failing.
        if (isArchive(archive)) {
            try (ZipFile zip = new ZipFile(archive)) {
                ZipEntry list = findWordList(zip);
                String name = list.getName();
                reader.read(zip.getInputStream(list), (context, fileName) -> {
                    String folder = context.substring(0, context.lastIndexOf('/') + 1);
                    ZipEntry imported = zip.getEntry(folder + fileName);
                    return imported == null || imported.isDirectory()
                            ? null : zip.getInputStream(imported);
                }, name);
            }
        } else {
            reader.read(new FileInputStream(archive),
                    (context, fileName) -> openImport(context.isEmpty() ? url : context,
                            fileName, budget),
                    url);
        }

        // Such as a web page that came instead of the list.
        if (builder.size() == 0) throw new IOException("no words in " + archive.getName());
    }

    /** Whether the file starts with the bytes a zip starts with. */
    private static boolean isArchive(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            return in.read() == 'P' && in.read() == 'K';
        }
    }

    /**
     * A Rime archive holds other YAML beside the list, so the list proper is looked for first and
     * any YAML is only a fallback.
     */
    private static ZipEntry findWordList(ZipFile zip) throws IOException {
        if (zip.size() > MAX_ZIP_ENTRIES) {
            throw new IOException("archive has more than " + MAX_ZIP_ENTRIES + " entries");
        }
        ZipEntry fallback = null;
        for (ZipEntry entry : Collections.list(zip.entries())) {
            if (entry.isDirectory()) continue;
            if (isDictFile(entry.getName())) return entry;
            if (fallback == null && isWordList(entry.getName())) fallback = entry;
        }
        if (fallback == null) throw new IOException("no .dict.yaml inside " + zip.getName());
        return fallback;
    }

    /** Opens a file beside a list, or gives null if the server does not have it. */
    @Nullable
    private static InputStream openImport(String listUrl, String fileName,
                                          DownloadBudget budget) throws IOException {
        String url = importUrl(listUrl, fileName);
        if (url == null) return null;
        if (budget.remaining <= 0) {
            throw new IOException("word list imports pass the download limit");
        }
        // One more attempt after a short wait: a reset or a busy answer at open time is
        // common enough that losing the whole list to it would be wrong, but a file that
        // stays unreachable fails the list it belongs to (the reader tries its other
        // spellings first, then gives up).
        for (int attempt = 0; ; attempt++) {
            try {
                InputStream in = RomanizationDictionary.openConnection(url, fileName,
                        target -> isAllowedImportRedirect(listUrl, target)).getInputStream();
                return new CountingInputStream(in, budget);
            } catch (FileNotFoundException ex) {
                Logger.printDebug(() -> "No word list at " + url, ex);
                return null;
            } catch (IOException ex) {
                if (attempt > 0) throw ex;
                try {
                    Thread.sleep(1000L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException("word list import was interrupted", interrupted);
                }
            }
        }
    }

    /** Whether a redirect target stays inside the directory {@code listUrl} lives in. */
    static boolean isAllowedImportRedirect(String listUrl, String target) {
        try {
            java.net.URI base = new java.net.URI(listUrl);
            java.net.URI dest = new java.net.URI(target);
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

    /** The shared download budget of one list: bytes left, and when fetching must stop. */
    private static final class DownloadBudget {
        long remaining;
        final long deadlineNanos = System.nanoTime()
                + java.util.concurrent.TimeUnit.SECONDS.toNanos(120);

        DownloadBudget(long remaining) {
            this.remaining = remaining;
        }
    }

    /** Counts downloaded bytes against a budget and stops at its deadline. */
    private static final class CountingInputStream extends InputStream {
        private final InputStream delegate;
        private final DownloadBudget budget;

        CountingInputStream(InputStream delegate, DownloadBudget budget) {
            this.delegate = delegate;
            this.budget = budget;
        }

        @Override
        public int read() throws IOException {
            int value = delegate.read();
            if (value >= 0) count(1);
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int read = delegate.read(buffer, offset, length);
            if (read > 0) count(read);
            return read;
        }

        private void count(int bytes) throws IOException {
            budget.remaining -= bytes;
            if (budget.remaining < 0) {
                throw new IOException("word list imports pass the download limit");
            }
            if (System.nanoTime() > budget.deadlineNanos) {
                throw new IOException("word list imports pass the time limit");
            }
        }

        @Override
        public void close() throws IOException {
            delegate.close();
        }
    }

    /** Null for a file outside the folder of the list, whose address is all the user agreed to. */
    @Nullable
    static String importUrl(String listUrl, String fileName) throws MalformedURLException {
        // An import name is a plain relative file name: no encoding, query, fragment or
        // parent segments for a server to reinterpret past the folder check below.
        if (fileName.contains("%") || fileName.contains("?") || fileName.contains("#")
                || fileName.contains("\\")) {
            return null;
        }
        for (String segment : fileName.split("/")) {
            if (segment.equals("..") || segment.equals(".")) return null;
        }
        URL folder = new URL(new URL(listUrl), ".");
        // The dot keeps a file name with a colon from being read as an address of its own.
        String url = new URL(folder, "./" + fileName).toString();
        return url.startsWith(folder.toString()) ? url : null;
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
                    k -> new WordTableFile(lang.tableName, lang.magic, lang.slotCount, true));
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
                    SLOT_COUNT, parseCharSource(parts[3], code), true));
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
        return "rime_" + code + "_" + Integer.toHexString(url.hashCode()) + ".bin";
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

    /** Automatic takes the characters that are closest to the language. */
    static int parseCharSource(String value, String code) {
        return switch (value.trim().toUpperCase(Locale.ROOT)) {
            case "CANTONESE" -> CHAR_SOURCE_CANTONESE;
            case "PINYIN" -> CHAR_SOURCE_PINYIN;
            case "NONE" -> CHAR_SOURCE_NONE;
            default -> switch (code) {
                case "yue", "hak" -> CHAR_SOURCE_CANTONESE;
                // Lists of the Min languages read every character themselves.
                case "nan", "cdo" -> CHAR_SOURCE_NONE;
                default -> CHAR_SOURCE_PINYIN;
            };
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
}
