/*
 * Caption system enhancements contributed by itolkien.
 * https://github.com/itolkien
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.p0Register
import com.android.tools.smali.dexlib2.Opcode
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.methodCall
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction

/** State-only overlays already allow minimized captions; only the legacy attachment gate needs repair. */
internal fun installMiniplayerCaptionHooks() {
    val captionOverlay = CaptionsOverlayNameFingerprint.matchAllOrNull()?.singleOrNull()?.classDef?.type ?: return
    val legacyGate = PlayerTypeOverlayVisibilityFingerprint.matchAllOrNull()?.map { it.originalMethod }?.distinct()?.singleOrNull() ?: return
    val overlayLayout = legacyGate.definingClass
    val overlayType = legacyGate.parameterTypes.singleOrNull()?.toString() ?: return
    val view = "Landroid/view/View;"
    val attach = Fingerprint(
        definingClass = overlayLayout,
        returnType = "V",
        parameters = listOf(overlayType, view),
        filters = listOf(
            methodCall(reference = legacyGate),
            methodCall(name = "removeView", parameters = listOf(view)),
            methodCall(name = "addView", parameters = listOf(view, "Landroid/view/ViewGroup\$LayoutParams;")),
        )
    )
    val indexedAttach = Fingerprint(
        definingClass = overlayLayout,
        returnType = "I",
        parameters = listOf(overlayType, view, view, "I"),
        filters = listOf(
            methodCall(reference = legacyGate),
            methodCall(name = "removeView", parameters = listOf(view)),
            methodCall(name = "addView", parameters = listOf(view, "I", "Landroid/view/ViewGroup\$LayoutParams;")),
        )
    )
    val sites = listOf(attach, indexedAttach).map { fingerprint ->
        val match = fingerprint.matchAllOrNull()?.singleOrNull() ?: return
        val call = match.instructionMatches.first().instruction as? FiveRegisterInstruction ?: return
        val method = match.method
        val receiver = method.p0Register
        val child = receiver + 2
        val remove = match.instructionMatches[1].instruction as? FiveRegisterInstruction ?: return
        val add = match.instructionMatches[2].instruction as? FiveRegisterInstruction ?: return
        if (call.opcode != Opcode.INVOKE_VIRTUAL || call.registerCount != 2 || child >= 16 ||
            call.registerC != receiver || call.registerD != receiver + 1 ||
            remove.opcode != Opcode.INVOKE_VIRTUAL || remove.registerD != child ||
            add.opcode != Opcode.INVOKE_VIRTUAL || add.registerC != receiver || add.registerD != child) return
        Triple(method, match.instructionMatches.first().index, call)
    }

    val helper = "patch_captionOverlayGate"
    attach.classDef.addMethod(
        name = helper,
        accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
        returnType = "Z",
        parameters = listOf(overlayType, view),
        smali = """
        invoke-virtual { p0, p1 }, $legacyGate
        move-result v0
        instance-of v1, p2, $captionOverlay
        if-eqz v1, :done
        invoke-static { p2, v0 }, Lapp/morphe/extension/youtube/patches/captions/CaptionsInPipPatch;->allowMiniplayerCaptions(${view}Z)Z
        move-result v0
        :done
        return v0
    """)
    for ((method, index, registers) in sites) {
        method.replaceInstruction(index,
            "invoke-virtual { v${registers.registerC}, v${registers.registerD}, p2 }, " +
                "$overlayLayout->$helper($overlayType$view)Z")
    }
}
