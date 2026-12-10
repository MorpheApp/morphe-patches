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
 * Regular expression filters, one per line of a setting. Matching ignores case.
 */
public final class RegexFilters {
    private record Filters(String rules, List<Pattern> patterns) {
    }

    private static final int PATTERN_FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;

    private final StringSetting setting;

    private volatile Filters filters = new Filters("", List.of());

    public RegexFilters(StringSetting setting) {
        this.setting = setting;
    }

    /**
     * @return The filters, without empty lines and duplicates.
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
     * @throws PatternSyntaxException If the filter is not a valid regular expression.
     */
    public static Pattern compile(String rule) {
        return Pattern.compile(rule, PATTERN_FLAGS);
    }

    /**
     * @return The valid filters of the setting. Compiled again only when the setting changes.
     */
    public List<Pattern> getPatterns() {
        String rules = setting.get();
        Filters current = filters;
        if (current.rules.equals(rules)) {
            return current.patterns;
        }

        List<Pattern> patterns = new ArrayList<>();
        for (String rule : getRules(rules)) {
            try {
                patterns.add(compile(rule));
            } catch (PatternSyntaxException ex) {
                // Possible with imported settings, the settings dialog does not save invalid rules.
                Logger.printException(() -> "Invalid filter in " + setting.key + ": " + rule, ex);
            }
        }
        filters = new Filters(rules, patterns);
        return patterns;
    }

    /**
     * @return If any of the patterns is found in the text.
     */
    public static boolean matches(List<Pattern> patterns, @Nullable String text) {
        if (text == null || text.isEmpty()) return false;

        for (Pattern pattern : patterns) {
            if (pattern.matcher(text).find()) {
                return true;
            }
        }
        return false;
    }
}
