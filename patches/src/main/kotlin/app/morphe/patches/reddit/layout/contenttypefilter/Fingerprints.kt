/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5615
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.contenttypefilter

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.fieldAccess
import app.morphe.patches.reddit.shared.feedElementFieldFilters
import app.morphe.patches.reddit.shared.feedElementToStringFingerprint
import com.android.tools.smali.dexlib2.Opcode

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
 * Main constructor of the feed element of a crosspost, which holds the post element of the
 * crossposted post.
 */
internal object CrosspostElementConstructorFingerprint : Fingerprint(
    classFingerprint = feedElementToStringFingerprint("CrosspostElement"),
    name = "<init>",
    filters = feedElementFieldFilters() + listOf(
        // Crossposted post.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            location = MatchAfterImmediately()
        )
    )
)
