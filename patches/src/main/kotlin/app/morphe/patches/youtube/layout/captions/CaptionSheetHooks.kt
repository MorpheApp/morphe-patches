/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.validate
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.p0Register
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.youtube.misc.playservice.is_21_47_or_greater
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

private const val MENU = "Lapp/morphe/extension/youtube/patches/captions/CaptionMenu;"

/** Resolve the same row collection and RecyclerView that the native adapter binds. */
internal fun hookNativeCaptionSheet() {
    val factory = if (is_21_47_or_greater) CaptionSheetFactoryFingerprint else CaptionSheetFactoryLegacyFingerprint
    val (converted, raw) = factory.instructionMatches
    val bind = converted.getMethodCalled()
    if (validate) {
        check(AccessFlags.STATIC.isSet(bind.accessFlags) && bind.implementation != null) {
            "Expected a static caption sheet binder with the list and RecyclerView in p0 and p1"
        }
    }
    val conversion = getCaptionSheetRowConversionFingerprint(raw.getMethodCalled(), converted.methodReference)
        .instructionMatches.first()

    // The controller clears its retained list by casting each entry to the concrete row type.
    val rows = getCaptionSheetRowsFingerprint(factory.originalMethod, conversion.methodReference.returnType)
        .instructionMatches.first().fieldReference
    val (_, _, item, cast) = getCaptionSheetRowClearFingerprint(rows).instructionMatches
    if (validate) {
        check(item.getInstruction<OneRegisterInstruction>().registerA == cast.getInstruction<OneRegisterInstruction>().registerA) {
            "Expected the caption sheet row cast to use the list item"
        }
    }
    val row = cast.instruction.getReference<TypeReference>()!!.type
    val constructor = getCaptionSheetRowConstructorFingerprint(row)
    val (rendererCheck, write) = constructor.instructionMatches
    val message = write.fieldReference
    if (validate) {
        val store = write.getInstruction<TwoRegisterInstruction>()
        val receiver = constructor.originalMethod.p0Register
        check(store.registerB == receiver && store.registerA == receiver + 1 &&
                rendererCheck.instruction.registersUsed.single() == store.registerA &&
                message.type == constructor.originalMethod.parameterTypes.single().toString()) {
            "Caption sheet row does not store its renderer"
        }

        // Serialization can be inherited from the protobuf base class.
        val hierarchy = generateSequence(classDefBy(message.type)) { it.superclass?.let { type -> classDefByOrNull(type) } }
        check(hierarchy.any { type -> type.methods.any {
            it.name == "toByteArray" && it.parameterTypes.isEmpty() && it.returnType == "[B"
                    && AccessFlags.PUBLIC.isSet(it.accessFlags) && !AccessFlags.STATIC.isSet(it.accessFlags)
        } }) { "Caption sheet renderer has no public toByteArray()" }
    }

    mutableClassDefBy(row).addPatchInterface(
        $$"Lapp/morphe/extension/youtube/patches/captions/CaptionMenu$SheetRow;",
        "patch_captionSheetRenderer",
        """
            iget-object v0, p0, $message
            invoke-virtual { v0 }, ${message.type}->toByteArray()[B
            move-result-object v0
            return-object v0
        """
    )
    bind.addInstruction(0, "invoke-static/range { p0 .. p1 }, $MENU->onSheetRows(Ljava/util/List;Landroid/view/ViewGroup;)V")
}
