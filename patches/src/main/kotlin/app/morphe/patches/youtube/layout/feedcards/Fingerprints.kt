/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3769
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.feedcards

import app.morphe.patcher.Fingerprint

/**
 * A resource of the elements that the app receives, such as a template. The first parameter is its name and version.
 */
internal object ResourceMetadataConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/libraries/elements/interfaces/ResourceMetadata;",
    name = "<init>",
    returnType = "V"
)
