/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4316
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.shared.misc.request

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchDefinition
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_MEDIA_HTTP_REQUEST_INTERFACE =
    "Lapp/morphe/extension/shared/patches/MediaHttpRequest;"

private const val EXTENSION_MEDIA_HTTP_HEADER_INTERFACE =
    "Lapp/morphe/extension/shared/patches/MediaHttpHeader;"

/**
 * Lets the extension read the media requests that native code starts, and replace them.
 *
 * @param hasNativeNetFetch If the app has the native implementation of the media requests.
 */
internal fun mediaRequestPatch(
    hasNativeNetFetch: PatchDefinition.() -> Boolean,
    block: PatchDefinition.() -> Unit,
) = patch(
    description = "mediaRequestPatch",
) {
    block()

    execute {
        mutableClassDefBy(HTTP_REQUEST_CLASS_TYPE).apply {
            // Each field of the request has its own type.
            val urlField = instanceFields.single { field -> field.type == "Ljava/lang/String;" }
            val bodyField = instanceFields.single { field -> field.type == "[B" }
            val headersField = instanceFields.single { field -> field.type == "Ljava/util/ArrayList;" }

            mapOf(
                "patch_getUrl" to urlField,
                "patch_getBody" to bodyField,
                "patch_getHeaders" to headersField,
            ).forEach { (methodName, field) ->
                addPatchInterface(EXTENSION_MEDIA_HTTP_REQUEST_INTERFACE, methodName, field)
            }

            // The constructor takes each field, and each field has its own type.
            val constructor = HttpRequestConstructorFingerprint.originalMethod
            val constructorParameters = constructor.parameterTypes.map(CharSequence::toString)
            val loadConstructorParameters = constructorParameters.mapIndexed { index, parameterType ->
                // Register v0 is the new request.
                val register = "v${index + 1}"
                val field = instanceFields.single { field -> field.type == parameterType }
                when (parameterType) {
                    bodyField.type -> "move-object $register, p1"
                    headersField.type -> "move-object $register, p2"
                    "Z" -> "iget-boolean $register, p0, $field"
                    else -> "iget-object $register, p0, $field"
                }
            }.joinToString("\n")

            addPatchInterface(
                EXTENSION_MEDIA_HTTP_REQUEST_INTERFACE,
                "patch_withBodyAndHeaders",
                """
                    new-instance v0, $type
                    $loadConstructorParameters
                    invoke-direct/range { v0 .. v${constructorParameters.size} }, $constructor
                    return-object v0
                """
            )
        }

        mutableClassDefBy(HTTP_HEADER_CLASS_TYPE).apply {
            val (nameField, valueField) = HttpHeaderConstructorFingerprint.instructionMatches
                .map { match -> match.fieldReference }
            addPatchInterface(EXTENSION_MEDIA_HTTP_HEADER_INTERFACE, "patch_getName", nameField)
            addPatchInterface(EXTENSION_MEDIA_HTTP_HEADER_INTERFACE, "patch_getValue", valueField)
        }

        // A config of the server can make the media requests with a native implementation,
        // whose requests never reach the hooks of the app's own implementation.
        // The factory of the native one then gives none, so the app uses its own one,
        // as it does without the config.
        if (hasNativeNetFetch()) {
            NativeNetFetchFingerprint.let {
                val moveResult = it.instructionMatches.last()
                val register = moveResult.getInstruction<OneRegisterInstruction>().registerA
                it.method.addInstruction(moveResult.index + 1, "const/4 v$register, 0x0")
            }
        }
    }
}

/**
 * Calls the extension when native code starts a media request.
 *
 * @param descriptor Static method that takes the request and the callbacks of the request.
 * @param replacesRequest If the method returns the request to start instead,
 *                        which can be a copy made by the extension.
 */
internal fun hookMediaRequest(
    descriptor: String,
    replacesRequest: Boolean = false
) {
    NetFetchStartFetchTaskFingerprint.method.apply {
        if (replacesRequest) {
            addInstructions(
                0,
                """
                    invoke-static { p1, p2 }, $descriptor(${EXTENSION_MEDIA_HTTP_REQUEST_INTERFACE}Ljava/lang/Object;)$EXTENSION_MEDIA_HTTP_REQUEST_INTERFACE
                    move-result-object p1
                    check-cast p1, $HTTP_REQUEST_CLASS_TYPE
                """
            )
        } else {
            addInstruction(
                0,
                "invoke-static { p1, p2 }, $descriptor(${EXTENSION_MEDIA_HTTP_REQUEST_INTERFACE}Ljava/lang/Object;)V"
            )
        }
    }
}

/**
 * Calls the extension with each chunk of a media response, before native code reads it.
 *
 * @param descriptor Static method that takes the callbacks of the request and the chunk.
 * @param replacesChunk If the method returns the chunk that native code reads instead.
 */
internal fun hookMediaResponseChunk(
    descriptor: String,
    replacesChunk: Boolean = false
) {
    NetFetchResponseChunkFingerprint.method.apply {
        if (replacesChunk) {
            addInstructions(
                0,
                """
                    invoke-static { p0, p1 }, $descriptor(Ljava/lang/Object;Ljava/nio/ByteBuffer;)Ljava/nio/ByteBuffer;
                    move-result-object p1
                """
            )
        } else {
            addInstruction(
                0,
                "invoke-static { p0, p1 }, $descriptor(Ljava/lang/Object;Ljava/nio/ByteBuffer;)V"
            )
        }
    }
}
