/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7133
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.interaction.postimages

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.Opcode

/**
 * Measures the component of a Litho text. Reads its text, and then the most lines the text can have.
 */
internal object LithoTextMeasureFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/lang/CharSequence;"),
        fieldAccess(opcode = Opcode.IGET, definingClass = "this", type = "I"),
        string("Text layout measured to less than 0 pixels")
    )
)

/**
 * Lays out a Litho text in the bounds of its component, and replaces the end of a text with too many lines
 * with a text such as "Read more". Reads the same fields as [LithoTextMeasureFingerprint].
 */
internal object LithoTextBoundsFingerprint : Fingerprint(
    classFingerprint = LithoTextMeasureFingerprint,
    returnType = "V",
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/lang/CharSequence;"),
        fieldAccess(opcode = Opcode.IGET, definingClass = "this", type = "I"),
        methodCall(smali = "Landroid/text/Layout;->getEllipsisStart(I)I"),
        methodCall(smali = "Landroid/text/TextUtils;->concat([Ljava/lang/CharSequence;)Ljava/lang/CharSequence;")
    )
)
