/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6773
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.bottombar

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patches.reddit.layout.glassnav.BottomNavBarHeightFingerprint
import app.morphe.patches.reddit.layout.glassnav.BottomNavRowHeightFingerprint
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_24_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/NavigationIconSizePatch;"

@Suppress("unused")
val navigationIconSizePatch = patch(
    name = "Navigation icon size",
    description = "Adds an option to change the size of the navigation bar button icons."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        // The bar has a fixed height, so larger icons push the labels out of it.
        val heightMatches = if (is_2026_24_0_or_greater) {
            listOf(BottomNavRowHeightFingerprint, BottomNavBarHeightFingerprint)
        } else {
            listOf(BottomNavRowHeightLegacyFingerprint)
        }

        // 'Customize navigation bar' also changes these methods, so they are matched again
        // before and after to get current instruction indices.
        heightMatches.forEach { fingerprint ->
            fingerprint.clearMatch()
            // The 50dp literal, or its conversion to float in older versions.
            val index = fingerprint.instructionMatches[1].index
            val register = fingerprint.method.getInstruction<OneRegisterInstruction>(index).registerA

            fingerprint.method.addInstructions(
                index + 1,
                """
                    invoke-static/range { v$register .. v$register }, $EXTENSION_CLASS->getBarRowHeight(F)F
                    move-result v$register
                """
            )
            fingerprint.clearMatch()
        }

        BottomNavButtonIconSizeFingerprint.matchAll().forEach { match ->
            // The icon box size and the icon size, last first so the first index stays valid.
            listOf(match.instructionMatches[4].index, match.instructionMatches[1].index).forEach { index ->
                val register = match.method.getInstruction<OneRegisterInstruction>(index).registerA
                match.method.addInstructions(
                    index + 1,
                    """
                        invoke-static/range { v$register .. v$register }, $EXTENSION_CLASS->getIconSize(F)F
                        move-result v$register
                    """
                )
            }
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
