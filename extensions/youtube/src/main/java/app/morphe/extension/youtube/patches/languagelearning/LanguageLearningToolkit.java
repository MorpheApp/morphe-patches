/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.languagelearning;

import android.text.SpannableStringBuilder;

import androidx.annotation.Nullable;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public final class LanguageLearningToolkit {

    /**
     * Setting value meaning "use the language the app is running in".
     */
    private static final String LANGUAGE_APP_DEFAULT = "app";

    /**
     * The translation service settings are shared with the voice over translation patch, so they
     * must stay reachable when only one of the two features is turned on.
     *
     * <p>Every way of asking for a translation counts, not only the two that turn one on for the
     * whole video: a word card looks a word up through the chosen service, and the player button
     * turns the second language on without the setting for it being on.
     */
    public static final class TranslationServiceAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return Settings.VOT_ENABLED.get()
                    || Settings.LANGUAGE_LEARNING_DUAL_SUBTITLES.get()
                    || Settings.LANGUAGE_LEARNING_DUAL_SUBTITLES_BUTTON.get()
                    || Settings.LANGUAGE_LEARNING_TAP_TO_DEFINE.get();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.VOT_ENABLED,
                    Settings.LANGUAGE_LEARNING_DUAL_SUBTITLES,
                    Settings.LANGUAGE_LEARNING_DUAL_SUBTITLES_BUTTON,
                    Settings.LANGUAGE_LEARNING_TAP_TO_DEFINE);
        }
    }

    /**
     * Injection point.
     *
     * <p>Adds the second language to the cue. Called on the subtitle rendering path, from several
     * threads, so this does no more than look up text that is already translated: a cue renders
     * once from the text it was built with, and a translation arriving afterwards is never shown.
     */
    public static CharSequence onCueText(long timeMs, CharSequence text) {
        // Only from here and not from the full text, which describes the same cue and would
        // report every line twice.
        SubtitleSegmentPauser.onCue(timeMs, text);

        // Loaded ahead of being asked for when the button can turn it on, so that pressing the
        // button shows a second language rather than starting a fetch.
        if (Settings.LANGUAGE_LEARNING_DUAL_SUBTITLES.get()
                || Settings.LANGUAGE_LEARNING_DUAL_SUBTITLES_BUTTON.get()) {
            String target = targetLanguage();
            if (target != null) {
                SubtitleTranslationCache.warm(target);
            }
        }

        // Only the visible text is coloured. The full text decides how many lines are drawn and is
        // never drawn itself, and colouring it would count every word a second time.
        CharSequence coloured = colourWords(text);
        CharSequence rendered = Settings.LANGUAGE_LEARNING_DUAL_SUBTITLES.get()
                ? addSecondLanguage(timeMs, coloured)
                : coloured;
        // Held so that a word marked while the video plays reaches the cues already built and
        // waiting, not only the one on screen.
        WordColors.remember(rendered);

        SubtitleTimeline.onCue(timeMs, rendered);
        return rendered;
    }

    /**
     * @return The line with each word coloured by what is known of it, when it is in a language
     * the viewer is studying. Colouring the language they already speak would say nothing.
     */
    private static CharSequence colourWords(CharSequence text) {
        String language = CaptionLanguagePatch.showingCaptionLanguage();
        if (language == null || !isStudied(language)) {
            return text;
        }

        return WordColors.colour(text, language);
    }

    /**
     * Injection point.
     *
     * <p>Must add the same line as {@link #onCueText}. The subtitle view draws one line per line
     * of the full text and fills it from the visible text, so a line added only to the visible
     * text is measured and laid out but never drawn.
     */
    public static CharSequence onCueFullText(long timeMs, CharSequence fullText) {
        return Settings.LANGUAGE_LEARNING_DUAL_SUBTITLES.get()
                ? addSecondLanguage(timeMs, fullText)
                : fullText;
    }

    private static CharSequence addSecondLanguage(long timeMs, CharSequence text) {
        try {
            if (text == null || text.length() == 0) {
                return text;
            }

            String line = text.toString();
            String translation = SubtitleTranslationCache.get(line, targetLanguage());

            // The text index only matches when the track that was read is the one being rendered,
            // and which track that is has to be guessed. The cue's own time does not depend on
            // that guess, so it covers the lines the guess got wrong.
            if (translation == null || translation.isEmpty()) {
                translation = SubtitleTranslationCache.getTranslationAt(timeMs);
            }

            // Subtitles set to the viewer's own language render the translated track, so there is
            // nothing to append: the second line has to be the video's own words, above rather
            // than below. This is what makes the feature work without the viewer having to select
            // the original language track by hand.
            if (SubtitleTranslationCache.sameText(translation, line)) {
                String original = SubtitleTranslationCache.getOriginalAt(timeMs);
                if (original == null || SubtitleTranslationCache.sameText(original, line)) {
                    return text;
                }

                return new SpannableStringBuilder(flatten(original)).append('\n').append(text);
            }

            if (translation == null || translation.isEmpty()) {
                return text;
            }

            return new SpannableStringBuilder(text).append('\n').append(flatten(translation));
        } catch (Exception ex) {
            Logger.printException(() -> "Adding a second subtitle language failed", ex);
        }

        return text;
    }

    /**
     * Collapses a line break, so that adding a line adds exactly one. The subtitle view draws the
     * visible text and the full text into the same line slots, and they stop lining up as soon as
     * one of them gains a line the other did not.
     */
    private static String flatten(String line) {
        return line.replace('\n', ' ');
    }

    /**
     * @return The language subtitles are translated into.
     */
    @Nullable
    public static String targetLanguage() {
        String configured = Settings.LANGUAGE_LEARNING_TARGET_LANGUAGE.get();
        if (configured.isEmpty() || LANGUAGE_APP_DEFAULT.equals(configured)) {
            return Locale.getDefault().getLanguage();
        }
        return configured;
    }

    /**
     * @return The languages dual subtitles are wanted for, empty meaning every language.
     */
    public static Set<String> studyLanguages() {
        String configured = Settings.LANGUAGE_LEARNING_STUDY_LANGUAGES.get();
        if (configured.isEmpty()) {
            return Set.of();
        }

        Set<String> languages = new LinkedHashSet<>();
        for (String code : configured.split(",")) {
            String trimmed = code.trim();
            if (!trimmed.isEmpty()) {
                languages.add(baseLanguage(trimmed));
            }
        }
        return languages;
    }

    /**
     * @return Whether a video spoken in {@code spokenLanguage} should get a second subtitle line.
     */
    static boolean isStudied(@Nullable String spokenLanguage) {
        Set<String> languages = studyLanguages();
        if (languages.isEmpty()) {
            return true;
        }

        // Nothing to check the list against, and a viewer who named the languages they study has
        // said they do not want the rest, so an unidentified one is left alone.
        return spokenLanguage != null && languages.contains(baseLanguage(spokenLanguage));
    }

    /**
     * Drops the region from a language code, so that a caption track tagged {@code pt} and a
     * setting holding {@code pt-BR} are recognised as the same language.
     */
    public static String baseLanguage(String code) {
        final int separator = code.indexOf('-');
        return separator < 0 ? code : code.substring(0, separator);
    }
}
