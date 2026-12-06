/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.languagelearning;

import java.util.Collections;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Finds out, in the background, which word the form on screen belongs to.
 *
 * <p>A word saved to the bank is filed under its dictionary form, so another form of the same word
 * met later is a word the bank has never heard of and is coloured as though it were new. Asking
 * the dictionary costs a request and cannot be done while a subtitle is being drawn, so it is done
 * afterwards: the answer is kept in the bank, the line on screen is recoloured if it changed
 * anything, and every later meeting of that form is answered from what was learned here.
 */
final class LemmaResolver {

    /**
     * How many words may be waiting at once. A burst of speech is dropped rather than queued for
     * minutes, because a word dropped now is asked about the next time it is met.
     */
    private static final int QUEUE_LENGTH = 64;

    /**
     * A pause after every request, answered or not, so that a video full of unknown words is a
     * trickle of traffic to Wiktionary rather than a flood. Wiktionary limits callers that ask
     * faster, and while it does, the words a viewer taps cannot be looked up either.
     */
    private static final long BETWEEN_REQUESTS_MS = 1_000;

    /**
     * Nothing shorter is worth a request: a dictionary form is not reached by shortening a word to
     * one or two letters, and those are the words a language has most of.
     */
    private static final int SHORTEST_WORD = 3;

    /**
     * Words waiting or being asked about, so that a word repeated through a video is asked about
     * once rather than once per line.
     */
    private static final Map<String, Boolean> inFlight =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(500));

    /**
     * One lookup at a time, and the rest dropped once {@link #QUEUE_LENGTH} wait, so a fast
     * video does not send the dictionary a burst. The shared background pool has no queue and no
     * limit, so it cannot do this.
     */
    private static final ThreadPoolExecutor resolver = new ThreadPoolExecutor(
            1, 1, 0, TimeUnit.MILLISECONDS,
            new LinkedBlockingQueue<>(QUEUE_LENGTH),
            runnable -> {
                Thread thread = new Thread(runnable, "morphe-lemma-resolver");
                thread.setDaemon(true);
                return thread;
            },
            new ThreadPoolExecutor.DiscardPolicy());

    private LemmaResolver() {
    }

    /**
     * Asks what {@code word} is a form of, unless that is already known or being asked.
     */
    static void resolve(String word, String language) {
        try {
            if (!Settings.LANGUAGE_LEARNING_LEMMATIZE.get()
                    || Lemmatizer.isBackingOff()
                    || word.length() < SHORTEST_WORD
                    || !Character.isLetter(word.charAt(0))) {
                return;
            }

            WordBank bank = WordBank.of(language);
            if (bank.wasLooked(word)) {
                return;
            }

            String key = language + ' ' + word.toLowerCase();
            if (inFlight.put(key, Boolean.TRUE) != null) {
                return;
            }

            resolver.execute(() -> {
                try {
                    look(word, language, bank);
                } finally {
                    inFlight.remove(key);
                }
            });
        } catch (Exception ex) {
            Logger.printException(() -> "Asking what " + word + " is a form of failed", ex);
        }
    }

    private static void look(String word, String language, WordBank bank) {
        if (Lemmatizer.isBackingOff()) {
            // Dropped rather than kept waiting: it is asked about the next time it is met.
            return;
        }

        try {
            Lemmatizer.Lemma lemma = Lemmatizer.lookup(word, language);
            if (!lemma.answered) {
                // The dictionary was not reached, so nothing is known and nothing is remembered:
                // the word is asked about again the next time it is met.
                return;
            }

            if (lemma.isInflection() && !lemma.word.equalsIgnoreCase(word)) {
                bank.addForm(word, lemma.word);
                Logger.printDebug(() -> word + " is a form of " + lemma.word);

                // The form is now filed under the word it belongs to, which is the colour of that
                // word if it is one being learned.
                WordColors.refresh(word, language);
            } else {
                bank.markLooked(word);
            }
        } catch (Exception ex) {
            Logger.printInfo(() -> "Looking up the dictionary form of " + word + " failed", ex);
        } finally {
            pause();
        }
    }

    /**
     * Waits between requests, also after a failure, which is when the dictionary most needs the
     * gap.
     */
    private static void pause() {
        try {
            Thread.sleep(BETWEEN_REQUESTS_MS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
