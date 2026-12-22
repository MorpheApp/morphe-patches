/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6804
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.pinnedposts

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.reddit.layout.contenttypefilter.PostElementConstructorFingerprint
import app.morphe.patches.reddit.layout.flair.FeedElementProcessorFingerprint
import app.morphe.patches.reddit.layout.flair.PostPreviewFeedElementConstructorFingerprint
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/HidePinnedPostsPatch;"
private const val POST_ELEMENT_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/HidePinnedPostsPatch$PostElement;"
private const val POST_HEADER_ELEMENT_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/HidePinnedPostsPatch$PostHeaderElement;"

@Suppress("unused")
val hidePinnedPostsPatch = patch(
    name = "Hide pinned posts",
    description = "Adds an option to hide pinned posts in subreddit feeds."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch)

    execute {
        // The feed type and the feed elements of each modern feed page.
        FeedElementProcessorFingerprint.method.addInstructions(
            0,
            """
                invoke-static/range { p1 .. p2 }, $EXTENSION_CLASS->filterFeedElements(Ljava/lang/Object;Ljava/util/List;)Ljava/util/List;
                move-result-object p2
            """
        )

        // Child elements of posts and post previews, which include the post header.
        mapOf(
            PostElementConstructorFingerprint to 1,
            PostPreviewFeedElementConstructorFingerprint to 6
        ).forEach { (fingerprint, childrenIndex) ->
            fingerprint.classDef.addPatchInterface(
                POST_ELEMENT_INTERFACE,
                "patch_getPinnedPostChildren",
                fingerprint.instructionMatches[childrenIndex].fieldReference
            )
        }

        // Mod action indicators of the post header (card view) and classic view post.
        listOf("MetadataHeaderElement", "ClassicPostElement").forEach { element ->
            modActionIndicatorsToStringFingerprint(element).let {
                it.classDef.addPatchInterface(
                    POST_HEADER_ELEMENT_INTERFACE,
                    "patch_getModActionIndicators",
                    it.instructionMatches[2].fieldReference
                )
            }
        }

        // Pinned posts section that some feed layouts show.
        PinnedPostsElementFingerprint.let {
            val moveResultIndex = it.instructionMatches[1].index
            val register = it.instructionMatches[1].getInstruction<OneRegisterInstruction>().registerA

            it.method.addInstructions(
                moveResultIndex + 1,
                """
                    invoke-static { v$register }, $EXTENSION_CLASS->isPinnedPostsListEmpty(Z)Z
                    move-result v$register
                """
            )
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
