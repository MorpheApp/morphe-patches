/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.languagelearning;

import android.speech.tts.TextToSpeech;

import androidx.annotation.Nullable;

import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Speaks a single word aloud.
 *
 * <p>Its own engine rather than the one the voice over translation patch drives, because that one
 * ducks the video and follows the playback position. Reading one word out has nothing to do with
 * either, and sharing the engine would mean sharing that state.
 */
final class WordSpeaker {

    @Nullable
    private static TextToSpeech tts;

    private static volatile boolean ready;

    /**
     * The language the engine is already set to, so that a word met again in the same language
     * does not pay for {@link TextToSpeech#setLanguage} a second time.
     *
     * <p>Setting a language is a call into the engine's own process, and on at least one device
     * measured this cost tens of milliseconds - small once, but it ran before every single word,
     * including the common case of tapping several words of the same line in a row. That is where
     * the read-aloud button's lag was coming from, not the network: speaking was already asked for
     * before the definition lookup even started.
     */
    @Nullable
    private static String currentLanguage;

    private WordSpeaker() {
    }

    /**
     * Starts the engine, so that the first word does not wait for it. Safe to call repeatedly.
     */
    static void prepare() {
        Utils.runOnMainThreadNowOrLater(() -> {
            if (tts != null) {
                return;
            }

            try {
                tts = new TextToSpeech(Utils.getContext(), status -> {
                    ready = status == TextToSpeech.SUCCESS;
                    if (!ready) {
                        Logger.printDebug(() -> "No text to speech engine is available");
                    }
                });
            } catch (Exception ex) {
                Logger.printException(() -> "Creating a text to speech engine failed", ex);
            }
        });
    }

    /**
     * Speaks {@code word}, doing nothing if no engine or no voice for the language is available.
     */
    static void speak(String word, @Nullable String language) {
        Utils.runOnMainThreadNowOrLater(() -> {
            try {
                TextToSpeech engine = tts;
                if (engine == null || !ready) {
                    Logger.printDebug(() -> "Cannot speak, no text to speech engine is ready");
                    return;
                }

                if (language != null && !language.equals(currentLanguage)) {
                    final int result = engine.setLanguage(Locale.forLanguageTag(language));
                    if (result == TextToSpeech.LANG_MISSING_DATA
                            || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                        Logger.printDebug(() -> "No installed voice speaks " + language);
                        return;
                    }
                    currentLanguage = language;
                }

                engine.speak(word, TextToSpeech.QUEUE_FLUSH, null, "morphe-lltk-word");
            } catch (Exception ex) {
                Logger.printException(() -> "Speaking " + word + " failed", ex);
            }
        });
    }
}
