/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5776
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.fix.imagegradient

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * Drawable of the images of the Litho elements, with rounded corners, a border and a gradient over the image.
 */
internal object BorderImageProcessorDrawableFingerprint : Fingerprint(
    name = "draw",
    returnType = "V",
    parameters = listOf("Landroid/graphics/Canvas;"),
    filters = listOf(
        string("BorderImageProcessorDrawable", StringComparisonType.CONTAINS)
    )
)

/**
 * Draws the image in the shape of the image (a circle, a rectangle, a rounded rectangle or a path),
 * and then the gradient over the image in the same shape, with the same paint. Each shape has the
 * same four reads of the gradient.
 */
internal object BorderImageProcessorDrawShapesFingerprint : Fingerprint(
    classFingerprint = BorderImageProcessorDrawableFingerprint,
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/graphics/Canvas;"),
    filters = listOf(
        newInstance("Landroid/graphics/BitmapShader;"),
        // Paint of the image.
        methodCall(
            smali = "Landroid/graphics/Paint;->setShader(Landroid/graphics/Shader;)Landroid/graphics/Shader;",
            location = MatchAfterWithin(10)
        ),
        // Holder of the gradient, and the gradient of the circle.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this"
        ),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Landroid/graphics/LinearGradient;",
            location = MatchAfterImmediately()
        ),
        // Gradients of the rectangle, the rounded rectangle and the path.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Landroid/graphics/LinearGradient;"
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Landroid/graphics/LinearGradient;"
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Landroid/graphics/LinearGradient;"
        )
    )
)
