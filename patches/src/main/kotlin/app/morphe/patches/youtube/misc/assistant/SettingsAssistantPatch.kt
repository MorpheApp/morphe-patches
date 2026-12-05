/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.assistant

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.assistant.SETTINGS_ASSISTANT_EXTENSION_CLASS
import app.morphe.patches.shared.misc.assistant.settingsAssistantManifestPatch
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.noTitleUnsortedPreferenceCategory
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.shared.YouTubeActivityOnCreateFingerprint
import app.morphe.util.setExtensionIsPatchIncluded

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/settings/assistant/YouTubeSettingsAssistantHost;"

@Suppress("unused")
val settingsAssistantPatch = patch(
    name = "Settings assistant",
    description = "Adds AI search to the settings search: describe what you want to do, " +
            "and on-device Gemini Nano or a downloaded AI model finds the settings.",
    default = true
) {
    compatibleWith(COMPATIBILITY_YOUTUBE)

    dependsOn(
        settingsPatch,
        settingsAssistantManifestPatch()
    )

    extendWith("extensions/assistant.mpe")

    execute {
        setExtensionIsPatchIncluded(SETTINGS_ASSISTANT_EXTENSION_CLASS)

        PreferenceScreen.MORPHE_SETTINGS.addPreferences(
            noTitleUnsortedPreferenceCategory(
                SwitchPreference(
                    key = "morphe_settings_ai_search",
                    summary = true,
                    tag = "app.morphe.extension.assistant.AiSearchSwitchPreference"
                ),
                NonInteractivePreference(
                    key = "morphe_settings_ai_search_remove",
                    titleKey = "morphe_settings_assistant_model_remove",
                    summaryKey = null,
                    tag = "app.morphe.extension.assistant.RemoveAiSearchPreference",
                    selectable = true,
                    dependency = "morphe_settings_ai_search"
                )
            )
        )

        YouTubeActivityOnCreateFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->" +
                    "onMainActivityCreated(Landroid/app/Activity;)V"
        )
    }
}
