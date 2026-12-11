package app.morphe.patches.music.misc.audiovideoswitch

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.getReference
import app.morphe.patches.shared.misc.fix.proto.GET_GENERATED_REGISTRY
import app.morphe.patches.shared.misc.fix.proto.parseByteArrayWithRegistryMethodRef
import app.morphe.patches.shared.misc.fix.proto.protoDefaultInstance
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

/** Prepare the actual native playback payload before materialization, without changing item UID/order. */
internal fun installQueueOrigin(type: String, field: FieldReference) {
    val item = mutableClassDefBy(type)
    val payload = mutableClassDefBy(field.type)
    val iface = "Lapp/morphe/extension/music/patches/QueueOrigin\$Payload;"
    if (iface !in payload.interfaces) {
        val state = ImmutableField(payload.type, "patch_queueOriginState", "Ljava/lang/Object;", AccessFlags.PRIVATE.value,
            null, null, null).toMutable()
        payload.instanceFields.add(state)
        payload.addPatchInterface(iface, "patch_queueOriginState", "iget-object v0, p0, $state\nreturn-object v0", emptyList())
        payload.addPatchInterface(iface, "patch_queueOriginState", "iput-object p1, p0, $state\nreturn-void", listOf("Ljava/lang/Object;"))
        payload.addPatchInterface(iface, "patch_parseQueuePayload", """
        sget-object v0, ${protoDefaultInstance(payload.type)}
        invoke-static {}, $GET_GENERATED_REGISTRY
        move-result-object v1
        invoke-static { v0, p1, v1 }, ${parseByteArrayWithRegistryMethodRef.get()!!}
        move-result-object v0
        return-object v0
    """)
    }
    val updater = item.methods.single { method -> method.parameterTypes == listOf(payload.type) &&
        method.returnType == "V" && method.implementation?.instructions?.any {
            it.opcode == Opcode.IPUT_OBJECT && it.getReference<FieldReference>() == field
        } == true }
    val prepare = item.addMethod(name = "patch_prepareQueuePayload",
        accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC), parameters = listOf(payload.type),
        returnType = payload.type, smali = """
            invoke-static { p0 }, Lapp/morphe/extension/music/patches/QueueOrigin;->prepare(Ljava/lang/Object;)Ljava/lang/Object;
            move-result-object v0
            check-cast v0, ${payload.type}
            return-object v0
        """)
    item.methods.filter { it.name == "<init>" && it.parameterTypes.size == 3 &&
        it.parameterTypes[0] == "J" && it.parameterTypes[1] == payload.type }.forEach { method ->
        method.addInstructions(0, """
            invoke-static/range { p3 .. p3 }, $prepare
            move-result-object p3
        """)
    }
    updater.addInstructions(0, """
        invoke-static { p1 }, $prepare
        move-result-object p1
    """)
    item.addPatchInterface("Lapp/morphe/extension/music/patches/PlaylistReplacement\$Row;",
        "patch_setPlaylistPayload", """
            sget-object v0, ${protoDefaultInstance(payload.type)}
            invoke-static {}, $GET_GENERATED_REGISTRY
            move-result-object v1
            invoke-static { v0, p1, v1 }, ${parseByteArrayWithRegistryMethodRef.get()!!}
            move-result-object v0
            check-cast v0, ${payload.type}
            invoke-virtual { p0, v0 }, $updater
            const/4 v0, 0x1
            return v0
        """)
}
