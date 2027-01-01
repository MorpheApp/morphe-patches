/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7389
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.postbuttonstyle

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patches.reddit.layout.post.PostActionBarTagsFingerprint
import app.morphe.patches.reddit.layout.postbuttons.ActionBarButtonFingerprint
import app.morphe.patches.reddit.layout.postbuttons.ActionBarVoteButtonsFingerprint
import app.morphe.patches.reddit.misc.compose.RoundedCornerShapeToStringFingerprint
import app.morphe.patches.reddit.misc.version.is_2026_52_0_or_greater
import com.android.tools.smali.dexlib2.Opcode

internal const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/PostButtonStylePatch;"

internal const val ACTION_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/PostButtonStylePatch$ActionBarAction;"

private val roundedCornerShapeType
    get() = RoundedCornerShapeToStringFingerprint.originalClassDef.type

/**
 * Post action bar row with the 6dp spacing calls between buttons.
 */
internal object PostActionBarSpacingFingerprint : Fingerprint(
    classFingerprint = PostActionBarTagsFingerprint,
    returnType = "V",
    parameters = listOf("L", "L", "L", "L", "L", "L", "L", "I"),
    filters = listOf(
        literal(6f),
        methodCall(opcode = Opcode.INVOKE_STATIC, parameters = listOf("L", "F"), returnType = "L"),
        methodCall(opcode = Opcode.INVOKE_STATIC, parameters = listOf("L", "F"), returnType = "L"),
        methodCall(opcode = Opcode.INVOKE_STATIC, parameters = listOf("L", "F"), returnType = "L"),
        methodCall(opcode = Opcode.INVOKE_STATIC, parameters = listOf("L", "F"), returnType = "L")
    )
)

/**
 * Action bar button composable calling the design system button draw method.
 */
internal object ActionBarButtonDrawCallFingerprint : Fingerprint(
    definingClass = { ActionBarButtonFingerprint.originalMethod.definingClass },
    returnType = { "V" },
    parameters = { ActionBarButtonFingerprint.originalMethod.parameterTypes.map { it.toString() } },
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_STATIC_RANGE,
            parameters = listOf(
                "Lkotlin/jvm/functions/Function0;",
                "L",
                "Lkotlin/jvm/functions/Function2;",
                "Lkotlin/jvm/functions/Function2;",
                "Z",
                "L",
                "Lcom/reddit/ui/compose/ds/ContentActionButtonSize;",
                "Lcom/reddit/ui/compose/ds/ContentActionButtonAppearance;",
                "Ljava/lang/String;",
                "L",
                "I",
                "I"
            ),
            returnType = "V"
        )
    )
)

/**
 * Action bar vote buttons composable calling the design system vote buttons draw method.
 */
internal object ActionBarVoteButtonsDrawCallFingerprint : Fingerprint(
    definingClass = { ActionBarVoteButtonsFingerprint.originalMethod.definingClass },
    returnType = { "V" },
    parameters = { ActionBarVoteButtonsFingerprint.originalMethod.parameterTypes.map { it.toString() } },
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_STATIC_RANGE,
            parameters = listOf(
                "Lcom/reddit/ui/compose/ds/VoteButtonDirection;",
                "Lkotlin/jvm/functions/Function1;",
                "L",
                "Lkotlin/jvm/functions/Function2;",
                "Lkotlin/jvm/functions/Function2;",
                "Lkotlin/jvm/functions/Function2;",
                "Z",
                "Lcom/reddit/ui/compose/ds/VoteButtonGroupSize;",
                "Lcom/reddit/ui/compose/ds/VoteButtonGroupAppearance;",
                "Z",
                "Z",
                "L",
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
 * Design system content action button draw method.
 */
internal object ButtonDrawFingerprint : Fingerprint(
    definingClass = {
        ActionBarButtonDrawCallFingerprint.instructionMatches.first().methodReference.definingClass
    },
    returnType = { "V" },
    parameters = {
        ActionBarButtonDrawCallFingerprint.instructionMatches.first()
            .methodReference.parameterTypes.map { it.toString() }
    },
    filters = listOf(
        fieldAccess(opcode = Opcode.SGET_OBJECT, type = { roundedCornerShapeType }),
        methodCall(
            opcode = Opcode.INVOKE_STATIC_RANGE,
            parameters = listOf("L", "L", "F", "J", "L", "Lkotlin/jvm/functions/Function2;", "L", "I", "I"),
            returnType = "V"
        )
    )
)

/**
 * Design system vote button group draw method.
 */
internal object VoteDrawFingerprint : Fingerprint(
    definingClass = {
        ActionBarVoteButtonsDrawCallFingerprint.instructionMatches.first().methodReference.definingClass
    },
    returnType = { "V" },
    parameters = {
        val base = ActionBarVoteButtonsDrawCallFingerprint.instructionMatches.first()
            .methodReference.parameterTypes.map { it.toString() }
        if (is_2026_52_0_or_greater) {
            base
        } else {
            // 2026.40 to 2026.51 forward to an overload with an extra Z after the second icon parameter.
            base.toMutableList().apply { add(13, "Z") }
        }
    },
    filters = listOf(
        fieldAccess(opcode = Opcode.SGET_OBJECT, type = { roundedCornerShapeType }),
        methodCall(opcode = Opcode.INVOKE_STATIC, parameters = listOf("L", "J", "L"), returnType = "L"),
        methodCall(opcode = Opcode.INVOKE_STATIC, parameters = listOf("L", "F", "J", "L"), returnType = "L")
    )
)

internal object NewShapeFingerprint : Fingerprint(
    definingClass = EXTENSION_CLASS,
    name = "newShape",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("F", "F", "F", "F")
)
