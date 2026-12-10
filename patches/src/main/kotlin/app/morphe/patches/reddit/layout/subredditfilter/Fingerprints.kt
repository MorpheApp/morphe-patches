/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6212
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.subredditfilter

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patches.reddit.shared.feedElementFieldFilters
import app.morphe.patches.reddit.shared.feedElementToStringFingerprint
import com.android.tools.smali.dexlib2.Opcode

/**
 * Main constructor of the post header of the card view. The header shows the subreddit name
 * (details) in feeds such as Home, Popular and Search, and the author in other feeds.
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
        // Author name with prefix.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterWithin(3)
        ),
        // Strip user prefix in title.
        fieldAccess(
            opcode = Opcode.IPUT_BOOLEAN,
            definingClass = "this",
            location = MatchAfterWithin(3)
        ),
        // Details.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterWithin(3)
        )
    )
)

/**
 * Main constructor of the post of the classic feed layout, which has its own subreddit name field.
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
        // Icon background color.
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
