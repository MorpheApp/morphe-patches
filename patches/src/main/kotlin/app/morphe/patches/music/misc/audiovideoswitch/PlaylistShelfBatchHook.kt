package app.morphe.patches.music.misc.audiovideoswitch

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.checkCast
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
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable

private const val BATCH = "Lapp/morphe/extension/music/patches/PlaylistShelfBinding;"
private const val ITEM = "Lapp/morphe/extension/music/patches/PlaylistShelfBinding\$Item;"
private const val WRAPPER = "Lapp/morphe/extension/music/patches/PlaylistShelfBinding\$Wrapper;"
private const val OWNER = "Lapp/morphe/extension/music/patches/PlaylistShelfBinding\$Owner;"

/** Both initial-load and continuation call the same native batch converter on 9.49.51. */
internal fun hookPlaylistShelfBatches(rowType: String, wrappedRow: FieldReference) {
    val converter = Fingerprint(returnType = "Ljava/util/List;", parameters = listOf("L", "Z"),
        filters = listOf(checkCast(rowType)))
    val owner = converter.classDef
    val convert = converter.originalMethod
    val shelfType = convert.parameterTypes.first().toString()
    val shelf = owner.fields.single { it.type == shelfType }
    val playlist = mutableClassDefBy(shelfType).fields.single { it.type == "Ljava/lang/String;" }
    val sources = owner.fields.single { it.type == "Ljava/util/List;" }
    val callers = owner.methods.filter { method -> method.implementation?.instructions?.any {
        it.getReference<MethodReference>() == convert
    } == true }
    check(callers.size == 2) { "Expected initial and continuation batch consumers" }
    val continuation = callers.single { it.parameterTypes.firstOrNull() == "Ljava/lang/Object;" }
    val code = continuation.implementation!!.instructions.toList()
    val append = code.indexOfFirst { it.getReference<MethodReference>()?.let { ref ->
        ref.name == "addAll" && ref.definingClass != "Ljava/util/List;"
    } == true }
    val adapterField = code[append - 1].getReference<FieldReference>()!!
    check(adapterField.definingClass == owner.type)
    val adapter = mutableClassDefBy(adapterField.type)
    val update = adapter.methods.single { method ->
        method.parameterTypes == listOf("I", "Ljava/lang/Object;") && method.returnType == "V" &&
            method.implementation?.instructions?.any { it.getReference<MethodReference>()?.let { ref ->
                ref.definingClass == "Ljava/util/List;" && ref.name == "set"
            } == true } == true
    }
    owner.addPatchInterface(OWNER, "patch_shelfPlaylist", """
        iget-object v0, p0, $shelf
        iget-object v0, v0, $playlist
        return-object v0
    """)
    owner.addPatchInterface(OWNER, "patch_shelfSources", "iget-object v0, p0, $sources\nreturn-object v0")
    owner.addPatchInterface(OWNER, "patch_shelfItems", "iget-object v0, p0, $adapterField\nreturn-object v0")
    owner.addPatchInterface(OWNER, "patch_updateShelf", """
        iget-object v0, p0, $adapterField
        invoke-virtual { v0, p1, p2 }, $update
        return-void
    """)
    val batch = owner.addMethod(name = "patch_prepareShelfBatch", accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
        parameters = listOf(owner.type, "Ljava/util/List;"), returnType = "Ljava/util/List;", smali = """
            iget-object v0, p0, $shelf
            iget-object v0, v0, $playlist
            invoke-static { p1, v0 }, $BATCH->batch(Ljava/util/List;Ljava/lang/String;)Ljava/util/List;
            move-result-object v0
            return-object v0
        """)
    callers.forEach { method ->
        val instructions = method.implementation!!.instructions.toList()
        val at = instructions.indexOfFirst { it.getReference<MethodReference>() == convert } + 1
        val result = (instructions[at] as OneRegisterInstruction).registerA
        method.addInstructions(at + 1, """
            invoke-static { p0, v$result }, $batch
            move-result-object v$result
        """)
    }
    owner.methods.filter { it.name == "<init>" }.forEach { method ->
        method.implementation!!.instructions.withIndex().filter { it.value.opcode == Opcode.RETURN_VOID }
            .map { it.index }.reversed().forEach { at -> method.addInstructions(at,
                "invoke-static/range { p0 .. p0 }, $BATCH->register($OWNER)V") }
    }
    val row = mutableClassDefBy(rowType)
    val state = ImmutableField(rowType, "patch_shelfState", "Ljava/lang/Object;", AccessFlags.PRIVATE.value,
        null, null, null).toMutable()
    row.instanceFields.add(state)
    row.addPatchInterface(ITEM, "patch_shelfState", "iget-object v0, p0, $state\nreturn-object v0", emptyList())
    row.addPatchInterface(ITEM, "patch_shelfState", "iput-object p1, p0, $state\nreturn-void", listOf("Ljava/lang/Object;"))
    row.addPatchInterface(ITEM, "patch_parseShelf", """
        sget-object v0, ${protoDefaultInstance(rowType)}
        invoke-static {}, $GET_GENERATED_REGISTRY
        move-result-object v1
        invoke-static { v0, p1, v1 }, ${parseByteArrayWithRegistryMethodRef.get()!!}
        move-result-object v0
        return-object v0
    """)
    val wrapper = mutableClassDefBy(wrappedRow.definingClass)
    val ctor = wrapper.methods.single { it.name == "<init>" && it.parameterTypes.size == 2 && it.parameterTypes.first() == rowType }
    wrapper.addPatchInterface(WRAPPER, "patch_shelfRow", "iget-object v0, p0, $wrappedRow\nreturn-object v0")
    wrapper.addPatchInterface(WRAPPER, "patch_wrapShelf", """
        check-cast p1, $rowType
        new-instance v0, ${wrapper.type}
        const/4 v1, 0
        invoke-direct { v0, p1, v1 }, $ctor
        return-object v0
    """)
}
