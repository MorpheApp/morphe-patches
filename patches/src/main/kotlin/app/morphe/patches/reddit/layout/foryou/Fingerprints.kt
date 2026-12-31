/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7395
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.foryou

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.methodCall
import app.morphe.patcher.string

/**
 * Maps a search suggestion group to a list of children and its presentation.
 */
internal class SearchTypeaheadListFingerprint(hasCtaText: Boolean) : Fingerprint(
    filters = listOf(
        string("SearchTypeaheadList"),
        methodCall(
            smali = "Ljava/util/ArrayList;-><init>()V",
            location = MatchAfterWithin(16)
        ),
        string("SearchTypeaheadListDefaultPresentation"),
        // The first constructor argument is the title. Newer versions also pass CTA text.
        methodCall(
            name = "<init>",
            parameters = if (hasCtaText) {
                listOf("Ljava/lang/String;", "Ljava/lang/String;")
            } else {
                listOf("Ljava/lang/String;")
            },
            location = MatchAfterWithin(24)
        ),
        string("SearchTypeaheadListCollapsiblePresentation")
    )
)
