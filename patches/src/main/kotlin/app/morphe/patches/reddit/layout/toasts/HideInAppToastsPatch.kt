/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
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
import app.morphe.patches.reddit.misc.version.is_2026_40_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import java.util.logging.Logger

private const val EXTENSION_CLASS = "Lapp/morphe/extension/reddit/patches/HideInAppToastsPatch;"

@Suppress("unused")
val hideInAppToastsPatch = patch(
    name = "Hide in-app toasts",
    description = "Adds an option to hide Reddit's in-app toast messages. " +
            "This patch works with Reddit 2026.40.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)
    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        if (!is_2026_40_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning(
                "'Hide in-app toasts' requires Reddit 2026.40.0 or newer"
            )
        }

        // Keep the display timestamps used for dismissal, then skip placing the toast views.
        ComposeToastPlacementFingerprint.let { placement ->
            val updateTimestamps = placement.instructionMatches[2]
            val returnUnit = placement.instructionMatches[3]
            placement.method.addInstructions(
                updateTimestamps.index + 1,
                """
                    invoke-static { }, $EXTENSION_CLASS->hideToasts()Z
                    move-result t0
                    if-nez t0, :skip_placement
                """,
                ExternalLabel("skip_placement", placement.method.getInstruction(returnUnit.index))
            )
        }

        val setWindowTitle = ToastWindowFingerprint.instructionMatches[1]
        val windowParams = setWindowTitle.instruction.registersUsed.first()
        ToastWindowFingerprint.method.addInstruction(
            setWindowTitle.index + 1,
            "invoke-static/range { v$windowParams .. v$windowParams }, " +
                    "$EXTENSION_CLASS->updateToastWindow($TOAST_WINDOW_PARAMS)V"
        )

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
