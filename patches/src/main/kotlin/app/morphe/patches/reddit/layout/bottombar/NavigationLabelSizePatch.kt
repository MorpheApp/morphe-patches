/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6235
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.bottombar

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.string
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.layout.glassnav.BottomNavBarHeightFingerprint
import app.morphe.patches.reddit.layout.glassnav.BottomNavRowHeightFingerprint
import app.morphe.patches.reddit.layout.navigation.BottomNavButtonLabelFingerprint
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_24_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.indexOfFirstInstructionOrThrow
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/NavigationLabelSizePatch;"

@Suppress("unused")
val navigationLabelSizePatch = patch(
    name = "Navigation label size",
    description = "Adds an option to change the text size of the navigation bar button names."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        // The bar has a fixed height, which cuts off larger labels.
        hookBottomNavRowHeight(EXTENSION_CLASS)

        NavigationLabelStyleFingerprint.let {
            val copyMatch = it.instructionMatches.last()
            val registers = copyMatch.instruction.registersUsed
            // The font size follows the style and the wide color.
            val fontSizeRegister = registers[3]
            val maskRegister = registers.last()

            it.method.addInstructions(
                copyMatch.index,
                """
                    invoke-static/range { v$fontSizeRegister .. v${fontSizeRegister + 1} }, $EXTENSION_CLASS->getLabelFontSize(J)J
                    move-result-wide v$fontSizeRegister
                    invoke-static/range { v$maskRegister .. v$maskRegister }, $EXTENSION_CLASS->getLabelStyleDefaults(I)I
                    move-result v$maskRegister
                """
            )
        }

        NavigationLabelFitCheckFingerprint.let {
            val moveResultIndex = it.instructionMatches.last().index
            val register = it.method.getInstruction<OneRegisterInstruction>(moveResultIndex).registerA

            it.method.addInstructions(
                moveResultIndex + 1,
                """
                    invoke-static/range { v$register .. v$register }, $EXTENSION_CLASS->hasLabelOverflow(Z)Z
                    move-result v$register
                """
            )
        }

        // Older app versions have a second label lambda class, used depending on a server flag.
        BottomNavButtonLabelFingerprint.matchAll().forEach { match ->
            match.method.apply {
                // The lambda class can also draw unrelated texts, which are all before the first label.
                val firstLabelIndex = indexOfFirstInstructionOrThrow(string("bottom_nav_button_label"))

                findInstructionIndicesReversedOrThrow(TEXT_COMPOSABLE_CALL)
                    .filter { index -> index > firstLabelIndex }
                    .forEach { index ->
                        val registers = getInstruction(index).registersUsed
                        val overflowRegister = registers[15]
                        val maxLinesRegister = registers[17]
                        val maskRegister = registers.last()

                        addInstructions(
                            index,
                            """
                                invoke-static/range { v$overflowRegister .. v$overflowRegister }, $EXTENSION_CLASS->getLabelOverflow(I)I
                                move-result v$overflowRegister
                                invoke-static/range { v$maxLinesRegister .. v$maxLinesRegister }, $EXTENSION_CLASS->getLabelMaxLines(I)I
                                move-result v$maxLinesRegister
                                invoke-static/range { v$maskRegister .. v$maskRegister }, $EXTENSION_CLASS->getLabelTextDefaults(I)I
                                move-result v$maskRegister
                            """
                        )
                    }
            }
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}

/**
 * Passes the 50dp height of the row of bottom navigation bar buttons
 * to `getBarRowHeight(F)F` of [extensionClass].
 */
internal fun hookBottomNavRowHeight(extensionClass: String) {
    val heightMatches = if (is_2026_24_0_or_greater) {
        listOf(BottomNavRowHeightFingerprint, BottomNavBarHeightFingerprint)
    } else {
        listOf(BottomNavRowHeightLegacyFingerprint)
    }

    // 'Customize navigation bar' and the other navigation size patches also change these methods,
    // so they are matched again before and after to get current instruction indices.
    heightMatches.forEach { fingerprint ->
        fingerprint.clearMatch()
        // The 50dp literal, or its conversion to float in older versions.
        val index = fingerprint.instructionMatches[1].index
        val register = fingerprint.method.getInstruction<OneRegisterInstruction>(index).registerA

        fingerprint.method.addInstructions(
            index + 1,
            """
                invoke-static/range { v$register .. v$register }, $extensionClass->getBarRowHeight(F)F
                move-result v$register
            """
        )
        fingerprint.clearMatch()
    }
}
