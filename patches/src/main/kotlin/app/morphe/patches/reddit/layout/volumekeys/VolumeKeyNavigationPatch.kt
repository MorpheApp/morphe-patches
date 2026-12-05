/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5805
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.volumekeys

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.layout.postswipe.PostDetailPagerSetupFingerprint
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_37_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/VolumeKeyNavigationPatch;"
private const val SCROLL_REQUESTER_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/VolumeKeyNavigationPatch$ScrollRequester;"
private const val PAGER_SCREEN_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/VolumeKeyNavigationPatch$PagerScreen;"
private const val COMMENT_LIST_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/VolumeKeyNavigationPatch$CommentList;"
private const val FEED_LIST_STATE_HOLDER_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/VolumeKeyNavigationPatch$FeedListStateHolder;"
private const val LAZY_LIST_STATE_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/VolumeKeyNavigationPatch$LazyListState;"
private const val LAZY_LIST_ITEM_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/VolumeKeyNavigationPatch$LazyListItem;"

@Suppress("unused")
val volumeKeyNavigationPatch = patch(
    name = "Volume key navigation",
    description = "Adds an option to use the volume keys to move between posts on feeds and between " +
        "top-level comments on a post's page. This patch works with Reddit 2026.37.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        // Older versions have no comments params in the comment list,
        // so the comment list of the selected post can't be found.
        if (!is_2026_37_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning(
                "'Volume key navigation' does not work with Reddit 2026.36.0 and earlier"
            )
        }

        AppCompatActivityDispatchKeyEventFingerprint.method.addInstructions(
            0,
            """
                invoke-static/range { p0 .. p1 }, $EXTENSION_CLASS->dispatchKeyEvent(Landroid/app/Activity;Landroid/view/KeyEvent;)Z
                move-result v0
                if-eqz v0, :dispatch
                return v0
                :dispatch
                nop
            """
        )

        // Comments: reuse the "next comment" jump. For the previous comment, the extension
        // searches the comments before the current position instead of after it.
        ScrollToNextRootFingerprint.let {
            val stateField = it.instructionMatches[1].fieldReference

            RequestScrollToNextRootFingerprint.let { request ->
                request.classDef.apply {
                    addPatchInterface(SCROLL_REQUESTER_INTERFACE, "patch_getScrollState", stateField)
                    addPatchInterface(
                        SCROLL_REQUESTER_INTERFACE,
                        "patch_requestScrollToNextRoot",
                        """
                            const/4 v0, 0x1
                            invoke-virtual { p0, v0 }, ${request.originalMethod}
                            return-void
                        """
                    )
                }
            }

            ScrollRequesterConstructorFingerprint.let { constructor ->
                constructor.method.addInstruction(
                    constructor.instructionMatches.first().index,
                    "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->onScrollRequesterCreated($SCROLL_REQUESTER_INTERFACE)V"
                )
            }

            it.method.apply {
                // Insert the later hook first, so the earlier index stays valid.
                val subListMatch = it.instructionMatches[4]
                val listRegister = subListMatch.instruction.registersUsed[0]
                val subListRegister = it.instructionMatches[5].getInstruction<OneRegisterInstruction>().registerA

                addInstructions(
                    it.instructionMatches[5].index + 1,
                    """
                        invoke-static { v$listRegister, v$subListRegister }, $EXTENSION_CLASS->getRootCandidates(Ljava/util/List;Ljava/util/List;)Ljava/util/List;
                        move-result-object v$subListRegister
                    """
                )

                val positionMatch = it.instructionMatches[3]
                val positionRegister = positionMatch.getInstruction<OneRegisterInstruction>().registerA

                addInstructions(
                    positionMatch.index,
                    """
                        invoke-static/range { v$positionRegister .. v$positionRegister }, $EXTENSION_CLASS->getPosition(I)I
                        move-result v$positionRegister
                    """
                )
            }
        }

        // Post pager: the selected post id and the pager view.
        PostDetailPagerScreenConstructorFingerprint.let {
            it.classDef.apply {
                addPatchInterface(
                    PAGER_SCREEN_INTERFACE,
                    "patch_getSelectedPostId",
                    PostDetailPagerPageSelectedFingerprint.instructionMatches.first().fieldReference
                )
                addPatchInterface(
                    PAGER_SCREEN_INTERFACE,
                    "patch_getPagerView",
                    PostDetailPagerSetupFingerprint.instructionMatches.first().fieldReference
                )
            }

            it.method.addInstruction(
                it.instructionMatches.first().index,
                "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->onPagerScreenCreated($PAGER_SCREEN_INTERFACE)V"
            )
        }

        // Comment lists: post id and scroll state.
        CommentListConstructorFingerprint.let {
            val commentsParamsField = it.instructionMatches[0].fieldReference
            val postIdField = CommentsParamsToStringFingerprint.instructionMatches[1].fieldReference

            it.classDef.apply {
                addPatchInterface(
                    COMMENT_LIST_INTERFACE,
                    "patch_getPostId",
                    """
                        iget-object v0, p0, $commentsParamsField
                        iget-object v0, v0, $postIdField
                        return-object v0
                    """
                )
                addPatchInterface(COMMENT_LIST_INTERFACE, "patch_getScrollState", it.instructionMatches[1].fieldReference)
            }

            it.method.addInstruction(
                it.instructionMatches[2].index,
                "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->onCommentListCreated($COMMENT_LIST_INTERFACE)V"
            )
        }

        // Feeds: list state, its layout info and the visible items.
        FeedVisibleItemsFingerprint.let {
            val listStateField = it.instructionMatches[2].fieldReference
            val layoutInfoMethod = it.instructionMatches[3].methodReference
            val viewportStartField = it.instructionMatches[4].fieldReference
            val layoutInfoClass = viewportStartField.definingClass
            val visibleItemsField = LazyListVisibleItemsFingerprint.instructionMatches.first().fieldReference
            val itemOffsetField = it.instructionMatches[6].fieldReference

            it.classDef.apply {
                addPatchInterface(
                    FEED_LIST_STATE_HOLDER_INTERFACE,
                    "patch_isScreenVisible",
                    it.instructionMatches[0].fieldReference
                )
                addPatchInterface(
                    FEED_LIST_STATE_HOLDER_INTERFACE,
                    "patch_getContentOffsetTop",
                    it.instructionMatches[1].fieldReference
                )
                addPatchInterface(FEED_LIST_STATE_HOLDER_INTERFACE, "patch_getListState", listStateField)
            }

            LazyListRequestScrollToItemFingerprint.classDef.apply {
                addPatchInterface(
                    LAZY_LIST_STATE_INTERFACE,
                    "patch_requestScrollToItem",
                    LazyListRequestScrollToItemFingerprint.originalMethod
                )
                addPatchInterface(
                    LAZY_LIST_STATE_INTERFACE,
                    "patch_getVisibleItems",
                    """
                        invoke-virtual { p0 }, $layoutInfoMethod
                        move-result-object v0
                        check-cast v0, $layoutInfoClass
                        iget-object v0, v0, $visibleItemsField
                        return-object v0
                    """
                )
                addPatchInterface(
                    LAZY_LIST_STATE_INTERFACE,
                    "patch_getViewportStart",
                    """
                        invoke-virtual { p0 }, $layoutInfoMethod
                        move-result-object v0
                        check-cast v0, $layoutInfoClass
                        iget v0, v0, $viewportStartField
                        return v0
                    """
                )
            }

            mutableClassDefBy(itemOffsetField.definingClass).apply {
                addPatchInterface(LAZY_LIST_ITEM_INTERFACE, "patch_getIndex", it.instructionMatches[8].fieldReference)
                addPatchInterface(LAZY_LIST_ITEM_INTERFACE, "patch_getOffset", itemOffsetField)
                addPatchInterface(LAZY_LIST_ITEM_INTERFACE, "patch_getSize", it.instructionMatches[9].fieldReference)
            }

            it.method.addInstruction(
                0,
                "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->onFeedListState($FEED_LIST_STATE_HOLDER_INTERFACE)V"
            )
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
