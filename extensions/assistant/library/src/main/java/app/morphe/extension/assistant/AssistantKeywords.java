/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import static app.morphe.extension.shared.StringRef.str;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.assistant.AssistantCatalog.SettingEntry;

final class AssistantKeywords {
    static final int MAX_RESULTS = 5;
    static final int MAX_BUILTIN_RESULTS = 3;

    private static final String[] BASE_APP_WORDS = {
            "reddit", "app", "post", "feed", "comment", "reply", "subreddit",
            "community", "sub", "video", "image", "gallery", "media", "photo",
            "gif", "bar", "button", "tab", "menu", "page", "screen", "setting",
            "theme", "colour", "color", "dark", "light", "font", "text",
            "notification", "inbox", "message", "chat", "ad", "promoted", "nsfw",
            "spoiler", "award", "vote", "upvote", "downvote", "share", "link",
            "search", "profile", "account", "karma", "scroll", "swipe", "layout",
            "ui", "look", "icon", "avatar", "flair", "mod", "moderator", "sidebar",
            "home", "popular", "saved", "history"
    };

    private static final Set<String> BASE_STOP_WORDS = new HashSet<>(Arrays.asList(
            "the", "and", "for", "with", "make", "want", "turn",
            "how", "can", "that", "this", "from", "into", "when", "what",
            "reddit", "app", "apps", "setting", "settings", "option", "options",
            "mod", "mods", "please", "like", "just", "more", "less", "some"
    ));

    private static final Set<String> GENERIC_WORDS = new HashSet<>(Arrays.asList(
            "home", "button", "bar", "post", "feed", "search",
            "inbox", "page", "tab", "screen"
    ));

    private static final Set<String> ARRANGE_TRIGGERS = new HashSet<>(Arrays.asList(
            "move", "put", "place", "between", "next", "beside", "reorder",
            "rearrange", "order", "arrange", "position", "swap", "left", "right"
    ));

    private static final Set<String> BUILTIN_FILLER_WORDS = new HashSet<>(Arrays.asList(
            "change", "set", "switch", "use", "show", "stop", "get", "add", "remove",
            "enable", "disable", "off", "on", "see", "find", "where", "edit", "update",
            "adjust", "let", "allow", "put", "my", "me", "hide", "turn off", "get rid"
    ));

    private static final String[] ARRANGE_MATCHES = {
            "reorder", "order", "position", "move", "drag", "arrange"
    };

    private static final String[] LOOK_APPEARANCE_GROUP = {
            "ui", "interface", "look", "looks", "appearance", "theme", "style",
            "design", "customise", "customize", "personalise", "personalize",
            "layout", "colour", "color"
    };

    /**
     * Matches autoplay requests to video settings in keyword search. Not used as synonyms for
     * the search model, as it would make every setting that mentions videos look like an
     * autoplay setting.
     */
    private static final String[] AUTOPLAY_GROUP = {
            "autoplay", "auto play", "plays automatically", "playback", "video", "videos"
    };

    private static final String[][] CONCEPT_GROUPS = {
            {"transparent", "transparency", "see through", "seethrough", "translucent", "clear", "opacity", "opaque", "solid"},
            {"bottom bar", "toolbar", "tab bar", "navbar", "nav", "navigation", "dock", "navigation bar"},
            AUTOPLAY_GROUP,
            {"blur", "blurry", "frosted", "glass"},
            {"hide", "remove", "disable", "turn off", "get rid"},
            {"bigger", "larger", "smaller", "size", "height", "width", "font", "text size"},
            {"dark", "night", "theme", "colour", "color", "colours", "colors"},
            {"grid", "columns", "tablet", "landscape"},
            {"share", "sharing", "link", "links", "domain"},
            {"comment", "comments", "reply", "replies"},
            LOOK_APPEARANCE_GROUP
    };

    private static final Map<String, String[]> CONCEPT_LOOKUP = buildConceptLookup();

    static final class MatchResult {
        final SettingEntry entry;
        @Nullable
        final String reason;

        MatchResult(SettingEntry entry, @Nullable String reason) {
            this.entry = entry;
            this.reason = reason;
        }
    }

    static final class BuiltInMatch {
        final BuiltInSetting setting;
        @Nullable
        final String reason;

        BuiltInMatch(BuiltInSetting setting, @Nullable String reason) {
            this.setting = setting;
            this.reason = reason;
        }
    }

    private static final class BuiltInCandidate {
        final BuiltInSetting setting;
        final int score;

        BuiltInCandidate(BuiltInSetting setting, int score) {
            this.setting = setting;
            this.score = score;
        }
    }

    private static final class QueryConcept {
        final String displayTerm;
        final String[] matchTerms;
        final boolean isGroup;
        final boolean isArrange;
        final boolean isGeneric;

        QueryConcept(
                String displayTerm,
                String[] matchTerms,
                boolean isGroup,
                boolean isArrange,
                boolean isGeneric) {
            this.displayTerm = displayTerm;
            this.matchTerms = matchTerms;
            this.isGroup = isGroup;
            this.isArrange = isArrange;
            this.isGeneric = isGeneric;
        }
    }

    static final class KeywordCandidate {
        final SettingEntry entry;
        final int score;
        final String matchedTerms;
        final boolean onlyGeneric;

        KeywordCandidate(
                SettingEntry entry, int score, String matchedTerms, boolean onlyGeneric) {
            this.entry = entry;
            this.score = score;
            this.matchedTerms = matchedTerms;
            this.onlyGeneric = onlyGeneric;
        }
    }

    private AssistantKeywords() {
    }

    private static Map<String, String[]> buildConceptLookup() {
        Map<String, String[]> map = new HashMap<>();
        for (String[] group : CONCEPT_GROUPS) {
            for (String term : group) {
                map.put(term, group);
            }
        }
        return map;
    }

    private static String[] findConceptGroup(String term) {
        String[] group = CONCEPT_LOOKUP.get(term);
        if (group == null && term.endsWith("s") && term.length() > 3) {
            group = CONCEPT_LOOKUP.get(term.substring(0, term.length() - 1));
        }
        return group;
    }

    static boolean hasAppWord(SettingsAssistantHost host, String query) {
        String normalized = normalizeText(query);
        if (matchesAnyTerm(normalized, BASE_APP_WORDS)) {
            return true;
        }
        List<String> extra = host.getExtraAppWords();
        if (extra == null || extra.isEmpty()) {
            return false;
        }
        for (String word : extra) {
            if (word != null && !word.isEmpty()
                    && matchesWholeTerm(normalized, word.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    static List<MatchResult> rankByKeywords(
            SettingsAssistantHost host, List<SettingEntry> entries, String query, int limit) {
        List<KeywordCandidate> scored = scoreKeywordCandidates(host, entries, query);
        if (limit <= MAX_RESULTS) {
            return selectTopKeywords(scored);
        }
        return toMatchResults(scored, Math.min(limit, scored.size()), true);
    }

    static List<KeywordCandidate> scoreKeywordCandidates(
            SettingsAssistantHost host, List<SettingEntry> entries, String query) {
        List<QueryConcept> concepts = extractQueryConcepts(host, query);
        if (concepts.isEmpty() || entries.isEmpty()) {
            return Collections.emptyList();
        }
        boolean queryHasAppWord = hasAppWord(host, query);
        Set<String> lookScreenKeys = host.getLookScreenKeys();
        List<KeywordCandidate> candidates = new ArrayList<>();

        for (SettingEntry entry : entries) {
            String title = normalizeText(entry.title);
            if (title.isEmpty()) {
                continue;
            }
            String secondary = buildSecondaryText(entry);
            String breadcrumb = buildBreadcrumbText(entry.pagePath);
            int score = 0;
            int genericScore = 0;
            int arrangeDelta = 0;
            int matchCount = 0;
            boolean hasNonArrangeMatch = false;
            boolean allGeneric = true;
            List<String> matched = new ArrayList<>(2);

            for (QueryConcept concept : concepts) {
                if (concept.isArrange) {
                    if (matchesAnyTerm(title, concept.matchTerms)
                            || matchesAnyTerm(secondary, concept.matchTerms)) {
                        arrangeDelta = 2;
                    }
                    continue;
                }
                int delta = 0;
                boolean isLookSection = concept.matchTerms == LOOK_APPEARANCE_GROUP
                        && entry.matchesScreenKeys(lookScreenKeys);
                boolean matchedTitle = matchesAnyTerm(title, concept.matchTerms);
                if (matchedTitle) {
                    delta = 3;
                } else if (matchesAnyTerm(secondary, concept.matchTerms)) {
                    delta = concept.isGroup ? 2 : 1;
                } else if (isLookSection || matchesAnyTerm(breadcrumb, concept.matchTerms)) {
                    delta = 1;
                }
                if (delta > 0) {
                    hasNonArrangeMatch = true;
                    if (concept.isGeneric) {
                        if (matchedTitle) {
                            score += delta;
                        } else {
                            genericScore = 1;
                        }
                    } else {
                        score += delta;
                        allGeneric = false;
                    }
                    matchCount++;
                    if (matched.size() < 2) {
                        matched.add(concept.displayTerm);
                    }
                }
            }
            score += genericScore;
            if (arrangeDelta > 0 && (hasNonArrangeMatch || queryHasAppWord)) {
                score += arrangeDelta;
                matchCount++;
                allGeneric = false;
            }
            if (score > 0) {
                boolean onlyGeneric = matchCount == 1 && allGeneric;
                candidates.add(new KeywordCandidate(
                        entry, score, String.join(", ", matched), onlyGeneric));
            }
        }
        candidates.sort((a, b) -> Integer.compare(b.score, a.score));
        return candidates;
    }

    static List<MatchResult> selectTopKeywords(List<KeywordCandidate> scored) {
        if (scored.isEmpty() || scored.get(0).score < 2) {
            return Collections.emptyList();
        }
        int threshold = Math.max(2, scored.get(0).score - 1);
        List<KeywordCandidate> kept = new ArrayList<>();
        for (KeywordCandidate candidate : scored) {
            if (candidate.score >= threshold) {
                kept.add(candidate);
            }
            if (kept.size() >= MAX_RESULTS) {
                break;
            }
        }
        return toMatchResults(kept, kept.size(), true);
    }

    static List<MatchResult> selectMoreKeywords(
            SettingsAssistantHost host,
            List<SettingEntry> entries,
            String query,
            List<KeywordCandidate> scored,
            boolean weakOnly) {
        List<KeywordCandidate> candidates = scored != null
                ? scored
                : scoreKeywordCandidates(host, entries, query);
        if (candidates.isEmpty()) {
            return Collections.emptyList();
        }
        boolean allowWeak = weakOnly || hasLookConcept(host, query);
        int minScore = allowWeak ? 1 : 2;
        List<MatchResult> results = new ArrayList<>();
        for (KeywordCandidate candidate : candidates) {
            if (candidate.onlyGeneric || candidate.score < minScore) {
                continue;
            }
            results.add(new MatchResult(candidate.entry, null));
        }
        return results;
    }

    private static boolean hasLookConcept(SettingsAssistantHost host, String query) {
        for (QueryConcept concept : extractQueryConcepts(host, query)) {
            if (concept.matchTerms == LOOK_APPEARANCE_GROUP) {
                return true;
            }
        }
        return false;
    }

    static List<MatchResult> toMatchResults(
            List<KeywordCandidate> candidates, int count, boolean withReason) {
        String reasonTemplate = withReason ? str("morphe_settings_assistant_reason_match") : "";
        List<MatchResult> results = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            KeywordCandidate c = candidates.get(i);
            String reason = null;
            if (withReason && !c.matchedTerms.isEmpty()) {
                reason = !reasonTemplate.isEmpty()
                        ? String.format(Locale.getDefault(), reasonTemplate, c.matchedTerms)
                        : c.matchedTerms;
            }
            results.add(new MatchResult(c.entry, reason));
        }
        return results;
    }

    static List<MatchResult> addLinkedSettings(
            List<SettingEntry> allEntries, List<MatchResult> top) {
        if (top.isEmpty()) {
            return top;
        }
        Set<String> seenKeys = new HashSet<>();
        for (MatchResult match : top) {
            seenKeys.add(match.entry.key);
        }
        String reasonFmt = str("morphe_settings_assistant_linked_reason");
        List<MatchResult> expanded = new ArrayList<>(top.size() * 2);
        for (MatchResult match : top) {
            expanded.add(match);
            String parentTitle = match.entry.title;
            for (SettingEntry other : AssistantCatalog.findLinkedEntries(match.entry, allEntries)) {
                if (seenKeys.add(other.key)) {
                    String reason = !reasonFmt.isEmpty()
                            ? String.format(Locale.getDefault(), reasonFmt, parentTitle)
                            : parentTitle;
                    expanded.add(new MatchResult(other, reason));
                    break;
                }
            }
        }
        return expanded;
    }

    static List<MatchResult> filterOutSeen(
            List<MatchResult> shown, List<MatchResult> candidates) {
        if (candidates.isEmpty()) {
            return Collections.emptyList();
        }
        Set<String> seenKeys = new HashSet<>();
        for (MatchResult match : shown) {
            seenKeys.add(match.entry.key);
        }
        List<MatchResult> remaining = new ArrayList<>();
        for (MatchResult candidate : candidates) {
            if (seenKeys.add(candidate.entry.key)) {
                remaining.add(new MatchResult(candidate.entry, candidate.reason));
            }
        }
        return remaining;
    }

    static List<BuiltInSetting> matchBuiltIns(
            SettingsAssistantHost host, List<BuiltInSetting> builtIns, String query) {
        List<QueryConcept> concepts = extractQueryConcepts(host, query);
        if (concepts.isEmpty() || builtIns.isEmpty()) {
            return Collections.emptyList();
        }
        int countedConcepts = 0;
        for (QueryConcept concept : concepts) {
            if (!concept.isGeneric && !concept.isArrange && !isBuiltInFiller(concept)) {
                countedConcepts++;
            }
        }
        int minCounted = Math.min(countedConcepts, 2);
        List<BuiltInCandidate> scored = new ArrayList<>();

        for (BuiltInSetting builtIn : builtIns) {
            String title = normalizeText(builtIn.title);
            if (title.isEmpty()) {
                continue;
            }
            String keywords = normalizeText(String.join(" ", builtIn.keywords));
            int score = 0;
            int countedMatches = 0;
            for (QueryConcept concept : concepts) {
                if (concept.isArrange) {
                    continue;
                }
                boolean matchedTitle = matchesAnyTerm(title, concept.matchTerms);
                if (concept.isGeneric) {
                    if (matchedTitle) {
                        score += 3;
                    }
                    continue;
                }
                int delta = 0;
                if (matchedTitle) {
                    delta = 3;
                } else if (matchesAnyTerm(keywords, concept.matchTerms)) {
                    delta = 2;
                }
                if (delta > 0) {
                    score += delta;
                    if (!isBuiltInFiller(concept)) {
                        countedMatches++;
                    }
                }
            }
            if (score >= 2 && countedMatches >= minCounted) {
                scored.add(new BuiltInCandidate(builtIn, score));
            }
        }
        if (scored.isEmpty()) {
            return Collections.emptyList();
        }
        scored.sort((a, b) -> Integer.compare(b.score, a.score));
        int limit = Math.min(MAX_BUILTIN_RESULTS, scored.size());
        List<BuiltInSetting> results = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            results.add(scored.get(i).setting);
        }
        return results;
    }

    private static boolean isBuiltInFiller(QueryConcept concept) {
        if (BUILTIN_FILLER_WORDS.contains(concept.displayTerm)) {
            return true;
        }
        for (String term : concept.matchTerms) {
            if (BUILTIN_FILLER_WORDS.contains(term)) {
                return true;
            }
        }
        return false;
    }

    static boolean repeatsQueryWord(
            SettingsAssistantHost host, String query, String hint, SettingEntry entry) {
        String settingText = entry.title + " " + entry.summary + " " + entry.allSummaryText
                + " " + entry.optionsText + " " + entry.aiHint;
        return repeatsQueryWord(host, query, hint, settingText);
    }

    static boolean repeatsQueryWord(
            SettingsAssistantHost host, String query, String hint, BuiltInSetting builtIn) {
        String settingText = builtIn.title + " " + builtIn.path + " " + builtIn.does;
        return repeatsQueryWord(host, query, hint, settingText);
    }

    private static boolean repeatsQueryWord(
            SettingsAssistantHost host, String query, String hint, String rawSettingText) {
        String normalizedQuery = normalizeText(query);
        String normalizedHint = normalizeText(hint);
        if (normalizedQuery.isEmpty() || normalizedHint.isEmpty()) {
            return false;
        }
        String normalizedSetting = normalizeText(rawSettingText);
        Set<String> stopWords = buildStopWords(host);
        for (String word : normalizedQuery.split("[^\\p{L}\\p{N}]+")) {
            if (word.length() < 3) {
                continue;
            }
            String singular = word.endsWith("s") && !word.endsWith("ss") && word.length() > 3
                    ? word.substring(0, word.length() - 1)
                    : word;
            if (stopWords.contains(word) || stopWords.contains(singular)
                    || ARRANGE_TRIGGERS.contains(word) || ARRANGE_TRIGGERS.contains(singular)
                    || BUILTIN_FILLER_WORDS.contains(word) || BUILTIN_FILLER_WORDS.contains(singular)) {
                continue;
            }
            boolean inHint = matchesWholeTerm(normalizedHint, word)
                    || (!singular.equals(word) && matchesWholeTerm(normalizedHint, singular));
            if (inHint) {
                boolean inSetting = matchesWholeTerm(normalizedSetting, word)
                        || (!singular.equals(word) && matchesWholeTerm(normalizedSetting, singular));
                if (!inSetting) {
                    return true;
                }
            }
        }
        return false;
    }

    static String buildBuiltInSearchText(BuiltInSetting builtIn) {
        List<String> parts = new ArrayList<>();
        if (!builtIn.does.isEmpty()) {
            parts.add(builtIn.does);
        }
        if (builtIn.keywords.length > 0) {
            String keywordText = String.join(", ", builtIn.keywords);
            if (!keywordText.isEmpty()) {
                parts.add(keywordText);
            }
        }
        return String.join(". ", parts);
    }

    private static List<QueryConcept> extractQueryConcepts(
            SettingsAssistantHost host, String query) {
        if (query == null || query.isEmpty()) {
            return Collections.emptyList();
        }
        Set<String> stopWords = buildStopWords(host);
        String[] rawTokens = query.toLowerCase(Locale.ROOT).split("[^\\p{L}]+");
        List<String> tokens = new ArrayList<>(rawTokens.length);
        for (String raw : rawTokens) {
            if (!raw.isEmpty()) {
                tokens.add(raw);
            }
        }
        List<QueryConcept> concepts = new ArrayList<>();
        Set<String[]> seenGroups = new HashSet<>();
        Set<String> seenWords = new HashSet<>();
        int i = 0;
        while (i < tokens.size()) {
            if (i + 1 < tokens.size()) {
                String phrase = tokens.get(i) + " " + tokens.get(i + 1);
                String[] phraseGroup = findConceptGroup(phrase);
                if (phraseGroup != null) {
                    if (seenGroups.add(phraseGroup)) {
                        concepts.add(new QueryConcept(phrase, phraseGroup, true, false, false));
                    }
                    i += 2;
                    continue;
                }
            }
            String word = tokens.get(i);
            i++;
            if (stopWords.contains(word)) {
                continue;
            }
            if (ARRANGE_TRIGGERS.contains(word)) {
                if (seenGroups.add(ARRANGE_MATCHES)) {
                    concepts.add(new QueryConcept(word, ARRANGE_MATCHES, true, true, false));
                }
                continue;
            }
            String[] wordGroup = findConceptGroup(word);
            if (wordGroup != null) {
                if (seenGroups.add(wordGroup)) {
                    concepts.add(new QueryConcept(word, wordGroup, true, false, false));
                }
            } else if (word.length() >= 3) {
                String singular = word.endsWith("s") && !word.endsWith("ss") && word.length() > 3
                        ? word.substring(0, word.length() - 1)
                        : word;
                if (seenWords.add(singular)) {
                    concepts.add(new QueryConcept(
                            word, new String[]{singular}, false, false, GENERIC_WORDS.contains(singular)));
                }
            }
        }
        return concepts;
    }

    private static Set<String> buildStopWords(SettingsAssistantHost host) {
        List<String> extra = host.getExtraStopWords();
        if (extra == null || extra.isEmpty()) {
            return BASE_STOP_WORDS;
        }
        Set<String> combined = new HashSet<>(BASE_STOP_WORDS);
        for (String word : extra) {
            if (word != null && !word.isEmpty()) {
                combined.add(word.toLowerCase(Locale.ROOT));
            }
        }
        return combined;
    }

    private static String buildBreadcrumbText(String pagePath) {
        if (pagePath == null || pagePath.isEmpty()) {
            return "";
        }
        String[] segments = pagePath.split(" > ");
        if (segments.length <= 2) {
            return normalizeText(pagePath);
        }
        return normalizeText(segments[segments.length - 2] + " " + segments[segments.length - 1]);
    }

    private static String buildSecondaryText(SettingEntry entry) {
        return normalizeText(String.join("\n", collectDescriptionParts(entry)));
    }

    /**
     * @return The text the search model reads besides the title: summaries, choices, the words
     * of the key, the optional AI hint, the page the setting is on and synonyms of the
     * words it uses.
     */
    static String buildSearchText(SettingEntry entry) {
        List<String> parts = collectDescriptionParts(entry);
        // Only the search model reads this text. Keyword search ignores it, because a match
        // on text the user can't see would look wrong.
        if (!entry.aiHint.isEmpty()) {
            parts.add(entry.aiHint);
        }
        if (!entry.pagePath.isEmpty()) {
            parts.add(entry.pagePath);
        }
        String text = String.join(". ", parts);
        String synonyms = buildSynonymText(entry.title + " " + text);
        return synonyms.isEmpty() ? text : text + ". " + synonyms;
    }

    /**
     * @return Summaries, choice labels and the words of the key.
     */
    private static List<String> collectDescriptionParts(SettingEntry entry) {
        List<String> parts = new ArrayList<>();
        if (!entry.allSummaryText.isEmpty()) {
            parts.add(entry.allSummaryText);
        }
        if (entry.choiceLabels != null) {
            for (String choiceLabel : entry.choiceLabels) {
                if (choiceLabel != null && !choiceLabel.isEmpty()) {
                    parts.add(choiceLabel);
                }
            }
        }
        // Setting keys use words the titles may not, such as "splash" for the startup animation.
        // The settings search matches them too.
        String keyWords = keyToWords(entry.key);
        if (!keyWords.isEmpty()) {
            parts.add(keyWords);
        }
        return parts;
    }

    /**
     * Words of every concept group the text mentions that the text does not already contain,
     * so the search model also matches settings described with other words.
     */
    private static String buildSynonymText(String text) {
        String normalized = normalizeText(text);
        Set<String> extra = new LinkedHashSet<>();
        for (String[] group : CONCEPT_GROUPS) {
            if (group == AUTOPLAY_GROUP) {
                continue;
            }
            boolean mentioned = false;
            for (String term : group) {
                if (matchesWholeTerm(normalized, term)) {
                    mentioned = true;
                    break;
                }
            }
            if (!mentioned) {
                continue;
            }
            for (String term : group) {
                if (!matchesWholeTerm(normalized, term)) {
                    extra.add(term);
                }
            }
        }
        return String.join(", ", extra);
    }

    private static String keyToWords(String key) {
        if (key == null) {
            return "";
        }
        return key.replaceFirst("^morphe_", "").replace('_', ' ').trim();
    }

    static String normalizeText(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        return text.toLowerCase(Locale.ROOT).replace('-', ' ');
    }

    private static boolean matchesAnyTerm(String normalizedText, String[] terms) {
        if (normalizedText.isEmpty()) {
            return false;
        }
        for (String term : terms) {
            if (matchesWholeTerm(normalizedText, term)) {
                return true;
            }
        }
        return false;
    }

    static boolean matchesWholeTerm(String text, String term) {
        int len = term.length();
        if (len == 0) {
            return false;
        }
        int from = 0;
        while (from <= text.length() - len) {
            int idx = text.indexOf(term, from);
            if (idx < 0) {
                return false;
            }
            boolean startOk = idx == 0 || !Character.isLetterOrDigit(text.charAt(idx - 1));
            if (startOk) {
                int end = idx + len;
                if (end == text.length() || !Character.isLetterOrDigit(text.charAt(end))) {
                    return true;
                }
                if (text.charAt(end) == 's'
                        && (end + 1 == text.length() || !Character.isLetterOrDigit(text.charAt(end + 1)))) {
                    return true;
                }
            }
            from = idx + 1;
        }
        return false;
    }
}
