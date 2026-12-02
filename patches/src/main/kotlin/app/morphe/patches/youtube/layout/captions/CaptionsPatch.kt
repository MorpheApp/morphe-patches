package app.morphe.patches.youtube.layout.captions

import app.morphe.patches.shared.misc.settings.preference.screenInfoPreferenceCategory
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patches.shared.misc.textcomponent.lithoSpannableStringPatch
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
        sharedExtensionPatch,
        lithoSpannableStringPatch,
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
        nativeCaptionFormattingPatch,
        captionsInPipPatch,
        captionsAfterSeekPatch,
        copyTranscriptPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        hookCaptionAppearanceMenu()
        resourceXml("AndroidManifest.xml").use { manifest ->
            val application = manifest.elements("application").first()
            application.appendChild("activity") {
                setAttribute("android:name",
                    "app.morphe.extension.youtube.settings.preference.captions.CaptionAppearanceActivity")
                setAttribute("android:exported", "false")
            }
        }
        val remaining = settingsMenuCaptionGroup.associateByTo(mutableMapOf()) { it.key }
        fun take(vararg keys: String) = keys.mapNotNull { remaining.remove(it) }.toSet()

        val languages = take(
            "morphe_caption_language_order",
            "morphe_secondary_caption_language",
            "morphe_caption_translation_menu",
        )
        val presentation = take(
            "morphe_caption_appearance_editor",
            "morphe_stable_caption_blocks",
            "morphe_auto_captions_style",
            "morphe_caption_reset_cc",
            "morphe_caption_known_audio_languages",
            "morphe_captions_in_pip",
        )
        val copyTranscript = take(
            "morphe_copy_transcript",
            "morphe_copy_transcript_timestamps",
            "morphe_copy_transcript_shorts_flyout",
        )

        // Optional contributions describe themselves only when their UI is installed.
        val hasTranscriptExport = resourceXml("AndroidManifest.xml").use { manifest ->
            manifest.elements("application").first().elements("activity").any {
                it.attribute("android:name") ==
                        "app.morphe.extension.youtube.patches.captions.TranscriptExportActivity"
            }
        }
        val infoSections = linkedSetOf(
            "visibility", "languages", "bilingual", "stable", "appearance", "publisher",
        )
        if (hasTranscriptExport) infoSections += "export"
        infoSections += listOf("playback", "limitations", "credit")

        PreferenceScreen.PLAYER.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_captions_screen",
                sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                preferences = setOf(
                    screenInfoPreferenceCategory(
                        key = "morphe_captions_about",
                        preferences = infoSections.mapTo(linkedSetOf()) { section ->
                            NonInteractivePreference(
                                "morphe_captions_about_$section",
                                titleKey = if (section == "community_ass") null
                                else "morphe_captions_about_${section}_title",
                            )
                        },
                    ),
                    category("morphe_caption_visibility_group", visibility),
                    category("morphe_captions_languages", languages, "morphe_caption_languages_group_title"),
                    category("morphe_captions_presentation", presentation, "morphe_caption_appearance_group_title"),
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
