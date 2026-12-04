/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5805
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.volumekeys

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.reddit.layout.postswipe.PostDetailPagerSetupFingerprint
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_45_0_or_greater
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
private const val FEED_ITEM_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/VolumeKeyNavigationPatch$FeedItem;"

@Suppress("unused")
val volumeKeyNavigationPatch = patch(
    name = "Volume key navigation",
    description = "Adds an option to use the volume keys to move between posts on feeds and between " +
        "top-level comments on a post's page. This patch works with Reddit 2026.45.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        if (!is_2026_45_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning(
                "'Volume key navigation' does not work with Reddit 2026.44.0 and earlier"
            )
        }

        // Intercept volume keys on AppCompatActivity.dispatchKeyEvent before normal volume handling.
        AppCompatActivityDispatchKeyEventFingerprint.method.addInstructions(
            0,
            """
                invoke-static/range { p0 .. p1 }, $EXTENSION_CLASS->dispatchKeyEvent(Landroid/app/Activity;Landroid/view/KeyEvent;)Z
                move-result v0
                if-eqz v0, :continue
                const/4 v0, 0x1
                return v0
                :continue
                nop
            """
        )

        // Reverse candidate order and bypass empty-tail fallback when navigating backward.
        NextRootInvokeSuspendFingerprint.let {
            val posMoveResultMatch = it.instructionMatches[3]
            val posReg = posMoveResultMatch.getInstruction<OneRegisterInstruction>().registerA

            val subListMatch = it.instructionMatches[4]
            val listReceiverReg = subListMatch.instruction.registersUsed.first()
            val subListMoveResultMatch = it.instructionMatches[5]
            val subListResultReg = subListMoveResultMatch.getInstruction<OneRegisterInstruction>().registerA

            val rootCandidatesInvoke = if (listReceiverReg < 16 && subListResultReg < 16) {
                "invoke-static { v$listReceiverReg, v$subListResultReg }, " +
                    "$EXTENSION_CLASS->rootCandidates(Ljava/util/List;Ljava/util/List;)Ljava/util/List;"
            } else if (subListResultReg == listReceiverReg + 1) {
                "invoke-static/range { v$listReceiverReg .. v$subListResultReg }, " +
                    "$EXTENSION_CLASS->rootCandidates(Ljava/util/List;Ljava/util/List;)Ljava/util/List;"
            } else {
                throw PatchException("Registers v$listReceiverReg and v$subListResultReg cannot be passed to rootCandidates")
            }

            // Patch the later match first so earlier instruction indices stay valid.
            it.method.apply {
                addInstructions(
                    subListMoveResultMatch.index + 1,
                    """
                        $rootCandidatesInvoke
                        move-result-object v$subListResultReg
                    """
                )

                addInstructions(
                    posMoveResultMatch.index + 1,
                    """
                        invoke-static/range { v$posReg .. v$posReg }, $EXTENSION_CLASS->adjustPosition(I)I
                        move-result v$posReg
                    """
                )
            }
        }

        // Register comment scroll requester and expose its state and request method.
        val stateField = NextRootInvokeSuspendFingerprint.instructionMatches[0].fieldReference
        val requestNextRootMethod = RequestNextRootFingerprint.originalMethod

        RequestNextRootFingerprint.classDef.apply {
            addPatchInterface(SCROLL_REQUESTER_INTERFACE, "patch_getScrollState", stateField)
            addPatchInterface(
                SCROLL_REQUESTER_INTERFACE,
                "patch_requestNextRoot",
                """
                    const/4 v0, 0x1
                    invoke-virtual { p0, v0 }, $requestNextRootMethod
                    return-void
                """
            )
        }

        RequesterConstructorFingerprint.let {
            it.method.addInstruction(
                it.instructionMatches.first().index,
                "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->registerRequester($SCROLL_REQUESTER_INTERFACE)V"
            )
        }

        // Track post detail pager screens to resolve the active post and check visibility.
        val currentIdField = PagerPageSelectedFingerprint.instructionMatches.first().fieldReference
        PostDetailPagerSetupFingerprint.clearMatch()
        val pagerViewField = PostDetailPagerSetupFingerprint.instructionMatches.first().fieldReference

        PagerScreenConstructorFingerprint.let {
            it.classDef.apply {
                addPatchInterface(PAGER_SCREEN_INTERFACE, "patch_getCurrentPostId", currentIdField)
                addPatchInterface(PAGER_SCREEN_INTERFACE, "patch_getPagerView", pagerViewField)
            }

            it.method.addInstruction(
                it.instructionMatches.first().index,
                "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->onPagerScreenCreated($PAGER_SCREEN_INTERFACE)V"
            )
        }

        // Map each comment list scroll state to its post id.
        val postIdField = CommentsParamsConstructorFingerprint.instructionMatches[1].fieldReference

        CommentListConstructorFingerprint.let {
            val commentsParamsField = it.instructionMatches[0].fieldReference
            val commentListStateField = it.instructionMatches[1].fieldReference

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
                addPatchInterface(COMMENT_LIST_INTERFACE, "patch_getScrollState", commentListStateField)
            }

            it.method.addInstruction(
                it.instructionMatches[2].index,
                "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->onCommentList($COMMENT_LIST_INTERFACE)V"
            )
        }

        // Track feed scroll states and expose LazyListState/item layout properties.
        FeedListStateHolderInitFingerprint.let {
            val visibleField = it.instructionMatches[0].fieldReference
            val contentOffsetTopField = it.instructionMatches[1].fieldReference
            val listStateField = it.instructionMatches[2].fieldReference

            it.classDef.apply {
                addPatchInterface(FEED_LIST_STATE_HOLDER_INTERFACE, "patch_isScreenVisible", visibleField)
                addPatchInterface(FEED_LIST_STATE_HOLDER_INTERFACE, "patch_getContentOffsetTop", contentOffsetTopField)
                addPatchInterface(FEED_LIST_STATE_HOLDER_INTERFACE, "patch_getListState", listStateField)
            }

            it.method.addInstruction(
                it.instructionMatches[3].index,
                "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->onFeedListState($FEED_LIST_STATE_HOLDER_INTERFACE)V"
            )
        }

        val requestScrollToItemMethod = RequestScrollToItemFingerprint.originalMethod
        val visibleItemsField = LazyListVisibleItemsFingerprint.instructionMatches.first().fieldReference

        FeedListStateHolderInvokeSuspendFingerprint.let {
            val layoutInfoMethod = it.instructionMatches[0].methodReference
            val viewportStartField = it.instructionMatches[1].fieldReference
            val layoutImplClass = viewportStartField.definingClass
            val itemOffsetField = it.instructionMatches[3].fieldReference
            val itemSizeField = it.instructionMatches[6].fieldReference
            val itemIndexField = it.instructionMatches[8].fieldReference
            val itemClass = itemOffsetField.definingClass

            mutableClassDefBy(layoutInfoMethod.definingClass).apply {
                addPatchInterface(LAZY_LIST_STATE_INTERFACE, "patch_scrollToItem", requestScrollToItemMethod)
                addPatchInterface(
                    LAZY_LIST_STATE_INTERFACE,
                    "patch_getVisibleItems",
                    """
                        invoke-virtual { p0 }, $layoutInfoMethod
                        move-result-object v0
                        check-cast v0, $layoutImplClass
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
                        check-cast v0, $layoutImplClass
                        iget v0, v0, $viewportStartField
                        return v0
                    """
                )
            }

            mutableClassDefBy(itemClass).apply {
                addPatchInterface(FEED_ITEM_INTERFACE, "patch_getIndex", itemIndexField)
                addPatchInterface(FEED_ITEM_INTERFACE, "patch_getOffset", itemOffsetField)
                addPatchInterface(FEED_ITEM_INTERFACE, "patch_getSize", itemSizeField)
            }
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
