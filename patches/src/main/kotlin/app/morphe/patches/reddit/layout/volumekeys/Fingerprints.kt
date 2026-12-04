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
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

internal const val COMMENTS_PARAMS_CLASS = "Lcom/reddit/comments/models/CommentsParams;"
private const val POST_DETAIL_PAGER_SCREEN_CLASS =
    "Lcom/reddit/frontpage/presentation/listing/linkpager/refactor/PostDetailPagerScreen;"
private const val FEED_LIST_STATE_HOLDER_CLASS =
    "Lcom/reddit/feeds/ui/composables/feed/LazyListStateWithPostTrackingKt\$rememberFeedListStateHolder\$8\$1;"

internal object RequestNextRootFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/comments/elements/scrolltarget/request/",
    returnType = "V",
    parameters = listOf("Z"),
    filters = listOf(
        newInstance(
            "Lcom/reddit/comments/elements/scrolltarget/request/ScrollToTargetRequester\$requestScrollToNextRoot\$1;"
        )
    )
)

internal object NextRootInvokeSuspendFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/comments/elements/scrolltarget/request/ScrollToTargetRequester\$requestScrollToNextRoot\$1;",
    name = "invokeSuspend",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = { RequestNextRootFingerprint.originalClassDef.type }
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Lkotlinx/coroutines/flow/",
            location = MatchAfterImmediately()
        ),
        methodCall(parameters = listOf("I"), returnType = "I"),
        opcode(Opcode.MOVE_RESULT, MatchAfterImmediately()),
        methodCall(smali = "Ljava/util/List;->subList(II)Ljava/util/List;"),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately()),
        methodCall(smali = "Lcom/reddit/domain/model/IComment;->getDepth()I")
    )
)

internal object RequesterConstructorFingerprint : Fingerprint(
    classFingerprint = RequestNextRootFingerprint,
    name = "<init>",
    filters = listOf(
        opcode(Opcode.RETURN_VOID)
    )
)

internal object PagerScreenConstructorFingerprint : Fingerprint(
    definingClass = POST_DETAIL_PAGER_SCREEN_CLASS,
    name = "<init>",
    parameters = listOf("Landroid/os/Bundle;"),
    filters = listOf(
        opcode(Opcode.RETURN_VOID, MatchAfterLast())
    )
)

internal object PagerPageSelectedFingerprint : Fingerprint(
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
            opcode = Opcode.SGET_OBJECT,
            definingClass = "Lcom/reddit/domain/model/SwipeDirection;"
        )
    )
)

internal object CommentsParamsConstructorFingerprint : Fingerprint(
    definingClass = COMMENTS_PARAMS_CLASS,
    name = "<init>",
    filters = listOf(
        opcode(Opcode.INVOKE_DIRECT, MatchFirst()),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = COMMENTS_PARAMS_CLASS,
            type = "Ljava/lang/String;",
            location = MatchAfterImmediately()
        )
    )
)

internal object CommentListConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/comments/presentation/composables/",
    name = "<init>",
    returnType = "V",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = COMMENTS_PARAMS_CLASS
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { NextRootInvokeSuspendFingerprint.instructionMatches[0].fieldReference.type }
        ),
        opcode(Opcode.RETURN_VOID, MatchAfterLast())
    )
)

internal object FeedListStateHolderInitFingerprint : Fingerprint(
    definingClass = FEED_LIST_STATE_HOLDER_CLASS,
    name = "<init>",
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_BOOLEAN, definingClass = "this", name = "\$isScreenVisible"),
        fieldAccess(opcode = Opcode.IPUT, definingClass = "this", name = "\$contentOffsetTop"),
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", name = "\$listState"),
        opcode(Opcode.RETURN_VOID, MatchAfterLast())
    )
)

internal object FeedListStateHolderInvokeSuspendFingerprint : Fingerprint(
    classFingerprint = FeedListStateHolderInitFingerprint,
    name = "invokeSuspend",
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = { FeedListStateHolderInitFingerprint.instructionMatches[2].fieldReference.type },
            parameters = listOf()
        ),
        fieldAccess(opcode = Opcode.IGET, type = "I", location = MatchAfterWithin(8)),
        fieldAccess(opcode = Opcode.IGET, type = "I", location = MatchAfterWithin(4)),
        // Item fields are identified by their order in the visible-item filtering and mapping loops.
        fieldAccess(opcode = Opcode.IGET, type = "I"),
        opcode(Opcode.ADD_INT_2ADDR, MatchAfterWithin(3)),
        fieldAccess(opcode = Opcode.IGET, type = "I", location = MatchAfterWithin(5)),
        fieldAccess(opcode = Opcode.IGET, type = "I", location = MatchAfterWithin(3)),
        newInstance("Ljava/util/ArrayList;"),
        fieldAccess(opcode = Opcode.IGET, type = "I")
    )
)

internal object RequestScrollToItemFingerprint : Fingerprint(
    definingClass = "Landroidx/compose/foundation/lazy/",
    returnType = "V",
    parameters = listOf("I", "I"),
    filters = listOf(
        newInstance("Landroidx/compose/foundation/lazy/LazyListState\$requestScrollToItem\$1;")
    )
)

internal object LazyListVisibleItemsFingerprint : Fingerprint(
    classFingerprint = RequestScrollToItemFingerprint,
    returnType = "V",
    parameters = listOf("L", "Z", "Z"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = {
                FeedListStateHolderInvokeSuspendFingerprint.instructionMatches[1].fieldReference.definingClass
            },
            type = "Ljava/util/List;"
        )
    )
)

/**
 * AppCompatActivity.dispatchKeyEvent, which is final, so activities can't override it.
 */
internal object AppCompatActivityDispatchKeyEventFingerprint : Fingerprint(
    name = "dispatchKeyEvent",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf("Landroid/view/KeyEvent;"),
    filters = listOf(
        methodCall(definingClass = "Landroid/view/KeyEvent;", name = "getKeyCode"),
        methodCall(
            opcode = Opcode.INVOKE_SUPER,
            definingClass = "Landroid/app/Activity;",
            name = "dispatchKeyEvent"
        )
    )
)
