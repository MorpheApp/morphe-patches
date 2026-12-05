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
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import app.morphe.extension.shared.Logger;

/**
 * The CLDR transliteration rules, one {@link AlphabetRomanizer} per script: a script written as
 * it sounds is read letter by letter, everything else whole. Adding a table touches
 * {@code CldrTransformsStore.TRANSLITERATIONS}, {@link #STRIP_ACCENTS} and {@link #scriptPredicate};
 * the Slavic BGN tables share the Cyrillic blocks and predicate.
 */
final class CldrTransforms {

    /** The reader of each script the store has written a table for. */
    private static final Map<String, AlphabetRomanizer> READERS = new HashMap<>();

    private static final Map<String, Boolean> STRIP_ACCENTS = new HashMap<>();

    static {
        STRIP_ACCENTS.put("greek", Boolean.TRUE);
        STRIP_ACCENTS.put("cyrillic", Boolean.FALSE);
        STRIP_ACCENTS.put("russian", Boolean.FALSE);
        STRIP_ACCENTS.put("ukrainian", Boolean.FALSE);
        STRIP_ACCENTS.put("belarusian", Boolean.FALSE);
        STRIP_ACCENTS.put("bulgarian", Boolean.FALSE);
        STRIP_ACCENTS.put("macedonian", Boolean.FALSE);
        STRIP_ACCENTS.put("serbian", Boolean.FALSE);
        STRIP_ACCENTS.put("georgian", Boolean.FALSE);
        STRIP_ACCENTS.put("armenian", Boolean.FALSE);
        STRIP_ACCENTS.put("hebrew", Boolean.FALSE);
        STRIP_ACCENTS.put("arabic", Boolean.FALSE);
        STRIP_ACCENTS.put("amharic", Boolean.FALSE);
        STRIP_ACCENTS.put("syriac", Boolean.FALSE);
        STRIP_ACCENTS.put("devanagari", Boolean.FALSE);
        STRIP_ACCENTS.put("bengali", Boolean.FALSE);
        STRIP_ACCENTS.put("gujarati", Boolean.FALSE);
        STRIP_ACCENTS.put("gurmukhi", Boolean.FALSE);
        STRIP_ACCENTS.put("kannada", Boolean.FALSE);
        STRIP_ACCENTS.put("malayalam", Boolean.FALSE);
        STRIP_ACCENTS.put("oriya", Boolean.FALSE);
        STRIP_ACCENTS.put("tamil", Boolean.FALSE);
        STRIP_ACCENTS.put("telugu", Boolean.FALSE);
    }

    private CldrTransforms() {
    }

    /** The reader of a script, or null while its table is still being fetched. */
    @Nullable
    static AlphabetRomanizer reader(String script) {
        AlphabetRomanizer loaded = READERS.get(script);
        if (loaded != null) return loaded;
        File file = tableFile(script);
        if (file == null || !file.isFile()) return null;
        try {
            loaded = readTable(file, script);
            READERS.put(script, loaded);
            return loaded;
        } catch (IOException ex) {
            Logger.printDebug(() -> "Could not read the CLDR table " + script, ex);
            return null;
        }
    }

    /** Forgets the readers so a deleted table is fetched again. */
    static void clear() {
        READERS.clear();
        TRANSLITERATORS.clear();
    }

    /** richer contextual/`::`-chained readers, keyed by script/table name. */
    private static final Map<String, CldrTransliterator> TRANSLITERATORS = new HashMap<>();

    /**
     * Contextual + `::`-chained transliteration of {@code text} with the full CLDR rule set,
     * if a raw rule file for {@code script} is available; null otherwise (caller falls back to
     * the literal {@link #reader}). No ICU.
     */
    @Nullable
    static String transliterate(String script, String text) {
        // A BGN/PCGN reading spells a lyric the way a non-native reader says it, with no academic
        // diacritics; the plain CLDR table stays the fallback in either preference order.
        boolean preferBgn = "bgn".equalsIgnoreCase(app.morphe.extension.music.settings.Settings.LYRICS_CLDR_READING_STYLE.get());
        String bgn = preferBgn ? CldrTransformsStore.bgnTransform(script) : null;
        if (bgn != null) {
            CldrTransliterator t = transliterator(bgn);
            if (t != null) {
                String reading = t.apply(text);
                // A BGN table can leave a letter unread (e.g. an unpointed Hebrew shin). When
                // that happens the standard table is the better fallback than raw script.
                Character.UnicodeScript source = sourceScript(script);
                if (source == null || !ScriptDetector.contains(reading, source)) return reading;
            }
        }
        CldrTransliterator standard = transliterator(script);
        return standard != null ? standard.apply(text) : null;
    }

    @Nullable
    private static Character.UnicodeScript sourceScript(String script) {
        return switch (script) {
            case "greek" -> Character.UnicodeScript.GREEK;
            case "georgian" -> Character.UnicodeScript.GEORGIAN;
            case "hebrew" -> Character.UnicodeScript.HEBREW;
            case "arabic" -> Character.UnicodeScript.ARABIC;
            default -> null;
        };
    }

    @Nullable
    private static CldrTransliterator transliterator(String script) {
        CldrTransliterator cached = TRANSLITERATORS.get(script);
        if (cached != null) return cached;
        File file = rawRulesFile(script);
        if (file == null || !file.isFile()) return null;
        try {
            String content = new String(java.nio.file.Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            CldrTransliterator built = CldrTransliterator.parse(content, CldrTransforms::resolveChained);
            TRANSLITERATORS.put(script, built);
            return built;
        } catch (IOException ex) {
            Logger.printDebug(() -> "Could not read the CLDR rules " + script, ex);
            return null;
        }
    }

    /** `::Name;` sub-transform resolution reading `<name>_rules.txt`. */
    @Nullable
    private static CldrTransliterator resolveChained(String name) {
        String key = name;
        int arrow = key.indexOf('→');
        if (arrow >= 0) key = key.substring(0, arrow);
        else if (key.endsWith("-Latin")) key = key.substring(0, key.length() - "-Latin".length());
        key = key.trim();
        for (String candidate : new String[]{name, key, name.replace('→', '-'), name.replace("→", "-")}) {
            File f = rawRulesFile(candidate);
            if (f != null && f.isFile()) {
                try {
                    String content = new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                    return CldrTransliterator.parse(content, CldrTransforms::resolveChained);
                } catch (IOException ex) { /* try next */ }
            }
        }
        return null;
    }

    @Nullable
    private static File rawRulesFile(String name) {
        File directory = RomanizationDictionary.directory();
        return directory == null ? null : new File(directory, name + "_rules.txt");
    }

    /** Whether the raw CLDR rules for {@code name} have been downloaded. */
    static boolean hasRawRules(String name) {
        File file = rawRulesFile(name);
        return file != null && file.isFile();
    }

    @Nullable
    private static File tableFile(String script) {
        File directory = RomanizationDictionary.directory();
        return directory == null ? null : new File(directory, script + "_transforms.txt");
    }

    private static AlphabetRomanizer readTable(File file, String script) throws IOException {
        Map<String, String> letters = new HashMap<>();
        Map<String, String> digraphs = new HashMap<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new BufferedInputStream(new FileInputStream(file), 1 << 16),
                StandardCharsets.UTF_8), 1 << 16)) {
            String line;
            while ((line = reader.readLine()) != null) {
                int tab = line.indexOf('\t');
                if (tab <= 0) continue;
                String source = line.substring(0, tab);
                String reading = line.substring(tab + 1).trim();
                // An empty reading spells the letter away: the alef and the hard and soft
                // signs are read as nothing at all.
                if (source.length() == 1) {
                    letters.put(source, reading);
                } else if (source.length() == 2) {
                    digraphs.put(source, reading);
                }
            }
        }
        return new AlphabetRomanizer(scriptPredicate(script), letters, digraphs,
                stripAccents(script));
    }

    private static AlphabetRomanizer.Script scriptPredicate(String script) {
        return switch (script) {
            case "greek" -> ScriptDetector::isGreek;
            case "cyrillic", "russian", "ukrainian", "belarusian", "bulgarian", "macedonian",
                 "serbian" -> ScriptDetector::isCyrillic;
            case "georgian" -> ScriptDetector::isGeorgian;
            case "armenian" -> ScriptDetector::isArmenian;
            case "hebrew" -> ScriptDetector::isHebrew;
            case "arabic" -> ScriptDetector::isArabic;
            case "amharic" -> ScriptDetector::isEthiopic;
            case "syriac" -> ScriptDetector::isSyriac;
            case "devanagari", "bengali", "gujarati", "gurmukhi", "kannada", "malayalam",
                 "oriya", "tamil", "telugu" -> ScriptDetector::isIndic;
            default -> c -> false;
        };
    }

    private static boolean stripAccents(String script) {
        Boolean strip = STRIP_ACCENTS.get(script);
        return strip != null && strip;
    }
}
