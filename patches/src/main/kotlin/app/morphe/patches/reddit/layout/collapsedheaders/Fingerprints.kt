/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5804
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.collapsedheaders

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * Constructor of the collapsing top app bar state, used by profile and custom feed pages.
 * The parameter is if the header starts expanded.
 */
internal object TopAppBarStateConstructorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    parameters = listOf("Z"),
    filters = listOf(
        literal(1.0f),
        // Empty range of the header height. Another class with the same constructor
        // in 2026.50.0+ has no range.
        fieldAccess(opcode = Opcode.SGET_OBJECT)
    )
)

/**
 * Collapses the community header when the user is subscribed and is not a moderator.
 */
internal object SubredditHeaderCollapseFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/screens/pager/v2/SubredditPagerViewModel;",
    returnType = "V",
    filters = listOf(
        methodCall(definingClass = "Lcom/reddit/domain/model/Subreddit;", name = "getUserIsSubscriber"),
        methodCall(
            definingClass = "Lkotlin/jvm/internal/Intrinsics;",
            name = "areEqual",
            location = MatchAfterWithin(5)
        ),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        methodCall(
            definingClass = "Lcom/reddit/domain/model/Subreddit;",
            name = "getUserIsModerator",
            location = MatchAfterWithin(5)
        ),
        methodCall(
            definingClass = "Lkotlin/jvm/internal/Intrinsics;",
            name = "areEqual",
            location = MatchAfterWithin(5)
        ),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately())
    )
)
