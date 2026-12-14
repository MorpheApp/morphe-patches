/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.playlisttracktap

import app.morphe.patcher.patch.classDefBy
import com.android.tools.smali.dexlib2.AccessFlags

/**
 * Smali that builds the command of the long press 'Add to queue' menu item, holding a
 * QueueAddEndpoint parsed from its serialized bytes.
 *
 * @param endpointRegister Register with the serialized QueueAddEndpoint (byte array).
 * @return Smali that leaves the command in v0, and also uses v1 and v2.
 */
internal fun createQueueAddCommandSmali(endpointRegister: String): String {
    val builderMatches = WatchEndpointCommandBuilderFingerprint.instructionMatches

    // GeneratedMessageLite and its builder, whose method names are not obfuscated.
    val createBuilderMethod = builderMatches[1].getMethodCalled()
    val messageClass = createBuilderMethod.definingClass
    val messageBuilderClass = createBuilderMethod.returnType

    val commandDefaultInstanceField = builderMatches[7].fieldReference
    val setExtensionMethod = builderMatches[9].getMethodCalled()
    val extendableBuilderClass = setExtensionMethod.definingClass

    val queueAddEndpointExtensionField = QueueAddEndpointCommandFingerprint
        .instructionMatches.first().fieldReference
    val queueAddEndpointClass = queueAddEndpointExtensionField.definingClass
    val queueAddEndpointDefaultInstanceField = classDefBy(queueAddEndpointClass).fields.first {
        AccessFlags.STATIC.isSet(it.accessFlags) && it.type == queueAddEndpointClass
    }

    return """
        sget-object v0, $queueAddEndpointDefaultInstanceField
        invoke-static { v0, $endpointRegister }, $messageClass->parseFrom($messageClass[B)$messageClass
        move-result-object v0
        sget-object v1, $commandDefaultInstanceField
        invoke-virtual { v1 }, $messageClass->createBuilder()$messageBuilderClass
        move-result-object v1
        check-cast v1, $extendableBuilderClass
        sget-object v2, $queueAddEndpointExtensionField
        invoke-virtual { v1, v2, v0 }, $setExtensionMethod
        invoke-virtual { v1 }, $messageBuilderClass->build()$messageClass
        move-result-object v0
    """
}
