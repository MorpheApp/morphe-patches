/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7113
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.shared

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.methodCall
import app.morphe.patcher.util.matchAllMethodIndicesForEach
import app.morphe.patcher.util.registersUsed
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction

/**
 * Hooks all calls of a [android.media.MediaCodec] method.
 *
 * @param call The name, parameters and return type of the method.
 * @param extensionMethod Static method that takes the same registers as the call, the codec first.
 */
internal fun hookMediaCodecCalls(call: String, extensionMethod: String, afterCall: Boolean = false) {
    methodCall(smali = "Landroid/media/MediaCodec;->$call").matchAllMethodIndicesForEach { index ->
        val instruction = getInstruction(index)
        val registers = instruction.registersUsed
        val invoke = if (instruction is RegisterRangeInstruction) {
            "invoke-static/range { v${registers.first()} .. v${registers.last()} }"
        } else {
            "invoke-static { ${registers.joinToString { "v$it" }} }"
        }
        addInstruction(if (afterCall) index + 1 else index, "$invoke, $extensionMethod")
    }
}
