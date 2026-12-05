/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.assistant

import app.morphe.patcher.patch.patch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.shared.misc.assistant.settingsAssistantDownloadableModelsOption
import app.morphe.patches.shared.misc.assistant.settingsAssistantManifestPatch
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference

@Suppress("unused")
val settingsAssistantPatch = patch(
    name = "Settings assistant",
    description = "Adds \"Describe what you want to do\" to the top of Morphe settings: type what you want and on-device Gemini Nano, a downloadable AI model or search finds the settings.",
    default = true
) {
    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    val downloadableModelsOption = settingsAssistantDownloadableModelsOption()
    downloadableModelsOption()

    dependsOn(
        settingsPatch,
        settingsAssistantManifestPatch(downloadableModelsOption)
    )

    extendWith("extensions/assistant.mpe")

    execute {
        PreferenceScreen.commit(
            NonInteractivePreference(
                key = "morphe_settings_assistant",
                titleKey = "morphe_settings_assistant_title",
                summaryKey = "morphe_settings_assistant_summary_search",
                tag = "app.morphe.extension.music.settings.assistant.MusicSettingsAssistantPreference",
                selectable = true
            )
        )
    }
}
