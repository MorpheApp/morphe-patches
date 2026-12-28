/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7240
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.blockedcomments

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.instanceOf
import app.morphe.patcher.string
import app.morphe.patches.reddit.misc.collapsedcomments.COMMENT_CLASS
import com.android.tools.smali.dexlib2.Opcode

private const val MAPPER_CLASS = "Lcom/reddit/data/model/graphql/GqlCommentToCommentDomainModelMapper;"

internal object CommentListMapperFingerprint : Fingerprint(
    definingClass = MAPPER_CLASS,
    name = "mapToDomainModels",
    returnType = "Ljava/util/List;"
)

internal object CommentListWithPostInfoMapperFingerprint : Fingerprint(
    definingClass = MAPPER_CLASS,
    name = "mapToDomainModelsWithPostInfo",
    returnType = "Ljava/util/List;"
)

/**
 * Creates the comment of a deleted comment the server sent without an id.
 */
internal object DeletedCommentMapperFingerprint : Fingerprint(
    definingClass = MAPPER_CLASS,
    name = "mapDeletedFragment",
    returnType = COMMENT_CLASS
)

/**
 * Event of a tap on a link in a comment.
 */
internal object LinkClickToStringFingerprint : Fingerprint(
    name = "toString",
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("LinkClick(rtLink="),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this")
    )
)

internal object RichTextLinkToStringFingerprint : Fingerprint(
    name = "toString",
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("RichTextLink(displayText="),
        // Display text.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/lang/String;"),
        // Url.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * The handler of comment events, which opens tapped links.
 */
internal fun commentLinkHandlerFingerprint(linkClickClass: String) = Fingerprint(
    definingClass = "Lcom/reddit/comments/events/handler/",
    returnType = "Ljava/lang/Object;",
    filters = listOf(
        checkCast("Landroid/content/Context;"),
        // Result of the method if there is no context. The class is kotlin.Unit, which is obfuscated in old versions.
        fieldAccess(opcode = Opcode.SGET_OBJECT, location = MatchAfterWithin(2)),
        instanceOf(linkClickClass)
    )
)
