/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3014
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.jam

import app.morphe.patcher.patch.classDefByOrNull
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
