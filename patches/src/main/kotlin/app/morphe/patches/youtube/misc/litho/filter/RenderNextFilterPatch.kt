/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.litho.filter

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.proto.RenderNextEnablementCheckFingerprint
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/shared/patches/components/RenderNextFilterPatch;"

/**
 * Draws the elements that a Litho filter hides with Litho instead of RenderNext.
 *
 * RenderNext keeps the components of an element in its native code, so the Litho filters don't see them.
 * The app checks the bytes of each element of a list, such as the feed, to choose between RenderNext and Litho.
 * The extension runs the filters on the whole element, and gives the check no bytes if a filter hides it,
 * so the element is drawn with Litho and the filter hides it as any other element.
 */
internal val renderNextFilterPatch = patch(
    description = "Draws the elements that a Litho filter hides with Litho instead of RenderNext."
) {
    dependsOn(sharedExtensionPatch)

    execute {
        val enablementCheck = RenderNextEnablementCheckFingerprint.method

        // 20.26 checks the bytes of the element.
        if (enablementCheck.parameterTypes.firstOrNull() == "[B") {
            enablementCheck.addInstructions(
                0,
                """
                    invoke-static { p0 }, $EXTENSION_CLASS->getRenderNextElement([B)[B
                    move-result-object p0
                """
            )
            return@execute
        }

        // Later versions check an input stream that the callers make from the bytes.
        renderNextEnablementCheckCallFingerprint(
            enablementCheck.definingClass,
            enablementCheck.name
        ).matchAll().forEach { match ->
            match.method.apply {
                val index = match.instructionMatches.first().index
                val instruction = getInstruction<FiveRegisterInstruction>(index)
                val bytesRegister = instruction.registerC
                val lengthRegister = instruction.registerE

                // The length is read before the call, so it's read again from the bytes of the extension.
                addInstructions(
                    index,
                    """
                        invoke-static { v$bytesRegister }, $EXTENSION_CLASS->getRenderNextElement([B)[B
                        move-result-object v$bytesRegister
                        array-length v$lengthRegister, v$bytesRegister
                    """
                )
            }
        }
    }
}
