/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3014
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.jam

import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/** Small native access adapters. All queue and presentation policy belongs in the extension. */
internal fun ProtoAbi.decode(
    bytes: String,
    result: String,
    registry: String = if (result == "v1") "v2" else "v1"
): String {
    return """
        sget-object $result, $defaultInstance
        invoke-static {}, Lcom/google/protobuf/ExtensionRegistryLite;->getGeneratedRegistry()Lcom/google/protobuf/ExtensionRegistryLite;
        move-result-object $registry
        invoke-static {$result, $bytes, $registry}, $parser
        move-result-object $result
        check-cast $result, $type
    """
}

/** The invoke instruction that calls this instance method. */
internal val MethodReference.invokeOpcode: String
    get() = when {
        name == "<init>" -> "invoke-direct"
        this is Method && AccessFlags.PRIVATE.isSet(accessFlags) -> "invoke-direct"
        classDefByOrNull(definingClass)?.let { AccessFlags.INTERFACE.isSet(it.accessFlags) } == true ->
            "invoke-interface"
        else -> "invoke-virtual"
    }

/**
 * Implements an interface method that calls a zero-argument native accessor
 * on an object held in [receiverField], or on an opaque object passed as the only parameter.
 */
internal fun installNativeAccessor(
    owner: MutableClass,
    interfaceName: String,
    name: String,
    accessor: MethodReference,
    receiverField: FieldReference? = null,
    opaqueReceiver: Boolean = false,
) {
    require(accessor.parameterTypes.isEmpty()) {
        "Jam accessor must have no native arguments: $accessor"
    }
    require((receiverField != null) != opaqueReceiver) { "Jam accessor needs exactly one receiver" }
    val resultType = accessor.returnType
    val suffix =
        when {
            resultType == "J" || resultType == "D" -> "-wide"
            resultType.startsWith("L") || resultType.startsWith("[") -> "-object"
            else -> ""
        }
    val receiver = if (opaqueReceiver) "p1" else "v0"
    owner.addPatchInterface(
        interfaceName,
        name,
        buildString {
            if (opaqueReceiver) appendLine("check-cast p1, ${accessor.definingClass}")
            if (receiverField != null) appendLine("iget-object v0, p0, $receiverField")
            appendLine("${accessor.invokeOpcode} {$receiver}, $accessor")
            appendLine("move-result$suffix v0")
            appendLine("return$suffix v0")
        }
    )
}

/**
 * Implements an interface method of the queue manager that returns if its queue is the local one,
 * not the queue of a remote device.
 */
internal fun installIsLocalQueue(manager: MutableClass, interfaceName: String, name: String, storage: QueueStorageAbi) {
    manager.addPatchInterface(
        interfaceName,
        name,
        """
            iget-object v0, p0, ${storage.field}
            ${storage.mode.invokeOpcode} {v0}, ${storage.mode}
            move-result-object v0
            sget-object v1, ${storage.localMode}
            if-ne v0, v1, :remote
            const/4 v0, 0x1
            return v0
            :remote
            const/4 v0, 0x0
            return v0
        """
    )
}

/**
 * Makes [listenerClass] implement the app queue listener [listenerType]. Every callback calls
 * [onQueueChanged], which tells the extension that the queue changed.
 */
internal fun installQueueListener(listenerType: String, listenerClass: String, onQueueChanged: String) {
    val listener = mutableClassDefBy(listenerClass)
    classDefBy(listenerType).methods
        .filter { AccessFlags.ABSTRACT.isSet(it.accessFlags) }
        .forEach { callback ->
            val returnDefault = when (callback.returnType.first()) {
                'V' -> "return-void"
                'L', '[' -> "const/4 v0, 0x0\nreturn-object v0"
                'J', 'D' -> "const-wide/16 v0, 0x0\nreturn-wide v0"
                else -> "const/4 v0, 0x0\nreturn v0"
            }
            listener.addPatchInterface(
                listenerType,
                callback.name,
                """
                    invoke-static { }, $onQueueChanged
                    $returnDefault
                """,
                callback.parameterTypes.map { it.toString() },
            )
        }
}
