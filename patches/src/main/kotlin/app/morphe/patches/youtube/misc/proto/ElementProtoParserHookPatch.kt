/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.misc.proto

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.cloneParameters
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.shared.misc.proto.EntityMutationPayloadFingerprint
import app.morphe.patches.shared.misc.proto.createElementProtoParserHookPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_21_40_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.util.indexOfFirstInstructionOrThrow
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import java.lang.ref.WeakReference

val elementProtoParserHookPatch = createElementProtoParserHookPatch(
    sharedExtensionPatch,
    // YouTube 21.40+ can read the inline resources of the responses with the element proto parser.
    readsResourcesWithParser = { is_21_40_or_greater },
    reusesHookedElements = true,
) {
    dependsOn(versionCheckPatch)
}

private lateinit var entityPayloadMethodRef: WeakReference<MutableMethod>
private var entityPayloadRegister = 0
private var entityPayloadInsertIndex = 0

val entityPayloadHookPatch = patch(
    description = "Hook to read and change the payloads of the entities sent by the server.",
) {
    dependsOn(sharedExtensionPatch)

    execute {
        // The parameter register is free after it's copied, and keeps the field number of the payload,
        // which is the type of the entity. The copy is the first instruction, so the indexes are found again.
        EntityMutationPayloadFingerprint.method.cloneParameters().apply {
            val tagIndex = indexOfFirstInstructionOrThrow(Opcode.MOVE_RESULT)
            val tagRegister = getInstruction<OneRegisterInstruction>(tagIndex).registerA
            addInstruction(tagIndex + 1, "move p0, v$tagRegister")

            val returnIndex = indexOfFirstInstructionOrThrow(Opcode.RETURN_OBJECT)
            entityPayloadRegister = getInstruction<OneRegisterInstruction>(returnIndex).registerA
            addInstruction(returnIndex, "ushr-int/lit8 p0, p0, 0x3")

            entityPayloadInsertIndex = returnIndex + 1
            entityPayloadMethodRef = WeakReference(this)
        }
    }
}

/**
 * Calls the method with the type of each entity and its payload, and uses the payload it returns.
 *
 * @param methodDescriptor A static method with the signature `(I[B)[B`, without the signature.
 */
fun hookEntityPayload(methodDescriptor: String) {
    entityPayloadMethodRef.get()!!.addInstructions(
        entityPayloadInsertIndex,
        """
            invoke-static { p0, v$entityPayloadRegister }, $methodDescriptor(I[B)[B
            move-result-object v$entityPayloadRegister
        """
    )

    entityPayloadInsertIndex += 2
}
