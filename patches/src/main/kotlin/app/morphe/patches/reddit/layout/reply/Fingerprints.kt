/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5568
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.reply

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

internal const val QUOTE_EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/FullScreenReplyQuotePatch;"

/**
 * Selectable text with a quote action: (text, quote action, modifier, style, color, composer,
 * changed, defaults).
 */
private val selectableTextParameters = listOf(
    "Ljava/lang/String;",
    "Lkotlin/jvm/functions/Function1;",
    "L",
    "L",
    "J",
    "L",
    "I",
    "I"
)

/**
 * Post and comment preview of the full-screen reply editor. 2026.37.0+
 */
internal object ReplyPreviewFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        string("composer_post_body_text_tag"),
        // Post text.
        methodCall(returnType = "V", parameters = selectableTextParameters),
        // Text of the comment that is replied to.
        methodCall(returnType = "V", parameters = selectableTextParameters)
    )
)

/**
 * Creates the quote icon of the Reddit icon set.
 */
internal object QuoteIconFingerprint : Fingerprint(
    name = "<clinit>",
    filters = listOf(
        resourceLiteral(ResourceType.DRAWABLE, "icon_quote_start"),
        fieldAccess(opcode = Opcode.SPUT_OBJECT, location = MatchAfterWithin(5))
    )
)

private object ButtonStyleToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("Secondary"),
        string("Bordered")
    )
)

/**
 * Creates the button styles. toString returns "Secondary" for the style with id 6.
 * 2026.49.0+
 */
internal object ButtonStyleSecondaryFingerprint : Fingerprint(
    classFingerprint = ButtonStyleToStringFingerprint,
    name = "<clinit>",
    filters = listOf(
        literal(6),
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            definingClass = "this",
            name = "<init>",
            parameters = listOf("I"),
            location = MatchAfterWithin(5)
        ),
        fieldAccess(
            opcode = Opcode.SPUT_OBJECT,
            definingClass = "this",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * Creates the button styles. toString returns "Secondary" for the style with id 7.
 * Before 2026.49.0, which removed the Brand style.
 */
internal object ButtonStyleSecondaryLegacyFingerprint : Fingerprint(
    classFingerprint = ButtonStyleToStringFingerprint,
    name = "<clinit>",
    filters = listOf(
        literal(7),
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            definingClass = "this",
            name = "<init>",
            parameters = listOf("I"),
            location = MatchAfterWithin(5)
        ),
        fieldAccess(
            opcode = Opcode.SPUT_OBJECT,
            definingClass = "this",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * Button composable of the Reddit design system.
 */
internal object ButtonFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(
        "Lkotlin/jvm/functions/Function0;", // Click action.
        "L", // Modifier.
        "Lkotlin/jvm/functions/Function2;", // Content.
        "Lkotlin/jvm/functions/Function2;", // Leading icon.
        "Z",
        "Z",
        "Lkotlin/jvm/functions/Function2;",
        "Lkotlin/jvm/functions/Function2;",
        "L",
        "L", // Style.
        "Lcom/reddit/ui/compose/ds/ButtonSize;",
        "Ljava/lang/String;",
        "Ljava/lang/String;",
        "L", // Composer.
        "I",
        "I",
        "I" // Defaults.
    )
)

/**
 * Text composable of the Reddit design system.
 */
internal object TextFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(
        "Ljava/lang/String;",
        "L",
        "J",
        "J",
        "L",
        "L",
        "L",
        "J",
        "L",
        "I",
        "J",
        "I",
        "Z",
        "I",
        "I",
        "Lkotlin/jvm/functions/Function1;",
        "L",
        "L", // Composer.
        "I",
        "I",
        "I" // Defaults.
    )
)

internal object DrawQuoteIconFingerprint : Fingerprint(
    definingClass = QUOTE_EXTENSION_CLASS,
    name = "drawQuoteIcon",
    returnType = "V",
    parameters = listOf("Ljava/lang/Object;")
)

internal object DrawTextFingerprint : Fingerprint(
    definingClass = QUOTE_EXTENSION_CLASS,
    name = "drawText",
    returnType = "V",
    parameters = listOf("Ljava/lang/String;", "Ljava/lang/Object;")
)

internal object DrawButtonFingerprint : Fingerprint(
    definingClass = QUOTE_EXTENSION_CLASS,
    name = "drawButton",
    returnType = "V",
    parameters = listOf(
        "Ljava/lang/Object;",
        "Ljava/lang/Object;",
        "Ljava/lang/Object;",
        "Ljava/lang/Object;",
        "Ljava/lang/Object;"
    )
)
