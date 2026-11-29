/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5575
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.emojireply

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.Opcode

private const val CREATE_MARKDOWN_CONTINUATION =
    $$"Lcom/reddit/comment/data/repository/RedditCommentRepository$createMarkdown$1;"

/**
 * Pointer input handler of a comment.
 */
internal object CommentGestureInvokeFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/comments/elements/usercomment/composables/",
    name = "invoke",
    filters = listOf(
        newInstance(
            $$"Lcom/reddit/comments/elements/usercomment/composables/UserCommentElement$commentGestureHandling$1$3;"
        )
    )
)

/**
 * Parameters are the double tap, haptic feedback, long press, press and tap handlers.
 */
internal object CommentGestureConstructorFingerprint : Fingerprint(
    classFingerprint = CommentGestureInvokeFingerprint,
    name = "<init>",
    parameters = listOf(
        "Lkotlin/jvm/functions/Function0;",
        "L",
        "Lkotlin/jvm/functions/Function0;",
        "Lkotlin/jvm/functions/Function0;",
        "Lkotlin/jvm/functions/Function0;"
    )
)

internal object OnClickCommentEventToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("OnClickCommentEvent(modelPosition=-1, modelIdWithKind=")
    )
)

/**
 * Comment click and long press action, which sends a click event for the comment.
 */
internal object CommentActionLambdaFingerprint : Fingerprint(
    name = "invoke",
    returnType = "Ljava/lang/Object;",
    parameters = listOf(),
    filters = listOf(
        newInstance(type = { OnClickCommentEventToStringFingerprint.originalClassDef }),
        // Comment id.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;"
        ),
        methodCall(
            definingClass = { OnClickCommentEventToStringFingerprint.originalClassDef.type },
            name = "<init>"
        ),
        // Event sink.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this"
        ),
        methodCall(
            name = "onEvent",
            returnType = "V"
        )
    )
)

internal object CreateMarkdownFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/comment/data/repository/",
    returnType = "Ljava/lang/Object;",
    filters = listOf(
        newInstance(CREATE_MARKDOWN_CONTINUATION),
        methodCall(
            definingClass = CREATE_MARKDOWN_CONTINUATION,
            name = "<init>"
        ),
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            definingClass = "Lkotlin/coroutines/intrinsics/CoroutineSingletons;",
            name = "COROUTINE_SUSPENDED"
        ),
        fieldAccess(
            opcode = Opcode.IPUT,
            definingClass = CREATE_MARKDOWN_CONTINUATION,
            name = "label",
            type = "I"
        ),
        // Value of the successful result.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Ljava/lang/Object;"
        ),
        checkCast(
            "Lcom/reddit/domain/model/Comment;",
            location = MatchAfterWithin(2)
        )
    )
)

internal object RepositoryConstructorFingerprint : Fingerprint(
    classFingerprint = CreateMarkdownFingerprint,
    name = "<init>",
    filters = listOf(
        methodCall(
            definingClass = "Ljava/lang/Object;",
            name = "<init>"
        )
    )
)

internal object ReceiveCommentReplyEventFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("OnReceiveCommentReplyEvent(comment=")
    )
)

internal object ReceiveCommentReplyEventConstructorFingerprint : Fingerprint(
    classFingerprint = ReceiveCommentReplyEventFingerprint,
    name = "<init>",
    parameters = listOf(
        "Lcom/reddit/domain/model/Comment;",
        "I",
        "L",
        "Ljava/lang/String;",
        "Ljava/lang/String;",
        "Z",
        "Z"
    )
)
