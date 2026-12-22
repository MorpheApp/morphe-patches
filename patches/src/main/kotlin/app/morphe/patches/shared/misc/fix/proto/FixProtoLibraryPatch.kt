/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/285
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.shared.misc.fix.proto

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.util.cloneMutable
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import java.lang.ref.WeakReference

internal lateinit var parseByteArrayMethodRef: WeakReference<MutableMethod>
internal lateinit var parseByteArrayWithRegistryMethodRef: WeakReference<MutableMethod>
internal lateinit var immutableMethodRef : WeakReference<MethodReference>
internal lateinit var mutableCopyMethodRef : WeakReference<MethodReference>

internal const val GET_GENERATED_REGISTRY =
    "Lcom/google/protobuf/ExtensionRegistryLite;->getGeneratedRegistry()Lcom/google/protobuf/ExtensionRegistryLite;"

/**
 * @return The default instance field of a proto message, which the message is parsed with.
 */
internal fun protoDefaultInstance(messageType: String) =
    protoDefaultInstanceFingerprint(messageType).instructionMatches.first().fieldReference

/**
 * @return Smali that parses the byte array in [bytesRegister] into a [messageType] message, with the
 * generated registry so its extensions are kept, and moves the message to [resultRegister].
 */
internal fun parseProtoWithRegistry(
    messageType: String,
    bytesRegister: String,
    defaultInstanceRegister: String,
    registryRegister: String,
    resultRegister: String = bytesRegister,
) = """
    sget-object $defaultInstanceRegister, ${protoDefaultInstance(messageType)}
    invoke-static { }, $GET_GENERATED_REGISTRY
    move-result-object $registryRegister
    invoke-static { $defaultInstanceRegister, $bytesRegister, $registryRegister }, ${parseByteArrayWithRegistryMethodRef.get()!!}
    move-result-object $resultRegister
"""

/**
 * Implements the `parseWithRegistry(MessageLite, byte[])` stub method of [extensionClass]. It parses the bytes
 * as a message of the class of the message parameter, with the generated registry so its extensions are kept.
 */
internal fun addParseWithRegistryMethod(extensionClass: String) {
    val parseMethod = parseByteArrayWithRegistryMethodRef.get()!!

    Fingerprint(definingClass = extensionClass, name = "parseWithRegistry").method.addInstructions(
        0,
        """
            check-cast p0, ${parseMethod.parameterTypes.first()}
            invoke-static { }, $GET_GENERATED_REGISTRY
            move-result-object t0
            invoke-static { p0, p1, t0 }, $parseMethod
            move-result-object p0
            check-cast p0, Lcom/google/protobuf/MessageLite;
            return-object p0
        """
    )
}

/**
 * Implements [methodName] of [interfaceName] in the class of the matched command resolver method.
 * It parses the command from the bytes of its parameter, and resolves the command with a new empty map.
 */
internal fun Fingerprint.addSerializedCommandResolver(interfaceName: String, methodName: String) {
    val resolveMethod = method
    val commandType = resolveMethod.parameterTypes.first().toString()

    classDef.addPatchInterface(
        interfaceName,
        methodName,
        """
            ${parseProtoWithRegistry(commandType, "p1", "v0", "v1", "v0")}
            check-cast v0, $commandType
            new-instance v1, Ljava/util/HashMap;
            invoke-direct { v1 }, Ljava/util/HashMap;-><init>()V
            invoke-virtual { p0, v0, v1 }, $resolveMethod
            return-void
        """
    )
}

/**
 * Some classes that exist in YouTube are not merged.
 * Instead of relocating all classes in the extension,
 * Only the methods necessary for the patch to function are added.
 */
internal val fixProtoLibraryPatch = patch(
    description = "Fix method not found exception that can occur when proto libraries used in extensions are merged."
) {
    execute {
        EmptyRegistryFingerprint.let {
            it.method.apply {
                it.classDef.addMethod(
                    name = "getEmptyRegistry",
                    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
                    returnType = "Lcom/google/protobuf/ExtensionRegistryLite;",
                    smali = """
                        new-instance v0, Lcom/google/protobuf/ExtensionRegistryLite;
                        invoke-direct {v0}, Lcom/google/protobuf/ExtensionRegistryLite;-><init>()V
                        return-object v0
                    """
                )
            }
        }

        // Use matchAll to pass --validation because both matches are for same class which is ok.
        MessageLiteWriteToFingerprint.matchAll(2.. 2).first().let {
            it.classDef.methods.add(
                it.method.cloneMutable(
                    parameters = listOf(
                        ImmutableMethodParameter(
                            "Lcom/google/protobuf/CodedOutputStream;",
                            null,
                            null
                        )
                    )
                )
            )
        }

        parseByteArrayMethodRef = WeakReference(ProtobufClassParseByteArrayFingerprint.method)
        parseByteArrayWithRegistryMethodRef = WeakReference(ProtobufClassParseByteArrayWithRegistryFingerprint.method)

        // Matches two methods in same class, but both are identical.
        StreamingDataOuterClassFingerprint.matchAll(2..2).first().let {
            it.method.apply {
                val immutableMethodIndex = it.instructionMatches.first().index
                val mutableCopyMethodIndex = it.instructionMatches.last().index

                val immutableMethodReference = getInstruction<ReferenceInstruction>(
                    immutableMethodIndex).reference as MethodReference
                val mutableCopyMethodReference = getInstruction<ReferenceInstruction>(
                    mutableCopyMethodIndex).reference as MethodReference

                immutableMethodRef = WeakReference(immutableMethodReference)
                mutableCopyMethodRef = WeakReference(mutableCopyMethodReference)
            }
        }
    }
}
