/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5074
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.feedsections

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_40_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/HideFeedSectionsPatch;"

@Suppress("unused")
val hideFeedSectionsPatch = patch(
    name = "Hide feed sections",
    description = "Adds options to hide the 'Videos for you' shelf in the home feed, " +
            "and the prompts to browse more posts at the end of the Following and News feeds. " +
            "This patch works with Reddit 2026.40.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        if (!is_2026_40_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).info(
                "'Hide feed sections' requires Reddit 2026.40.0+"
            )
        }

        VideoCarouselSectionComposeMethodFingerprint.method.addInstructions(
            0,
            """
                invoke-static { }, $EXTENSION_CLASS->hideVideosForYouShelf()Z
                move-result v0
                if-eqz v0, :off
                return-void
                :off
                nop
            """
        )

        EndOfFeedSectionComposeMethodFingerprint.method.addInstructions(
            0,
            """
                invoke-static { }, $EXTENSION_CLASS->hideEndOfFeedPrompt()Z
                move-result t0
                if-eqz t0, :off
                return-void
                :off
                nop
            """
        )

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
