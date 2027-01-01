/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7384
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.search

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_24_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/CustomizeSearchBarPatch;"

/**
 * Bit of the font size in the default parameters mask of TextStyle.copy().
 */
internal const val FONT_SIZE_DEFAULT_BIT = 2

@Suppress("unused")
val customizeSearchBarPatch = patch(
    name = "Customize search bar",
    description = "Adds options to change the text, height and outline of the home search bar."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        /**
         * Scales the size in the float register of a matched instruction.
         */
        fun Fingerprint.scaleSize(matchIndex: Int) {
            val match = instructionMatches[matchIndex]
            val register = match.getInstruction<OneRegisterInstruction>().registerA
            method.addInstructions(
                match.index + 1,
                """
                    invoke-static { v$register }, $EXTENSION_CLASS->scaleSize(F)F
                    move-result v$register
                """
            )
        }

        /**
         * Replaces the outline color in the wide register of a matched instruction.
         */
        fun Fingerprint.replaceOutlineColor(matchIndex: Int) {
            val match = instructionMatches[matchIndex]
            val register = match.getInstruction<OneRegisterInstruction>().registerA
            method.addInstructions(
                match.index + 1,
                """
                    invoke-static { v$register, v${register + 1} }, $EXTENSION_CLASS->getOutlineColor(J)J
                    move-result-wide v$register
                """
            )
        }

        HomeSearchBarHintFingerprint.let {
            val copyMatch = it.instructionMatches[1]
            val fontSizeMatches = HintFontSizeFingerprint.match(copyMatch.getMethodCalled()).instructionMatches
            val spanStyle = fontSizeMatches[2].fieldReference
            val fontSize = fontSizeMatches[3].fieldReference

            // TextStyle.copy(style, color, fontSize, ..., defaults). The color and font size are wide.
            val registers = copyMatch.instruction.registersUsed
            val styleRegister = registers[0]
            val sizeRegister = registers[3]
            val defaultsRegister = registers.last()

            // Clearing the default bit makes the copy use the font size argument instead of the size of the style.
            it.method.addInstructions(
                copyMatch.index,
                """
                    invoke-static { }, $EXTENSION_CLASS->resizeHint()Z
                    move-result t0
                    if-eqz t0, :original_size
                    iget-object t0, v$styleRegister, $spanStyle
                    iget-wide v$sizeRegister, t0, $fontSize
                    invoke-static { v$sizeRegister, v${sizeRegister + 1} }, $EXTENSION_CLASS->scaleFontSize(J)J
                    move-result-wide v$sizeRegister
                    and-int/lit8 v$defaultsRegister, v$defaultsRegister, ${FONT_SIZE_DEFAULT_BIT.inv()}
                    :original_size
                    nop
                """
            )
        }

        // Last match first, so the indices of the matches before it stay valid.
        if (is_2026_24_0_or_greater) {
            HomeSearchBarFingerprint.let {
                it.scaleSize(9) // Logo.
                it.scaleSize(8) // Padding.
                it.scaleSize(7) // Height.
                it.replaceOutlineColor(6)

                val solidMatch = it.instructionMatches[2]
                val solidRegister = solidMatch.getInstruction<OneRegisterInstruction>().registerA
                it.method.addInstructions(
                    solidMatch.index,
                    """
                        invoke-static { v$solidRegister }, $EXTENSION_CLASS->useSolidOutline(Z)Z
                        move-result v$solidRegister
                    """
                )

                it.scaleSize(0) // Corner radius.
            }
        } else {
            HomeSearchBarLegacyFingerprint.let {
                it.scaleSize(9) // Logo.
                it.scaleSize(8) // Padding.
                it.scaleSize(6) // Height.
                it.scaleSize(4) // Height that is halved for the corner radius.

                val glowMatch = it.instructionMatches[3]
                val glowRegister = glowMatch.getInstruction<OneRegisterInstruction>().registerA
                it.method.addInstructions(
                    glowMatch.index + 1,
                    """
                        invoke-static { v$glowRegister }, $EXTENSION_CLASS->getGlowAlpha(F)F
                        move-result v$glowRegister
                    """
                )

                it.replaceOutlineColor(2)
                it.replaceOutlineColor(1)
            }
        }

        // Last change, so no instruction index matched above shifts.
        HomeSearchBarHintFingerprint.method.apply {
            val types = parameterTypes.map { it.toString() }
            val hintIndex = types.indices.single { types[it] == "Ljava/lang/String;" }
            val hintRegister = types.take(hintIndex).sumOf { if (it == "J" || it == "D") 2 else 1 }

            addInstructions(
                0,
                """
                    invoke-static/range { p$hintRegister .. p$hintRegister }, $EXTENSION_CLASS->getHint(Ljava/lang/String;)Ljava/lang/String;
                    move-result-object p$hintRegister
                """
            )
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
