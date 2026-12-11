package app.morphe.patches.music.misc.audiovideoswitch

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.getReference
import app.morphe.patches.music.interaction.jam.QueueStorageAbi
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/** Copy under the backing store's monitor without ever acquiring an observable lane monitor. */
internal fun installQueueSnapshotBridge(storage: QueueStorageAbi): MethodReference {
    val store = mutableClassDefBy(storage.type)
    store.methods.singleOrNull { it.name == "patch_queueSnapshot" && it.parameterTypes == listOf("I") }?.let { return it }
    val snapshot = Fingerprint(name = "subList", parameters = listOf("I", "I"), returnType = "Ljava/util/List;",
        filters = listOf(methodCall(parameters = listOf("I", "I"), returnType = "L")),
        custom = { method, _ -> method.implementation?.instructions?.any { instruction ->
            instruction.getReference<MethodReference>()?.let { ref ->
                ref.parameterTypes == listOf("I", "I") && ref.returnType.startsWith("L") &&
                    store.fields.any { it.type == ref.definingClass }
            } == true
        } == true })
    val get = snapshot.instructionMatches.single().methodReference
    val backing = store.fields.single { it.type == get.definingClass }
    val size = snapshot.originalClassDef.methods.single { it.name == "size" && it.parameterTypes.isEmpty() }
        .implementation!!.instructions.mapNotNull { it.getReference<MethodReference>() }.single {
            it.definingClass == get.definingClass && it.parameterTypes == listOf("I") && it.returnType == "I"
        }
    return store.addMethod(name = "patch_queueSnapshot", accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
        parameters = listOf("I"), returnType = "[Ljava/lang/Object;", smali = """
            iget-object v0, p0, $backing
            if-eqz v0, :empty
            monitor-enter v0
            :try_start
            move v1, p1
            invoke-interface { v0, v1 }, $size
            move-result v2
            new-array v3, v2, [Ljava/lang/Object;
            const/4 v4, 0x0
            :copy
            if-ge v4, v2, :done
            invoke-interface { v0, v1, v4 }, $get
            move-result-object v5
            aput-object v5, v3, v4
            add-int/lit8 v4, v4, 0x1
            goto :copy
            :done
            :try_end
            monitor-exit v0
            return-object v3
            :failed
            move-exception v1
            monitor-exit v0
            throw v1
            .catchall { :try_start .. :try_end } :failed
            :empty
            const/4 v0, 0x0
            new-array v0, v0, [Ljava/lang/Object;
            return-object v0
        """)
}
