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
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method

/**
 * Lambda case that constructs and dispatches [OnVoteClicked] when a feed vote button is tapped.
 * Captures the feed event sink field, the score bar fields, and the [OnVoteClicked] constructor.
 */
internal object VoteButtonLambdaFingerprint : Fingerprint(
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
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
 * Constructor of the score bar UI model. Matched against the score bar class.
 */
internal object ScoreBarConstructorFingerprint : Fingerprint(
    name = "<init>",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Lcom/reddit/domain/model/vote/VoteDirection;"
        )
    )
)

/**
 * Primary constructor of the feed event sink wrapper class. Matched against the sink class.
 */
internal object SinkConstructorFingerprint : Fingerprint(
    name = "<init>",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Lkotlin/jvm/functions/Function1;"
        )
    ),
    custom = { method, _ ->
        method.parameterTypes.firstOrNull()?.toString() == "Lkotlin/jvm/functions/Function1;" &&
            !AccessFlags.SYNTHETIC.isSet(method.accessFlags)
    }
)

internal object TransitionParamsToStringFingerprint : Fingerprint(
    name = "toString",
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("PostTransitionParams(postBounds="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Landroid/graphics/RectF;",
            location = MatchAfterWithin(5)
        ),
        string(", postMediaBounds="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Landroid/graphics/RectF;",
            location = MatchAfterWithin(5)
        )
    )
)

private fun clickEventConstructorFilters(includeClickLocation: Boolean) = buildList {
    add(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;"
        )
    )
    if (includeClickLocation) {
        add(
            fieldAccess(
                opcode = Opcode.IPUT_OBJECT,
                definingClass = "this",
                type = "Lcom/reddit/ads/analytics/ClickLocation;"
            )
        )
    }
    add(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { TransitionParamsToStringFingerprint.originalClassDef }
        )
    )
}

private fun hasFirstStringParameter(method: Method) =
    method.parameterTypes.firstOrNull()?.toString() == "Ljava/lang/String;"

internal object OnClickLinkConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/feeds/ui/events/OnClickLink;",
    name = "<init>",
    filters = clickEventConstructorFilters(includeClickLocation = true),
    custom = { method, _ -> hasFirstStringParameter(method) }
)

internal object OnClickImageConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/feeds/ui/events/OnClickImage;",
    name = "<init>",
    filters = clickEventConstructorFilters(includeClickLocation = false),
    custom = { method, _ -> hasFirstStringParameter(method) }
)

internal object OnClickGalleryImageConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/feeds/ui/events/OnClickGalleryImage;",
    name = "<init>",
    filters = clickEventConstructorFilters(includeClickLocation = false),
    custom = { method, _ -> hasFirstStringParameter(method) }
)
