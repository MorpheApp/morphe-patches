/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5575
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.emojireply

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.Opcode

internal const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/CommentEmojiReplyPatch;"

private const val CREATE_MARKDOWN_CONTINUATION =
    $$"Lcom/reddit/comment/data/repository/RedditCommentRepository$createMarkdown$1;"

internal object CommentGestureInvokeFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/comments/elements/usercomment/composables/",
    name = "invoke",
    filters = listOf(
        newInstance(
            $$"Lcom/reddit/comments/elements/usercomment/composables/UserCommentElement$commentGestureHandling$1$3;"
        )
    )
)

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

internal fun commentActionLambdaFingerprint(collapseEventType: String) = Fingerprint(
    name = "invoke",
    returnType = "Ljava/lang/Object;",
    parameters = listOf(),
    filters = listOf(
        newInstance(collapseEventType),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;"
        ),
        methodCall(
            opcodes = listOf(Opcode.INVOKE_DIRECT, Opcode.INVOKE_DIRECT_RANGE),
            definingClass = collapseEventType,
            name = "<init>"
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this"
        ),
        methodCall(
            opcodes = listOf(Opcode.INVOKE_INTERFACE, Opcode.INVOKE_INTERFACE_RANGE),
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
            opcodes = listOf(Opcode.INVOKE_DIRECT, Opcode.INVOKE_DIRECT_RANGE),
            definingClass = CREATE_MARKDOWN_CONTINUATION,
            name = "<init>"
        ),
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            definingClass = "Lkotlin/coroutines/intrinsics/CoroutineSingletons;"
        ),
        fieldAccess(
            opcode = Opcode.IPUT,
            definingClass = CREATE_MARKDOWN_CONTINUATION,
            name = "label",
            type = "I"
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Ljava/lang/Object;"
        ),
        checkCast(
            "Lcom/reddit/domain/model/Comment;",
            location = MatchAfterImmediately()
        )
    ),
    custom = { method, _ ->
        method.parameterTypes.firstOrNull()?.toString() ==
            "Lcom/reddit/domain/model/comment/CreateCommentParentType;"
    }
)

internal object RepositoryConstructorFingerprint : Fingerprint(
    classFingerprint = CreateMarkdownFingerprint,
    name = "<init>",
    filters = listOf(
        methodCall(
            opcodes = listOf(Opcode.INVOKE_DIRECT, Opcode.INVOKE_DIRECT_RANGE),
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

internal object StartReplyStubFingerprint : Fingerprint(
    definingClass = EXTENSION_CLASS,
    name = "startReply",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;", "Ljava/lang/String;", "Ljava/lang/String;", "Ljava/lang/Object;")
)

internal object IsSuspendedStubFingerprint : Fingerprint(
    definingClass = EXTENSION_CLASS,
    name = "isSuspended",
    returnType = "Z",
    parameters = listOf("Ljava/lang/Object;")
)

internal object GetCreatedCommentStubFingerprint : Fingerprint(
    definingClass = EXTENSION_CLASS,
    name = "getCreatedComment",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;")
)

internal object DispatchReplyEventStubFingerprint : Fingerprint(
    definingClass = EXTENSION_CLASS,
    name = "dispatchReplyEvent",
    returnType = "V",
    parameters = listOf("Ljava/lang/Object;", "Ljava/lang/Object;", "Ljava/lang/String;")
)
