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

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.translation.TextTranslator;
import app.morphe.extension.youtube.patches.voiceovertranslation.TranscriptTranslator;
import app.morphe.extension.youtube.settings.Settings;

/**
 * What a tapped word means.
 *
 * <p>The free translation endpoint answers with more than a translation when it is asked about a
 * single word: it also returns the part of speech and the other words the term can stand for. That
 * is the same source the rest of the toolkit already translates with, so a definition costs one
 * request and no key.
 *
 * <p>It is also rate limited, and a learner asks about the same words for weeks. So the dictionary
 * is asked first, being free and unmetered and already being asked which word a form belongs to;
 * whatever is learned is written down and read back in later sittings; and a service that answers
 * that it has been asked too often is left alone for a while rather than asked again at once.
 */
final class WordDefinition {

    /**
     * Asking for {@code bd} as well as {@code t} adds the dictionary entry to the answer. The
     * source language is detected rather than declared, so a tap works on either line of dual
     * subtitles without having to know which one was tapped.
     */
    private static final String ENDPOINT =
            "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&dt=t&dt=bd&tl=";

    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 10_000;

    /**
     * Definitions already looked up. A word tapped once tends to be tapped again, and a learner
     * meets the same word across many videos.
     */
    private static final Map<String, WordDefinition> cache = Collections.synchronizedMap(
            Utils.createSizeRestrictedMap(200));

    /**
     * The word as it was tapped.
     */
    final String word;

    /**
     * What the word means in the language being translated into.
     */
    @Nullable
    final String translation;

    /**
     * Parts of speech and the other words the term can stand for, empty when the endpoint offered
     * none. Inflected forms usually have no dictionary entry, only a translation.
     */
    final List<String> senses;

    /**
     * The language the word was recognised as, which is what it should be spoken in.
     */
    @Nullable
    final String sourceLanguage;

    WordDefinition(String word, @Nullable String translation, List<String> senses,
                   @Nullable String sourceLanguage) {
        this.word = word;
        this.translation = translation;
        this.senses = senses;
        this.sourceLanguage = sourceLanguage;
    }

    JSONObject toJson() throws JSONException {
        JSONObject object = new JSONObject();
        object.put("word", word);
        object.put("translation", translation == null ? "" : translation);
        object.put("senses", new JSONArray(senses));
        object.put("language", sourceLanguage == null ? "" : sourceLanguage);
        return object;
    }

    /**
     * @return The definition that was written down, or null when nothing usable was.
     */
    @Nullable
    static WordDefinition fromJson(JSONObject object) {
        String word = object.optString("word", "");
        if (word.isEmpty()) {
            return null;
        }

        String translation = object.optString("translation", "");
        String sourceLanguage = object.optString("language", "");

        List<String> senses = new ArrayList<>();
        JSONArray written = object.optJSONArray("senses");
        if (written != null) {
            for (int i = 0; i < written.length(); i++) {
                senses.add(written.optString(i, ""));
            }
        }

        return new WordDefinition(word,
                translation.isEmpty() ? null : translation,
                List.copyOf(senses),
                sourceLanguage.isEmpty() ? null : sourceLanguage);
    }

    /**
     * @return Whether this says anything at all, which is what makes it worth keeping.
     */
    boolean isEmpty() {
        return translation == null && senses.isEmpty();
    }

    /**
     * Looks {@code word} up, blocking on the network. Must not run on the main thread.
     */
    static WordDefinition lookup(String word, String targetLanguage) {
        return lookup(word, targetLanguage, false);
    }

    /**
     * As above, optionally asking again rather than reading back what was written down.
     *
     * @param fresh Whether what is already known about the word should be set aside and asked for
     *              again. A translation is a machine's opinion, and the second opinion is
     *              sometimes the better one - which is of no use at all when the first one is what
     *              is kept for the rest of the year.
     */
    static WordDefinition lookup(String word, String targetLanguage, boolean fresh) {
        String key = word.toLowerCase() + ' ' + targetLanguage;
        WordDefinitionStore store = WordDefinitionStore.of(targetLanguage);

        if (!fresh) {
            WordDefinition remembered = cache.get(key);
            if (remembered != null) {
                return remembered;
            }

            WordDefinition written = store.get(word);
            if (written != null) {
                cache.put(key, written);
                return written;
            }
        }

        WordDefinition definition = fetch(word, targetLanguage);

        // A word nothing could be found out about is not remembered, so that a service being
        // away, or having been asked too often today, does not settle the matter for good. An
        // answer that says nothing also leaves the old one where it was, since a card showing
        // what it showed before is a better answer to the button than an empty card.
        if (!definition.isEmpty()) {
            cache.put(key, definition);
            store.put(definition);
        }

        return definition;
    }

    /**
     * Puts together what the dictionary says and what a translation service says, asking as
     * little of the service as the two of them can get away with.
     */
    private static WordDefinition fetch(String word, String targetLanguage) {
        String captionLanguage = CaptionLanguagePatch.showingCaptionLanguage();
        List<String> senses = new ArrayList<>();

        Lemmatizer.Lemma dictionary = Lemmatizer.lookup(word, captionLanguage);
        senses.addAll(dictionary.senses);

        // A form entry says which word this is a form of and nothing about what it means, so a
        // conjugated verb arrives here with no senses at all. What it means is written under the
        // word it is a form of, one more lookup away and free.
        if (senses.isEmpty() && dictionary.isInflection() && captionLanguage != null) {
            senses.addAll(Lemmatizer.sensesOf(dictionary.word, captionLanguage));
        }

        // Wiktionary explains a word in English, so for a viewer reading English it is already
        // the translation, and the metered service is not asked at all.
        if (!senses.isEmpty() && isEnglish(targetLanguage)) {
            return new WordDefinition(word, withoutPartOfSpeech(senses.get(0)),
                    List.copyOf(senses), captionLanguage);
        }

        WordDefinition translated = translate(word, targetLanguage);

        // The service has the better senses when it answered with any, being in the language the
        // viewer reads rather than in English.
        if (!translated.senses.isEmpty()) {
            senses = new ArrayList<>(translated.senses);
            senses.addAll(dictionary.senses);
        }

        return new WordDefinition(word, translated.translation, List.copyOf(senses),
                translated.sourceLanguage != null ? translated.sourceLanguage : captionLanguage);
    }

    /**
     * @return The word as the service the viewer chose translates it, or an empty definition when
     * it could not be asked or had nothing to say.
     */
    private static WordDefinition translate(String word, String targetLanguage) {
        String service = Settings.VOT_TRANSLATION_SERVICE.get();
        final boolean chosenIsGoogle =
                TranscriptTranslator.TRANSLATION_SERVICE_GOOGLE.equals(service);
        String captionLanguage = CaptionLanguagePatch.showingCaptionLanguage();

        if (!chosenIsGoogle) {
            try {
                List<String> translated = TranscriptTranslator.translateLines(
                        null, List.of(word), targetLanguage, captionLanguage);
                if (translated != null && translated.size() == 1
                        && isAnAnswer(translated.get(0), word)) {
                    return new WordDefinition(word, translated.get(0), List.of(),
                            captionLanguage);
                }
            } catch (Exception ex) {
                Logger.printInfo(() -> "Translating " + word + " failed", ex);
            }
        }

        if (askingTooOften()) {
            Logger.printDebug(() -> "Not asking about " + word + ": the last answer was that this has "
                    + "been asked too often");
            return new WordDefinition(word, null, List.of(), null);
        }

        return fetchFromTranslator(word, targetLanguage);
    }

    /**
     * @return Whether a service said anything by answering {@code translated}.
     *
     * <p>The word handed back as it was given is what a service answers when it was told the word
     * is already in the language it was asked to translate into, or when it could not place the
     * language at all. It is not a translation, and showing it on the card is the viewer being
     * told that a Russian word means that same Russian word. The free endpoint below detects the
     * language itself and can be asked again the other way round, so falling through to it is a
     * better answer than the word.
     */
    private static boolean isAnAnswer(@Nullable String translated, String word) {
        return translated != null && !translated.isEmpty()
                && !translated.trim().equalsIgnoreCase(word.trim());
    }

    /**
     * @return Whether English is what the viewer is reading, which is the language the dictionary
     * answers in.
     */
    private static boolean isEnglish(String language) {
        return "en".equals(LanguageLearningToolkit.baseLanguage(language));
    }

    /**
     * @return A sense with the part of speech it was labelled with taken off, which is a
     * translation rather than a dictionary line.
     */
    private static String withoutPartOfSpeech(String sense) {
        final int colon = sense.indexOf(": ");
        return colon < 0 ? sense : sense.substring(colon + 2);
    }

    private static WordDefinition fetchFromTranslator(String word, String targetLanguage) {
        String key = TranscriptTranslator.googleApiKey();
        if (key != null) {
            return fetchWithKey(word, targetLanguage, key);
        }

        try {
            String response = request(word, targetLanguage);
            JSONArray root = new JSONArray(response);

            String translation = translationOf(root);
            List<String> senses = sensesOf(root);
            String sourceLanguage = root.length() > 2 ? root.optString(2, null) : null;

            // A word already in the language being translated into comes back unchanged, which
            // says nothing. Turning it around gives the viewer the word they were reading.
            if (sourceLanguage != null
                    && sourceLanguage.equals(targetLanguage)
                    && translation != null
                    && translation.equalsIgnoreCase(word)) {
                String captionLanguage = CaptionLanguagePatch.showingCaptionLanguage();
                if (captionLanguage != null && !captionLanguage.equals(targetLanguage)) {
                    JSONArray reversed = new JSONArray(request(word, captionLanguage));
                    translation = translationOf(reversed);
                    List<String> reversedSenses = sensesOf(reversed);
                    if (!reversedSenses.isEmpty()) {
                        senses = reversedSenses;
                    }
                }
            }

            // The translated word is not worth showing when it is the word itself.
            if (translation != null && translation.equalsIgnoreCase(word)) {
                translation = null;
            }

            return new WordDefinition(word, translation, senses, sourceLanguage);
        } catch (Exception ex) {
            Logger.printInfo(() -> "Looking up " + word + " failed", ex);
            return new WordDefinition(word, null, List.of(), null);
        }
    }

    /**
     * @return The word as the endpoint a key pays for translates it.
     *
     * <p>That endpoint answers with a translation and nothing else - no part of speech and none
     * of the other words the term can stand for. Those come from the dictionary instead, which
     * the caller has already asked, so a card built this way says as much as the free one does
     * for every word the dictionary knows.
     */
    private static WordDefinition fetchWithKey(String word, String targetLanguage, String key) {
        try {
            TextTranslator.Translated answer =
                    TextTranslator.translateWithKey(List.of(word), targetLanguage, key);

            String translation = answer.lines.isEmpty() ? null : answer.lines.get(0);
            // The word handed back unchanged is what the endpoint answers when the word is
            // already in the language it was told to translate into. It is not a translation.
            if (translation != null && translation.equalsIgnoreCase(word)) {
                translation = null;
            }

            return new WordDefinition(word, translation, List.of(), answer.sourceLanguage);
        } catch (Exception ex) {
            Logger.printInfo(() -> "Looking up " + word + " with a key failed", ex);
            return new WordDefinition(word, null, List.of(), null);
        }
    }

    /**
     * Translates a run of text that is not a single word: a phrase taken out of a line, or the
     * whole line it was taken out of. Blocks on the network.
     *
     * <p>A dictionary has nothing to say about most of these, so this asks only the translation
     * service, through whichever of them the viewer chose.
     *
     * @return The text in the viewer's language, or null when nothing could be asked or the
     * answer said nothing.
     */
    @Nullable
    static String translateText(String text, String targetLanguage) {
        String captionLanguage = CaptionLanguagePatch.showingCaptionLanguage();
        String service = Settings.VOT_TRANSLATION_SERVICE.get();

        try {
            if (TranscriptTranslator.TRANSLATION_SERVICE_GOOGLE.equals(service)) {
                String key = TranscriptTranslator.googleApiKey();
                List<String> translated = key == null
                        ? TextTranslator.translate(List.of(text), targetLanguage)
                        : TextTranslator.translateWithKey(
                                List.of(text), targetLanguage, key).lines;

                return isAnAnswer(first(translated), text) ? first(translated) : null;
            }

            List<String> translated = TranscriptTranslator.translateLines(
                    null, List.of(text), targetLanguage, captionLanguage);
            return isAnAnswer(first(translated), text) ? first(translated) : null;
        } catch (Exception ex) {
            Logger.printInfo(() -> "Translating \"" + text + "\" failed", ex);
            return null;
        }
    }

    @Nullable
    private static String first(@Nullable List<String> lines) {
        return lines == null || lines.isEmpty() ? null : lines.get(0);
    }

    /**
     * When the translation service last said it had been asked too often, so that it is left
     * alone until then rather than asked again on the next tap.
     */
    private static volatile long askAgainAfterMs;

    /**
     * How long a service that answered that it has been asked too often is left alone.
     */
    private static final long ASK_AGAIN_AFTER_MS = 15 * 60 * 1000L;

    private static boolean askingTooOften() {
        return System.currentTimeMillis() < askAgainAfterMs;
    }

    /**
     * Asks the endpoint about one word.
     *
     * <p>Sent the same way the rest of the toolkit translates: as a post, and announcing a browser.
     * A plain get with the default user agent is answered with a redirect to a page asking the
     * caller to prove it is not a robot, rather than with a translation.
     */
    private static String request(String word, String targetLanguage) throws Exception {
        HttpURLConnection connection = Requester.openConnection(ENDPOINT + targetLanguage);
        connection.setRequestMethod("POST");
        connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
        connection.setReadTimeout(READ_TIMEOUT_MS);
        connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        connection.setRequestProperty("User-Agent", "Mozilla/5.0");
        connection.setDoOutput(true);

        byte[] body = ("q=" + URLEncoder.encode(word, StandardCharsets.UTF_8.name()))
                .getBytes(StandardCharsets.UTF_8);
        connection.setFixedLengthStreamingMode(body.length);
        try (OutputStream stream = connection.getOutputStream()) {
            stream.write(body);
        }

        final int code = connection.getResponseCode();
        if (code != 200) {
            if (code == 429) {
                askAgainAfterMs = System.currentTimeMillis() + ASK_AGAIN_AFTER_MS;
                Logger.printDebug(() -> "Asked to translate too often, leaving the service alone for "
                        + (ASK_AGAIN_AFTER_MS / 60_000) + " minutes");
            }
            throw new IOException("Definition lookup returned HTTP " + code);
        }

        return Requester.parseString(connection);
    }

    /**
     * Reads the translated text, which arrives split into however many pieces the endpoint chose.
     */
    @Nullable
    private static String translationOf(JSONArray root) {
        JSONArray pieces = root.optJSONArray(0);
        if (pieces == null) {
            return null;
        }

        StringBuilder translation = new StringBuilder();
        for (int i = 0; i < pieces.length(); i++) {
            JSONArray piece = pieces.optJSONArray(i);
            if (piece != null) {
                translation.append(piece.optString(0, ""));
            }
        }

        String result = translation.toString().trim();
        return result.isEmpty() ? null : result;
    }

    /**
     * Reads the dictionary entry, one line per part of speech, as {@code noun: word, word, word}.
     */
    private static List<String> sensesOf(JSONArray root) {
        List<String> senses = new ArrayList<>();
        JSONArray entries = root.optJSONArray(1);
        if (entries == null) {
            return senses;
        }

        for (int i = 0; i < entries.length(); i++) {
            JSONArray entry = entries.optJSONArray(i);
            if (entry == null) continue;

            String partOfSpeech = entry.optString(0, "");
            JSONArray terms = entry.optJSONArray(1);
            if (terms == null || terms.length() == 0) continue;

            StringBuilder sense = new StringBuilder();
            if (!partOfSpeech.isEmpty()) {
                sense.append(partOfSpeech).append(": ");
            }
            for (int t = 0; t < terms.length(); t++) {
                if (t != 0) sense.append(", ");
                sense.append(terms.optString(t, ""));
            }
            senses.add(sense.toString());
        }

        return senses;
    }

}
