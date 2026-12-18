/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4149
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.validate
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.getFreeRegisterProvider
import app.morphe.patcher.util.p0Register
import app.morphe.patcher.util.registersUsed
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

            // Neither mode is scratch space. Preserve both for the rest of the native measure.
            val widthMode = branch.registerA
            val mode = it.method.getFreeRegisterProvider(branchIndex, 1,
                listOf(widthMode, heightModeRegister, branch.registerB)).getFreeRegister4Bit()
            it.method.replaceInstruction(
                branchIndex,
                BuilderInstruction22t(
                    branch.opcode,
                    mode,
                    branch.registerB,
                    branch.target
                )
            )
            it.method.addInstructionsAtControlFlowLabel(branchIndex, """
                sget-boolean v$mode, $CAPTIONS_ACTIVE
                if-eqz v$mode, :stock
                move v$mode, v$heightModeRegister
                goto :compare
                :stock
                move v$mode, v$widthMode
                :compare
                nop
            """)
        }
    }
}
