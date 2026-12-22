/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6804
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.pinnedposts

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.Opcode

/**
 * toString() of a feed element with a list of mod action indicators, such as the pinned indicator.
 *
 * The indicator list is the field appended right after the label. It is the last field loaded
 * before StringBuilder.append() or the helper method that R8 outlined the appends into.
 * Some app versions load the field appended before the label after the label too.
 */
internal fun modActionIndicatorsToStringFingerprint(element: String) = Fingerprint(
    name = "toString",
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("$element(linkId="),
        string(", modActionIndicators="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/util/List;",
            location = MatchAfterWithin(6)
        ),
        methodCall(location = MatchAfterImmediately())
    )
)

/**
 * RedditPinnedPostsUseCase.getPinnedPostsElement(), which returns no pinned posts section
 * if the list of pinned posts is empty.
 */
internal object PinnedPostsElementFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    parameters = listOf(
        "Ljava/util/List;",
        "Ljava/lang/String;",
        "Ljava/lang/Boolean;",
        "Lkotlin/coroutines/jvm/internal/ContinuationImpl;"
    ),
    filters = listOf(
        methodCall(smali = "Ljava/util/List;->isEmpty()Z"),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        string("pinned_posts_")
    )
)
