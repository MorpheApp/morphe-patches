/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.misc.assistant

import app.morphe.patcher.patch.patch
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.patches.shared.misc.assistant.settingsAssistantDownloadableModelsOption
import app.morphe.patches.shared.misc.assistant.settingsAssistantManifestPatch
import app.morphe.util.setExtensionIsPatchIncluded

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/SettingsAssistantPatch;"

@Suppress("unused")
val settingsAssistantPatch = patch(
    name = "Settings assistant",
    description = "Adds \"Describe what you want to do\" to the top of Morphe settings: type what you want and on-device Gemini Nano, a downloadable AI model or search finds the settings.",
    default = true
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    val downloadableModelsOption = settingsAssistantDownloadableModelsOption()
    downloadableModelsOption()

    dependsOn(
        settingsPatch,
        settingsAssistantManifestPatch(downloadableModelsOption)
    )

    extendWith("extensions/assistant.mpe")

    execute {
        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
