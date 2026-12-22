/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6935
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.search

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_44_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/HideSearchBarLogoPatch;"

@Suppress("unused")
val hideSearchBarLogoPatch = patch(
    name = "Hide search bar logo",
    description = "Adds an option to hide the Reddit logo in the search bar."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        HomeSearchBarLogoFingerprint.skipLogo()

        if (is_2026_44_0_or_greater) {
            PostSearchBarLogoFingerprint.skipLogo()
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}

/**
 * Jumps over the call that draws the logo, if the setting is on.
 */
private fun Fingerprint.skipLogo() {
    val drawLogoIndex = instructionMatches.last().index

    method.addInstructionsAtControlFlowLabel(
        drawLogoIndex,
        """
            invoke-static { }, $EXTENSION_CLASS->hideSearchBarLogo()Z
            move-result t0
            if-nez t0, :hide_logo
        """,
        ExternalLabel("hide_logo", method.getInstruction(drawLogoIndex + 1))
    )
}
