/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5804
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.collapsedheaders

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/CollapsedHeadersPatch;"

private fun moveResultRegister(method: MutableMethod, index: Int): Int {
    val instruction = method.getInstruction(index)
    val register = (instruction as? OneRegisterInstruction)?.registerA
    if (instruction.opcode != Opcode.MOVE_RESULT || register == null || register > 15) {
        throw PatchException("Expected MOVE_RESULT to v0-v15 at index $index in ${method.name}, found ${instruction.opcode}")
    }
    return register
}

@Suppress("unused")
val collapsedHeadersPatch = patch(
    name = "Collapsed page headers",
    description = "Adds an option to open communities, custom feeds and profiles with the header collapsed into the top bar."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch)

    execute {
        TopBarStateConstructorFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p1 }, $EXTENSION_CLASS->initialHeaderExpanded(Z)Z
                move-result p1
            """
        )

        // Reddit collapses the header for subscribers who are not moderators.
        val subredditMethod = SubredditHeaderCollapseFingerprint.method
        val matches = SubredditHeaderCollapseFingerprint.instructionMatches
        val subReg = moveResultRegister(subredditMethod, matches[1].index + 1)
        val modMoveIndex = matches[3].index + 1
        val modReg = moveResultRegister(subredditMethod, modMoveIndex)

        subredditMethod.addInstructions(
            modMoveIndex + 1,
            """
                invoke-static { v$subReg, v$modReg }, $EXTENSION_CLASS->collapseSubredditHeader(ZZ)Z
                move-result v$subReg
                const/4 v$modReg, 0x0
            """
        )

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
