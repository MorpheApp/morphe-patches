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
 */
final class WordSpeaker {

    @Nullable
    private static TextToSpeech tts;

    private static volatile boolean ready;

    /**
     * The language the engine is already set to, so that a word met again in the same language
     * does not pay for {@link TextToSpeech#setLanguage} a second time.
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
