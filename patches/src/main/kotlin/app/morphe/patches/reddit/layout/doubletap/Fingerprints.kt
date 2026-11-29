/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5570
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.doubletap

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import app.morphe.patches.reddit.misc.feed.FeedContextToStringFingerprint
import com.android.tools.smali.dexlib2.Opcode

/**
 * Feed vote button click, which sends OnVoteClicked to the onEvent function of the feed context.
 * Reads the fields of the score bar in this order: link id, vote, promoted, unique id, identifier.
 */
internal object VoteButtonClickFingerprint : Fingerprint(
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = { FeedContextToStringFingerprint.classDef.type },
            type = "Lkotlin/jvm/functions/Function1;"
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Ljava/lang/String;",
            location = MatchAfterWithin(6)
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Lcom/reddit/domain/model/vote/VoteDirection;",
            location = MatchAfterWithin(6)
        ),
        fieldAccess(
            opcode = Opcode.IGET_BOOLEAN,
            location = MatchAfterWithin(6)
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Ljava/lang/String;",
            location = MatchAfterWithin(6)
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            location = MatchAfterWithin(6)
        ),
        newInstance(
            type = "Lcom/reddit/feeds/ui/events/OnVoteClicked;",
            location = MatchAfterWithin(6)
        ),
        methodCall(
            definingClass = "Lcom/reddit/feeds/ui/events/OnVoteClicked;",
            name = "<init>",
            location = MatchAfterWithin(6)
        )
    )
)

/**
 * Constructor of the score bar model. Matched against the score bar class.
 */
internal object ScoreBarConstructorFingerprint : Fingerprint(
    name = "<init>",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Lcom/reddit/domain/model/vote/VoteDirection;"
        ),
        opcode(Opcode.RETURN_VOID)
    )
)

/**
 * Constructor of the feed context, which sets the onEvent function that receives all feed events.
 */
internal object FeedContextConstructorFingerprint : Fingerprint(
    classFingerprint = FeedContextToStringFingerprint,
    name = "<init>",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Lkotlin/jvm/functions/Function1;"
        )
    )
)

internal object PostTransitionParamsToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("PostTransitionParams(postBounds="),
        string(", postMediaBounds=")
    )
)

internal object OnClickLinkConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/feeds/ui/events/OnClickLink;",
    name = "<init>",
    filters = listOf(
        // Link id.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;"
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Lcom/reddit/ads/analytics/ClickLocation;"
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { PostTransitionParamsToStringFingerprint.classDef.type }
        )
    )
)

internal object OnClickImageConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/feeds/ui/events/OnClickImage;",
    name = "<init>",
    filters = listOf(
        // Link id.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;"
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { PostTransitionParamsToStringFingerprint.classDef.type }
        )
    )
)

internal object OnClickGalleryImageConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/feeds/ui/events/OnClickGalleryImage;",
    name = "<init>",
    filters = listOf(
        // Link id.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;"
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { PostTransitionParamsToStringFingerprint.classDef.type }
        )
    )
)
