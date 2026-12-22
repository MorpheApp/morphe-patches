/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.languagelearning;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.HttpURLConnection;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;

/**
 * The dictionary form of an inflected word.
 */
final class Lemmatizer {

    /**
     * Definitions of one word, in every language it exists in.
     */
    private static final String ENDPOINT =
            "https://en.wiktionary.org/api/rest_v1/page/definition/";

    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 10_000;

    /**
     * The word a form entry points at.
     */
    private static final Pattern LEMMA_LINK = Pattern.compile(
            "form-of-definition-link[\\s\\S]{0,300}?title=\"([^\"]+)\"");

    private static final String USER_AGENT =
            "MorpheLanguageLearningToolkit/1.0 (https://github.com/MorpheApp/morphe-patches)";

    private static final Pattern TAG = Pattern.compile("<[^>]+>");

    /**
     * Wiktionary puts the style sheet of a template inline, inside the definition. Its rules are
     * text between tags, so removing only the tags would show them as part of the definition.
     */
    private static final Pattern STYLE_OR_SCRIPT = Pattern.compile(
            "<(style|script)\\b[^>]*>[\\s\\S]*?</\\1\\s*>", Pattern.CASE_INSENSITIVE);

    /**
     * Nothing longer is a sense worth reading at a glance; the entries that run on are the ones
     * describing when a word is used rather than what it means.
     */
    private static final int LONGEST_SENSE = 140;

    /**
     * Words a form entry is written with. An entry made only of these describes grammar, while
     * a single one of them can be a meaning, such as "first" or "present".
     */
    private static final Set<String> GRAMMAR = Set.of(
            "inflection", "form", "plural", "singular", "genitive", "dative", "accusative",
            "instrumental", "prepositional", "nominative", "vocative", "locative", "ablative",
            "partitive", "past", "present", "future", "preterite", "perfect", "imperfect",
            "participle", "gerund", "supine", "infinitive", "imperative", "indicative",
            "subjunctive", "conditional", "comparative", "superlative", "positive", "degree",
            "feminine", "masculine", "neuter", "common", "gender", "animate", "inanimate",
            "perfective", "imperfective", "diminutive", "conjugation", "declension", "alternative",
            "active", "passive", "definite", "indefinite", "strong", "weak", "mixed", "short",
            "simple", "tense", "case", "person", "first", "second", "third", "1st", "2nd", "3rd",
            "and", "the", "all"
    );

    /**
     * How an entry begins that points at another word without being a form of it.
     */
    private static final List<String> NOT_A_FORM = List.of(
            "abbreviation", "acronym", "clipping", "ellipsis", "initialism");

    private static final Pattern NOT_LETTERS = Pattern.compile("[^\\p{L}\\p{N}]+");

    /**
     * Follows the title of a link to a page nobody has written yet.
     */
    private static final String MISSING_PAGE_SUFFIX = " (page does not exist)";

    /**
     * The class Wiktionary wraps a form entry in, which says the entry is grammar rather than
     * meaning whatever words it happens to begin with.
     */
    private static final String FORM_OF_CLASS = "form-of-definition";

    /**
     * How long the dictionary is left alone after it says it is asked too often, when it does
     * not say for how long itself. Doubled each time it says so again, up to
     * {@link #LONGEST_BACKOFF_MS}, and forgotten once a request gets through.
     */
    private static final long FIRST_BACKOFF_MS = 60_000;
    private static final long LONGEST_BACKOFF_MS = 15 * 60_000;

    /**
     * Until when no request is sent, on the {@link System#nanoTime()} clock in milliseconds.
     */
    private static volatile long backoffUntilMs;
    private static volatile long lastBackoffMs;

    /**
     * Words already asked about, including the ones that turned out to be their own dictionary
     * form, so that a word is only ever asked about once.
     */
    private static final Map<String, Lemma> cache =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(500));

    /**
     * How many senses are worth showing. A common word has dozens, and a card is read at a glance
     * while a video waits.
     */
    private static final int MOST_SENSES = 4;

    /**
     * A word reduced to the form it would be listed under.
     */
    static final class Lemma {
        /**
         * The dictionary form, which is the word itself when it is not an inflection of another.
         */
        final String word;

        /**
         * What the entry said, such as {@code genitive singular of слово}, or null when the word
         * is its own dictionary form.
         */
        @Nullable
        final String grammar;

        /**
         * Whether the dictionary answered at all. A word it has never heard of and a word it was
         * never asked about because the network was away look the same otherwise, and only the
         * first of the two is worth remembering.
         */
        final boolean answered;

        /**
         * What the dictionary says the word means, one line per part of speech, in English.
         */
        final List<String> senses;

        Lemma(String word, @Nullable String grammar) {
            this(word, grammar, true, List.of());
        }

        Lemma(String word, @Nullable String grammar, boolean answered) {
            this(word, grammar, answered, List.of());
        }

        Lemma(String word, @Nullable String grammar, boolean answered, List<String> senses) {
            this.word = word;
            this.grammar = grammar;
            this.answered = answered;
            this.senses = senses;
        }

        boolean isInflection() {
            return grammar != null;
        }
    }

    private Lemmatizer() {
    }

    /**
     * Looks {@code word} up in the dictionary, blocking on the network.
     *
     * @return The word it should be filed under and what it means, or the word itself when the
     * dictionary has nothing to say about it.
     */
    static Lemma lookup(String word, @Nullable String language) {
        if (language == null) {
            return new Lemma(word, null, false);
        }

        String key = language + ' ' + word.toLowerCase();
        Lemma cached = cache.get(key);
        if (cached != null) {
            return cached;
        }

        Lemma lemma = fetch(word, language);
        if (lemma.answered) {
            cache.put(key, lemma);
        }
        return lemma;
    }

    private static Lemma fetch(String word, String language) {
        Lemma lemma = null;
        for (String spelling : spellings(word, language)) {
            lemma = fetchSpelling(spelling, language);
            if (!lemma.answered || lemma.isInflection() || !lemma.senses.isEmpty()) {
                return lemma;
            }
        }
        return lemma;
    }

    /**
     * @return The spellings to ask for, in order. Titles are case sensitive, and the first word
     *         of a sentence is written with a capital its entry does not have.
     */
    static List<String> spellings(String word, String language) {
        String lower = word.toLowerCase(Locale.ROOT);
        if (lower.equals(word)) {
            return List.of(word);
        }

        // Nouns of these languages are always written with a capital.
        String base = LanguageLearningToolkit.baseLanguage(language);
        return "de".equals(base) || "lb".equals(base) ? List.of(word, lower) : List.of(lower, word);
    }

    private static Lemma fetchSpelling(String word, String language) {
        try {
            JSONObject languages = new JSONObject(request(word));
            String code = LanguageLearningToolkit.baseLanguage(language);
            JSONArray entries = languages.optJSONArray(code);
            if (entries == null) {
                // Wiktionary files these under a code of its own.
                entries = switch (code) {
                    case "no" -> languages.optJSONArray("nb");
                    case "fil" -> languages.optJSONArray("tl");
                    default -> null;
                };
            }
            return entries == null ? new Lemma(word, null) : read(word, entries);
        } catch (Exception ex) {
            // A word with no entry answers 404, which is the common case rather than a fault.
            Logger.printDebug(() -> "No dictionary form found for " + word + ": " + ex);
            return new Lemma(word, null, isMissing(ex));
        }
    }

    /**
     * Reads the entries of one language. The first definition decides whether the word is a form
     * of another: Swedish "var" means "where" before it is the past of "vara".
     */
    static Lemma read(String word, JSONArray entries) throws JSONException {
        List<String> senses = new ArrayList<>();
        Lemma formOf = null;

        for (int i = 0; i < entries.length(); i++) {
            JSONObject entry = entries.getJSONObject(i);
            JSONArray definitions = entry.optJSONArray("definitions");
            if (definitions == null) continue;

            String partOfSpeech = entry.optString("partOfSpeech", "");

            for (int d = 0; d < definitions.length(); d++) {
                String markup = definitions.getJSONObject(d).optString("definition", "");

                // Kept out of the senses even if it names no word, since the first sense is what
                // a card offers as the translation.
                if (isFormOfPhrasing(markup)) {
                    if (formOf == null && senses.isEmpty()) {
                        formOf = readFormOf(word, markup);
                    }
                    continue;
                }

                String sense = readSense(partOfSpeech, markup);
                if (sense != null && senses.size() < MOST_SENSES && !senses.contains(sense)) {
                    senses.add(sense);
                }
            }
        }

        return formOf == null
                ? new Lemma(word, null, true, List.copyOf(senses))
                : new Lemma(formOf.word, formOf.grammar, true, List.copyOf(senses));
    }

    /**
     * @return The text of Wiktionary markup, without its tags and inline style sheets.
     */
    static String plainText(String markup) {
        return TAG.matcher(STYLE_OR_SCRIPT.matcher(markup).replaceAll("")).replaceAll("")
                .replace("&nbsp;", " ")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&amp;", "&");
    }

    /**
     * @return One sense as it should be shown, or null when there is nothing readable in it.
     */
    @Nullable
    private static String readSense(String partOfSpeech, String markup) {
        String plain = plainText(markup).replaceAll("\\s+", " ").trim();
        if (plain.isEmpty()) {
            return null;
        }

        if (plain.length() > LONGEST_SENSE) {
            plain = plain.substring(0, LONGEST_SENSE).trim() + "…";
        }

        return partOfSpeech.isEmpty()
                ? plain
                : partOfSpeech.toLowerCase() + ": " + plain;
    }

    /**
     * @return Whether a definition is describing which word this is a form of, rather than what
     * the word means.
     */
    private static boolean isFormOfPhrasing(String markup) {
        String plain = plainText(markup).trim().toLowerCase(Locale.ROOT);
        for (String beginning : NOT_A_FORM) {
            if (plain.startsWith(beginning)) {
                return false;
            }
        }

        // Said by the markup itself, whatever words the entry is written with.
        if (markup.contains(FORM_OF_CLASS)) {
            return true;
        }

        final int of = plain.indexOf(" of ");
        String[] words = NOT_LETTERS.split(of < 0 ? plain : plain.substring(0, of));
        if (of < 0 && words.length < 2) {
            return false;
        }
        for (String word : words) {
            if (!GRAMMAR.contains(word)) {
                return false;
            }
        }
        return true;
    }

    /**
     * @return The word this definition says the looked up word is a form of, or null when the
     * definition is telling you what the word means instead.
     */
    @Nullable
    private static Lemma readFormOf(String word, String markup) {
        String plain = plainText(markup).trim();
        if (plain.isEmpty()) {
            return null;
        }

        Matcher matcher = LEMMA_LINK.matcher(markup);
        if (!matcher.find()) {
            return null;
        }

        String lemma = matcher.group(1);
        if (lemma != null && lemma.endsWith(MISSING_PAGE_SUFFIX)) {
            lemma = lemma.substring(0, lemma.length() - MISSING_PAGE_SUFFIX.length());
        }
        // A title with a colon names a page outside the dictionary, such as the glossary the
        // grammar terms link to.
        if (lemma == null || lemma.isEmpty() || lemma.contains(":")
                || lemma.equalsIgnoreCase(word)) {
            return null;
        }

        // Trailing punctuation is how these entries introduce the list of forms that follow.
        return new Lemma(lemma, plain.replaceAll("[:;,]\\s*$", ""));
    }

    /**
     * @return Whether the dictionary said it has no such word, rather than not being reached.
     */
    private static boolean isMissing(Exception ex) {
        String message = ex.getMessage();
        return message != null && message.contains("HTTP 404");
    }

    /**
     * @return Whether the dictionary lists {@code phrase} as an entry of its own in this language.
     */
    static boolean hasEntry(String phrase, String language) {
        Lemma entry = lookup(phrase, language);
        return entry.answered && (!entry.senses.isEmpty() || entry.isInflection());
    }

    /**
     * @return What the dictionary says a phrase means, empty when it lists no such entry.
     */
    static List<String> sensesOf(String phrase, String language) {
        return lookup(phrase, language).senses;
    }

    /**
     * @return Whether the dictionary asked to be left alone for now. Nothing is sent until then,
     * because every request made meanwhile is refused and only extends the wait.
     */
    static boolean isBackingOff() {
        return nowMs() < backoffUntilMs;
    }

    private static long nowMs() {
        return System.nanoTime() / 1_000_000;
    }

    /**
     * Starts or lengthens the wait after the dictionary refused a request for being one too many.
     *
     * @param retryAfter The Retry-After header, in seconds, or null when it sent none.
     */
    private static void backOff(@Nullable String retryAfter) {
        long waitMs = lastBackoffMs == 0
                ? FIRST_BACKOFF_MS
                : Math.min(LONGEST_BACKOFF_MS, lastBackoffMs * 2);
        if (retryAfter != null) {
            try {
                // Never shorter than its own request, and never so long the lookups stop for
                // the rest of the session.
                waitMs = Math.min(LONGEST_BACKOFF_MS,
                        Math.max(waitMs, Long.parseLong(retryAfter.trim()) * 1000));
            } catch (NumberFormatException ignored) {
                // An HTTP date rather than seconds. The doubling wait is used instead.
            }
        }

        lastBackoffMs = waitMs;
        backoffUntilMs = nowMs() + waitMs;
        final long seconds = waitMs / 1000;
        Logger.printInfo(() -> "Wiktionary is rate limiting, pausing dictionary lookups for "
                + seconds + " seconds");
    }

    private static String request(String word) throws Exception {
        if (isBackingOff()) {
            throw new Exception("Dictionary lookups are paused, Wiktionary is rate limiting");
        }

        HttpURLConnection connection = Requester.openConnection(
                ENDPOINT + encodeTitle(word));
        connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
        connection.setReadTimeout(READ_TIMEOUT_MS);
        // Wikimedia asks that a caller say who it is and how to reach it, and limits callers
        // that do not more strictly.
        connection.setRequestProperty("User-Agent", USER_AGENT);
        connection.setRequestProperty("Api-User-Agent", USER_AGENT);
        connection.setRequestProperty("Accept", "application/json");

        final int code = connection.getResponseCode();
        if (code != 200) {
            if (code == 429 || code == 503) {
                backOff(connection.getHeaderField("Retry-After"));
            }
            connection.disconnect();
            throw new Exception("Dictionary lookup returned HTTP " + code);
        }

        lastBackoffMs = 0;
        return Requester.parseString(connection);
    }

    /**
     * @return A page title as it goes into the path.
     */
    private static String encodeTitle(String title) throws Exception {
        return URLEncoder.encode(title, "UTF-8").replace("+", "%20");
    }
}
