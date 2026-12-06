/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import androidx.annotation.Nullable;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A minimal CLDR transliteration engine (no ICU), reading the raw CLDR
 * {@code transforms/*.txt} rule syntax of {@code X-Latin}. Supports what the real
 * {@code X-Latin} and {@code InterIndic} transforms need beyond literal mapping:
 *
 * <ul>
 *   <li>{@code ::NFD}/{@code ::NFC}/{@code ::NFKC}/{@code ::NFKD} normalization stages;</li>
 *   <li>{@code ::Name} chained sub-transforms (e.g. {@code ::X-InterIndic; ::InterIndic-Latin;}),
 *       resolved through a {@link TransformResolver}, including PUA intermediate passthrough;</li>
 *   <li>contextual rules {@code left { match } right -> replacement}, cursor {@code |},</li>
 *   <li>UnicodeSet match/context (see {@link UnicodeSet}), {@code $variables}, longest-match +
 *       rule order, forward and two-way arrows (reverse-only rules are parsed but never applied);</li>
 *   <li>single-quoted literals and {@code \} escapes.</li>
 * </ul>
 */
final class CldrTransliterator {

    /** Resolves a named sub-transform ({@code ::Name}) to another transliterator, or null. */
    interface TransformResolver {
        @Nullable CldrTransliterator resolve(String name);
    }

    private static final TransformResolver NONE = name -> null;

    private final List<Stage> stages;
    private final Map<String, String> variables;
    private final TransformResolver resolver;

    private CldrTransliterator(List<Stage> stages, Map<String, String> variables, TransformResolver resolver) {
        this.stages = stages;
        this.variables = variables;
        this.resolver = resolver;
    }

    /** {@return a transliterator with no named sub-transform resolution} */
    static CldrTransliterator parse(String content) {
        return parse(content, NONE);
    }

    static CldrTransliterator parse(String content, TransformResolver resolver) {
        // Collect $variables globally: ICU lets them be referenced before their definition.
        Map<String, String> vars = new HashMap<>();
        for (String rawLine : content.split("\\R")) {
            String line = stripComment(rawLine).trim();
            int eq = variableName(line);
            if (eq > 0) {
                int end = line.indexOf(';', eq);
                String value = line.substring(eq + 1, end > 0 ? end : line.length()).trim();
                vars.put(line.substring(1, eq).trim(), value);
            }
        }

        List<Stage> stages = new ArrayList<>();
        List<Rule> current = null;
        // CLDR separates rules/directives with ';'; a single line can hold several `::X; ::Y;`.
        for (String rawSeg : splitSegments(content)) {
            String line = stripComment(rawSeg).trim();
            if (line.isEmpty()) continue;
            if (line.charAt(0) == '$' && variableName(line) > 0) continue;

            if (line.startsWith("::")) {
                if (current != null && !current.isEmpty()) { stages.add(new RulesStage(current)); current = null; }
                addDirectiveStage(stages, line.substring(2));
                continue;
            }
            Rule rule = parseRule(line, vars);
            if (rule != null) {
                if (current == null) current = new ArrayList<>();
                current.add(rule);
            }
        }
        if (current != null && !current.isEmpty()) stages.add(new RulesStage(current));
        for (Stage stage : stages) {
            if (stage instanceof RulesStage rules) {
                for (int i = 0; i < rules.rules().size(); i++) rules.rules().get(i).order = i;
            }
        }
        return new CldrTransliterator(stages, vars, resolver);
    }

    /** {@return {@code text} transliterated forward through every stage} */
    String apply(String text) {
        String s = text == null ? "" : text;
        for (Stage stage : stages) s = stage.apply(s, variables, resolver);
        return s;
    }

    private interface Stage {
        String apply(String input, Map<String, String> vars, TransformResolver resolver);
    }

    private record NormalizeStage(Normalizer.Form form) implements Stage {
        public String apply(String input, Map<String, String> vars, TransformResolver resolver) {
            return Normalizer.normalize(input, form);
        }
    }

    private record ChainStage(String name) implements Stage {
        public String apply(String input, Map<String, String> vars, TransformResolver resolver) {
            CldrTransliterator sub = resolver.resolve(name);
            return sub != null ? sub.apply(input) : input; // unknown sub-transform: pass through
        }
    }

    private record RulesStage(List<Rule> rules) implements Stage {
        public String apply(String input, Map<String, String> vars, TransformResolver resolver) {
            return applyRules(input, rules, vars);
        }
    }

    private static void addDirectiveStage(List<Stage> stages, String directive) {
        String d = directive.trim();
        if (d.endsWith(";")) d = d.substring(0, d.length() - 1).trim();
        String key = d.toUpperCase(Locale.ROOT).trim();
        // CLDR reset form `::NFD (NFC);`: normalize NFD; reset mode is not modeled.
        String normKey = key;
        int paren = normKey.indexOf('(');
        if (paren >= 0) normKey = normKey.substring(0, paren).trim();
        switch (normKey) {
            case "NFD" -> stages.add(new NormalizeStage(Normalizer.Form.NFD));
            case "NFC" -> stages.add(new NormalizeStage(Normalizer.Form.NFC));
            case "NFKC" -> stages.add(new NormalizeStage(Normalizer.Form.NFKC));
            case "NFKD" -> stages.add(new NormalizeStage(Normalizer.Form.NFKD));
            default -> {
                // A global filter `::[...]` only narrows which characters the rules may rewrite,
                // and the rules of an X-Latin transform only name letters of X, so it is skipped.
                if (!d.isEmpty() && !d.startsWith("[")) {
                    // Chained sub-transform resolved by name; BreakInternal cannot be modeled, so pass through.
                    String name = unquote(d);
                    if (!isNoOpDirective(name)) stages.add(new ChainStage(name));
                }
            }
        }
    }

    private static boolean isNoOpDirective(String name) {
        String n = name.toUpperCase(Locale.ROOT);
        return n.equals("BREAKINTERNAL") || n.endsWith("-BREAKINTERNAL") || n.equals("ANY-BREAKINTERNAL")
                || n.startsWith("ANY-") && n.endsWith("-NULL") || n.equals("NULL");
    }

    private static final class Rule {
        @Nullable UnicodeSet leftSet; @Nullable String leftLiteral;
        @Nullable UnicodeSet matchSet; @Nullable String matchLiteral;
        @Nullable UnicodeSet rightSet; @Nullable String rightLiteral;
        @Nullable String leftAnchor; // "^" start anchor in left context
        boolean rightEndAnchor;      // "$" end anchor in right context
        String replacement;
        int order;
    }

    @Nullable
    private static Rule parseRule(String line, Map<String, String> vars) {
        final int arrow = arrowIndex(line);
        // Forward X-Latin does not apply reverse-only rules.
        if (arrow < 0 || line.charAt(arrow) == '←') return null;
        final int semi = indexOfUnescaped(line, ';', arrow + 1);
        final String leftPart = line.substring(0, arrow);
        // Ignore the CLDR output context (`-> repl | context`) and the cursor for forward Latin.
        final String rightPart = line.substring(arrow + 1, semi >= 0 ? semi : line.length()).trim();

        // Either context may be given alone: `left { match` and `match } right` are both valid.
        final int openBrace = indexOfContextBrace(leftPart, '{', 0);
        final int closeBrace = indexOfContextBrace(leftPart, '}', openBrace + 1);
        String leftCtx = openBrace >= 0 ? leftPart.substring(0, openBrace).trim() : "";
        String rightCtx = closeBrace >= 0 ? leftPart.substring(closeBrace + 1).trim() : "";
        // The cursor marks an insertion point; forward replacement drops it.
        final String match = leftPart.substring(openBrace + 1,
                closeBrace >= 0 ? closeBrace : leftPart.length()).trim().replace("|", "");
        if (match.isEmpty()) return null;

        Rule r = new Rule();
        if (leftCtx.endsWith("^") || leftCtx.startsWith("^")) {
            r.leftAnchor = "^";
            leftCtx = leftCtx.replace("^", "").trim();
        }
        r.leftSet = parseCtxSet(leftCtx, vars);
        r.leftLiteral = r.leftSet == null ? expandVars(unquote(leftCtx), vars) : null;
        if (isSingleSet(match, vars)) {
            r.matchSet = UnicodeSet.parse(match, vars);
        }
        if (r.matchSet == null) r.matchLiteral = expandVars(unquote(match), vars);
        // A trailing `$` anchors the rule at the end of the text. A leading `$` names a variable.
        if (rightCtx.endsWith("$")) {
            r.rightEndAnchor = true;
            rightCtx = rightCtx.substring(0, rightCtx.length() - 1).trim();
        }
        r.rightSet = parseCtxSet(rightCtx, vars);
        r.rightLiteral = r.rightSet == null ? expandVars(unquote(rightCtx), vars) : null;
        r.replacement = expandVars(unquote(rightPart.replace("|", "")), vars);
        return r;
    }

    private static boolean isSingleSet(String match, Map<String, String> vars) {
        return match.startsWith("[") || match.startsWith("\\p{") || match.startsWith("\\p")
                || (match.startsWith("$") && vars.containsKey(match.substring(1)));
    }

    @Nullable
    private static UnicodeSet parseCtxSet(String ctx, Map<String, String> vars) {
        String c = ctx.trim();
        if (c.isEmpty()) return null;
        if (c.startsWith("[") || c.startsWith("\\p{") || c.startsWith("\\p")
                || (c.startsWith("$") && vars.containsKey(c.substring(1)))) {
            return UnicodeSet.parse(c, vars);
        }
        return null;
    }

    private static String applyRules(String input, List<Rule> rules, Map<String, String> vars) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        final int n = input.length();
        while (i < n) {
            Rule best = null;
            int bestLen = 0;
            for (Rule r : rules) {
                int len = matchAt(input, i, r, vars, n);
                if (len < 0) continue;
                if (best == null || len > bestLen || (len == bestLen && r.order < best.order)) {
                    best = r; bestLen = len;
                }
            }
            if (best != null) {
                out.append(best.replacement);
                i += Math.max(1, bestLen);
            } else {
                out.appendCodePoint(input.codePointAt(i));
                i += Character.charCount(input.codePointAt(i));
            }
        }
        return out.toString();
    }

    /** {@return match length in UTF-16 units, or -1 if rule does not match at pos} */
    private static int matchAt(String input, int pos, Rule r, Map<String, String> vars, int n) {
        if (!leftContextOk(input, pos, r)) return -1;
        int len;
        if (r.matchSet != null) {
            int cp = input.codePointAt(pos);
            String single = input.substring(pos, pos + Character.charCount(cp));
            if (r.matchSet.hasMultiCharStrings()) {
                // Try multi-char strings first so the longest match wins.
                int best = -1;
                for (String s : r.matchSet.multiCharStrings()) {
                    if (input.startsWith(s, pos)) best = Math.max(best, s.length());
                }
                if (best >= 0) { len = best; }
                else if (r.matchSet.contains(cp)) len = Character.charCount(cp);
                else return -1;
            } else {
                if (!r.matchSet.contains(cp)) return -1;
                len = Character.charCount(cp);
            }
        } else {
            String lit = r.matchLiteral == null ? "" : r.matchLiteral;
            if (!input.startsWith(lit, pos)) return -1;
            len = lit.length();
        }
        if (!rightContextOk(input, pos + len, r, n)) return -1;
        return len;
    }

    private static boolean leftContextOk(String input, int pos, Rule r) {
        if (r.leftAnchor != null && pos != 0) return false;
        String lit = r.leftLiteral == null ? "" : r.leftLiteral;
        if (r.leftSet != null) {
            return matchSetEndingAt(input, pos, r.leftSet);
        }
        if (lit.isEmpty()) return true;
        int start = pos - lit.length();
        return start >= 0 && input.substring(start, pos).equals(lit);
    }

    private static boolean matchSetEndingAt(String input, int pos, UnicodeSet set) {
        if (pos == 0) return false;
        int cp = input.codePointBefore(pos);
        return set.contains(cp);
    }

    private static boolean rightContextOk(String input, int endPos, Rule r, int n) {
        if (r.rightEndAnchor && endPos != n) return false;
        if (r.rightSet != null) {
            if (endPos >= n) return false;
            int cp = input.codePointAt(endPos);
            return r.rightSet.contains(cp);
        }
        String lit = r.rightLiteral == null ? "" : r.rightLiteral;
        if (lit.isEmpty()) return true;
        return input.startsWith(lit, endPos);
    }

    private static String stripComment(String line) {
        // '#' comments run to end of line unless escaped or inside quotes.
        boolean inQuote = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '\'' ) inQuote = !inQuote;
            if (c == '#' && !inQuote) return line.substring(0, i);
        }
        return line;
    }

    /** Split CLDR on ';' (not inside [...], {...}, quotes, or \-escaped); '#' comments removed per segment. */
    private static List<String> splitSegments(String content) {
        StringBuilder noComments = new StringBuilder();
        boolean inQuote = false;
        for (int i = 0; i < content.length(); i++) {
            char c = content.charAt(i);
            if (c == '\'' ) inQuote = !inQuote;
            if (c == '#' && !inQuote) { while (i < content.length() && content.charAt(i) != '\n') i++; noComments.append('\n'); continue; }
            noComments.append(c);
        }
        List<String> segs = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        int bracket = 0;
        inQuote = false;
        boolean escaped = false;
        for (int i = 0; i < noComments.length(); i++) {
            char c = noComments.charAt(i);
            if (escaped) { cur.append(c); escaped = false; continue; }
            if (c == '\\') { cur.append(c); escaped = true; continue; }
            if (c == '\'' ) inQuote = !inQuote;
            if (!inQuote) {
                if (c == '[') bracket++;
                else if (c == ']') bracket = Math.max(0, bracket - 1);
                // `{` and `}` are context delimiters, not paired brackets: real CLDR writes
                // `$wordBoundary{X -> d` and `X} $lower -> Th` with an unmatched brace, and
                // tracking their depth would swallow every following rule after the first line.
                else if ((c == ';' || c == '\n' || c == '\r') && bracket == 0) { segs.add(cur.toString()); cur.setLength(0); continue; }
            }
            cur.append(c);
        }
        segs.add(cur.toString());
        return segs;
    }

    /** index of `=` in `$name = value`, or -1. */
    private static int variableName(String line) {
        if (line.isEmpty() || line.charAt(0) != '$') return -1;
        for (int i = 1; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '=') return i;
            if (c == ' ') continue;
            if (!Character.isLetterOrDigit(c) && c != '_') return -1;
        }
        return -1;
    }

    /** Index of the unescaped rule arrow (forward, reverse or two-way), or -1. */
    private static int arrowIndex(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c == '→' || c == '←' || c == '↔') && i > 0 && s.charAt(i - 1) != '\\') return i;
        }
        // `::X->Y;` ASCII arrow for directives
        for (int i = 0; i < s.length() - 1; i++) {
            if (s.charAt(i) == '-' && s.charAt(i + 1) == '>' && i > 0 && s.charAt(i - 1) != '\\') return i;
        }
        return -1;
    }

    /** Index of a context brace outside sets, quotes and escapes, or -1. */
    private static int indexOfContextBrace(String s, char brace, int from) {
        int depth = 0;
        for (int i = from; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\') { i++; continue; }
            if (c == '\'') { int close = s.indexOf('\'', i + 1); i = close < 0 ? s.length() : close; continue; }
            if (c == '[') depth++;
            else if (c == ']') depth = Math.max(0, depth - 1);
            else if (c == brace && depth == 0) return i;
        }
        return -1;
    }

    private static int indexOfUnescaped(String s, char target, int from) {
        for (int i = from; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\') { i++; continue; }
            if (c == '\'') { int close = s.indexOf('\'', i + 1); i = close < 0 ? s.length() : close; continue; }
            if (c == target) return i;
        }
        return -1;
    }

    private static String unquote(String s) {
        String t = s.trim();
        if (t.length() >= 2 && t.startsWith("'") && t.endsWith("'")) t = t.substring(1, t.length() - 1);
        return UnicodeSet.unescape(t);
    }

    private static String expandVars(String s, Map<String, String> vars) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < s.length()) {
            if (s.charAt(i) == '$') {
                int j = i + 1;
                while (j < s.length() && (Character.isLetterOrDigit(s.charAt(j)) || s.charAt(j) == '_')) j++;
                String name = s.substring(i + 1, j);
                if (vars.containsKey(name)) { out.append(vars.get(name)); i = j; continue; }
            }
            out.append(s.charAt(i));
            i++;
        }
        return out.toString();
    }
}
