/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4149
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.validate
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.p0Register
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.smali.ExternalLabel
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction22t
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

/**
 * The subtitle window keeps the height of its measure spec if the width mode is EXACTLY,
 * instead of the height mode. Use the height mode for the height.
 */
internal val captionWindowMeasurePatch = patch(
    description = "Fixes the caption window height using the width measure mode.",
) {
    execute {
        CaptionWindowMeasureFingerprint.let {
            val heightModeRegister = it.instructionMatches[4]
                .getInstruction<OneRegisterInstruction>().registerA
            val branchIndex = it.instructionMatches.last().index
            val branch = it.method.getInstruction<BuilderInstruction22t>(branchIndex)

            if (validate) {
                val matches = it.instructionMatches
                val p0 = it.method.p0Register
                check(matches[0].instruction.registersUsed.single() == p0 + 1
                        && matches[3].instruction.registersUsed.single() == p0 + 2
                        && matches[1].instruction.registersUsed.single() == branch.registerA
                        && matches[2].instruction.registersUsed.single() == branch.registerB
                        && heightModeRegister != branch.registerA) { "Unexpected caption measure operands" }
            }

            // Branch on the height mode, or use the original branch on the width mode if Morphe captions are off.
            it.method.addInstructionsAtControlFlowLabel(
                branchIndex,
                """
                    sget-boolean t0, $CAPTIONS_ACTIVE
                    if-eqz t0, :captions_disabled
                    ${branch.opcode.name} v$heightModeRegister, v${branch.registerB}, :branch_target
                    goto :after_branch
                    :captions_disabled
                    nop
                """,
                ExternalLabel("branch_target", branch.target.location.index),
                ExternalLabel("after_branch", branchIndex + 1),
            )
        }
    }
}
