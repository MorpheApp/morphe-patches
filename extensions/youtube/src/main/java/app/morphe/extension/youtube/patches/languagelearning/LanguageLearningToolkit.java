/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.languagelearning;


import androidx.annotation.Nullable;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.youtube.patches.captions.CaptionLanguage;
import app.morphe.extension.youtube.patches.captions.CaptionTracks;
import app.morphe.extension.youtube.patches.captions.StableCaptionBlocks;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public final class LanguageLearningToolkit {

    /**
     * Setting value meaning "use the language the app is running in".
     */
    private static final String LANGUAGE_APP_DEFAULT = "app";

    /**
     * The translation service settings are shared with the voice over translation patch, so they
     * must stay reachable when only one of the two features is turned on. A word card looks a
     * word up through the chosen service.
     */
    public static final class TranslationServiceAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return Settings.VOT_ENABLED.get() || Settings.LANGUAGE_LEARNING_TAP_TO_DEFINE.get();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.VOT_ENABLED, Settings.LANGUAGE_LEARNING_TAP_TO_DEFINE);
        }
    }

    /**
     * @return Whether any feature of the toolkit is on, including a player button that can turn
     *         one on while a video plays. When none is, the hooks leave everything alone.
     */
    static boolean anyFeatureOn() {
        return Settings.LANGUAGE_LEARNING_PAUSE_AFTER_SEGMENT.get()
                || Settings.LANGUAGE_LEARNING_PAUSE_AFTER_SEGMENT_BUTTON.get()
                || Settings.LANGUAGE_LEARNING_TAP_TO_DEFINE.get()
                || Settings.LANGUAGE_LEARNING_WORD_BANK.get()
                || Settings.LANGUAGE_LEARNING_SEEK_TO_SUBTITLE.get()
                || Settings.LANGUAGE_LEARNING_MATCH_AUDIO_LANGUAGE.get();
    }

    /**
     * Injection point.
     */
    public static CharSequence onCueText(long timeMs, CharSequence text) {
        try {
            if (!anyFeatureOn()) {
                return text;
            }

            if (!isStudyLane(text)) {
                // Kept only so that a seek while paused redraws the translation line as well.
                if (StableCaptionBlocks.captionLane(text) == StableCaptionBlocks.LANE_SECONDARY) {
                    SubtitleTimeline.onSecondaryCue(timeMs, text);
                }
                return text;
            }

            // Only from here and not from the full text, which describes the same cue and would
            // report every line twice.
            SubtitleSegmentPauser.onCue(timeMs, text);

            // Only the visible text is coloured. The full text decides how many lines are drawn
            // and is never drawn itself, and colouring it would count every word a second time.
            CharSequence coloured = keepCaptionLane(text, colourWords(text));
            // Held so that a word marked while the video plays reaches the cues already built
            // and waiting, not only the one on screen.
            WordColors.remember(coloured);

            SubtitleTimeline.onCue(timeMs, coloured);
            return coloured;
        } catch (Exception ex) {
            Logger.printException(() -> "onCueText failure", ex);
            return text;
        }
    }

    /**
     * @return Whether a caption text is in the language of the video rather than the translation
     * line of bilingual captions.
     */
    static boolean isStudyLane(@Nullable CharSequence text) {
        final int lane = StableCaptionBlocks.captionLane(text);
        if (lane == StableCaptionBlocks.LANE_PRIMARY) {
            return true;
        }
        // Cues that are not one of the copies are only drawn while bilingual captions are off.
        return lane == StableCaptionBlocks.LANE_NONE && !CaptionTracks.isBilingual();
    }

    /**
     * Colouring makes a new copy of the text, which would drop the mark saying which language of
     * bilingual captions it is drawn as. The caption window still needs it to place the line.
     */
    private static CharSequence keepCaptionLane(CharSequence original, CharSequence coloured) {
        if (coloured == original) {
            return original;
        }
        return StableCaptionBlocks.carryFrame(coloured, StableCaptionBlocks.frameOf(original));
    }

    /**
     * @return The line with each word coloured by what is known of it, when it is in a language
     * the viewer is studying. Colouring the language they already speak would say nothing.
     */
    private static CharSequence colourWords(CharSequence text) {
        if (!Settings.LANGUAGE_LEARNING_WORD_BANK.get()) {
            return text;
        }

        String language = CaptionLanguagePatch.showingCaptionLanguage();
        if (language == null || !isStudied(language)) {
            return text;
        }

        return WordColors.colour(text, language);
    }

    /**
     * @return The language a tapped word is translated into.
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
     * @return The languages the viewer studies, empty meaning every language that is not one of
     * the {@link #knownLanguages}.
     */
    public static Set<String> studyLanguages() {
        return parseLanguages(Settings.LANGUAGE_LEARNING_STUDY_LANGUAGES.get(), true);
    }

    /**
     * @return The languages picked as known in the caption settings, whose automatic captions
     * are hidden. One picked for a single region or script is left out, as the rest of the
     * language is not known.
     */
    public static Set<String> knownLanguages() {
        return parseLanguages(Settings.CAPTION_KNOWN_AUDIO_LANGUAGES.get(), false);
    }

    static Set<String> parseLanguages(String configured, boolean includeRegional) {
        if (configured.isEmpty()) {
            return Set.of();
        }

        Set<String> languages = new LinkedHashSet<>();
        for (String code : configured.split(",")) {
            String base = baseLanguage(code);
            final boolean regional = !base.equals(CaptionLanguage.normalizeLanguageCode(code));
            if (!base.isEmpty() && (includeRegional || !regional)) {
                languages.add(base);
            }
        }
        return languages;
    }

    /**
     * @return Whether a video spoken in {@code spokenLanguage} is in a language the viewer studies.
     */
    static boolean isStudied(@Nullable String spokenLanguage) {
        Set<String> languages = studyLanguages();
        if (languages.isEmpty()) {
            return spokenLanguage == null || !knownLanguages().contains(baseLanguage(spokenLanguage));
        }

        // Nothing to check the list against, and a viewer who named the languages they study has
        // said they do not want the rest, so an unidentified one is left alone.
        return spokenLanguage != null && languages.contains(baseLanguage(spokenLanguage));
    }

    /**
     * Drops the region from a language code, so that a caption track tagged {@code pt} and a
     * setting holding {@code pt-BR} are recognised as the same language. Older codes YouTube
     * still uses are replaced, such as {@code iw} for {@code he}.
     */
    public static String baseLanguage(String code) {
        String normalized = CaptionLanguage.normalizeLanguageCode(code);
        final int separator = normalized.indexOf('-');
        return separator < 0 ? normalized : normalized.substring(0, separator);
    }
}
