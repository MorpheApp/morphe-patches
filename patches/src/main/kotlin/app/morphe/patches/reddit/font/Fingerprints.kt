/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.font

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.parametersMatch
import com.android.tools.smali.dexlib2.Opcode

/**
 * Creates the typeface of a font resource. The parameters after the resources are the font resource id,
 * the path of the font file, and the style, which is always the last parameter.
 */
internal object CreateTypefaceFromFontFileFingerprint : Fingerprint(
    returnType = "Landroid/graphics/Typeface;",
    filters = listOf(
        methodCall(smali = $$"Landroid/graphics/fonts/Font$Builder;-><init>(Landroid/content/res/Resources;I)V")
    ),
    custom = { method, _ ->
        parametersMatch(
            method.parameters,
            listOf("Landroid/content/res/Resources;", "I", "Ljava/lang/String;", "I", "I")
        ) || parametersMatch(
            method.parameters,
            listOf("Landroid/content/Context;", "Landroid/content/res/Resources;", "I", "Ljava/lang/String;", "I")
        )
    }
)

/**
 * Static initializer of the class holding the "Increase text size" slider steps
 * (130%, 150%, 180%, 200%).
 */
internal object TextSizeStepsFingerprint : Fingerprint(
    name = "<clinit>",
    returnType = "V",
    filters = listOf(
        literal(1.3f),
        literal(1.5f),
        literal(1.8f),
        literal(2.0f),
        opcode(Opcode.FILLED_NEW_ARRAY),
        fieldAccess(opcode = Opcode.SPUT_OBJECT, type = "Ljava/util/List;")
    )
)
