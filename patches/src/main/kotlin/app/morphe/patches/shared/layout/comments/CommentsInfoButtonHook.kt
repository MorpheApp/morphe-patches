/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.shared.layout.comments

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

/**
 * Passes the information button of the comments to the extension, once the button is found.
 *
 * @param descriptor Static method that takes the view, such as "Lfoo;->hideCommentsInfoButton(Landroid/view/View;)V".
 */
internal fun hookCommentsInfoButton(descriptor: String) {
    InformationButtonFingerprint.let {
        it.method.apply {
            val checkCastIndex = it.instructionMatches[1].index
            val viewRegister = getInstruction<OneRegisterInstruction>(checkCastIndex).registerA

            addInstruction(checkCastIndex + 1, "invoke-static { v$viewRegister }, $descriptor")
        }
    }
}
