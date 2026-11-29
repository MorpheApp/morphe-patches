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

internal object ReplyPreviewFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        string("composer_post_body_expand_header_tag"),
        methodCall(
            returnType = "V",
            parameters = listOf("L", "Ljava/lang/String;", "L", "J", "Z", "L", "I", "I")
        ),
        string("composer_post_body_text_tag"),
        methodCall(
            returnType = "V",
            parameters = listOf(
                "Ljava/lang/String;",
                "Lkotlin/jvm/functions/Function1;",
                "L",
                "L",
                "J",
                "L",
                "I",
                "I"
            )
        ),
        methodCall(
            returnType = "V",
            parameters = listOf(
                "Ljava/lang/String;",
                "Lkotlin/jvm/functions/Function1;",
                "L",
                "L",
                "J",
                "L",
                "I",
                "I"
            )
        )
    )
)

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
    filters = listOf(
        string("Secondary"),
        string("Bordered")
    )
)

internal object ButtonStyleSecondaryFingerprint : Fingerprint(
    classFingerprint = ButtonStyleToStringFingerprint,
    name = "<clinit>",
    filters = listOf(
        literal(7),
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            definingClass = "this",
            name = "<init>",
            parameters = listOf("I"),
            location = MatchAfterWithin(3)
        ),
        fieldAccess(
            opcode = Opcode.SPUT_OBJECT,
            definingClass = "this",
            location = MatchAfterWithin(3)
        )
    )
)

internal object RedditButtonFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(
        "Lkotlin/jvm/functions/Function0;",
        "L",
        "Lkotlin/jvm/functions/Function2;",
        "Lkotlin/jvm/functions/Function2;",
        "Z",
        "Z",
        "Lkotlin/jvm/functions/Function2;",
        "Lkotlin/jvm/functions/Function2;",
        "L",
        "L",
        "Lcom/reddit/ui/compose/ds/ButtonSize;",
        "Ljava/lang/String;",
        "Ljava/lang/String;",
        "L",
        "I",
        "I",
        "I"
    )
)

internal object TextCallSiteFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.STRING, "pro_landing_sign_up_cta"),
        methodCall(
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
                "L",
                "I",
                "I",
                "I"
            )
        )
    )
)

internal object GetQuoteIconFingerprint : Fingerprint(
    definingClass = QUOTE_EXTENSION_CLASS,
    name = "getQuoteIcon",
    returnType = "Ljava/lang/Object;",
    parameters = listOf()
)

internal object GetEmptyModifierFingerprint : Fingerprint(
    definingClass = QUOTE_EXTENSION_CLASS,
    name = "getEmptyModifier",
    returnType = "Ljava/lang/Object;",
    parameters = listOf()
)

internal object DrawIconFingerprint : Fingerprint(
    definingClass = QUOTE_EXTENSION_CLASS,
    name = "drawIcon",
    returnType = "V",
    parameters = listOf("Ljava/lang/Object;", "Ljava/lang/Object;", "Ljava/lang/Object;")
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
