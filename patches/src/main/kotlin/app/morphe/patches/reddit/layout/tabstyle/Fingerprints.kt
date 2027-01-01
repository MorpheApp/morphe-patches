/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7389
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.tabstyle

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

internal const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/TabStylePatch;"

/**
 * Indicator drawn under the selected tab in Compose design-system tab rows.
 */
internal object TabIndicatorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("I", "L", "L", "Z"),
    filters = listOf(
        literal(1.0f),
        methodCall(opcode = Opcode.INVOKE_STATIC, parameters = listOf("L", "F")),
        literal(2.0f),
        methodCall(opcode = Opcode.INVOKE_STATIC, parameters = listOf("L", "F")),
        methodCall(opcode = Opcode.INVOKE_STATIC, parameters = listOf("F"), returnType = "L"),
        methodCall(opcode = Opcode.INVOKE_STATIC, parameters = listOf("L", "J", "L"), returnType = "L")
    ),
    custom = { _, classDef -> classDef.type.startsWith("Lcom/reddit/ui/compose/ds/") }
)

/**
 * toString of the tab geometry item holding tab and indicator bounds.
 */
internal object TabBoundsToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("Item(left="),
        string(", indicatorLeft="),
        string(", indicatorWidth=")
    )
)

/**
 * Constructor of the tab geometry item (left, width, height, indicatorLeft, indicatorWidth).
 */
internal object TabBoundsConstructorFingerprint : Fingerprint(
    classFingerprint = TabBoundsToStringFingerprint,
    name = "<init>",
    returnType = "V",
    parameters = listOf("F", "F", "F", "F", "F")
)

/**
 * Compose design-system tab item composable.
 */
internal object TabFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(
        "Landroidx/compose/runtime/internal/a;",
        "Lkotlin/jvm/functions/Function0;",
        "L",
        "Z",
        "Z",
        "Lcom/reddit/ui/compose/ds/TabSize;",
        "Lkotlin/jvm/functions/Function2;",
        "Lkotlin/jvm/functions/Function2;",
        "L",
        "Ljava/lang/String;",
        "L",
        "L",
        "I",
        "I"
    ),
    filters = listOf(
        methodCall(opcode = Opcode.INVOKE_STATIC, parameters = listOf("J", "L"), returnType = "L"),
        methodCall(name = "<init>", opcode = Opcode.INVOKE_DIRECT_RANGE)
    )
)
