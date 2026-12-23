/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.shared

import app.morphe.util.insertLiteralOverride

/**
 * Overrides the feature flags of the modern related video overlay, which is broken
 * if the app is changed to show the related videos of an older layout.
 *
 * @param methodDescriptor Static extension method with a boolean parameter, which returns a boolean.
 */
internal fun overrideRelatedVideoOverlay(methodDescriptor: String) {
    listOf(
        ModernRelateVideoOverlayFingerprint,
        RelateVideoOverlayLayoutParamFingerprint
    ).forEach { fingerprint ->
        fingerprint.clearMatch()
        fingerprint.matchAll().forEach {
            it.method.insertLiteralOverride(
                it.instructionMatches.first().index,
                methodDescriptor
            )
        }
    }
}
