package app.morphe.patches.music.misc.audiovideoswitch

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patches.music.interaction.jam.QueueRowBindingFingerprint
import app.morphe.patches.shared.misc.fix.proto.GET_GENERATED_REGISTRY
import app.morphe.patches.shared.misc.fix.proto.parseByteArrayWithRegistryMethodRef
import app.morphe.patches.shared.misc.fix.proto.protoDefaultInstance
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.immutable.ImmutableField

private const val DISPLAY = "Lapp/morphe/extension/music/patches/ReplacementQueueDisplay;"
private const val ITEM = "Lapp/morphe/extension/music/patches/ReplacementQueueDisplay\$Item;"

/** Prepare every newly materialized item, independent of visibility and playback lookahead. */
internal fun hookReplacementQueueDisplay(types: List<String>) {
    val bind = QueueRowBindingFingerprint.originalMethod
    val renderer = bind.parameterTypes[1].toString()
    types.forEach { type ->
        // Resolve exactly the field read by native UI, not an audio/video counterpart.
        val read = Fingerprint(filters = listOf(
            fieldAccess(definingClass = type, type = renderer, opcode = Opcode.IGET_OBJECT),
            methodCall(reference = bind),
        )).matchAll().map { it.instructionMatches.first().fieldReference }.distinct().single()
        val item = mutableClassDefBy(type)
        val writers = item.methods.filter { method -> method.implementation?.instructions?.any {
            it.opcode == Opcode.IPUT_OBJECT && it.getReference<FieldReference>() == read
        } == true }
        check(writers.isNotEmpty()) { "Missing native queue renderer materialization: $type" }
        val state = ImmutableField(type, "patch_queueDisplayState", "Ljava/lang/Object;",
            AccessFlags.PRIVATE.value, null, null, null).toMutable()
        item.instanceFields.add(state)
        item.addPatchInterface(ITEM, "patch_queueRenderer", "iget-object v0, p0, $read\nreturn-object v0")
        item.addPatchInterface(ITEM, "patch_queueDisplayState", "iget-object v0, p0, $state\nreturn-object v0", emptyList())
        item.addPatchInterface(ITEM, "patch_queueDisplayState", "iput-object p1, p0, $state\nreturn-void", listOf("Ljava/lang/Object;"))
        item.addPatchInterface(ITEM, "patch_parseQueueRenderer", """
            sget-object v0, ${protoDefaultInstance(renderer)}
            invoke-static {}, $GET_GENERATED_REGISTRY
            move-result-object v1
            invoke-static { v0, p1, v1 }, ${parseByteArrayWithRegistryMethodRef.get()!!}
            move-result-object v0
            return-object v0
        """)
        writers.forEach { method ->
            method.implementation!!.instructions.withIndex().filter { it.value.opcode == Opcode.RETURN_VOID }
                .map { it.index }.reversed().forEach { at -> method.addInstructions(at,
                    "invoke-static/range { p0 .. p0 }, $DISPLAY->prepare($ITEM)V") }
        }
    }
    QueueRowBindingFingerprint.method.addInstructions(0, """
        invoke-static { p3, p2 }, $DISPLAY->display(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
        move-result-object p2
        check-cast p2, $renderer
    """)
}
