/*
 * Caption system enhancements contributed by itolkien.
 * https://github.com/itolkien
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.BasePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE

/**
 * Caption settings. Used to organize all caption related settings together.
 */
internal val settingsMenuCaptionGroup = mutableSetOf<BasePreference>()

val captionsPatch = patch(
    name = "Captions",
    description = "Adds options to disable captions from being automatically enabled, " +
            "select a preferred and a secondary caption language, add more auto-translate languages, " +
            "show captions in stable blocks and in picture-in-picture, and copy the transcript. " +
            "Stable blocks and bilingual captions work with YouTube 21.15 and newer, on Android 10 and newer.",
) {
    dependsOn(
        autoCaptionsPatch,
        preferredCaptionLanguagePatch,
        autoTranslateCaptionsPatch,
        captionCookiesPatch,
        transcriptPatch,
        translatedCaptionPensPatch,
        captionTrackCapturePatch,
        captionWindowMeasurePatch,
        stableCaptionBlocksPatch,
        captionViewportPatch,
        captionsInPipPatch,
        captionsAfterSeekPatch,
        copyTranscriptPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        val remaining = settingsMenuCaptionGroup.associateByTo(mutableMapOf()) { it.key }
        fun take(vararg keys: String) = keys.mapNotNull { remaining.remove(it) }.toSet()

        fun custom(key: String, className: String, summary: Boolean = false) =
            NonInteractivePreference(
                key = key,
                tag = "app.morphe.extension.youtube.settings.preference.captions.$className",
                selectable = true,
                summaryKey = if (summary) "${key}_summary" else null,
            )

        remaining["morphe_caption_language_order"] =
            custom("morphe_caption_language_order", "CaptionLanguageOrderPreference")
        remaining["morphe_caption_translation_menu"] =
            custom("morphe_caption_translation_menu", "CaptionLanguageOrderPreference", summary = true)
        remaining["morphe_caption_reset_cc"] =
            custom("morphe_caption_reset_cc", "CaptionVisibilityResetPreference", summary = true)

        val languages = take(
            "morphe_caption_language_order",
            "morphe_secondary_caption_language",
            "morphe_caption_translation_menu",
        )
        val presentation = take(
            "morphe_caption_scale",
            "morphe_stable_caption_blocks",
            "morphe_auto_captions_style",
            "morphe_caption_known_audio_languages",
            "morphe_caption_reset_cc",
            "morphe_captions_in_pip",
        )
        val copyTranscript = take(
            "morphe_copy_transcript",
            "morphe_copy_transcript_timestamps",
            "morphe_copy_transcript_shorts_flyout",
        )

        PreferenceScreen.PLAYER.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_captions_screen",
                sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                preferences = setOf(
                    PreferenceCategory(
                        key = "morphe_captions_languages",
                        sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                        preferences = languages
                    ),
                    PreferenceCategory(
                        key = "morphe_captions_presentation",
                        sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                        preferences = presentation
                    ),
                    PreferenceCategory(
                        key = "morphe_copy_transcript_category",
                        titleKey = "morphe_copy_transcript_title",
                        sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                        preferences = copyTranscript
                    ),
                    PreferenceScreenPreference(
                        key = "morphe_captions_advanced",
                        sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                        preferences = remaining.values.toSet()
                    ),
                )
            )
        )
    }
}
