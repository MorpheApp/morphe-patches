/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7245
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.postcardstyle

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.InstructionLocation.MatchBeforeAnywhere
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import app.morphe.patches.reddit.layout.flair.FeedPostSectionToStringFingerprint
import app.morphe.patches.reddit.layout.fullwidth.YouTubeVideoSectionToStringFingerprint
import app.morphe.patches.reddit.layout.navigation.COMPOSABLE_LAMBDA_TYPE
import com.android.tools.smali.dexlib2.Opcode

internal const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/PostCardStylePatch;"

/**
 * Post unit composable of FeedPostSection, matching the first section loop after "_unit".
 */
internal object FeedPostSectionUnitFingerprint : Fingerprint(
    classFingerprint = FeedPostSectionToStringFingerprint,
    returnType = "V",
    parameters = listOf("L", "L", "L", "Lkotlin/jvm/functions/Function0;", "L", "L", "L", "L", "I"),
    filters = listOf(
        // [0] "_unit"
        string("_unit"),
        // [1] own-section flag, immediately before the sections list field read on this
        fieldAccess(
            opcode = Opcode.IGET_BOOLEAN,
            definingClass = "this",
            type = "Z"
        ),
        // [2] sections list field on this
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = MatchAfterWithin(3)
        ),
        // [3] Iterator.hasNext()
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            definingClass = "Ljava/util/Iterator;",
            name = "hasNext",
            parameters = listOf(),
            returnType = "Z"
        ),
        // [4] Iterator.next()
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            definingClass = "Ljava/util/Iterator;",
            name = "next",
            parameters = listOf(),
            returnType = "Ljava/lang/Object;"
        ),
        // [5] check-cast of the section item
        opcode(Opcode.CHECK_CAST, location = MatchAfterWithin(4)),
        // [6] section key getter: () -> String
        methodCall(
            opcodes = listOf(Opcode.INVOKE_INTERFACE, Opcode.INVOKE_INTERFACE_RANGE),
            parameters = listOf(),
            returnType = "Ljava/lang/String;",
            location = MatchAfterWithin(5)
        ),
        // [7] Modifier.alpha(modifier, alpha)
        methodCall(
            opcodes = listOf(Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE),
            parameters = listOf("L", "F"),
            returnType = "L"
        ),
        // [8] move-result-object after Modifier.alpha
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        // [9] section draw call: (context, composer, flags) -> void
        methodCall(
            opcodes = listOf(Opcode.INVOKE_INTERFACE, Opcode.INVOKE_INTERFACE_RANGE),
            parameters = listOf("L", "L", "I"),
            returnType = "V"
        )
    )
)

/**
 * YouTube video section composable in a feed post. Matched in finalize so it also works
 * after Full width feed media replaces the rounding calls.
 */
internal object YoutubeVideoSectionFingerprint : Fingerprint(
    classFingerprint = YouTubeVideoSectionToStringFingerprint,
    returnType = "V",
    filters = listOf(
        // [0] 16dp side padding
        literal(16.0f),
        // [1] horizontal padding call (widened for Full width feed media's inserted hook)
        methodCall(
            parameters = listOf("L", "F", "F", "I"),
            returnType = "L",
            location = MatchAfterWithin(6)
        ),
        // [2] first rounding call (or FullWidthFeedMediaPatch.applyMediaShape)
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("L"),
            returnType = "L",
            location = MatchAfterWithin(4)
        ),
        // [3] move-result-object after first rounding call
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        // [4] 32dp total horizontal inset used for width and height
        literal(32.0f),
        // [5] second rounding call (or FullWidthFeedMediaPatch.applyMediaShape)
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("L"),
            returnType = "L"
        ),
        // [6] move-result-object after second rounding call
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        // [7] "post_youtube_play_icon"
        string("post_youtube_play_icon", location = MatchAfterWithin(5))
    )
)

private object FbpHorizontalPagerClassFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/fullbleedplayer/ui/composables/",
    filters = listOf(
        string("fbp_horizontal_pager")
    )
)

/**
 * Media viewer horizontal pager theme wrapper that applies dark colors to a composable lambda.
 */
internal object DarkThemeWrapperFingerprint : Fingerprint(
    classFingerprint = FbpHorizontalPagerClassFingerprint,
    returnType = "V",
    filters = listOf(
        // [0] composable key for the dark theme wrapper block
        literal(-0x19a5586f),
        // [1] rememberComposableLambda(key, block, composer)
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("I", "L", "L"),
            returnType = COMPOSABLE_LAMBDA_TYPE,
            location = MatchAfterImmediately()
        ),
        // [2] theme wrapper: (Colors, ..., ComposableLambda, Composer, I, I) -> void
        methodCall(
            opcodes = listOf(Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE),
            parameters = listOf("L", "L", "L", "L", COMPOSABLE_LAMBDA_TYPE, "L", "I", "I"),
            returnType = "V",
            location = MatchAfterWithin(10)
        ),
        // [3] darkColors(composer) -> Colors
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("L"),
            returnType = "L",
            location = MatchBeforeAnywhere()
        )
    )
)

internal object KotlinUnitClassFingerprint : Fingerprint(
    definingClass = "Lkotlin/Unit;",
    name = "<clinit>",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.SPUT_OBJECT,
            definingClass = "this",
            type = "Lkotlin/Unit;"
        )
    )
)

internal object DarkColorsFingerprint : Fingerprint(
    definingClass = EXTENSION_CLASS,
    name = "darkColors",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;")
)

internal object WithColorsFingerprint : Fingerprint(
    definingClass = EXTENSION_CLASS,
    name = "withColors",
    returnType = "V",
    parameters = listOf(
        "Ljava/lang/Object;",
        "Ljava/lang/Object;",
        "Ljava/lang/Object;",
        "Ljava/lang/Object;",
        "Ljava/lang/Object;",
        "Ljava/lang/Object;",
        "I",
        "I"
    )
)

internal object NewComposableLambdaFingerprint : Fingerprint(
    definingClass = EXTENSION_CLASS,
    name = "newComposableLambda",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("I", "Z", "Ljava/lang/Object;")
)

internal object KotlinUnitFingerprint : Fingerprint(
    definingClass = EXTENSION_CLASS,
    name = "kotlinUnit",
    returnType = "Ljava/lang/Object;",
    parameters = listOf()
)

internal object RoundMediaFingerprint : Fingerprint(
    definingClass = EXTENSION_CLASS,
    name = "roundMedia",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;")
)
