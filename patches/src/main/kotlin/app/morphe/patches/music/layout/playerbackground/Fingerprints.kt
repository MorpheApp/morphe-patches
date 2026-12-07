/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6074
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.layout.playerbackground

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patches.music.layout.miniplayer.MiniPlayerConstructorFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

internal object PlayerBackgroundGradientFingerprint : Fingerprint(
    classFingerprint = MiniPlayerConstructorFingerprint,
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("I", "I", "J"),
    filters = listOf(
        opcode(Opcode.FILLED_NEW_ARRAY),
        methodCall(smali = "Landroid/widget/ImageView;->setImageTintList(Landroid/content/res/ColorStateList;)V"),
        methodCall(smali = "Landroid/graphics/drawable/ColorDrawable;-><init>(I)V")
    )
)

internal object PlayerBottomSheetColorFingerprint : Fingerprint(
    classFingerprint = MiniPlayerConstructorFingerprint,
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
    returnType = "I",
    parameters = listOf("L"),
    filters = listOf(
        resourceLiteral(ResourceType.ATTR, "ytBaseBackground")
    )
)
