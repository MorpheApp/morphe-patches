/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5841
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.exithint

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_49_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/HideExitHintPatch;"

@Suppress("unused")
val hideExitHintPatch = patch(
    name = "Hide exit hint",
    description = "Adds an option to hide the \"swipe again to exit\" hint when pressing back on the home feed."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        HomeExitHintFingerprint.skipExitHint()

        if (is_2026_49_0_or_greater) {
            BottomNavExitHintFingerprint.skipExitHint()
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}

/**
 * Jumps over the code that shows the hint toast, if the setting is on.
 */
private fun Fingerprint.skipExitHint() {
    // Hint text resource load and the toast field store.
    val loadTextIndex = instructionMatches[0].index
    val storeToastIndex = instructionMatches[3].index

    method.addInstructions(
        loadTextIndex,
        """
            invoke-static { }, $EXTENSION_CLASS->hideExitHint()Z
            move-result t0
            if-nez t0, :hide_exit_hint
        """,
        ExternalLabel("hide_exit_hint", method.getInstruction(storeToastIndex + 1))
    )
}
