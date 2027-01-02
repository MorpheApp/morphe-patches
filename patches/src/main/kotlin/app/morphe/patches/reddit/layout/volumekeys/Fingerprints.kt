/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5805
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.volumekeys

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterLast
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.InstructionLocation.MatchFirst
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

private const val SCROLL_TO_NEXT_ROOT_CLASS =
    $$"Lcom/reddit/comments/elements/scrolltarget/request/ScrollToTargetRequester$requestScrollToNextRoot$1;"
private const val POST_DETAIL_PAGER_SCREEN_CLASS =
    "Lcom/reddit/frontpage/presentation/listing/linkpager/refactor/PostDetailPagerScreen;"

/**
 * AppCompatActivity.dispatchKeyEvent. R8 made it final, so activities can't override it.
 */
internal object AppCompatActivityDispatchKeyEventFingerprint : Fingerprint(
    name = "dispatchKeyEvent",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf("Landroid/view/KeyEvent;"),
    filters = listOf(
        // The key code is unused, so no move-result follows.
        methodCall(smali = "Landroid/view/KeyEvent;->getKeyCode()I"),
        // getDelegate()
        methodCall(parameters = listOf(), location = MatchAfterImmediately()),
        methodCall(opcode = Opcode.INVOKE_SUPER, name = "dispatchKeyEvent")
    )
)

/**
 * ScrollToTargetRequester.requestScrollToNextRoot(animate), used by the "next comment" button.
 */
internal object RequestScrollToNextRootFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/comments/elements/scrolltarget/request/",
    returnType = "V",
    parameters = listOf("Z"),
    filters = listOf(
        newInstance(SCROLL_TO_NEXT_ROOT_CLASS)
    )
)

internal object ScrollRequesterConstructorFingerprint : Fingerprint(
    classFingerprint = RequestScrollToNextRootFingerprint,
    name = "<init>",
    filters = listOf(
        opcode(Opcode.RETURN_VOID, MatchAfterLast())
    )
)

/**
 * Coroutine of requestScrollToNextRoot. It reads the current list position from the scroll
 * state, scrolls to the comments if the position is above them, and otherwise searches the
 * comment ids after the current position for the next top-level comment.
 */
internal object ScrollToNextRootFingerprint : Fingerprint(
    definingClass = SCROLL_TO_NEXT_ROOT_CLASS,
    name = "invokeSuspend",
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", name = $$"this$0"),
        // Scroll state of the comment list.
        fieldAccess(opcode = Opcode.IGET_OBJECT, location = MatchAfterImmediately()),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Lkotlinx/coroutines/flow/",
            location = MatchAfterImmediately()
        ),
        // Current position, checked for the "above the comments" case.
        opcode(Opcode.IF_GEZ),
        methodCall(smali = "Ljava/util/List;->subList(II)Ljava/util/List;"),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately()),
        methodCall(smali = "Lcom/reddit/domain/model/IComment;->getDepth()I")
    )
)

internal object PostDetailPagerScreenConstructorFingerprint : Fingerprint(
    definingClass = POST_DETAIL_PAGER_SCREEN_CLASS,
    name = "<init>",
    parameters = listOf("Landroid/os/Bundle;"),
    filters = listOf(
        opcode(Opcode.RETURN_VOID, MatchAfterLast())
    )
)

/**
 * Page selected callback of the post detail pager. The first field it reads is the id
 * of the selected post. If another post was selected, it updates the id and the page model.
 */
internal object PostDetailPagerPageSelectedFingerprint : Fingerprint(
    definingClass = POST_DETAIL_PAGER_SCREEN_CLASS,
    isStatic = true,
    returnType = "V",
    parameters = listOf(POST_DETAIL_PAGER_SCREEN_CLASS, "I"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = POST_DETAIL_PAGER_SCREEN_CLASS,
            type = "Ljava/lang/String;",
            location = MatchFirst()
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = POST_DETAIL_PAGER_SCREEN_CLASS,
            type = "Ljava/lang/String;"
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = POST_DETAIL_PAGER_SCREEN_CLASS
        ),
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            definingClass = "Lcom/reddit/domain/model/SwipeDirection;"
        )
    )
)

internal object CommentsParamsToStringFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/comments/models/CommentsParams;",
    name = "toString",
    filters = listOf(
        string("CommentsParams(linkKindWithId="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterWithin(3)
        )
    )
)

/**
 * Constructor of the comment list item provider, which keeps the comments params
 * and the scroll state of the list.
 */
internal object CommentListConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/comments/presentation/composables/",
    name = "<init>",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Lcom/reddit/comments/models/CommentsParams;"
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { ScrollToNextRootFingerprint.instructionMatches[1].fieldReference.type }
        ),
        opcode(Opcode.RETURN_VOID, MatchAfterLast())
    )
)

/**
 * Coroutine in rememberFeedListStateHolder that reports the visible feed items.
 * It reads the viewport start from the list layout info, and the offset, index and size of each item.
 */
internal object FeedVisibleItemsFingerprint : Fingerprint(
    definingClass = $$"Lcom/reddit/feeds/ui/composables/feed/LazyListStateWithPostTrackingKt$rememberFeedListStateHolder$",
    name = "invokeSuspend",
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_BOOLEAN, definingClass = "this", name = $$"$isScreenVisible"),
        // Content offset top in dp. The field name differs between app versions.
        fieldAccess(opcode = Opcode.IGET, definingClass = "this", type = "F"),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", name = $$"$listState"),
        // Layout info.
        methodCall(parameters = listOf(), location = MatchAfterWithin(3)),
        // Viewport start offset.
        fieldAccess(opcode = Opcode.IGET, type = "I", location = MatchAfterWithin(5)),
        newInstance("Ljava/util/ArrayList;", MatchAfterWithin(5)),
        // Item offset.
        fieldAccess(opcode = Opcode.IGET, type = "I"),
        newInstance("Ljava/util/ArrayList;"),
        // Item index and size.
        fieldAccess(opcode = Opcode.IGET, type = "I"),
        fieldAccess(opcode = Opcode.IGET, type = "I", location = MatchAfterWithin(3)),
        newInstance("Lcom/reddit/feeds/ui/events/VisibleItemsChangedEvent;")
    )
)

/**
 * LazyListState.requestScrollToItem(index, scrollOffset).
 */
internal object LazyListRequestScrollToItemFingerprint : Fingerprint(
    definingClass = "Landroidx/compose/foundation/lazy/",
    returnType = "V",
    parameters = listOf("I", "I"),
    filters = listOf(
        newInstance($$"Landroidx/compose/foundation/lazy/LazyListState$requestScrollToItem$1;")
    )
)

/**
 * LazyListState method that reads the visible items of a layout result.
 */
internal object LazyListVisibleItemsFingerprint : Fingerprint(
    classFingerprint = LazyListRequestScrollToItemFingerprint,
    returnType = "V",
    parameters = listOf("L", "Z", "Z"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = { FeedVisibleItemsFingerprint.instructionMatches[4].fieldReference.definingClass },
            type = "Ljava/util/List;"
        )
    )
)
