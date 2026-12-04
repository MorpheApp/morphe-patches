/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5841
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.exithint

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_45_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_49_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/HideExitHintPatch;"

@Suppress("unused")
val hideExitHintPatch = patch(
    name = "Hide exit hint",
    description = "Adds an option to hide the \"swipe again to exit\" hint when pressing back on the home feed. " +
        "This patch works with Reddit 2026.45.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        if (!is_2026_45_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning(
                "'Hide exit hint' does not work with Reddit 2026.44.0 and earlier"
            )
        }

        HomeExitHintFingerprint.hookExitHint()

        if (is_2026_49_0_or_greater) {
            BottomNavExitHintFingerprint.hookExitHint()
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}

private fun Fingerprint.hookExitHint() {
    method.apply {
        val constIndex = instructionMatches[0].index
        // Reuse the const's own register, which is dead until the resource load runs.
        val reg = getInstruction<OneRegisterInstruction>(constIndex).registerA
        val skipTarget = getInstruction(instructionMatches[3].index + 1)

        addInstructionsAtControlFlowLabel(
            constIndex,
            """
                invoke-static { }, $EXTENSION_CLASS->hideExitHint()Z
                move-result v$reg
                if-nez v$reg, :hide_exit_hint
            """,
            ExternalLabel("hide_exit_hint", skipTarget)
        )
    }
}
