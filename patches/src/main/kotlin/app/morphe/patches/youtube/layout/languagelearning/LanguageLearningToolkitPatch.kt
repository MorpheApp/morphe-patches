/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.languagelearning

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patches.shared.misc.settings.preference.InputType
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.TextPreference
import app.morphe.patches.youtube.interaction.doubletap.DoubleTapInfoCtorFingerprint
import app.morphe.patches.youtube.layout.buttons.overlay.addPlayerOverlayPreferences
import app.morphe.patches.youtube.layout.buttons.overlay.playerOverlayButtonsSettingsPatch
import app.morphe.patches.youtube.layout.player.buttons.addPlayerBottomButton
import app.morphe.patches.youtube.layout.player.buttons.playerOverlayButtonsHookPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playercontrols.addLegacyBottomControl
import app.morphe.patches.youtube.misc.playercontrols.initializeLegacyBottomControl
import app.morphe.patches.youtube.misc.playercontrols.legacyPlayerControlsPatch
import app.morphe.patches.youtube.misc.playercontrols.playbackPauserPatch
import app.morphe.patches.youtube.misc.playercontrols.playerControlsHiderPatch
import app.morphe.patches.youtube.misc.playercontrols.playerControlsOverlayVisibilityPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/languagelearning/LanguageLearningToolkit;"

private const val EXTENSION_TIMELINE_CLASS =
    "Lapp/morphe/extension/youtube/patches/languagelearning/SubtitleTimeline;"

/**
 * The player is built against the backported time library.
 */
private const val DURATION = "Lj\$/time/Duration;"

private const val EXTENSION_DUAL_SUBTITLES_BUTTON =
    "Lapp/morphe/extension/youtube/videoplayer/DualSubtitlesButton;"

private const val EXTENSION_PAUSE_AFTER_SUBTITLE_BUTTON =
    "Lapp/morphe/extension/youtube/videoplayer/PauseAfterSubtitleButton;"

/**
 * The buttons the older set of player controls needs, which are views in a layout rather than
 * views made in code the way the current controls take them.
 */
private val languageLearningButtonsResourcePatch = resourcePatch {
    dependsOn(legacyPlayerControlsPatch)

    execute {
        addLegacyBottomControl("languagelearningbuttons")
    }
}

/**
 * A colour the viewer can pick, shown the way the swipe control colours are.
 */
private fun colourPreference(key: String) = TextPreference(
    key = key,
    summaryKey = null,
    tag = "app.morphe.extension.shared.settings.preference.ColorPickerPreference",
    inputType = InputType.TEXT_CAP_CHARACTERS
)

/**
 * Video subtitles are drawn by a dedicated `SubtitleWindowView` hierarchy rather than by the
 * Litho text pipeline, so the text cannot be reached through the usual span filters. Every cue is
 * built through a single constructor, and the view splits a cue on newlines into one line view
 * each, which is what makes dual subtitles a text substitution instead of a new overlay.
 */
@Suppress("unused")
val languageLearningToolkitPatch = bytecodePatch(
    name = "Language learning toolkit",
    description = "Adds an option to show video subtitles in the video language and a " +
            "translation at the same time.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        captionLanguagePatch,
        tapToDefinePatch,
        playerControlsOverlayVisibilityPatch,
        playerControlsHiderPatch,
        playbackPauserPatch,
        legacyPlayerControlsPatch,
        languageLearningButtonsResourcePatch,
        playerOverlayButtonsHookPatch,
        playerOverlayButtonsSettingsPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.LANGUAGE_LEARNING.addPreferences(
            SwitchPreference("morphe_language_learning_match_audio_language", summary = true),
            SwitchPreference("morphe_language_learning_dual_subtitles", summary = true),
            // The language list is the one the voice over translation patch already ships,
            // rather than a second copy for translators to maintain.
            ListPreference(
                key = "morphe_language_learning_target_language",
                entriesKey = "morphe_vot_caption_language_entries",
                entryValuesKey = "morphe_vot_caption_language_entry_values"
            ),
            NonInteractivePreference(
                key = "morphe_language_learning_study_languages",
                summaryKey = null,
                selectable = true,
                tag = "app.morphe.extension.youtube.settings.preference.LanguageLearningStudyLanguagesPreference"
            ),
            SwitchPreference("morphe_language_learning_tap_to_define", summary = true),
            ListPreference("morphe_language_learning_tap_to_define_style"),
            SwitchPreference("morphe_language_learning_tap_to_define_reads", summary = true),
            SwitchPreference("morphe_language_learning_tap_to_define_pauses", summary = true),
            SwitchPreference("morphe_language_learning_tap_to_define_resumes", summary = true),
            NonInteractivePreference(
                key = "morphe_language_learning_tap_to_define_elements",
                summaryKey = null,
                selectable = true,
                tag = "app.morphe.extension.youtube.settings.preference.WordCardElementsPreference"
            ),
            SwitchPreference("morphe_language_learning_pause_after_segment", summary = true),
            SwitchPreference("morphe_language_learning_seek_to_subtitle", summary = true),
            SwitchPreference("morphe_language_learning_hide_controls_on_pause", summary = true),
            SwitchPreference("morphe_language_learning_word_bank", summary = true),
            colourPreference("morphe_language_learning_color_new"),
            colourPreference("morphe_language_learning_color_seen"),
            colourPreference("morphe_language_learning_color_learning"),
            colourPreference("morphe_language_learning_color_known"),
            SwitchPreference("morphe_language_learning_lemmatize", summary = true),
            TextPreference("morphe_language_learning_seen_after", inputType = InputType.NUMBER),
            NonInteractivePreference(
                key = "morphe_language_learning_word_banks",
                summaryKey = null,
                tag = "app.morphe.extension.youtube.settings.preference.LanguageLearningWordBanksPreference"
            ),
            // The service and its credentials are the same settings the voice over translation
            // patch uses. They are repeated here so the toolkit is usable without first turning
            // that unrelated feature on to reach them.
            ListPreference("morphe_vot_translation_service"),
            TextPreference("morphe_vot_google_api_key"),
            TextPreference("morphe_vot_openrouter_api_key"),
            TextPreference(
                key = "morphe_vot_openrouter_model",
                summaryKey = null,
                tag = "app.morphe.extension.youtube.settings.preference.VoiceOverTranslationModelPreference"
            ),
            TextPreference("morphe_vot_mymemory_email"),
            TextPreference("morphe_vot_deepl_api_key"),
        )

        // p0 this, p1 id, p2:p3 time, p4 text, p5 fullText, p6 settings.
        //
        // Both have to be extended. `SubtitleWindowView` draws one line per line of the full text
        // and fills each from the visible text, so a line added only to the visible text is
        // measured and laid out but never drawn. The time is passed so a translation can be found
        // for a cue whose text came from a different caption track than the one that was read.
        SubtitleCueConstructorFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p2, p3, p5 }, $EXTENSION_CLASS->onCueFullText(JLjava/lang/CharSequence;)Ljava/lang/CharSequence;
                move-result-object p5
                invoke-static { p2, p3, p4 }, $EXTENSION_CLASS->onCueText(JLjava/lang/CharSequence;)Ljava/lang/CharSequence;
                move-result-object p4
            """
        )

        // Both are wanted for one video and not the next, so they belong beside the other things
        // the player lets you change while watching rather than only in a settings screen.
        addPlayerOverlayPreferences(
            SwitchPreference("morphe_language_learning_dual_subtitles_button", summary = true),
            SwitchPreference("morphe_language_learning_pause_after_segment_button", summary = true)
        )

        addPlayerBottomButton(EXTENSION_DUAL_SUBTITLES_BUTTON)
        addPlayerBottomButton(EXTENSION_PAUSE_AFTER_SUBTITLE_BUTTON)

        // Which set of controls the player shows is not the viewer's choice alone, so a button
        // added to only one of them is missing for anyone given the other.
        initializeLegacyBottomControl(EXTENSION_DUAL_SUBTITLES_BUTTON)
        initializeLegacyBottomControl(EXTENSION_PAUSE_AFTER_SUBTITLE_BUTTON)

        // p4 is how far the tap seeks, negative to go back, so its sign already says which way
        // the viewer asked to go.
        DoubleTapInfoCtorFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p4 }, $EXTENSION_TIMELINE_CLASS->doubleTapSeekDuration($DURATION)$DURATION
                move-result-object p4
            """
        )
    }
}
