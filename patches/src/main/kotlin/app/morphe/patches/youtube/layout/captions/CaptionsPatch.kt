package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patches.shared.misc.textcomponent.lithoSpannableStringPatch
import app.morphe.patches.shared.misc.settings.preference.BasePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.playservice.is_21_15_or_greater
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
            "Stable blocks and bilingual captions work with YouTube 21.15 and newer, on Android 10 and newer. " +
            "Community captions from NekoCap work with YouTube 21.15 and newer.",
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
        resourceXml("AndroidManifest.xml").use { manifest ->
            val application = manifest.elements("application").first()
            application.appendChild("activity") {
                setAttribute("android:name",
                    "app.morphe.extension.youtube.settings.preference.captions.CaptionAppearanceActivity")
                setAttribute("android:exported", "false")
            }
            if (is_21_15_or_greater) {
                application.appendChild("activity") {
                    setAttribute("android:name", "app.morphe.extension.youtube.patches.captions.NekoCapActivity")
                    setAttribute("android:theme", "@style/Morphe.NekoCap.Panel")
                    setAttribute("android:exported", "false")
                }
            }
        }
        if (is_21_15_or_greater) {
            copyNekoCapAssResources()
            hookCommunityCaptionMenu()
            resourceXml("res/values/styles.xml").use { styles ->
                styles.root.appendChild("style") {
                    setAttribute("name", "Morphe.NekoCap.Panel")
                    setAttribute("parent", "@android:style/Theme.Material.NoActionBar")
                    mapOf(
                        "android:windowIsTranslucent" to "true",
                        "android:windowBackground" to "@android:color/transparent",
                        "android:windowAnimationStyle" to "@null",
                        "android:backgroundDimEnabled" to "false",
                    ).forEach { (attribute, value) ->
                        appendChild("item") {
                            setAttribute("name", attribute)
                            text = value
                        }
                    }
                }
            }
            settingsMenuCaptionGroup.add(SwitchPreference("morphe_community_captions", summary = true))
        }

        val remaining = settingsMenuCaptionGroup.associateByTo(mutableMapOf()) { it.key }
        fun take(vararg keys: String) = keys.mapNotNull { remaining.remove(it) }.toSet()

        val languages = take(
            "morphe_caption_language_order",
            "morphe_secondary_caption_language",
            "morphe_caption_translation_menu",
            "morphe_community_captions",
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
