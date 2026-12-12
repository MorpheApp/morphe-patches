/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6074
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.layout.gradienteffects

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patches.music.layout.miniplayer.MiniPlayerConstructorFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * Matches the player method that animates the two colors of the player background gradient.
 */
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

/**
 * Matches the player method that returns the color of the player bottom sheet,
 * which is the album art color or the app background color.
 */
internal object PlayerBottomSheetColorFingerprint : Fingerprint(
    classFingerprint = MiniPlayerConstructorFingerprint,
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
    returnType = "I",
    parameters = listOf("L"),
    filters = listOf(
        resourceLiteral(ResourceType.ATTR, "ytBaseBackground")
    )
)

/**
 * 9.50+ version of [PlayerBottomSheetColorFingerprint]. The method no longer
 * checks for the app background color and only returns the album art color.
 */
internal object PlayerBottomSheetColorStaticFingerprint : Fingerprint(
    classFingerprint = MiniPlayerConstructorFingerprint,
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "I",
    parameters = listOf("L"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT),
        fieldAccess(opcode = Opcode.IGET, location = MatchAfterImmediately()),
        opcode(Opcode.RETURN, location = MatchAfterImmediately())
    )
)

/**
 * Matches the Home tab onCreateView() method.
 * The last instruction match casts the view that holds the backdrop at the top of the tab.
 */
internal object HomeTabBackdropFingerprint : Fingerprint(
    name = "onCreateView",
    filters = listOf(
        resourceLiteral(ResourceType.ID, "background_image_container"),
        methodCall(
            name = "findViewById",
            location = MatchAfterImmediately()
        ),
        opcode(
            opcode = Opcode.MOVE_RESULT_OBJECT,
            location = MatchAfterImmediately()
        ),
        opcode(
            opcode = Opcode.CHECK_CAST,
            location = MatchAfterWithin(3)
        )
    )
)
