/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.misc.assistant

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patches.reddit.misc.extension.hooks.RedditActivityOnCreateFingerprint
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.patches.shared.misc.assistant.SETTINGS_ASSISTANT_EXTENSION_CLASS
import app.morphe.patches.shared.misc.assistant.settingsAssistantManifestPatch
import app.morphe.util.setExtensionIsPatchIncluded

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/settings/assistant/RedditSettingsAssistantHost;"

@Suppress("unused")
val settingsAssistantPatch = patch(
    name = "Settings assistant",
    description = "Adds AI search to the settings search: describe what you want to do, " +
            "and on-device Gemini Nano or a downloaded AI model finds the settings.",
    default = true
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(
        settingsPatch,
        settingsAssistantManifestPatch()
    )

    extendWith("extensions/assistant.mpe")

    execute {
        setExtensionIsPatchIncluded(SETTINGS_ASSISTANT_EXTENSION_CLASS)

        RedditActivityOnCreateFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->" +
                    "onMainActivityCreated(Landroid/app/Activity;)V"
        )
    }
}
