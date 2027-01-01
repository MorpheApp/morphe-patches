/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7423
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.endoffeed

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_40_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/HideEndOfFeedPromptPatch;"

@Suppress("unused")
val hideEndOfFeedPromptPatch = patch(
    name = "Hide end of feed prompt",
    description = "Adds an option to hide the prompts at the end of the Following and News feeds. " +
            "This patch works with Reddit 2026.40.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        if (!is_2026_40_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).info(
                "'Hide end of feed prompt' requires Reddit 2026.40.0+"
            )
        }

        EndOfFeedSectionFingerprint.method.addInstructions(
            0,
            """
                invoke-static { }, $EXTENSION_CLASS->hideEndOfFeedPrompt()Z
                move-result t0
                if-eqz t0, :show
                return-void
                :show
                nop
            """
        )

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
