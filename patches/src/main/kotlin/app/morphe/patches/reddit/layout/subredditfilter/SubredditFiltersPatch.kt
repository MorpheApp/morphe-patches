/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6212
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.subredditfilter

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.reddit.layout.flair.FeedElementProcessorFingerprint
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.patches.reddit.shared.LinkConstructorFingerprint
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.Opcode

private const val EXTENSION_CLASS = "Lapp/morphe/extension/reddit/patches/SubredditFiltersPatch;"
private const val FEED_ELEMENT_INTERFACE = $$"Lapp/morphe/extension/reddit/patches/SubredditFiltersPatch$FeedElement;"
private const val POST_ELEMENT_INTERFACE = $$"Lapp/morphe/extension/reddit/patches/SubredditFiltersPatch$PostElement;"
private const val COMMUNITY_ELEMENT_INTERFACE = $$"Lapp/morphe/extension/reddit/patches/SubredditFiltersPatch$CommunityElement;"
private const val CLASSIC_POST_ELEMENT_INTERFACE = $$"Lapp/morphe/extension/reddit/patches/SubredditFiltersPatch$ClassicPostElement;"

@Suppress("unused")
val subredditFiltersPatch = patch(
    name = "Subreddit filters",
    description = "Adds an option to hide feed posts from subreddits whose names match a regular expression. Posts are not hidden inside the community itself."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch)

    execute {
        // Modern feeds. The feed type is checked so community pages are not filtered.
        FeedElementProcessorFingerprint.method.addInstructions(
            0,
            """
                invoke-static/range { p1 .. p2 }, $EXTENSION_CLASS->filterFeedElements(Ljava/lang/Object;Ljava/util/List;)Ljava/util/List;
                move-result-object p2
            """
        )

        // Communities of post models, which feed elements do not contain.
        LinkConstructorFingerprint.method.apply {
            findInstructionIndicesReversedOrThrow(Opcode.RETURN_VOID).forEach { returnIndex ->
                addInstruction(
                    returnIndex,
                    "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->setLink(Lcom/reddit/domain/model/Link;)V"
                )
            }
        }

        // The base class of all feed elements has a public link id method.
        FeedElementGetLinkIdFingerprint.classDef.interfaces.add(FEED_ELEMENT_INTERFACE)

        // The post element holds the child elements, which include the community header.
        // They exist before the feed is processed, unlike the post models above.
        PostElementConstructorFingerprint.let {
            it.classDef.addPatchInterface(
                POST_ELEMENT_INTERFACE,
                "patch_getCommunityChildren",
                it.instructionMatches[1].fieldReference
            )
        }

        // The metadata header holds the subreddit name in its details for feeds such as Home, Popular and Search.
        MetadataHeaderElementConstructorFingerprint.let {
            it.classDef.addPatchInterface(
                COMMUNITY_ELEMENT_INTERFACE,
                "patch_getAuthorName",
                it.instructionMatches[6].fieldReference
            )
            it.classDef.addPatchInterface(
                COMMUNITY_ELEMENT_INTERFACE,
                "patch_getDetails",
                it.instructionMatches[8].fieldReference
            )
        }

        // The classic feed layout has the subreddit name in its own element.
        ClassicPostElementSubredditNameFingerprint.let {
            it.classDef.addPatchInterface(
                CLASSIC_POST_ELEMENT_INTERFACE,
                "patch_getSubredditName",
                it.instructionMatches[6].fieldReference
            )
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
