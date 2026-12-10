/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6235
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.bottombar

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.patch
import app.morphe.patches.reddit.layout.navigation.BottomNavButtonLabelFingerprint
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_45_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/NavigationLabelSizePatch;"

@Suppress("unused")
val navigationLabelSizePatch = patch(
    name = "Navigation label size",
    description = "Adds an option to change the text size of the navigation bar button names. " +
        "This patch works with Reddit 2026.45.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        if (!is_2026_45_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning(
                "'Navigation label size' requires Reddit 2026.45.0+"
            )
        }

        val navClass = BottomNavButtonColorFingerprint.matchAll().first().method.definingClass
        val styleFingerprint = NavLabelStyleFingerprint(navClass)

        styleFingerprint.let {
            val invokeMatch = it.instructionMatches[1]
            val invoke = invokeMatch.instruction as RegisterRangeInstruction
            // style (1) + color (2) precede fontSize in TextStyle.copy.
            val fontSizeRegister = invoke.startRegister + 3
            val maskRegister = invoke.startRegister + invoke.registerCount - 1

            it.method.addInstructions(
                invokeMatch.index,
                """
                    invoke-static/range { v$fontSizeRegister .. v${fontSizeRegister + 1} }, $EXTENSION_CLASS->getLabelFontSize(J)J
                    move-result-wide v$fontSizeRegister
                    invoke-static/range { v$maskRegister .. v$maskRegister }, $EXTENSION_CLASS->getLabelStyleMask(I)I
                    move-result v$maskRegister
                """
            )
        }

        NavLabelFitCheckFingerprint(styleFingerprint.method).let {
            val moveResultIndex = it.instructionMatches.last().index
            val register = it.method.getInstruction<OneRegisterInstruction>(moveResultIndex).registerA

            it.method.addInstructions(
                moveResultIndex + 1,
                """
                    invoke-static/range { v$register .. v$register }, $EXTENSION_CLASS->getLabelOverflowed(Z)Z
                    move-result v$register
                """
            )
        }

        // From layout.navigation; matched method is shared with Hide and High-contrast navigation buttons.
        BottomNavButtonLabelFingerprint.method.apply {
            findInstructionIndicesReversedOrThrow(
                methodCall(
                    opcode = Opcode.INVOKE_STATIC_RANGE,
                    returnType = "V",
                    parameters = listOf(
                        "Ljava/lang/String;",
                        "L",
                        "J",
                        "J",
                        "L",
                        "L",
                        "L",
                        "J",
                        "L",
                        "I",
                        "J",
                        "I",
                        "Z",
                        "I",
                        "I",
                        "Lkotlin/jvm/functions/Function1;",
                        "L",
                        "L",
                        "I",
                        "I",
                        "I"
                    )
                )
            ).forEach { index ->
                val invoke = getInstruction<RegisterRangeInstruction>(index)
                // Wide J parameters at indices 2, 3, 7, 10 shift overflow (11) to +15 and maxLines (13) to +17.
                val overflowRegister = invoke.startRegister + 15
                val maxLinesRegister = invoke.startRegister + 17
                val maskRegister = invoke.startRegister + invoke.registerCount - 1

                addInstructions(
                    index,
                    """
                        invoke-static/range { v$overflowRegister .. v$overflowRegister }, $EXTENSION_CLASS->getLabelOverflow(I)I
                        move-result v$overflowRegister
                        invoke-static/range { v$maxLinesRegister .. v$maxLinesRegister }, $EXTENSION_CLASS->getLabelMaxLines(I)I
                        move-result v$maxLinesRegister
                        invoke-static/range { v$maskRegister .. v$maskRegister }, $EXTENSION_CLASS->getLabelTextMask(I)I
                        move-result v$maskRegister
                    """
                )
            }
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
