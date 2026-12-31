/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7395
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.searchsections.foryou

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.methodCall
import app.morphe.patcher.string

/**
 * Maps a 'SearchTypeaheadList' GraphQL element to a group of search suggestions.
 */
internal object SearchTypeaheadListMapperFingerprint : Fingerprint(
    filters = listOf(
        string("SearchTypeaheadList"),
        // Suggestions of the group.
        methodCall(
            smali = "Ljava/util/ArrayList;-><init>()V",
            location = MatchAfterWithin(20)
        ),
        string("SearchTypeaheadListDefaultPresentation"),
        // Presentation of the group. The first parameter is the title,
        // and newer app versions have a second parameter.
        methodCall(
            name = "<init>",
            location = MatchAfterWithin(25)
        )
    )
)
