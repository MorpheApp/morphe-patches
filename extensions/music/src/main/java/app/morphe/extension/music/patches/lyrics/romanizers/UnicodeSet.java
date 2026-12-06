/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5757
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.shared.Logger;

/**
 * Minimal CLDR UnicodeSet for transliteration rules: {@code [a-z]}, {@code [^..]}, ranges,
 * hex escapes, multi-char {@code {ab}}, {@code [:Script=X:]} and {@code \p{Script=X}},
 * {@code \p{...}} general categories and {@code $var}. A combining class {@code \p{ccc=...}} is
 * ignored. Not the full UnicodeSet language, but enough for the CLDR {@code X-Latin} transforms.
 */
final class UnicodeSet {

    private final boolean negated;
    private final List<int[]> ranges;        // inclusive [start,end] code points
    private final Set<String> strings;       // multi-char members
    private final Set<Character.UnicodeScript> scripts;
    @Nullable
    private final String[] namedClass;       // e.g. \p{L}, \p{Mn} -> resolved by match

    private UnicodeSet(boolean negated, List<int[]> ranges, Set<String> strings,
                       Set<Character.UnicodeScript> scripts, @Nullable String[] namedClass) {
        this.negated = negated;
        this.ranges = ranges;
        this.strings = strings;
        this.scripts = scripts;
        this.namedClass = namedClass;
    }

    /** Parses a {@code [...]} set, resolving {@code $var} references through {@code vars}. */
    static UnicodeSet parse(String body, Map<String, String> vars) {
        boolean negated = false;
        String s = body.trim();
        if (s.startsWith("[")) {
            int end = matchingBracket(s, 0);
            s = s.substring(1, end < 0 ? s.length() : end).trim();
        }
        if (s.startsWith("^")) {
            negated = true;
            s = s.substring(1);
        }
        List<int[]> ranges = new ArrayList<>();
        Set<String> strings = new HashSet<>();
        Set<Character.UnicodeScript> scripts = new HashSet<>();
        String[] named = null;

        int i = 0;
        while (i < s.length()) {
            if (s.startsWith("[:", i)) {
                int close = s.indexOf(":]", i + 2);
                String inside = s.substring(i + 2, close < 0 ? s.length() : close).trim();
                applyProperty(inside, ranges, scripts);
                i = close < 0 ? s.length() : close + 2;
                continue;
            }
            if (s.startsWith("\\p{", i)) {
                int close = s.indexOf('}', i + 3);
                String prop = s.substring(i + 3, close < 0 ? s.length() : close).trim();
                i = close < 0 ? s.length() : close + 1;
                String pl = prop.toLowerCase(Locale.ROOT);
                if (pl.startsWith("script=")) {
                    scripts.add(scriptByName(pl.substring(7)));
                } else if (pl.startsWith("ccc=")) {
                    Logger.printDebug(() -> "Combining class is not supported in a CLDR set: " + prop);
                } else if (pl.length() <= 3) {
                    named = new String[]{pl};
                } else {
                    scripts.add(scriptByName(pl));
                }
                continue;
            }
            if (s.charAt(i) == '$') {
                int j = i + 1;
                while (j < s.length() && (Character.isLetterOrDigit(s.charAt(j)) || s.charAt(j) == '_')) j++;
                String name = s.substring(i + 1, j);
                String val = vars.getOrDefault(name, "");
                UnicodeSet sub = parse("[" + val + "]", vars);
                if (sub != null) {
                    ranges.addAll(sub.ranges); strings.addAll(sub.strings); scripts.addAll(sub.scripts);
                }
                i = j;
                continue;
            }
            if (s.charAt(i) == '{') {
                int close = s.indexOf('}', i + 1);
                String member = s.substring(i + 1, close < 0 ? s.length() : close);
                strings.add(unescape(member));
                i = close < 0 ? s.length() : close + 1;
                continue;
            }
            int cp;
            if (s.charAt(i) == '\\' && i + 1 < s.length()) {
                cp = unescapeChar(s, i);
                i += escapeWidth(s, i);
            } else {
                cp = s.codePointAt(i);
                i += Character.charCount(cp);
            }
            if (i < s.length() && s.charAt(i) == '-' && i + 1 < s.length() && s.charAt(i + 1) != ']') {
                i++;
                int endCp;
                if (s.charAt(i) == '\\' && i + 1 < s.length()) {
                    endCp = unescapeChar(s, i);
                    i += escapeWidth(s, i);
                } else {
                    endCp = s.codePointAt(i);
                    i += Character.charCount(endCp);
                }
                ranges.add(new int[]{Math.min(cp, endCp), Math.max(cp, endCp)});
            } else {
                ranges.add(new int[]{cp, cp});
            }
        }
        return new UnicodeSet(negated, ranges, strings, scripts, named);
    }

    boolean contains(int cp) {
        boolean in = rawContains(cp);
        return negated != in;
    }

    private boolean rawContains(int cp) {
        if (namedClass != null && !matchesNamedClass(cp, namedClass[0])) return false;
        for (Character.UnicodeScript sc : scripts) {
            if (Character.UnicodeScript.of(cp) == sc) return true;
        }
        for (int[] r : ranges) if (cp >= r[0] && cp <= r[1]) return true;
        return false;
    }

    boolean hasMultiCharStrings() {
        return !strings.isEmpty();
    }

    List<String> multiCharStrings() {
        return new ArrayList<>(strings);
    }

    private static void applyProperty(String prop, List<int[]> ranges,
                                      Set<Character.UnicodeScript> scripts) {
        String pl = prop.toLowerCase(Locale.ROOT);
        if (pl.startsWith("script=")) {
            scripts.add(scriptByName(pl.substring(7)));
        } else if (pl.startsWith("script =")) {
            scripts.add(scriptByName(pl.substring(8).trim()));
        } else {
            String name = pl.trim();
            if (name.equals("digit") || name.equals("num")) { ranges.add(new int[]{'0','9'}); }
            else if (name.equals("alpha")) { scripts.add(Character.UnicodeScript.LATIN); }
        }
    }

    private static boolean matchesNamedClass(int cp, String name) {
        return switch (name) {
            case "l" -> Character.isLetter(cp);
            case "lu" -> Character.getType(cp) == Character.UPPERCASE_LETTER;
            case "ll" -> Character.getType(cp) == Character.LOWERCASE_LETTER;
            case "lt" -> Character.getType(cp) == Character.TITLECASE_LETTER;
            case "lm" -> Character.getType(cp) == Character.MODIFIER_LETTER;
            case "lo" -> Character.getType(cp) == Character.OTHER_LETTER;
            case "m" -> { int t = Character.getType(cp);
                yield t == Character.NON_SPACING_MARK || t == Character.COMBINING_SPACING_MARK || t == Character.ENCLOSING_MARK; }
            case "mn" -> Character.getType(cp) == Character.NON_SPACING_MARK;
            case "mc" -> Character.getType(cp) == Character.COMBINING_SPACING_MARK;
            case "me" -> Character.getType(cp) == Character.ENCLOSING_MARK;
            case "n" -> Character.isDigit(cp);
            case "nd" -> Character.getType(cp) == Character.DECIMAL_DIGIT_NUMBER;
            case "z" -> Character.isWhitespace(cp);
            case "zs" -> Character.getType(cp) == Character.SPACE_SEPARATOR;
            case "p" -> isPunct(cp);
            case "s" -> Character.getType(cp) == Character.MATH_SYMBOL || Character.getType(cp) == Character.CURRENCY_SYMBOL;
            default -> true;
        };
    }

    private static boolean isPunct(int cp) {
        int t = Character.getType(cp);
        return t == Character.DASH_PUNCTUATION || t == Character.START_PUNCTUATION || t == Character.END_PUNCTUATION
                || t == Character.CONNECTOR_PUNCTUATION || t == Character.OTHER_PUNCTUATION
                || t == Character.INITIAL_QUOTE_PUNCTUATION || t == Character.FINAL_QUOTE_PUNCTUATION;
    }

    private static Character.UnicodeScript scriptByName(String name) {
        try {
            return Character.UnicodeScript.forName(name.replace('_', ' ').toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            try { return Character.UnicodeScript.forName(name.toUpperCase(Locale.ROOT)); }
            catch (IllegalArgumentException ex2) { return Character.UnicodeScript.UNKNOWN; }
        }
    }

    private static int matchingBracket(String s, int open) {
        int depth = 0;
        for (int i = open; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '[') depth++;
            else if (c == ']') { depth--; if (depth == 0) return i; }
        }
        return -1;
    }

    static String unescape(String s) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); ) {
            if (s.charAt(i) == '\\' && i + 1 < s.length()) {
                out.appendCodePoint(unescapeChar(s, i));
                i += escapeWidth(s, i);
            } else {
                int cp = s.codePointAt(i);
                out.appendCodePoint(cp);
                i += Character.charCount(cp);
            }
        }
        return out.toString();
    }

    private static int unescapeChar(String s, int at) {
        char e = s.charAt(at + 1);
        if (isHexEscape(s, at)) {
            return Integer.parseInt(s.substring(at + 2, at + 6), 16);
        }
        return switch (e) {
            case 'n' -> '\n'; case 't' -> '\t'; case 'r' -> '\r';
            default -> e; // \X -> X
        };
    }

    private static int escapeWidth(String s, int at) {
        return isHexEscape(s, at) ? 6 : 2;
    }

    /** Whether a backslash at {@code at} starts a four digit hex escape. */
    private static boolean isHexEscape(String s, int at) {
        if (s.charAt(at + 1) != 'u' || at + 6 > s.length()) return false;
        for (int i = at + 2; i < at + 6; i++) {
            if (Character.digit(s.charAt(i), 16) < 0) return false;
        }
        return true;
    }
}
