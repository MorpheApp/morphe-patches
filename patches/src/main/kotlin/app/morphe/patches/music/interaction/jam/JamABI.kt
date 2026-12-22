/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3014
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.jam

import app.morphe.patcher.Match
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.validate
import app.morphe.patches.shared.misc.fix.proto.protoDefaultInstanceFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val EXECUTOR = "Ljava/util/concurrent/Executor;"
private const val HANDLER = "Landroid/os/Handler;"

/**
 * Native members resolved from stable queue relationships. The patch installs bridges from these
 * references; extension code never observes a YouTube Music implementation name.
 */
internal data class JamQueueAbi(
    val managerType: String,
    val constructor: MethodReference,
    val enqueue: MethodReference,
    val command: ProtoAbi,
    val executor: FieldReference,
    val storage: QueueStorageAbi,
    val displays: QueueDisplaysAbi,
    val callback: QueueCallbackAbi,
    val item: QueueItemAbi,
    val remove: MethodReference,
    val menu: QueueMenuAbi,
    val selection: MethodReference,
    val mutation: QueueMutationAbi,
)

internal data class ProtoAbi(
    val type: String,
    val defaultInstance: FieldReference,
    val parser: MethodReference,
)

internal data class QueueStorageAbi(
    val field: FieldReference,
    val type: String,
    val items: MethodReference,
    val lane: MethodReference,
    val currentIndex: MethodReference,
    val mode: MethodReference,
    val localMode: FieldReference,
    val laneType: String,
    val laneMove: MethodReference,
    val listenerType: String,
    val attachListener: MethodReference,
    val detachListener: MethodReference,
)

internal data class QueueDisplaysAbi(val primary: QueueDisplayAbi, val autoplay: QueueDisplayAbi)

internal data class QueueDisplayAbi(
    val managerField: FieldReference,
    val type: String,
    val list: FieldReference,
    val handler: FieldReference,
    val refresh: MethodReference,
    val currentIndex: MethodReference,
    val commitMove: MethodReference,
    val pendingMove: FieldReference,
)

internal data class QueueCallbackAbi(
    val type: String,
    val constructor: MethodReference,
    val manager: FieldReference,
    val success: MethodReference,
    val failure: MethodReference,
    val responseType: String,
    val responseItems: FieldReference,
)

internal data class QueueItemAbi(
    val type: String,
    val videoId: MethodReference,
    val persistentId: MethodReference,
    val metadataType: String,
    val title: MethodReference,
    val artist: MethodReference,
    val artwork: MethodReference,
    val artworkList: FieldReference,
    val thumbnailType: String,
    val thumbnailUrl: FieldReference,
    val implementations: List<QueueItemImplementationAbi>,
    val createItem: QueueItemImplementationAbi,
    val itemProto: ProtoAbi,
    val factory: FieldReference,
    val menuPayload: QueueItemMenuPayloadAbi? = null,
)

internal data class QueueItemImplementationAbi(val type: String)

internal data class QueueItemMenuPayloadAbi(val type: String)

internal data class QueueMenuAbi(
    val dispatcher: FieldReference,
    val dispatch: MethodReference,
    val responseType: String,
    val responseItems: FieldReference,
)

internal data class QueueMutationAbi(
    val provider: FieldReference,
    val providerMethod: MethodReference,
    val notifierType: String,
    val move: MethodReference,
)

/**
 * Resolves Jam's native queue ABI once, from the queue-operation fingerprint outward. Every
 * member comes from a fingerprint or a field of a resolved type, and fails with a
 * subsystem-specific message instead of silently selecting an arbitrary host member.
 */
internal fun resolveJamQueueAbi(): JamQueueAbi {
    val queueMatch = QueueEnqueueFingerprint.match()
    val manager = queueMatch.originalClassDef
    val enqueue = queueMatch.originalMethod
    val command = resolveProto(enqueue.parameters().single(), "queue command")
    val managerConstructor = resolveQueueManagerConstructor()
    val executor =
        manager.fields.singleOrNull { it.type == EXECUTOR }
            ?: error("Missing or ambiguous Jam queue executor")
    val storage = resolveStorage(manager)
    val displays = resolveDisplays(storage)
    val removal = QueueRemovalFingerprint.match()
    val remove = removal.originalMethod
    val item = resolveItem(manager, remove)
    val callback = resolveCallback(queueMatch.instructionMatches[2].methodReference, manager.type)
    val menu = resolveMenu(queueMatch, callback)
    val selection = QueueItemSelectionFingerprint.originalMethod
    val mutation = resolveMutation(removal, displays.moveNotifier)

    return JamQueueAbi(
        manager.type,
        managerConstructor,
        enqueue,
        command,
        executor,
        storage,
        displays.abi,
        callback,
        item,
        remove,
        menu,
        selection,
        mutation,
    )
}

/** The operations manager has a single construction/capture point. */
internal fun resolveQueueManagerConstructor(): Method =
    QueueManagerConstructorFingerprint.matchAll().singleOrNull()?.originalMethod
        ?: throw PatchException("Ambiguous Jam queue manager constructor")

internal fun resolveProto(type: String, concept: String): ProtoAbi {
    val message = classDefBy(type)
    val defaultInstance =
        protoDefaultInstanceFingerprint(message.type)
            .instructionMatches[0]
            .getFieldAccessed()
    if (validate) {
        require(
            AccessFlags.STATIC.isSet(defaultInstance.accessFlags) &&
                AccessFlags.PUBLIC.isSet(defaultInstance.accessFlags)
        ) {
            "Jam $concept protobuf default instance must be public and static"
        }
    }
    val parser = protoParserFingerprint(interfaceClosure(message.type)).originalMethod
    return ProtoAbi(type, defaultInstance, parser)
}

internal fun resolveStorage(manager: ClassDef): QueueStorageAbi {
    val storage = QueueStorageFingerprint.originalClassDef
    val field =
        manager.fields.singleOrNull { it.type == storage.type }
            ?: error("Missing or ambiguous Jam queue storage reachable from queue manager")
    val items = QueueSnapshotFingerprint.originalMethod
    val lane = QueueLaneFingerprint.originalMethod
    val laneMove = QueueLaneMoveFingerprint.originalMethod
    val currentIndex = QueueCurrentIndexFingerprint.originalMethod
    val mode = QueueModeFingerprint.originalMethod
    val localMode = resolveLocalMode(mode)

    // The displayed list implements the lane contract, including its listener registration.
    val attach = DisplayedQueueAttachListenerFingerprint.originalMethod
    val listenerType = attach.parameters().single()
    if (validate) {
        val detach = DisplayedQueueDetachListenerFingerprint.originalMethod
        require(detach.parameters() == listOf(listenerType)) {
            "Jam queue listener attach and detach operations disagree on the listener type"
        }
    }

    return QueueStorageAbi(
        field,
        storage.type,
        items,
        lane,
        currentIndex,
        mode,
        localMode,
        lane.returnType,
        laneMove,
        listenerType,
        QueueLaneAttachListenerFingerprint.originalMethod,
        QueueLaneDetachListenerFingerprint.originalMethod,
    )
}

private fun resolveLocalMode(mode: MethodReference): FieldReference {
    if (validate) {
        val enum = classDefBy(mode.returnType)
        require(AccessFlags.ENUM.isSet(enum.accessFlags)) { "Jam queue mode is not an enum" }
    }
    return LocalQueueModeFingerprint.instructionMatches[2].fieldReference
}

private class ResolvedDisplays(val abi: QueueDisplaysAbi, val moveNotifier: MethodReference)

private fun resolveDisplays(storage: QueueStorageAbi): ResolvedDisplays {
    val display = QueueDisplayFingerprint.originalClassDef
    // The manager fields holding the main (lane 0) and autoplay (lane 1) displayed queues.
    val primary = QueueDisplayLaneFingerprint.instructionMatches[3].fieldReference
    val autoplay = AutoplayDisplayLaneFingerprint.instructionMatches[3].fieldReference
    if (validate) {
        require(primary != autoplay) {
            "Jam main and autoplay displayed queues must be distinct fields"
        }
    }

    val list =
        display.fields.singleOrNull { it.type == storage.laneType }
            ?: error("Missing or ambiguous Jam displayed queue list field")
    val handler =
        display.fields.singleOrNull { it.type == HANDLER }
            ?: error("Missing or ambiguous Jam displayed queue UI handler")
    val current = DisplayedQueueCurrentFingerprint.originalMethod
    val refresh = DisplayedQueueRefreshFingerprint.originalMethod
    val moveMatch = DisplayedQueueMoveFingerprint.match()
    val pending = moveMatch.instructionMatches[2].fieldReference

    fun abi(managerField: FieldReference) = QueueDisplayAbi(
        managerField,
        display.type,
        list,
        handler,
        refresh,
        current,
        moveMatch.originalMethod,
        pending,
    )
    return ResolvedDisplays(
        QueueDisplaysAbi(abi(primary), abi(autoplay)),
        moveMatch.instructionMatches[1].methodReference,
    )
}

private fun resolveItem(manager: ClassDef, remove: Method): QueueItemAbi {
    val itemType = remove.parameters().single()
    val persistentId = QueuePersistentIdFingerprint.originalMethod
    val videoId = QueueVideoIdFingerprint.originalMethod

    // The watch page binds the title, the title again, then the artist of the current item.
    val binding = NowPlayingMetadataBindingFingerprint.instructionMatches
    val metadataType = queueMetadataType()
    val title = binding[1].methodReference
    val artist = binding[5].methodReference
    if (validate) {
        require(
            (2..4 step 2).all { binding[it].castType() == metadataType } &&
                binding[3].methodReference == title && title.definingClass == metadataType &&
                artist.definingClass == metadataType && artist != title
        ) {
            "Unable to confirm Jam queue title and artist metadata accessors"
        }
    }

    val artworkMatch = QueueArtworkFingerprint.instructionMatches
    val artwork = artworkMatch[0].methodReference
    val artworkList = artworkMatch[2].fieldReference
    val thumbnailType = artworkMatch[4].castType()
    val thumbnailUrl = artworkMatch[5].fieldReference
    if (validate) {
        require(
            artworkList.definingClass == artwork.returnType &&
                thumbnailUrl.definingClass == thumbnailType
        ) {
            "Unable to confirm Jam queue artwork thumbnail fields"
        }
    }

    val implementations =
        QueueItemImplementationFingerprint.matchAll()
            .map { it.originalClassDef.type }
            .distinct()
            .map(::QueueItemImplementationAbi)
    val constructor = QueueItemConstructorFingerprint.originalMethod
    val itemProto = resolveProto(constructor.parameters()[1], "queue item")
    val factory =
        manager.fields.singleOrNull { it.type == constructor.parameters()[2] }
            ?: error("Missing or ambiguous Jam native queue item factory")

    return QueueItemAbi(
        itemType,
        videoId,
        persistentId,
        metadataType,
        title,
        artist,
        artwork,
        artworkList,
        thumbnailType,
        thumbnailUrl,
        implementations,
        QueueItemImplementationAbi(constructor.definingClass),
        itemProto,
        factory,
    )
}

private fun resolveCallback(
    constructor: MethodReference,
    managerType: String,
): QueueCallbackAbi {
    val callback = classDefBy(constructor.definingClass)
    val manager = callback.fields.singleOrNull { it.type == managerType }
        ?: error("Missing or ambiguous Jam queue callback manager field")
    val successMatch = QueueCallbackSuccessFingerprint.match()
    val responseType = successMatch.instructionMatches[0].castType()
    val responseItems = successMatch.instructionMatches[1].fieldReference
    if (validate) {
        require(responseItems.definingClass == responseType) {
            "Unable to confirm Jam queue completion item list"
        }
    }
    val failure = QueueCallbackFailureFingerprint.originalMethod
    return QueueCallbackAbi(
        callback.type,
        constructor,
        manager,
        successMatch.originalMethod,
        failure,
        responseType,
        responseItems,
    )
}

/** The menu reuses the enqueue dispatcher, which completes with the callback's response. */
private fun resolveMenu(
    queueMatch: Match,
    callback: QueueCallbackAbi,
): QueueMenuAbi {
    val dispatch = queueMatch.instructionMatches[0].methodReference
    val dispatcher = queueMatch.instructionMatches[1].fieldReference
    if (validate) {
        require(dispatcher.type == dispatch.definingClass) {
            "Unable to confirm Jam native menu dispatcher field"
        }
    }
    return QueueMenuAbi(dispatcher, dispatch, callback.responseType, callback.responseItems)
}

internal fun resolveMutation(removal: Match, move: MethodReference): QueueMutationAbi {
    val provider = removal.instructionMatches[1].fieldReference
    val providerMethod = removal.instructionMatches[2].methodReference
    val notifierType = removal.instructionMatches[3].castType()
    if (validate) {
        val notifier = removal.instructionMatches[4].methodReference
        require(
            provider.type == providerMethod.definingClass &&
                notifier.definingClass == notifierType &&
                move.definingClass == notifierType &&
                move.parameterTypes[0] == move.parameterTypes[1]
        ) {
            "Unable to confirm Jam native queue mutation notifier"
        }
    }
    return QueueMutationAbi(provider, providerMethod, notifierType, move)
}

/** The type and its supertypes, as far as the app defines them. */
internal fun interfaceClosure(type: String): Set<String> {
    val visited = mutableSetOf<String>()
    fun visit(candidate: String) {
        if (!visited.add(candidate)) return
        // Platform and library supertypes are not app classes and end the walk.
        val classDef = classDefByOrNull(candidate) ?: return
        classDef.interfaces.forEach(::visit)
        classDef.superclass?.let(::visit)
    }
    visit(type)
    return visited
}

internal fun implementsType(type: String, parent: String): Boolean =
    parent in interfaceClosure(type)

private fun Method.parameters(): List<String> = parameterTypes.map { it.toString() }
