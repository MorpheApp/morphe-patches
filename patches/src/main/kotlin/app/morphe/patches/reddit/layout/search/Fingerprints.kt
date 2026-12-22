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
import com.android.tools.smali.dexlib2.Opcode

/**
 * Composable of a search bar, which draws the Reddit logo before the search hint.
 */
internal sealed class SearchBarLogoFingerprint(drawableName: String) : Fingerprint(
    returnType = "V",
    filters = listOf(
        resourceLiteral(ResourceType.DRAWABLE, drawableName),
        // Image(painter, contentDescription, modifier, alignment, contentScale, alpha, colorFilter,
        // composer, changed, default). Compose adds the last three parameters.
        methodCall(
            opcode = Opcode.INVOKE_STATIC_RANGE,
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
 * Search bar of the home feed.
 */
internal object HomeSearchBarLogoFingerprint : SearchBarLogoFingerprint("icon_brand_full_color")

/**
 * Search bar of the post screen. Does not exist before 2026.44.0.
 */
internal object PostSearchBarLogoFingerprint : SearchBarLogoFingerprint("icon_global_search_snoo")
