/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.languagelearning;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.HttpURLConnection;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;

/**
 * The dictionary form of an inflected word.
 *
 * <p>A language that inflects turns one word into many, and a bank keyed on what was written fills
 * up with the same word over and over. Wiktionary already knows which forms belong to which word,
 * because that is what a form entry says: not what the word means, but which word it is a form of.
 *
 * <p>The same answer carries what the word means as well, and it is free and unmetered, which the
 * translation services are not. So one request is read twice: once for the word a form belongs to,
 * and once for the senses shown on a word card.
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
     *
     * <p>Anchored on the class the entry wraps the link in rather than on the word "of" in the
     * text, because the markup says "form-of-definition" in its own class names and the grammar
     * terms before the word are themselves links to a glossary.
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
     * How a form entry begins. A definition that starts with one of these is describing which word
     * this is a form of, rather than telling you what it means.
     */
    private static final List<String> FORM_OF = List.of(
            "inflection", "form", "plural", "singular", "genitive", "dative", "accusative",
            "instrumental", "prepositional", "nominative", "vocative", "locative", "past",
            "present", "future", "participle", "gerund", "imperative", "comparative",
            "superlative", "feminine", "masculine", "neuter", "diminutive", "conjugation",
            "declension", "abbreviation", "alternative",
            // A verb form is described by its person before anything else, and the person is
            // written both ways round the language.
            "first", "second", "third", "1st", "2nd", "3rd"
    );

    /**
     * The class Wiktionary wraps a form entry in, which says the entry is grammar rather than
     * meaning whatever words it happens to begin with.
     *
     * <p>The list above only recognises an entry by how it starts, and a verb form starts with
     * its person - "third-person singular present indicative of gehen" - which is not one of the
     * grammar words it was built from. Such an entry was therefore read as a sense, and the first
     * sense is what a card offers as the translation when the viewer reads English. On screen:
     * tapping a conjugated verb answered "third-person singular indicative of gehen" instead of
     * telling you what it means.
     */
    private static final String FORM_OF_CLASS = "form-of-definition";

    /**
     * Words already asked about, including the ones that turned out to be their own dictionary
     * form, so that a word is only ever asked about once.
     */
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
     * <p>Whether the dictionary form is used to file the word is the caller's business: the
     * senses are worth having either way, so the answer is fetched either way.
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
        try {
            JSONObject languages = new JSONObject(request(word));
            JSONArray entries = languages.optJSONArray(LanguageLearningToolkit.baseLanguage(language));
            if (entries == null) {
                return new Lemma(word, null);
            }

            List<String> senses = new ArrayList<>();
            Lemma formOf = null;

            for (int i = 0; i < entries.length(); i++) {
                JSONObject entry = entries.getJSONObject(i);
                JSONArray definitions = entry.optJSONArray("definitions");
                if (definitions == null) continue;

                String partOfSpeech = entry.optString("partOfSpeech", "");

                for (int d = 0; d < definitions.length(); d++) {
                    String markup = definitions.getJSONObject(d).optString("definition", "");

                    Lemma isFormOf = readFormOf(word, markup);
                    if (isFormOf != null) {
                        // What it is a form of is said instead of what it means, so this is the
                        // whole of the entry rather than one sense among several.
                        if (formOf == null) {
                            formOf = isFormOf;
                            Logger.printDebug(() -> word + " is the " + isFormOf.grammar);
                        }
                        continue;
                    }

                    // An entry that names a case or a tense without linking to the word it
                    // belongs to is still grammar rather than meaning. Kept out of the senses,
                    // because the first sense is what a card offers as the translation, and
                    // "nominative plural" is not what the word means.
                    if (isFormOfPhrasing(markup)) {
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
        } catch (Exception ex) {
            // A word with no entry answers 404, which is the common case rather than a fault.
            Logger.printDebug(() -> "No dictionary form found for " + word + ": " + ex);
            return new Lemma(word, null, isMissing(ex));
        }
    }

    /**
     * @return The text of Wiktionary markup, without its tags and inline style sheets.
     */
    static String plainText(String markup) {
        return TAG.matcher(STYLE_OR_SCRIPT.matcher(markup).replaceAll("")).replaceAll("");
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
        // Said by the markup itself, whatever words the entry is written with.
        if (markup.contains(FORM_OF_CLASS)) {
            return true;
        }

        String lower = plainText(markup).trim().toLowerCase();

        for (String beginning : FORM_OF) {
            if (lower.startsWith(beginning)) {
                return true;
            }
        }
        return false;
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

        if (!isFormOfPhrasing(markup)) {
            return null;
        }

        Matcher matcher = LEMMA_LINK.matcher(markup);
        if (!matcher.find()) {
            return null;
        }

        String lemma = matcher.group(1);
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
     *
     * <p>Which is what makes a group of words a phrase worth learning rather than a group of
     * words. The dictionary has entries for the constructions a learner cannot work out from the
     * words themselves - {@code auf dem Laufenden}, {@code kick the bucket} - and nothing for the
     * groups that mean what they say.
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
     *
     * <p>A form encoder writes a space as a plus, which is only a space in a query string. In a
     * path it is a plus, and no dictionary entry has one in its title, so a phrase asked for that
     * way is always answered with "no such page".
     */
    private static String encodeTitle(String title) throws Exception {
        return URLEncoder.encode(title, "UTF-8").replace("+", "%20");
    }
}
