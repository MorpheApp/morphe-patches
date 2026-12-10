/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6212
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.subredditfilter

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.string
import app.morphe.patches.reddit.shared.feedElementFieldFilters
import app.morphe.patches.reddit.shared.feedElementToStringFingerprint
import com.android.tools.smali.dexlib2.Opcode

internal object PostTitleElementToStringFingerprint : Fingerprint(
    name = "toString",
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("PostTitleElement(linkId=")
    )
)

/**
 * The public link id method of the base class of all feed elements,
 * which is the superclass of [PostTitleElementToStringFingerprint].
 */
internal object FeedElementGetLinkIdFingerprint : Fingerprint(
    definingClass = { PostTitleElementToStringFingerprint.originalClassDef.superclass!! },
    name = "getLinkId",
    returnType = { "Ljava/lang/String;" },
    parameters = { emptyList() }
)

/**
 * Main constructor of the feed element of a post, which holds the elements the post shows.
 * It sets the link id and then the child elements.
 */
internal object PostElementConstructorFingerprint : Fingerprint(
    classFingerprint = feedElementToStringFingerprint("PostElement"),
    name = "<init>",
    filters = listOf(
        // Link id.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;"
        ),
        // Children.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Main constructor of the post metadata header. The header holds the author name and the
 * details, which are the subreddit name prefixed with r/ in feeds such as Home, Popular and Search.
 */
internal object MetadataHeaderElementConstructorFingerprint : Fingerprint(
    classFingerprint = feedElementToStringFingerprint("MetadataHeaderElement"),
    name = "<init>",
    filters = feedElementFieldFilters() + listOf(
        // Created at.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterWithin(3)
        ),
        // Created at accessibility label.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterWithin(3)
        ),
        // Author name.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterWithin(3)
        ),
        // Should show author.
        fieldAccess(
            opcode = Opcode.IPUT_BOOLEAN,
            definingClass = "this",
            location = MatchAfterWithin(3)
        ),
        // Details, which contain the community name prefixed with r/ in feeds such as Home, Popular and Search.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterWithin(3)
        )
    )
)

/**
 * Post of the classic feed layout, which has its own subreddit name field.
 */
internal object ClassicPostElementSubredditNameFingerprint : Fingerprint(
    classFingerprint = feedElementToStringFingerprint("ClassicPostElement"),
    name = "<init>",
    filters = feedElementFieldFilters() + listOf(
        // Icon path.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterWithin(3)
        ),
        // Color.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            location = MatchAfterWithin(3)
        ),
        // Subreddit name.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterWithin(3)
        )
    )
)
