/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.extensions.InstructionExtensions.removeInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceFile
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.shared.misc.settings.preference.BasePreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.screenInfoPreferenceCategory
import app.morphe.patches.shared.misc.textcomponent.lithoSpannableStringPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_21_15_or_greater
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
        }
        resourceXml("AndroidManifest.xml").use { manifest ->
            val application = manifest.elements("application").first()
            if (is_21_15_or_greater) {
                application.appendChild("activity") {
                    setAttribute("android:name", "app.morphe.extension.youtube.patches.captions.NekoCapActivity")
                    setAttribute("android:theme", "@style/Morphe.NekoCap.Panel")
                    setAttribute("android:exported", "false")
                }
            }
            application.appendChild("activity") {
                setAttribute("android:name",
                    "app.morphe.extension.youtube.settings.preference.captions.CaptionAppearanceActivity")
                setAttribute("android:exported", "false")
            }
        }
        val remaining = settingsMenuCaptionGroup.associateByTo(mutableMapOf()) { it.key }
        fun take(vararg keys: String) = keys.mapNotNull { remaining.remove(it) }.toSet()

        fun custom(key: String, className: String, summary: Boolean = false) =
            NonInteractivePreference(
                key = key,
                tag = "app.morphe.extension.youtube.settings.preference.captions.$className",
                selectable = true,
                summaryKey = if (summary) "${key}_summary" else null,
            )

        fun category(key: String, entries: Set<BasePreference>, titleKey: String = "${key}_title") = PreferenceCategory(
            key = key,
            titleKey = titleKey,
            sorting = PreferenceScreenPreference.Sorting.UNSORTED,
            preferences = entries,
        )

        val visibility = take("morphe_auto_captions_style", "morphe_caption_known_audio_languages") +
                custom("morphe_caption_reset_cc", "CaptionVisibilityResetPreference", summary = true)
        val languages = setOf(custom("morphe_caption_language_order", "CaptionLanguageOrderPreference")) +
                take("morphe_secondary_caption_language") +
                custom("morphe_caption_translation_menu", "CaptionLanguageOrderPreference", summary = true) +
                if (is_21_15_or_greater) setOf(SwitchPreference("morphe_community_captions", summary = true))
                else emptySet()
        val presentation = take(
            "morphe_caption_appearance_editor",
            "morphe_stable_caption_blocks",
            "morphe_captions_in_pip",
        )
        val copyTranscript = take(
            "morphe_copy_transcript",
            "morphe_copy_transcript_timestamps",
            "morphe_copy_transcript_chapters",
            "morphe_copy_transcript_shorts_flyout",
        )

        val infoSections = linkedSetOf(
            "visibility", "languages", "bilingual", "stable", "appearance", "publisher",
        )
        if (is_21_15_or_greater) {
            infoSections += "community"
            if (resourceFile("assets/morphe/nekocap-ass/licenses/manifest.txt", copy = false).isFile) {
                infoSections += "community_ass"
            }
        }
        infoSections += "export"
        infoSections += listOf("playback", "limitations", "credit")

        PreferenceScreen.CAPTIONS.addPreferences(
            screenInfoPreferenceCategory(
                key = "morphe_captions_about",
                preferences = infoSections.mapTo(linkedSetOf()) { section ->
                    NonInteractivePreference(
                        "morphe_captions_about_$section",
                        titleKey = if (section == "community_ass") null else "morphe_captions_about_${section}_title",
                    )
                },
            ),
            category("morphe_caption_visibility_group", visibility),
            category("morphe_captions_languages", languages, "morphe_caption_languages_group_title"),
            category("morphe_captions_presentation", presentation, "morphe_caption_appearance_group_title"),
            PreferenceScreenPreference(
                key = "morphe_captions_advanced",
                sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                preferences = remaining.values.toSet() +
                        category("morphe_copy_transcript_category", copyTranscript, "morphe_copy_transcript_title"),
            ),
        )
    }
}

/**
 * Replace [count] instructions at [index] with [smaliInstructions], keeping the control flow label
 * of the first replaced instruction on the new code.
 *
 * Unlike separate edits before and after an instruction, the new code is added in one call,
 * so a temporary register keeps its value from before the replaced instructions to after them.
 * The new code must include the replaced instructions, if they should still run.
 */
internal fun MutableMethod.replaceInstructionsAtControlFlowLabel(
    index: Int,
    count: Int,
    smaliInstructions: String,
) {
    val first = getInstruction(index)
    addInstructionsAtControlFlowLabel(index, smaliInstructions)
    // The replaced instructions are now after the new code.
    removeInstructions(instructions.indexOfFirst { it === first }, count)
}
