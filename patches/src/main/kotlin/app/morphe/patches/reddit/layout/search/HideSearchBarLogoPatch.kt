/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6935
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.search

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
        buildList {
            add(HomeSearchBarLogoFingerprint)
            if (is_2026_44_0_or_greater) add(PostSearchBarLogoFingerprint)
        }.forEach { fingerprint ->
            fingerprint.method.apply {
                val drawLogoIndex = fingerprint.instructionMatches.last().index

                addInstructionsAtControlFlowLabel(
                    drawLogoIndex,
                    """
                        invoke-static { }, $EXTENSION_CLASS->hideSearchBarLogo()Z
                        move-result t0
                        if-nez t0, :hide_logo
                    """,
                    ExternalLabel("hide_logo", getInstruction(drawLogoIndex + 1))
                )
            }
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
