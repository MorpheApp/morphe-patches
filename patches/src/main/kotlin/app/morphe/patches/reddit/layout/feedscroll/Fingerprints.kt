/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3516
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.feedscroll

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

private const val POST_DETAIL_PAGER_SCREEN_CLASS =
    "Lcom/reddit/frontpage/presentation/listing/linkpager/refactor/PostDetailPagerScreen;"

/**
 * toString of the feed view state (com.reddit.feeds `Feed(sections=..., lastPostIdVisited=...)`).
 *
 * The field read right after ", lastPostIdVisited=" is a small wrapper class around the post id.
 * Its type is used to find the "last visited post id provider" that writes it.
 */
internal object FeedStateToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("Feed(sections="),
        string(", lastPostIdVisited="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = MatchAfterWithin(3)
        )
    )
)

/**
 * Setter of the "last visited post id provider", which wraps the opened post id and stores it.
 */
internal object RememberOpenedPostFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Ljava/lang/String;"),
    filters = listOf(
        newInstance(type = { FeedStateToStringFingerprint.instructionMatches.last().fieldReference.type }),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { FeedStateToStringFingerprint.instructionMatches.last().fieldReference.type }
        )
    )
)

/**
 * Copies the last visited post id from the provider into the feed state flow.
 */
internal object FeedStateCommitFingerprint : Fingerprint(
    definingClass = $$"Lcom/reddit/feeds/impl/ui/RedditFeedViewModel$createFeedViewState$1$3$1;",
    name = "invokeSuspend",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = { RememberOpenedPostFingerprint.originalClassDef.type }
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = { RememberOpenedPostFingerprint.originalClassDef.type },
            type = { FeedStateToStringFingerprint.instructionMatches.last().fieldReference.type }
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            returnType = "V",
            parameters = listOf("Ljava/lang/Object;")
        )
    )
)

/**
 * toString of the post detail pager page model, used to read its base post id.
 */
internal object PostDetailPageToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("PostDetailPage(linkId="),
        string(", basePostId="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * Primary constructor of the post detail pager screen.
 */
internal object PostDetailPagerConstructorFingerprint : Fingerprint(
    definingClass = POST_DETAIL_PAGER_SCREEN_CLASS,
    name = "<init>",
    parameters = listOf("Landroid/os/Bundle;"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            name = "<init>",
            parameters = listOf("Landroid/os/Bundle;"),
            returnType = "V"
        )
    )
)

/**
 * Updates the post detail pager's active post id and page model when the shown post changes.
 */
internal object PostDetailPagerPageChangedFingerprint : Fingerprint(
    definingClass = POST_DETAIL_PAGER_SCREEN_CLASS,
    isStatic = true,
    returnType = "V",
    parameters = listOf(POST_DETAIL_PAGER_SCREEN_CLASS, "I"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = POST_DETAIL_PAGER_SCREEN_CLASS,
            type = "Ljava/lang/String;"
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = POST_DETAIL_PAGER_SCREEN_CLASS,
            type = { PostDetailPageToStringFingerprint.originalClassDef.type }
        )
    )
)
