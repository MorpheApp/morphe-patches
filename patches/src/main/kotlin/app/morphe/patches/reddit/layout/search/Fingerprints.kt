/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6935
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.search

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.methodCall
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral

/**
 * Composable of the home feed search bar, which draws the Reddit logo before the search hint.
 */
internal object HomeSearchBarLogoFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        resourceLiteral(ResourceType.DRAWABLE, "icon_brand_full_color"),
        // Image(painter, contentDescription, modifier, alignment, contentScale, alpha, colorFilter,
        // composer, changed, default). Compose adds the last three parameters.
        methodCall(
            parameters = listOf(
                "Landroidx/compose/ui/graphics/painter/",
                "Ljava/lang/String;",
                "L",
                "L",
                "L",
                "F",
                "L",
                "L",
                "I",
                "I"
            ),
            returnType = "V"
        )
    )
)

/**
 * Composable of the post screen search bar, which draws the Reddit logo before the search hint.
 * Does not exist before 2026.44.0.
 */
internal object PostSearchBarLogoFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        resourceLiteral(ResourceType.DRAWABLE, "icon_global_search_snoo"),
        // Same Image composable as the home feed search bar.
        methodCall(
            parameters = listOf(
                "Landroidx/compose/ui/graphics/painter/",
                "Ljava/lang/String;",
                "L",
                "L",
                "L",
                "F",
                "L",
                "L",
                "I",
                "I"
            ),
            returnType = "V"
        )
    )
)
