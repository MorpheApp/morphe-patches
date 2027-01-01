/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7423
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.endoffeed

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.string

private object EndOfFeedSectionKeyFingerprint : Fingerprint(
    returnType = "Ljava/lang/String;",
    filters = listOf(string("end_of_feed_cta_"))
)

internal object EndOfFeedSectionFingerprint : Fingerprint(
    classFingerprint = EndOfFeedSectionKeyFingerprint,
    returnType = "V",
    parameters = listOf("L", "L", "I")
)
