/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6493
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.viewedposts

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patches.reddit.layout.flair.FeedElementGetLinkIdFingerprint
import app.morphe.patches.reddit.layout.flair.FeedElementProcessorFingerprint
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_40_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/HideViewedPostsPatch;"
private const val FEED_ELEMENT_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/HideViewedPostsPatch$FeedElement;"

@Suppress("unused")
val hideViewedPostsPatch = patch(
    name = "Hide viewed posts",
    description = "Adds an option to hide posts you have already viewed from the Home, Following and Popular feeds. This patch works with Reddit 2026.40.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        if (!is_2026_40_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning(
                "'Hide viewed posts' does not work with Reddit 2026.39.0 and earlier"
            )
        }

        // The feed type and the feed elements of each feed page.
        FeedElementProcessorFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p1, p2 }, $EXTENSION_CLASS->filterFeedElements(Ljava/lang/Object;Ljava/util/List;)Ljava/util/List;
                move-result-object p2
            """
        )

        // The base class of all feed elements has a public link id method.
        FeedElementGetLinkIdFingerprint.classDef.interfaces.add(FEED_ELEMENT_INTERFACE)

        MarkLinkAsReadFingerprint.method.addInstruction(
            0,
            "invoke-static { p1 }, $EXTENSION_CLASS->onPostOpened(Ljava/lang/String;)V"
        )

        MarkLinksAsSeenFingerprint.method.addInstruction(
            0,
            "invoke-static { p1 }, $EXTENSION_CLASS->onPostsSeen(Ljava/util/List;)V"
        )

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
