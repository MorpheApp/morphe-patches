/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6300
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.toasts

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded

private const val EXTENSION_CLASS = "Lapp/morphe/extension/reddit/patches/HideInAppToastsPatch;"

@Suppress("unused")
val hideInAppToastsPatch = patch(
    name = "Hide in-app toasts",
    description = "Adds an option to hide Reddit's in-app toast messages."
) {
    compatibleWith(COMPATIBILITY_REDDIT)
    dependsOn(settingsPatch)

    execute {
        // Compose toasts: keep the display start times used by the auto dismiss,
        // then skip placing the toasts so they are not drawn and get no touches.
        ComposeToastPlacementFingerprint.let {
            val method = it.method
            val setStartTimesIndex = it.instructionMatches[2].index
            val returnUnitIndex = it.instructionMatches[4].index

            method.addInstructions(
                setStartTimesIndex + 1,
                """
                    invoke-static { }, $EXTENSION_CLASS->hideToasts()Z
                    move-result t0
                    if-nez t0, :skip_placement
                """,
                ExternalLabel("skip_placement", method.getInstruction(returnUnitIndex))
            )
        }

        // Window toasts.
        ToastWindowFingerprint.let {
            val setTitle = it.instructionMatches[1]
            val paramsRegister = setTitle.instruction.registersUsed.first()

            it.method.addInstruction(
                setTitle.index + 1,
                "invoke-static/range { v$paramsRegister .. v$paramsRegister }, " +
                        "$EXTENSION_CLASS->hideToastWindow($WINDOW_LAYOUT_PARAMS)V"
            )
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
