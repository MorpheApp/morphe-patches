/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3075
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.layout.returnyoutubedislike

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

internal object TextComponentDataFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    parameters = listOf("L", "L"),
    filters = listOf(
        string("text"),
        newInstance("Ljava/util/BitSet;")
    )
)

/**
 * Measures an animated number that RenderNext draws, such as the like count of the player, 21.25+.
 */
internal object RenderNextRollingNumberMeasureFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL, AccessFlags.BRIDGE, AccessFlags.SYNTHETIC),
    returnType = "Landroid/util/Size;",
    filters = listOf(
        methodCall(definingClass = "this", returnType = "L"),
        methodCall(smali = "Ljava/lang/Math;->max(FF)F"),
        methodCall(returnType = "Ljava/lang/String;", parameters = listOf()),
        // Measures the text of the number.
        methodCall(returnType = "F", parameters = listOf("Ljava/lang/String;")),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        methodCall(smali = "Ljava/lang/Math;->max(FF)F"),
        methodCall(smali = "Ljava/lang/Math;->ceil(D)D"),
        newInstance("Landroid/util/Size;")
    )
)

/**
 * Draws an animated number in the center of the bounds of its RenderNext paint unit, 21.31+.
 * The drawable of Litho draws its number with the same code.
 */
internal object RenderNextRollingNumberDrawFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/graphics/Canvas;"),
    filters = listOf(
        methodCall(smali = "Landroid/graphics/Bitmap;->getWidth()I"),
        methodCall(smali = "Ljava/lang/Math;->max(FF)F"),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        methodCall(smali = "Landroid/graphics/Canvas;->drawBitmap(Landroid/graphics/Bitmap;FFLandroid/graphics/Paint;)V")
    ),
    custom = { _, classDef ->
        classDef.superclass != "Landroid/graphics/drawable/Drawable;"
    }
)
