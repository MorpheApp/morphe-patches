/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5605
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.font

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/FinerTextSizePatch;"

@Suppress("unused")
val finerTextSizePatch = patch(
    name = "Finer text size",
    description = "Adds an option to give the Increase text size slider finer steps, from 85% to 200%.",
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch)

    execute {
        TextSizeStepsFingerprint.let {
            // Replace the list before it is stored, so the slider range and step count
            // computed from it below match the new list.
            val index = it.instructionMatches.last().index
            val register = it.method.getInstruction<OneRegisterInstruction>(index).registerA

            it.method.addInstructions(
                index,
                """
                    invoke-static/range { v$register .. v$register }, $EXTENSION_CLASS->getTextSizeSteps(Ljava/util/List;)Ljava/util/List;
                    move-result-object v$register
                """
            )
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
