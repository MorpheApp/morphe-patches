/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6935
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.search

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patches.reddit.layout.bottombar.TEXT_COMPOSABLE_CALL
import com.android.tools.smali.dexlib2.Opcode

internal object HomeSearchBarHintFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        resourceLiteral(ResourceType.DRAWABLE, "icon_brand_full_color"),
        // TextStyle.copy() sets the hint color and inherits the font size.
        methodCall(opcode = Opcode.INVOKE_STATIC_RANGE, returnType = "L"),
        TEXT_COMPOSABLE_CALL
    )
)

// Inside TextStyle.copy(), reads the font size of the style if the default is used.
internal object HintFontSizeFingerprint : Fingerprint(
    filters = listOf(
        literal(FONT_SIZE_DEFAULT_BIT),
        opcode(Opcode.IF_EQZ, MatchAfterWithin(3)),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", location = MatchAfterWithin(3)),
        fieldAccess(opcode = Opcode.IGET_WIDE, type = "J", location = MatchAfterWithin(3))
    )
)

internal object HomeSearchBarFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        literal(24f), // Corner radius.
        methodCall(parameters = listOf("I"), returnType = "V"),
        // Selects a solid outline instead of a gradient. The same register later skips the gradient glow.
        opcode(Opcode.IF_NEZ, MatchAfterWithin(4)),
        opcode(Opcode.NEW_INSTANCE, MatchAfterWithin(3)),
        methodCall(definingClass = "Ljava/util/Arrays;", name = "asList"),
        methodCall(parameters = emptyList(), returnType = "J"),
        opcode(Opcode.MOVE_RESULT_WIDE, MatchAfterImmediately()),
        literal(48f), // Height.
        literal(8f), // Padding around the logo and hint.
        literal(32f), // Logo size.
        resourceLiteral(ResourceType.DRAWABLE, "icon_brand_full_color")
    )
)

// 2026.10.0 reads dimensions from fields and always draws a two-color gradient.
internal object HomeSearchBarLegacyFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        methodCall(parameters = emptyList(), returnType = "J"),
        opcode(Opcode.MOVE_RESULT_WIDE, MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.SGET_WIDE, type = "J", location = MatchAfterWithin(4)),
        literal(0.4f), // Glow alpha.
        fieldAccess(opcode = Opcode.SGET, type = "F"), // Height, halved for the corner radius.
        opcode(Opcode.DIV_FLOAT, MatchAfterWithin(3)),
        fieldAccess(opcode = Opcode.SGET, type = "F"), // Height.
        literal(8), // Padding around the logo and hint.
        opcode(Opcode.INT_TO_FLOAT, MatchAfterWithin(5)),
        fieldAccess(opcode = Opcode.SGET, type = "F"), // Logo size.
        resourceLiteral(ResourceType.DRAWABLE, "icon_brand_full_color")
    )
)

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
