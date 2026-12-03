/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.p0Register
import app.morphe.patcher.util.addMethod
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/captions/CaptionsInPipPatch;"

/**
 * YouTube 21.28 to 21.40 attach overlays only if the player type gate allows it,
 * which removes the captions overlay from the miniplayer.
 * Overlays of later versions use the player state, which already allows captions in the miniplayer.
 */
internal fun installMiniplayerCaptionHooks() {
    val captionOverlay = CaptionsOverlayNameFingerprint.classDef.type
    val legacyGate = PlayerTypeOverlayVisibilityFingerprint.originalMethod
    val overlayType = legacyGate.parameterTypes.single().toString()
    val helper = "patch_captionOverlayGate"

    mutableClassDefBy(legacyGate.definingClass).addMethod(
        name = helper,
        accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
        returnType = "Z",
        parameters = listOf(overlayType, "Landroid/view/View;"),
        smali = """
            invoke-virtual { p0, p1 }, $legacyGate
            move-result v0
            instance-of v1, p2, $captionOverlay
            if-eqz v1, :done
            invoke-static { p2, v0 }, $EXTENSION_CLASS->allowMiniplayerCaptions(Landroid/view/View;Z)Z
            move-result v0
            :done
            return v0
        """
    )

    // The overlay view is the second parameter of both methods.
    listOf(
        getOverlayAttachFingerprint(legacyGate, indexed = false),
        getOverlayAttachFingerprint(legacyGate, indexed = true),
    ).forEach {
        val gateCall = it.instructionMatches.first()
        val registers = gateCall.getInstruction<FiveRegisterInstruction>()
        val receiver = it.method.p0Register
        val remove = it.instructionMatches[1].getInstruction<FiveRegisterInstruction>()
        val add = it.instructionMatches[2].getInstruction<FiveRegisterInstruction>()
        check(registers.registerCount == 2 && registers.registerC == receiver &&
                registers.registerD == receiver + 1 && remove.registerD == receiver + 2 &&
                add.registerC == receiver && add.registerD == receiver + 2) {
            "Overlay attachment does not use its player and view parameters"
        }

        it.method.replaceInstruction(
            gateCall.index,
            "invoke-virtual { v${registers.registerC}, v${registers.registerD}, p2 }, " +
                    "${legacyGate.definingClass}->$helper(${overlayType}Landroid/view/View;)Z"
        )
    }
}
