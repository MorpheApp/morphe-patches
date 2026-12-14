/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.misc.extension.hooks

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.string
import app.morphe.patches.all.misc.extension.ExtensionHook
import app.morphe.patches.youtube.shared.YouTubeActivityOnCreateFingerprint

/**
 * onCreate of the base Application class.
 *
 * Does _not_ resolve to the YouTube main activity.
 * Required as some hooked code runs before the main activity is launched.
 *
 * Matches the process names instead of the "Application.onCreate" trace string,
 * because 21.49+ moved the trace code into a method of a class that is not a Context.
 */
internal object YouTubeApplicationInitFingerprint : Fingerprint(
    name = "onCreate",
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        string(":leakcanary"),
        string(":primes_lifeboat")
    )
)

internal val applicationInitHook = ExtensionHook(YouTubeApplicationInitFingerprint)
internal val applicationInitOnCreateHook = ExtensionHook(YouTubeActivityOnCreateFingerprint)
