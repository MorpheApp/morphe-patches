/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6212
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.utils;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.StringSetting;

/**
 * Parses, caches, and matches regular-expression filter rules stored in a {@link StringSetting}.
 */
public final class RegexFilters {
    private record Cache(String rules, List<Pattern> patterns) {
    }

    private static final int PATTERN_FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;

    private final StringSetting setting;
    private final String filterLabel;
    private volatile Cache cache = new Cache("", List.of());

    /**
     * @param setting     Setting storing newline-separated regular-expression rules.
     * @param filterLabel Label included in invalid-pattern log messages.
     */
    public RegexFilters(StringSetting setting, String filterLabel) {
        this.setting = setting;
        this.filterLabel = filterLabel;
    }

    /**
     * @return Filter rules, without empty lines and duplicates.
     */
    public static List<String> getRules(String rules) {
        Set<String> lines = new LinkedHashSet<>();
        for (String line : rules.split("\n")) {
            line = line.trim();
            if (!line.isEmpty()) {
                lines.add(line);
            }
        }
        return new ArrayList<>(lines);
    }

    /**
     * @throws PatternSyntaxException If the rule is not a valid regular expression.
     */
    public static Pattern compile(String rule) {
        return Pattern.compile(rule, PATTERN_FLAGS);
    }

    /**
     * @return Cached compiled patterns for the current setting value, skipping invalid rules.
     */
    public List<Pattern> getPatterns() {
        String rules = setting.get();
        Cache current = cache;
        if (current.rules.equals(rules)) {
            return current.patterns;
        }

        List<Pattern> patterns = new ArrayList<>();
        for (String rule : getRules(rules)) {
            try {
                patterns.add(compile(rule));
            } catch (PatternSyntaxException ex) {
                // Possible with imported settings, the settings dialog does not save invalid rules.
                Logger.printException(() -> "Invalid " + filterLabel + ": " + rule, ex);
            }
        }
        cache = new Cache(rules, List.copyOf(patterns));
        return cache.patterns;
    }

    /**
     * @return If {@code text} is non-empty and matches any pattern in {@code patterns}.
     */
    public static boolean matchesAny(List<Pattern> patterns, @Nullable String text) {
        if (text == null || text.isEmpty()) return false;

        for (Pattern pattern : patterns) {
            if (pattern.matcher(text).find()) {
                return true;
            }
        }
        return false;
    }
}
