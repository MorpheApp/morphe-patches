/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.string
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.p0Register
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.youtube.misc.playservice.is_21_47_or_greater
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

private const val MENU = "Lapp/morphe/extension/youtube/patches/captions/CaptionMenu;"
private const val RECYCLER = "Landroid/support/v7/widget/RecyclerView;"
private const val LIST = "Ljava/util/List;"

private object ElementSheetFragmentFingerprint : Fingerprint(
    returnType = "Landroid/view/View;",
    parameters = listOf("Landroid/view/LayoutInflater;", "Landroid/view/ViewGroup;", "Landroid/os/Bundle;"),
    filters = listOf(string("ELEMENT_BOTTOM_SHEET_FRAGMENT_KEY"), string("Error decoding Element")),
)

/** Resolve the same row collection and RecyclerView that the native adapter binds. */
internal fun hookNativeCaptionSheet() {
    // Both branches call the same binder. The raw branch first converts the list of elements.
    val parameters = listOf(LIST, RECYCLER, "L", "L", "L", "L", "L", "L", "L")
    val adapter = if (is_21_47_or_greater) {
        methodCall(parameters = parameters + listOf("Ljava/lang/Object;", "Ljava/util/Map;"), returnType = "L")
    } else {
        methodCall(parameters = parameters, returnType = "L")
    }
    val factory = Fingerprint(
        classFingerprint = ElementSheetFragmentFingerprint,
        returnType = "Lj$/util/Optional;",
        parameters = emptyList(),
        filters = listOf(adapter, adapter, string("bottom_sheet_scroll_position_key")),
    ).matchAll(1..1).single()
    val (converted, raw) = factory.instructionMatches
    val bind = converted.getMethodCalled()
    check(AccessFlags.STATIC.isSet(bind.accessFlags) && bind.implementation != null) {
        "Expected a static caption sheet binder with the list and RecyclerView in p0 and p1"
    }
    val conversion = Fingerprint(
        filters = listOf(
            methodCall(parameters = listOf(LIST), returnType = "L"),
            methodCall(reference = converted.methodReference),
        ),
    ).match(raw.getMethodCalled()).instructionMatches.first()

    // The controller clears its retained list by casting each entry to the concrete row type.
    val rows = Fingerprint(
        filters = listOf(fieldAccess(type = conversion.methodReference.returnType, opcode = Opcode.IGET_OBJECT)),
    ).match(factory.originalMethod).instructionMatches.first().fieldReference
    val clear = Fingerprint(
        definingClass = rows.definingClass,
        parameters = emptyList(),
        returnType = "V",
        filters = listOf(
            fieldAccess(reference = rows, opcode = Opcode.IGET_OBJECT),
            methodCall(smali = "Ljava/util/List;->get(I)Ljava/lang/Object;"),
            opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
            opcode(Opcode.CHECK_CAST, location = MatchAfterWithin(3)),
            fieldAccess(reference = rows, opcode = Opcode.IPUT_OBJECT),
        ),
    ).matchAll(1..1).single()
    val (_, _, item, cast) = clear.instructionMatches
    check(item.getInstruction<OneRegisterInstruction>().registerA == cast.getInstruction<OneRegisterInstruction>().registerA) {
        "Expected the caption sheet row cast to use the list item"
    }
    val row = cast.instruction.getReference<TypeReference>()!!.type
    val constructor = Fingerprint(
        definingClass = row,
        name = "<init>",
        parameters = listOf("L"),
        filters = listOf(
            methodCall(smali = "Ljava/lang/Object;->getClass()Ljava/lang/Class;"),
            fieldAccess(definingClass = "this", opcode = Opcode.IPUT_OBJECT, location = MatchAfterWithin(3)),
        ),
    ).matchAll(1..1).single()
    val (rendererCheck, write) = constructor.instructionMatches
    val store = write.getInstruction<TwoRegisterInstruction>()
    val receiver = constructor.originalMethod.p0Register
    val message = write.fieldReference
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
