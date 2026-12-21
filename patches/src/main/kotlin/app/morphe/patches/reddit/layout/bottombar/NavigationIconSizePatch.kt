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
        hookBottomNavRowHeight(EXTENSION_CLASS)

        // Indices of the 24dp icon sizes, last first so the earlier indices stay valid.
        val (fingerprint, sizeMatchIndices) = if (is_2026_24_0_or_greater) {
            // A float literal for the icon box and another for the icon.
            BottomNavButtonIconSizeFingerprint to listOf(4, 1)
        } else {
            // One float conversion used for both.
            BottomNavButtonIconSizeLegacyFingerprint to listOf(2)
        }

        fingerprint.matchAll().forEach { match ->
            sizeMatchIndices.forEach { matchIndex ->
                val index = match.instructionMatches[matchIndex].index
                val register = match.method.getInstruction<OneRegisterInstruction>(index).registerA

                match.method.addInstructions(
                    index + 1,
                    """
                        invoke-static { v$register }, $EXTENSION_CLASS->getIconSize(F)F
                        move-result v$register
                    """
                )
            }
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
