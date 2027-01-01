/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7381
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.titlestyle

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import app.morphe.patches.reddit.misc.version.is_2026_24_0_or_greater
import com.android.tools.smali.dexlib2.Opcode

internal const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/TitleStylePatch;"

/**
 * Typography.toString reads the text style fields in the same order across versions.
 * Indexes 8 (headingReg16) and 14 (headingBold16) are feed post titles and are not modified.
 */
internal object TypographyToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        // [0], [1] display
        string("Typography(display="),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", location = MatchAfterWithin(2)),
        // [2], [3] title1
        string(", title1="),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", location = MatchAfterWithin(2)),
        // [4], [5] title2, [6] title3
        string(", headline="),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", location = MatchAfterWithin(2)),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", location = MatchAfterWithin(2)),
        // [7], [8] headingReg16 (skip), [9] headingReg18
        string(", headingReg24="),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", location = MatchAfterWithin(2)),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", location = MatchAfterWithin(2)),
        // [10], [11] headingReg24, [12] headingReg32
        string(", headingBold12="),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", location = MatchAfterWithin(2)),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", location = MatchAfterWithin(2)),
        // [13], [14] headingBold16 (skip), [15] headingBold18
        string(", headingBold24="),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", location = MatchAfterWithin(2)),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", location = MatchAfterWithin(2)),
        // [16], [17] headingBold24, [18] headingBold32
        string(", bodyReg10="),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", location = MatchAfterWithin(2)),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", location = MatchAfterWithin(2))
    )
)

/**
 * Constructor of Typography. Parameters vary across versions so only the trailing put/return are matched.
 */
internal object TypographyConstructorFingerprint : Fingerprint(
    classFingerprint = TypographyToStringFingerprint,
    name = "<init>",
    returnType = "V",
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this"),
        opcode(Opcode.RETURN_VOID, location = MatchAfterImmediately())
    )
)

/**
 * TextStyle.toString reads the SpanStyle field on this and the fontSize field on SpanStyle.
 */
internal object TextStyleToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        // [0], [1], [2] SpanStyle field on this
        string("TextStyle(color="),
        string(", alpha="),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", location = MatchAfterWithin(8)),
        // [3], [4] fontSize field (J) on SpanStyle
        string(", fontSize="),
        fieldAccess(opcode = Opcode.IGET_WIDE, type = "J", location = MatchAfterWithin(8))
    )
)

/**
 * Static TextStyle.copy$default. 2026.10.0 has one fewer int parameter before lineHeight.
 */
internal object TextStyleCopyDefaultFingerprint : Fingerprint(
    definingClass = { TextStyleToStringFingerprint.originalClassDef.type },
    isStatic = true,
    returnType = { TextStyleToStringFingerprint.originalClassDef.type },
    parameters = {
        val style = TextStyleToStringFingerprint.originalClassDef.type
        if (is_2026_24_0_or_greater) {
            listOf(style, "J", "J", "L", "L", "J", "L", "L", "I", "I", "J", "L", "L", "I", "I")
        } else {
            listOf(style, "J", "J", "L", "L", "J", "L", "L", "I", "J", "L", "L", "I", "I")
        }
    }
)
