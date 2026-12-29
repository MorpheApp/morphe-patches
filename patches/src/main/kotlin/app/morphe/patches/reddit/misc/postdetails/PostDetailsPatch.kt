/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7236
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.misc.postdetails

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.reddit.misc.extension.sharedExtensionPatch
import app.morphe.patches.reddit.misc.version.is_2026_24_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch

private const val EXTENSION_CLASS = "Lapp/morphe/extension/reddit/patches/PostDetailsPatch;"

private const val FEED_LINK_REPOSITORY_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/PostDetailsPatch$FeedLinkRepository;"

private const val LINK_REPOSITORY_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/PostDetailsPatch$LinkRepository;"

private const val SUCCESS_RESULT_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/PostDetailsPatch$SuccessResult;"

private const val POSTS_COMPLETION_CLASS =
    $$"Lapp/morphe/extension/reddit/patches/PostDetailsPatch$PostsCompletion;"

/**
 * Loads the full posts of a modern feed page before the page is shown.
 * The patches that need the full posts call the extension class of this patch.
 */
internal val postDetailsPatch = patch {
    dependsOn(sharedExtensionPatch, versionCheckPatch)

    execute {
        // Older versions also rename the Kotlin CoroutineContext interface,
        // which the completion of the extension uses.
        if (!is_2026_24_0_or_greater) return@execute

        GetRemoteHomeFeedLinksFingerprint.let {
            val matches = it.instructionMatches
            val continuationConstructor = matches[1].methodReference
            val continuationInterface = continuationConstructor.parameterTypes[1].toString()
            val suspendedField = matches[2].fieldReference
            val labelField = matches[3].fieldReference
            val successValueField = matches[4].fieldReference

            // Reddit renames the Kotlin Continuation interface.
            mutableClassDefBy(POSTS_COMPLETION_CLASS).interfaces.add(continuationInterface)

            mutableClassDefBy(successValueField.definingClass).interfaces.add(SUCCESS_RESULT_INTERFACE)

            it.classDef.addPatchInterface(
                LINK_REPOSITORY_INTERFACE,
                "patch_fetchPosts",
                """
                    check-cast p2, $continuationInterface
                    new-instance v0, ${continuationConstructor.definingClass}
                    invoke-direct { v0, p0, p2 }, $continuationConstructor
                    # Marked as resumed, so the request runs with this continuation as its own state.
                    # Otherwise the request runs a second time without post ids after it suspended.
                    const/high16 v1, -0x80000000
                    iput v1, v0, $labelField
                    invoke-virtual { p0, p1, v0 }, ${it.method}
                    move-result-object v0
                    sget-object v1, $suspendedField
                    if-ne v0, v1, :done
                    const/4 v0, 0x0
                    :done
                    return-object v0
                """
            )
        }

        FetchAndPersistLinksFingerprint.let {
            it.classDef.addPatchInterface(
                FEED_LINK_REPOSITORY_INTERFACE,
                "patch_getLinkRepository",
                it.instructionMatches[1].methodReference
            )
        }

        FeedLinkRepositoryConstructorFingerprint.let {
            it.method.addInstruction(
                it.instructionMatches.first().index,
                "invoke-static { p0 }, $EXTENSION_CLASS->" +
                        "setFeedLinkRepository($FEED_LINK_REPOSITORY_INTERFACE)V"
            )
        }
    }
}
