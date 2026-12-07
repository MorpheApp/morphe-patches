/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3471
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.audiovideoswitch

import app.morphe.patches.music.interaction.jam.ProtoAbi
import app.morphe.patches.music.interaction.jam.QueueEnqueueFingerprint
import app.morphe.patches.music.interaction.jam.QueueRemovalFingerprint
import app.morphe.patches.music.interaction.jam.QueueStorageAbi
import app.morphe.patches.music.interaction.jam.QueueVideoIdFingerprint
import app.morphe.patches.music.interaction.jam.queueItemType
import app.morphe.patches.music.interaction.jam.resolveProto
import app.morphe.patches.music.interaction.jam.resolveQueueManagerConstructor
import app.morphe.patches.music.interaction.jam.resolveStorage
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val EXECUTOR = "Ljava/util/concurrent/Executor;"

/**
 * The members the switch needs, resolved from the same stable queue relationships Jam uses so
 * enabling both patches never changes what is matched.
 */
internal data class AudioVideoQueueAbi(
    val managerType: String,
    val constructor: Method,
    val enqueue: MethodReference,
    val command: ProtoAbi,
    val executor: FieldReference,
    val storage: QueueStorageAbi,
    val remove: MethodReference,
    val itemType: String,
    val videoId: MethodReference,
)

internal fun resolveAudioVideoQueue(): AudioVideoQueueAbi {
    val queueMatch = QueueEnqueueFingerprint.match()
    val manager = queueMatch.originalClassDef
    val enqueue = queueMatch.originalMethod
    val command = resolveProto(enqueue.parameterTypes.single().toString(), "queue command")
    val constructor = resolveQueueManagerConstructor()
    val executor = manager.fields.singleOrNull { it.type == EXECUTOR }
        ?: error("Missing or ambiguous audio/video switch queue executor")
    val storage = resolveStorage(manager)
    val remove = QueueRemovalFingerprint.originalMethod
    val itemType = queueItemType()
    val videoId = QueueVideoIdFingerprint.originalMethod

    return AudioVideoQueueAbi(
        managerType = manager.type,
        constructor = constructor,
        enqueue = enqueue,
        command = command,
        executor = executor,
        storage = storage,
        remove = remove,
        itemType = itemType,
        videoId = videoId,
    )
}
