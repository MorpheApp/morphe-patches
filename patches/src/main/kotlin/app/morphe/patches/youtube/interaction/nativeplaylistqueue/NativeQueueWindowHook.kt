/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4076
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.interaction.nativeplaylistqueue

import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.validate
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.cloneParameters
import app.morphe.patcher.util.getReference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/** Keep owned queue navigation independent of the newer player's watch-history window. */
internal fun installNativeQueueWindow(
    backend: FieldReference,
    enumType: String,
    navigate: MethodReference,
    canNavigate: MethodReference
) {
    val requestType = canNavigate.parameterTypes.single().toString()
    val capability = directQueueBackendAvailabilityFingerprint(backend, requestType).originalMethod
    val intent = queueNavigationIntentFieldFingerprint(requestType, enumType)
        .instructionMatches.single().fieldReference
    val owner = mutableClassDefBy(backend.definingClass)
    owner.addPatchInterface(
        DIRECT_NAVIGATOR_INTERFACE,
        "patch_getQueueNavigationIntent",
        """
            check-cast p1, $requestType
            iget-object v0, p1, $intent
            return-object v0
        """
    )
    owner.addPatchInterface(
        DIRECT_NAVIGATOR_INTERFACE,
        "patch_canNavigateNativeQueue",
        capability
    )

    // This native check retains backend restrictions (including co-watch), but
    // does not require a previous/next entry in the separate history window.
    val availability = playlistServiceCanNavigateFingerprint(backend.definingClass, requestType).method
    availability.addInstructionsAtControlFlowLabel(
        0,
        """
            invoke-static { p0, p1 }, $EXTENSION_CLASS->nativeQueueNavigationAvailability(${DIRECT_NAVIGATOR_INTERFACE}Ljava/lang/Object;)I
            move-result t0
            if-ltz t0, :native_window
            return t0

            :native_window
            nop
        """
    )

    // Native dispatch commits the queue target before querying availability a
    // second time. That commit can move selection to the first/last item. Keep
    // the already accepted descriptor on the native load path at that boundary.
    // Preserve original parameters: the large dispatcher also reuses its locals.
    val dispatch = directQueueNavigateFingerprint(backend.definingClass, requestType).method.cloneParameters()
    // Shared navigation patches can prepend guards. Inspect current instructions
    // after cloning instead of reusing indexes from an earlier fingerprint match.
    val code = dispatch.implementation!!.instructions.toList()
    val gates = code.indices.filter { code[it].getReference<MethodReference>()?.toString() == canNavigate.toString() }
    if (validate) {
        check(dispatch.toString() == navigate.toString()) {
            "Native playlist queue: window dispatch must be the bridged native dispatcher"
        }
        check(gates.size == 2) { "Native playlist queue: expected pre-commit and post-commit window checks" }
    }
    val gate = gates.last()
    val computed = (code[gate + 1] as OneRegisterInstruction).registerA
    if (validate) {
        val descriptorType = NativeQueueDescriptorFingerprint.originalMethod.returnType
        val commit = (0 until gate).single { index ->
            code[index].getReference<MethodReference>()?.let {
                it.definingClass == backend.type && it.parameterTypes.map { type -> type.toString() } == listOf(requestType)
                        && it.returnType == descriptorType
            } == true
        }
        // 21.50+ has a flag check between the backend guard and the window recheck.
        // With the flag on, the recheck is skipped and the native target is kept.
        val backendIndex = (commit until gate).last { code[it].getReference<FieldReference>() == backend }
        check(code[commit + 1].opcode == Opcode.MOVE_RESULT_OBJECT && code[gate + 1].opcode == Opcode.MOVE_RESULT &&
                code[backendIndex - 1].opcode == Opcode.IF_EQZ &&
                code[backendIndex + 1].opcode == Opcode.IF_EQZ && code[gate + 2].opcode == Opcode.IF_EQZ) {
            "Native playlist queue: committed target and backend must be guarded before the window recheck"
        }
        val descriptorGuard = code[backendIndex - 1] as OneRegisterInstruction
        val backendRead = code[backendIndex] as TwoRegisterInstruction
        val backendGuard = code[backendIndex + 1] as OneRegisterInstruction
        check((code[commit + 1] as OneRegisterInstruction).registerA == descriptorGuard.registerA &&
                backendRead.registerA == backendGuard.registerA &&
                (code[gate + 2] as OneRegisterInstruction).registerA == computed) {
            "Native playlist queue: post-commit guards must inspect the native target, backend and result"
        }
        val addresses = code.runningFold(0) { address, instruction -> address + instruction.codeUnits }
        fun target(index: Int) = addresses[index] + (code[index] as OffsetInstruction).codeOffset
        check(target(backendIndex - 1) == target(backendIndex + 1) && target(backendIndex + 1) == target(gate + 2)) {
            "Native playlist queue: rejected targets must retain the original history fallback"
        }
    }
    dispatch.addInstructionsAtControlFlowLabel(
        gate + 2,
        """
            if-nez v$computed, :native_target
            invoke-static { p0, p1 }, $EXTENSION_CLASS->retainCommittedQueueNavigation(${DIRECT_NAVIGATOR_INTERFACE}Ljava/lang/Object;)Z
            move-result v$computed

            :native_target
            nop
        """
    )
}
