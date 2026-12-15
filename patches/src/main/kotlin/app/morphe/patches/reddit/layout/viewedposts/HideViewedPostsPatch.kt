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
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/HideViewedPostsPatch;"
private const val FEED_ELEMENT_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/HideViewedPostsPatch$FeedElement;"
private const val LINK_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/HideViewedPostsPatch$Link;"

@Suppress("unused")
val hideViewedPostsPatch = patch(
    name = "Hide viewed posts",
    description = "Adds an option to hide posts you have already viewed from the Home, Following and Popular feeds."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch)

    execute {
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

        // Optional: older supported versions are not checked for these methods.
        SwitchSessionFingerprint.methodOrNull?.addInstructions(
            0,
            """
                move-object/from16 v0, p1
                invoke-interface { v0 }, Lcom/reddit/session/Session;->isIncognito()Z
                move-result v0
                invoke-static { v0 }, $EXTENSION_CLASS->onSessionChanged(Z)V
            """
        )

        LinkConstructorFingerprint.matchOrNull()?.let { match ->
            match.classDef.interfaces.add(LINK_INTERFACE)
            match.method.addInstruction(
                match.instructionMatches.first().index + 1,
                "invoke-static { p0 }, $EXTENSION_CLASS->onLinkCreated(Ljava/lang/Object;)V"
            )
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
