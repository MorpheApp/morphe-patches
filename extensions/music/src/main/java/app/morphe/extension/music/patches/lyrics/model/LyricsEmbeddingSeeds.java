/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6158
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.model;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import app.morphe.extension.assistant.LyricsEmbeddingBridge.Category;
import app.morphe.extension.assistant.LyricsEmbeddingBridge.Seed;
import app.morphe.extension.music.patches.lyrics.derive.WordCloudStopwords;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Utils;

/**
 * Turns the five user-editable lyric-filter dialogs into embedding seeds; nothing is hard-coded.
 *
 * <p>Regex settings are mined conservatively: only literal runs are kept, so broad fragments
 * remain. That is why the filter keeps a high threshold, a removal cap and a dry-run log.
 */
public final class LyricsEmbeddingSeeds {

    /** Bound the number of seeds per category so the first build stays responsive. */
    private static final int MAX_SEEDS_PER_CATEGORY = 256;
    /** Latin fragments shorter than this are too ambiguous to be useful. */
    private static final int MIN_LATIN_LITERAL = 3;

    private LyricsEmbeddingSeeds() {
    }

    /** @return Every seed from every dialog, across all categories. */
    public static List<Seed> all() {
        List<Seed> out = new ArrayList<>();
        appendRegex(out, Category.TITLE_DECORATION,
                LyricsFilterDefaults.LYRICS_CUSTOM_REGEX.get(),
                LyricsFilterDefaults.DEFAULT_LYRICS_REGEX);
        appendRegex(out, Category.LYRIC_JUNK,
                LyricsFilterDefaults.LYRICS_TEXT_FILTER.get(),
                LyricsFilterDefaults.DEFAULT_LYRICS_TEXT_FILTER);
        appendList(out, Category.CREDIT,
                LyricsFilterDefaults.LYRICS_CREDIT_LINE_REGEX.get(),
                LyricsFilterDefaults.DEFAULT_LYRICS_CREDIT_LINE_REGEX);
        appendList(out, Category.PROPER_NOUN, Settings.LYRICS_WORD_CLOUD_PROPER_NOUNS.get(), "");
        appendList(out, Category.STOPWORD, Settings.LYRICS_WORD_CLOUD_STOPWORDS.get(),
                WordCloudStopwords.DEFAULT);
        return out;
    }

    /**
     * @return The value of the setting that is in use, or null if it is empty.
     */
    @Nullable
    private static String resolve(@Nullable String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        String resolved = MetadataCleaner.resolveSettingForUse(raw);
        return resolved == null || resolved.trim().isEmpty() ? null : resolved;
    }

    private static void appendRegex(List<Seed> out, Category category,
                                    @Nullable String raw, @Nullable String defaultValue) {
        String resolved = resolve(raw);
        if (resolved == null) {
            return;
        }
        boolean builtIn = defaultValue != null && defaultValue.equals(raw);
        int index = 0;
        for (String literal : extractLiterals(resolved)) {
            if (index >= MAX_SEEDS_PER_CATEGORY) {
                break;
            }
            out.add(new Seed(category.name() + "-" + index++, category, literal, builtIn));
        }
    }

    private static void appendList(List<Seed> out, Category category,
                                   @Nullable String raw, @Nullable String defaultValue) {
        String resolved = resolve(raw);
        if (resolved == null) {
            return;
        }
        boolean builtIn = defaultValue != null && defaultValue.equals(raw);
        List<String> values = new ArrayList<>(splitList(resolved, category == Category.CREDIT));
        if (values.size() > MAX_SEEDS_PER_CATEGORY) {
            values = sample(values);
        }
        int index = 0;
        for (String value : values) {
            out.add(new Seed(category.name() + "-" + index++, category, value, builtIn));
        }
    }

    /** Evenly samples a long list so every language in a default list is represented. */
    private static List<String> sample(List<String> values) {
        List<String> out = new ArrayList<>(MAX_SEEDS_PER_CATEGORY);
        int size = values.size();
        for (int i = 0; i < MAX_SEEDS_PER_CATEGORY; i++) {
            out.add(values.get((int) ((long) i * size / MAX_SEEDS_PER_CATEGORY)));
        }
        return out;
    }

    /**
     * Credit labels are comma separated and may contain spaces; word lists are comma, semicolon
     * or whitespace separated tokens.
     */
    private static Set<String> splitList(String raw, boolean commaOnly) {
        Set<String> out = new LinkedHashSet<>();
        String[] parts = commaOnly
                ? raw.split(",")
                : raw.split("[\\s,，、;；]+");
        for (String part : parts) {
            String value = part.trim();
            if (!value.isEmpty() && containsLetterOrDigit(value)) {
                out.add(value);
            }
        }
        return out;
    }

    /**
     * Extracts conservative literal fragments from a Java regex. Character and escape classes,
     * alternation and group boundaries break a run; escaped literals and {@code \Q...\E} are kept.
     */
    static List<String> extractLiterals(@Nullable String regex) {
        List<String> out = new ArrayList<>();
        if (regex == null || regex.isEmpty()) {
            return out;
        }
        StringBuilder run = new StringBuilder();
        int length = regex.length();
        for (int i = 0; i < length; i++) {
            char c = regex.charAt(i);
            if (c == '\\') {
                if (i + 1 >= length) {
                    break;
                }
                char next = regex.charAt(i + 1);
                if (next == 'Q') {
                    // \Q ... \E is a literal block.
                    int end = regex.indexOf("\\E", i + 2);
                    if (end < 0) {
                        run.append(regex, i + 2, length);
                        i = length;
                    } else {
                        run.append(regex, i + 2, end);
                        i = end + 1;
                    }
                    continue;
                }
                if (isEscapeClass(next)) {
                    flush(run, out);
                    i++;
                    // Skip a bounded repeat such as \p{L}{2,3} or \d{4}.
                    if (i + 1 < length && regex.charAt(i + 1) == '{') {
                        int close = regex.indexOf('}', i + 2);
                        if (close > 0) {
                            i = close;
                        }
                    }
                    continue;
                }
                // Any other escaped character is a literal, e.g. \. or \+.
                run.append(next);
                i++;
                continue;
            }
            if (c == '[') {
                flush(run, out);
                i = skipCharacterClass(regex, i);
                continue;
            }
            if (c == '(') {
                flush(run, out);
                i = skipGroupPrefix(regex, i);
                continue;
            }
            if (c == '|' || c == ')' || c == '.' || c == '*' || c == '+'
                    || c == '?' || c == '{' || c == '}' || c == '^' || c == '$') {
                flush(run, out);
                continue;
            }
            run.append(c);
        }
        flush(run, out);
        return out;
    }

    /**
     * Skips group syntax so {@code (?:foo)} yields {@code foo} and {@code (?i)} does not leak its
     * flag letters. Returns the index of the last character to skip.
     */
    private static int skipGroupPrefix(String regex, int open) {
        int i = open + 1;
        if (i >= regex.length() || regex.charAt(i) != '?') {
            return open;
        }
        i++;
        if (i >= regex.length()) {
            return i - 1;
        }
        char c = regex.charAt(i);
        if (c == ':' || c == '=' || c == '!') {
            return i;
        }
        if (c == '<') {
            if (i + 1 < regex.length()) {
                char next = regex.charAt(i + 1);
                if (next == '=' || next == '!') {
                    return i + 1;
                }
                int close = regex.indexOf('>', i + 2);
                return close < 0 ? i : close;
            }
            return i;
        }
        // Inline flags: (?i) or a scoped (?im: ... ) group.
        int j = i;
        while (j < regex.length() && Character.isLetter(regex.charAt(j))) {
            j++;
        }
        if (j < regex.length()) {
            char end = regex.charAt(j);
            if (end == ':' || end == ')') {
                return j;
            }
        }
        return i;
    }

    private static int skipCharacterClass(String regex, int open) {
        int i = open + 1;
        if (i < regex.length() && regex.charAt(i) == '^') {
            i++;
        }
        if (i < regex.length() && regex.charAt(i) == ']') {
            i++;
        }
        for (; i < regex.length(); i++) {
            char c = regex.charAt(i);
            if (c == '\\') {
                i++;
            } else if (c == ']') {
                return i;
            }
        }
        return regex.length() - 1;
    }

    private static boolean isEscapeClass(char c) {
        return switch (c) {
            case 'd', 'D', 'w', 'W', 's', 'S', 'b', 'B', 'A', 'z', 'Z', 'G', 'p', 'P',
                 'R', 'X', 'h', 'H', 'v', 'V', 'N' -> true;
            default -> false;
        };
    }

    private static void flush(StringBuilder run, List<String> out) {
        if (Utils.isEmpty(run)) {
            return;
        }
        String value = run.toString().trim();
        run.setLength(0);
        if (value.isEmpty() || !containsLetterOrDigit(value)) {
            return;
        }
        int letters = value.codePointCount(0, value.length());
        boolean hasCjk = value.codePoints().anyMatch(LyricsEmbeddingSeeds::isCjk);
        if (!hasCjk && letters < MIN_LATIN_LITERAL) {
            return;
        }
        if (hasCjk && letters < 2) {
            return;
        }
        String lower = value.toLowerCase(Locale.ROOT);
        if (!out.contains(lower)) {
            out.add(lower);
        }
    }

    private static boolean containsLetterOrDigit(String value) {
        for (int i = 0; i < value.length(); ) {
            int cp = value.codePointAt(i);
            if (Character.isLetterOrDigit(cp)) {
                return true;
            }
            i += Character.charCount(cp);
        }
        return false;
    }

    private static boolean isCjk(int codePoint) {
        Character.UnicodeScript script = Character.UnicodeScript.of(codePoint);
        return script == Character.UnicodeScript.HAN
                || script == Character.UnicodeScript.HIRAGANA
                || script == Character.UnicodeScript.KATAKANA
                || script == Character.UnicodeScript.HANGUL;
    }
}
