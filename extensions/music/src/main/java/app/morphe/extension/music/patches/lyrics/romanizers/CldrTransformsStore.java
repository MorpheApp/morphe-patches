/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3750
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import androidx.annotation.Nullable;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * The CLDR {@code -Latin} transliteration rules, fetched as one archive. Each transform is kept
 * twice: its raw text for the contextual engine, and a literal letter-to-letter table as a
 * fallback. BGN/PCGN variants and the Indic {@code InterIndic} chain are included as well.
 * Downloaded, since the patch merges only XML resources and the rules move with the standard.
 */
public final class CldrTransformsStore {

    /** The CLDR release the rules were taken from. */
    private static final String VERSION = "49.0.0";

    private static final String URL =
            "https://registry.npmjs.org/cldr-transforms/-/cldr-transforms-" + VERSION + ".tgz";
    private static final String ARCHIVE = "cldr-transforms-" + VERSION + ".tgz";

    /**
     * The CLDR transform per table, named without its extension. The Slavic BGN tables stand
     * apart from the general Cyrillic one, since a Russian lyric reads better with the BGN
     * letters.
     */
    private static final String[][] TRANSLITERATIONS = {
            {"Greek-Latin", "greek"},
            {"Cyrillic-Latin", "cyrillic"},
            {"Russian-Latin-BGN", "russian"},
            {"Ukrainian-Latin-BGN", "ukrainian"},
            {"Belarusian-Latin-BGN", "belarusian"},
            {"Bulgarian-Latin-BGN", "bulgarian"},
            {"Macedonian-Latin-BGN", "macedonian"},
            {"Serbian-Latin-BGN", "serbian"},
            {"Georgian-Latin", "georgian"},
            {"Armenian-Latin-BGN", "armenian"},
            {"Hebrew-Latin", "hebrew"},
            {"Arabic-Latin", "arabic"},
            {"Amharic-Latin-BGN", "amharic"},
            {"Syriac-Latin", "syriac"},
            // Indic scripts romanized through the InterIndic chain.
            {"Devanagari-Latin", "devanagari"},
            {"Bengali-Latin", "bengali"},
            {"Gujarati-Latin", "gujarati"},
            {"Gurmukhi-Latin", "gurmukhi"},
            {"Kannada-Latin", "kannada"},
            {"Malayalam-Latin", "malayalam"},
            {"Oriya-Latin", "oriya"},
            {"Tamil-Latin", "tamil"},
            {"Telugu-Latin", "telugu"},
    };

    /**
     * BGN/PCGN alternatives for the scripts whose plain CLDR table spells academic symbols that
     * a lyric reader does not sound. Both are downloaded; the user's setting picks which is tried
     * first (the other stays as the fallback). Keyed by the script name used in {@link #transliterate}.
     */
    private static final String[][] BGN_VARIANTS = {
            {"greek", "Greek-Latin-BGN"},
            {"georgian", "Georgian-Latin-BGN"},
            {"hebrew", "Hebrew-Latin-BGN"},
            {"arabic", "Arabic-Latin-BGN"},
    };

    /** The transform file name for the BGN variant of {@code script}, or null if it has none. */
    @Nullable
    static String bgnTransform(String script) {
        for (String[] variant : BGN_VARIANTS) {
            if (variant[0].equals(script)) return variant[1];
        }
        return null;
    }

    private static final String TABLE_SUFFIX = "_transforms.txt";

    /**
     * A reading the CLDR standard writes one way and a lyric wants another. The key is the
     * letter or pair in the original script; the value wins over the downloaded rule.
     */
    private static final String[][] OVERRIDES = {
            // Modern Greek is read as it is said: CLDR follows the ancient spelling.
            {"greek", "β", "v", "η", "i", "φ", "f",
                    "ου", "u", "αι", "ai", "ει", "i", "αυ", "av", "ευ", "ev",
                    "ηυ", "iv", "ωυ", "o", "μπ", "mp", "ντ", "nd", "γκ", "gk",
                    "γχ", "ch", "τσ", "ts", "τζ", "tz"},
            // Slavic letters read the commonest way: CLDR follows the transliteration standard.
            {"cyrillic", "ё", "yo", "й", "y", "ї", "yi", "ў", "w", "ќ", "kj", "ѓ", "gj",
                    "ѐ", "yo", "ѝ", "i", "ж", "zh", "х", "kh", "ц", "ts", "ч", "ch",
                    "ш", "sh", "щ", "shch", "ю", "yu", "я", "ya", "є", "ye", "љ", "lj",
                    "њ", "nj", "џ", "dz", "ђ", "dj", "ѕ", "dz"},
            // Georgian differs from CLDR only in the ejective apostrophe, which is not sounded.
            {"georgian", "კ", "k", "პ", "p", "ტ", "t", "ყ", "q", "წ", "ts", "ჭ", "ch",
                    "ჳ", "ui"},
            // Armenian BGN aspirates with an apostrophe, which a lyric does not sound.
            {"armenian", "թ", "t", "չ", "ch", "ռ", "r", "ց", "ts", "փ", "p", "ք", "k",
                    "ւ", "v", "և", "ev"},
    };

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "lyrics-cldr-transforms");
        thread.setDaemon(true);
        return thread;
    });

    private static final AtomicBoolean RUNNING = new AtomicBoolean();

    private static final RomanizationDictionary.Channel CHANNEL = new RomanizationDictionary.Channel();

    private CldrTransformsStore() {
    }

    /** Loads the tables on first use, since only the settings row downloads them. */
    public static boolean isReady() {
        for (String[] transliteration : TRANSLITERATIONS) {
            if (CldrTransforms.reader(transliteration[1]) == null) return false;
            // The literal table alone is not enough: the rich engine reads the raw rules.
            if (!CldrTransforms.hasRawRules(transliteration[1])) return false;
        }
        return true;
    }

    /**
     * Removes the tables. Called when the user turns the transliteration rules off.
     */
    public static void delete() {
        CldrTransforms.clear();
        File directory = RomanizationDictionary.directory();
        if (directory == null) return;
        for (String[] transliteration : TRANSLITERATIONS) {
            Utils.deleteQuietly(new File(directory, tableName(transliteration[1])));
            Utils.deleteQuietly(new File(directory, transliteration[0] + "_rules.txt"));
            Utils.deleteQuietly(new File(directory, transliteration[1] + "_rules.txt"));
        }
        for (String[] variant : BGN_VARIANTS) {
            Utils.deleteQuietly(new File(directory, variant[1] + "_rules.txt"));
        }
        for (String chained : CHAINED_TRANSFORMS) {
            Utils.deleteQuietly(new File(directory, chained + "_rules.txt"));
        }
        Utils.deleteQuietly(new File(directory, ARCHIVE));
        Utils.deleteQuietly(new File(directory, ARCHIVE + ".part"));
    }

    /** Starts a fetch if the tables are not loaded. Safe to call whenever the setting is on. */
    public static void ensure(RomanizationDictionary.Listener listener) {
        if (isReady()) {
            listener.onReady(entries());
            return;
        }
        CHANNEL.attach(listener, RUNNING.get());
        if (!RUNNING.compareAndSet(false, true)) return;

        WORKER.execute(() -> {
            try {
                build();
            } catch (Exception ex) {
                Logger.printDebug(() -> "CLDR transforms build failed", ex);
                CHANNEL.onFailed();
            } finally {
                RUNNING.set(false);
                CHANNEL.detach();
            }
        });
    }

    private static int entries() {
        int total = 0;
        for (String[] transliteration : TRANSLITERATIONS) {
            AlphabetRomanizer reader = CldrTransforms.reader(transliteration[1]);
            if (reader != null) total += reader.size();
        }
        return total;
    }

    private static void build() throws IOException {
        File directory = RomanizationDictionary.directory();
        if (directory == null) throw new IOException("no cache directory");

        File archive = new File(directory, ARCHIVE);
        if (!archive.isFile()) {
            RomanizationDictionary.download(URL, archive, ARCHIVE, CldrTransformsStore.CHANNEL);
        }
        extract(archive);
        Utils.deleteQuietly(archive);

        CldrTransformsStore.CHANNEL.onReady(entries());
    }

    /**
     * Reads the literal rules out of the archive and writes one table per script, each a line of
     * {@code "source\ttarget"} per rule.
     */
    private static void extract(File archive)
            throws IOException {
        File directory = RomanizationDictionary.directory();
        if (directory == null) throw new IOException("no cache directory");

        int done = 0;
        try (GZIPInputStream gzip = new GZIPInputStream(
                new BufferedInputStream(new FileInputStream(archive), 1 << 16));
             ByteArrayOutputStream tar = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[1 << 16];
            int read;
            while ((read = gzip.read(buffer)) != -1) {
                tar.write(buffer, 0, read);
            }
            byte[] tarBytes = tar.toByteArray();

            for (String[] transliteration : TRANSLITERATIONS) {
                String entry = "package/transforms/" + transliteration[0] + ".txt";
                byte[] content = TarReader.entry(tarBytes, entry);
                if (content == null) {
                    throw new IOException("no " + entry + " in the CLDR archive");
                }
                writeTable(directory, transliteration[1], content);
                // Raw CLDR for the contextual/`::`-chained engine; literal table kept as fallback.
                writeRawRules(directory, transliteration[0], content);
                writeRawRules(directory, transliteration[1], content);
                CHANNEL.onBuilding(50 + done++ * 50 / TRANSLITERATIONS.length);
            }
            // BGN/PCGN alternatives: both readings are kept so the user's priority choice can
            // pick one without a second download.
            for (String[] variant : BGN_VARIANTS) {
                byte[] c = TarReader.entry(tarBytes, "package/transforms/" + variant[1] + ".txt");
                if (c != null) writeRawRules(directory, variant[1], c);
            }
            // Chained sub-transforms referenced by `::Name;` inside `X-Latin` (Indic/Thai), raw.
            for (String chained : CHAINED_TRANSFORMS) {
                byte[] c = TarReader.entry(tarBytes, "package/transforms/" + chained + ".txt");
                if (c != null) writeRawRules(directory, chained, c);
            }
        }
        CHANNEL.onBuilding(100);
    }

    /** Sub-transforms a `X-Latin` references via `::Name;`, extracted raw for the engine. */
    private static final String[] CHAINED_TRANSFORMS = {
            "InterIndic-Latin",
            "Devanagari-InterIndic", "Bengali-InterIndic", "Gujarati-InterIndic",
            "Gurmukhi-InterIndic", "Kannada-InterIndic", "Malayalam-InterIndic",
            "Oriya-InterIndic", "Tamil-InterIndic", "Telugu-InterIndic",
            "Thai-ThaiSemi", "Thai-ThaiLogical", "ThaiLogical-Latin", "Thai-ThaiLogical",
    };

    /** Writes a transform's raw CLDR text unchanged for {@link CldrTransliterator}. */
    private static void writeRawRules(File directory, String name, byte[] content) throws IOException {
        File built = new File(directory, name + "_rules.txt.building");
        try (Writer out = new BufferedWriter(new OutputStreamWriter(
                new FileOutputStream(built), StandardCharsets.UTF_8), 1 << 16)) {
            out.write(new String(content, StandardCharsets.UTF_8));
        }
        RomanizationDictionary.commit(built, new File(directory, name + "_rules.txt"));
    }

    /** Writes one script's literal rules, with the overrides folded in. */
    private static void writeTable(File directory, String script, byte[] content) throws IOException {
        Map<String, String> rules = parseRules(content, script);

        File built = new File(directory, tableName(script) + ".building");
        try (Writer out = new BufferedWriter(new OutputStreamWriter(
                new FileOutputStream(built), StandardCharsets.UTF_8), 1 << 16)) {
            for (Map.Entry<String, String> rule : rules.entrySet()) {
                out.write(rule.getKey());
                out.write('\t');
                out.write(rule.getValue());
                out.write('\n');
            }
        }
        RomanizationDictionary.commit(built, new File(directory, tableName(script)));
    }

    /**
     * Reads one transform file's literal rules as {@code letter -> reading}: a left side of
     * one or two letters and a right side with no set, context or pipe is all the
     * {@link AlphabetRomanizer} can use.
     */
    private static Map<String, String> parseRules(byte[] content, String script)
            throws IOException {
        Map<String, String> rules = new HashMap<>();
        Map<String, String> variables = new HashMap<>();

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new ByteArrayInputStream(content), StandardCharsets.UTF_8), 1 << 16)) {
            String line;
            while ((line = reader.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.charAt(0) == '#'
                        || trimmed.startsWith("::")) {
                    continue;
                }

                int variable = variableName(trimmed);
                if (variable > 0) {
                    int end = trimmed.indexOf(';', variable);
                    if (end > 0) {
                        variables.put(trimmed.substring(1, variable).trim(),
                                trimmed.substring(variable + 1, end).trim());
                    }
                    continue;
                }

                int arrow = arrow(trimmed);
                if (arrow < 0) continue;
                String lhs = left(trimmed, arrow);
                if (lhs == null || lhs.length() > 2) continue;
                String rhs = expand(trimmed.substring(arrow + 1), variables);
                if (rhs == null) continue;
                rhs = stripMarks(rhs).trim();
                // A capital rule would never be wanted: the small letter's rule reads both.
                // An empty reading spells the letter away: the alef and the hard and soft
                // signs are read as nothing at all, since no syllable sounds them.
                if (lhs.toLowerCase(Locale.ROOT).equals(lhs)) {
                    rules.put(lhs, rhs);
                }
            }
        }
        applyOverrides(rules, script);
        return rules;
    }

    /** The index of the {@code =} in a {@code $variable = value} line, or -1. */
    private static int variableName(String line) {
        if (line.charAt(0) != '$') return -1;
        for (int i = 1; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '=') return i;
            if (c == ' ') continue;
            if (!Character.isLetterOrDigit(c) && c != '_') return -1;
        }
        return -1;
    }

    /**
     * The index of the arrow in a rule read left to right, or -1. Only the arrows that spell
     * the source script on the left are wanted: a reverse rule (Latin on the left, {@code ←})
     * would otherwise put a reading on a letter the engine never looks up.
     */
    private static int arrow(String line) {
        for (int i = 0; i < line.length() - 1; i++) {
            char c = line.charAt(i);
            if ((c == '↔' || c == '→') && i > 0
                    && line.charAt(i - 1) != '\\') {
                return i;
            }
        }
        return -1;
    }

    /**
     * The left side of a rule: a quoted character, or the bare characters up to the arrow.
     * Null when the side is contextual, writes a set, or is not letters: the engine reads
     * letters, not the punctuation the standard transliterates as a courtesy.
     */
    @Nullable
    private static String left(String line, int arrow) {
        String side = line.substring(0, arrow).trim();
        if (side.startsWith("'")) {
            int close = side.indexOf('\'', 1);
            if (close < 0) return null;
            side = side.substring(1, close);
        } else {
            if (side.indexOf('{') >= 0 || side.indexOf('[') >= 0) return null;
            if (side.length() > 2) return null;
            // A bare escaped character such as \; is punctuation, not a reading.
            if (side.length() == 1 && side.charAt(0) == '\\') return null;
        }
        for (int i = 0; i < side.length(); i++) {
            if (!Character.isLetter(side.charAt(i))) return null;
        }
        return side.isEmpty() ? null : side;
    }

    /**
     * The right side with its {@code $variables} expanded, or null when it holds a set, a
     * context or a pipe.
     */
    @Nullable
    private static String expand(String side, Map<String, String> variables) {
        int end = side.indexOf(';');
        if (end >= 0) side = side.substring(0, end);
        StringBuilder out = new StringBuilder(side.length());
        for (int i = 0; i < side.length(); i++) {
            char c = side.charAt(i);
            if (c == '{' || c == '[' || c == '|' || c == '}') return null;
            if (c == '$') {
                int nameEnd = i + 1;
                while (nameEnd < side.length()
                        && (Character.isLetterOrDigit(side.charAt(nameEnd))
                        || side.charAt(nameEnd) == '_')) {
                    nameEnd++;
                }
                String name = side.substring(i + 1, nameEnd);
                String value = variables.get(name);
                if (value == null) return null;
                String expanded = unescape(value);
                // A variable's value can carry a set or context of its own.
                for (int j = 0; j < expanded.length(); j++) {
                    char ec = expanded.charAt(j);
                    if (ec == '{' || ec == '[' || ec == '|' || ec == '}') return null;
                }
                out.append(expanded);
                i = nameEnd - 1;
                continue;
            }
            if (c == '\\') {
                // A \\uXXXX escape names a character the file cannot hold as itself.
                if (i + 5 < side.length() && side.charAt(i + 1) == 'u') {
                    out.append((char) Integer.parseInt(
                            side.substring(i + 2, i + 6), 16));
                    i += 5;
                    continue;
                }
                // Any other backslash is the CLDR escape for punctuation such as \:
                // which the reading does not want.
                i++;
                continue;
            }
            if (c != '\'') out.append(c);
        }
        return out.toString().trim();
    }

    /** A variable value with its {@code \\uXXXX} escapes decoded, or the value whole. */
    private static String unescape(String value) {
        if (!value.contains("\\u")) return value;
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\' && i + 5 < value.length() && value.charAt(i + 1) == 'u') {
                out.append((char) Integer.parseInt(value.substring(i + 2, i + 6), 16));
                i += 5;
                continue;
            }
            out.append(c);
        }
        return out.toString();
    }

    /**
     * Keeps only the letters of a reading. The combining marks and modifier letters CLDR
     * writes to keep the reading reversible are not sounds a lyric sings, and a space is
     * not kept either: the engine spaces the syllables itself.
     */
    private static String stripMarks(String value) {
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isLetter(c)
                    && Character.getType(c) != Character.MODIFIER_LETTER) {
                out.append(c);
            }
        }
        return out.toString();
    }

    /** The modern readings that win over the downloaded rules. */
    private static void applyOverrides(Map<String, String> rules, String script) {
        for (String[] overrides : OVERRIDES) {
            if (!script.equals(overrides[0])) continue;
            for (int i = 1; i < overrides.length; i += 2) {
                rules.put(overrides[i], overrides[i + 1]);
            }
        }
    }

    private static String tableName(String script) {
        return script + TABLE_SUFFIX;
    }

    /**
     * Reads one entry out of a tar archive held in memory, without the tar library Android
     * does not ship. Only the uStar format CLDR's package is written in is read, and only
     * regular files, which is all the archive holds.
     */
    private static final class TarReader {

        private static final int BLOCK = 512;
        private static final int NAME = 0;
        private static final int NAME_LENGTH = 100;
        private static final int SIZE = 124;
        private static final int SIZE_LENGTH = 12;
        private static final int PREFIX = 345;
        private static final int PREFIX_LENGTH = 155;

        private TarReader() {
        }

        @Nullable
        static byte[] entry(byte[] tar, String wanted) throws IOException {
            int offset = 0;
            while (offset + BLOCK <= tar.length) {
                String name = name(tar, offset);
                if (name.isEmpty()) break;
                String full = name(tar, offset, PREFIX, PREFIX_LENGTH);
                if (!full.isEmpty()) {
                    name = full + '/' + name;
                }
                long size = size(tar, offset);
                if (name.equals(wanted)) {
                    if (size > tar.length - offset - BLOCK) {
                        throw new IOException("truncated tar entry " + wanted);
                    }
                    byte[] content = new byte[(int) size];
                    System.arraycopy(tar, offset + BLOCK, content, 0, content.length);
                    return content;
                }
                long total = BLOCK + ((size + BLOCK - 1) / BLOCK) * BLOCK;
                offset += (int) total;
            }
            return null;
        }

        private static String name(byte[] tar, int offset, int field, int length)
                throws IOException {
            int end = offset + field + length;
            if (end > tar.length) throw new IOException("truncated tar header");
            int stop = offset + field;
            while (stop < end && tar[stop] != 0) {
                stop++;
            }
            return new String(tar, offset + field, stop - offset - field,
                    StandardCharsets.UTF_8);
        }

        private static String name(byte[] tar, int offset) throws IOException {
            return name(tar, offset, NAME, NAME_LENGTH);
        }

        private static long size(byte[] tar, int offset) throws IOException {
            String octal = name(tar, offset, SIZE, SIZE_LENGTH);
            long size = 0;
            for (int i = 0; i < octal.length(); i++) {
                char c = octal.charAt(i);
                if (c == ' ' || c == 0) break;
                size = size * 8 + (c - '0');
            }
            return size;
        }
    }
}
