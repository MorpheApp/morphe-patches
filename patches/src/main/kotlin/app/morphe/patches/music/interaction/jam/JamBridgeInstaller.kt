/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3014
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.jam

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.cloneParameters
import app.morphe.patcher.util.getMutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.toPublicAccessFlags
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val BRIDGE = "Lapp/morphe/extension/music/patches/jam/YouTubeMusicBridge;"
private const val ACCESS = $$"Lapp/morphe/extension/music/patches/jam/YouTubeMusicBridge$QueueAccess;"
private const val ITEM_ACCESS = $$"Lapp/morphe/extension/music/patches/jam/YouTubeMusicBridge$ItemAccess;"
private const val ARTWORK_ACCESS = $$"Lapp/morphe/extension/music/patches/jam/YouTubeMusicBridge$ArtworkAccess;"
private const val THUMBNAIL_ACCESS = $$"Lapp/morphe/extension/music/patches/jam/YouTubeMusicBridge$ThumbnailAccess;"
private const val NATIVE_LIST = "Lapp/morphe/extension/music/patches/jam/NativeQueueList;"
private const val JAM_COMPLETION = "Lapp/morphe/extension/music/patches/jam/JamCompletion;"
internal const val JAM_UI = "Lapp/morphe/extension/music/patches/jam/JamUI;"
internal const val JAM_MIRROR = "Lapp/morphe/extension/music/patches/jam/JamMirror;"
internal const val JAM_METADATA = "Lapp/morphe/extension/music/patches/jam/JamMetadata;"
internal const val JAM_ARTWORK = "Lapp/morphe/extension/music/patches/jam/JamArtwork;"
internal const val JAM_MENU = "Lapp/morphe/extension/music/patches/jam/JamMenu;"

/** Installs the queue-facing native bridges selected by [resolveJamQueueAbi]. */
internal fun installJamQueueBridges(queue: JamQueueAbi) {
    installQueueAccess(queue)
    installQueueCallback(queue)
    installNativeQueueListAdapter(queue.storage)
    installQueueItemAccess(queue.item)
    installQueueManagerCapture(queue)
}

private fun installQueueAccess(queue: JamQueueAbi) {
    val manager = mutableClassDefBy(queue.managerType)
    val enqueue = queue.enqueue.getMutableMethod()
    val localEnqueue = enqueue.name
    enqueue.setName("patch_jamLocalEnqueue")
    manager.addMethod(
        name = localEnqueue,
        accessFlags = AccessFlags.getAccessFlagsForMethod(enqueue.accessFlags).toList(),
        parameters = listOf(queue.command.type),
        smali = """
            invoke-static {}, $JAM_UI->enabled()Z
            move-result v0
            if-eqz v0, :local
            invoke-virtual {p1}, ${queue.command.type}->toByteArray()[B
            move-result-object v0
            invoke-static {p0, v0}, $JAM_UI->offer($ACCESS[B)Z
            move-result v0
            if-eqz v0, :local
            return-void
            :local
            ${queue.enqueue.invokeOpcode} {p0, p1}, $enqueue
            return-void
        """
    )
    manager.addPatchInterface(
        ACCESS,
        "patch_jamEnqueue",
        queue.command.decode("p1", "v0") + """
        ${queue.enqueue.invokeOpcode} {p0, v0}, $enqueue
        return-void
    """
    )
    manager.addPatchInterface(ACCESS, "patch_jamExecutor", queue.executor)
    installQueueSnapshots(manager, queue)
    installQueueItemMetadata(manager, queue)
    installQueueCreation(manager, queue)
    installQueueDisplayAccess(manager, queue.displays, queue.storage)
    installQueueOperations(manager, queue)
    installQueueMenu(manager, queue)
    installQueueSelection(queue)
}

private fun installQueueSnapshots(manager: MutableClass, queue: JamQueueAbi) {
    manager.addPatchInterface(
        ACCESS,
        "patch_jamLaneItems",
        """
            iget-object v0, p0, ${queue.storage.field}
            ${queue.storage.items.invokeOpcode} {v0, p1}, ${queue.storage.items}
            move-result-object v0
            invoke-interface {v0}, Ljava/util/List;->toArray()[Ljava/lang/Object;
            move-result-object v0
            return-object v0
        """
    )
    installNativeAccessor(
        manager,
        ACCESS,
        "patch_jamCurrent",
        queue.storage.currentIndex,
        receiverField = queue.storage.field,
    )
    manager.addPatchInterface(
        ACCESS,
        "patch_jamLocal",
        """
            iget-object v0, p0, ${queue.storage.field}
            ${queue.storage.mode.invokeOpcode} {v0}, ${queue.storage.mode}
            move-result-object v0
            sget-object v1, ${queue.storage.localMode}
            if-ne v0, v1, :remote
            const/4 v0, 0x1
            return v0
            :remote
            const/4 v0, 0x0
            return v0
        """
    )
}

private fun installQueueItemMetadata(
    manager: MutableClass,
    queue: JamQueueAbi,
) {
    val item = queue.item
    installNativeAccessor(manager, ACCESS, "patch_jamVideoId", item.videoId, opaqueReceiver = true)
    installNativeAccessor(manager, ACCESS, "patch_jamItemId", item.persistentId, opaqueReceiver = true)
}

private fun installQueueCreation(manager: MutableClass, queue: JamQueueAbi) {
    val item = queue.item
    manager.addPatchInterface(
        ACCESS,
        "patch_jamCreateItem",
        item.itemProto.decode("p1", "v1") + """
        iget-object v3, p0, ${item.factory}
        new-instance v0, ${item.createItem.type}
        invoke-direct {v0, p2, p3, v1, v3}, ${item.createItem.type}-><init>(J${item.itemProto.type}${item.factory.type})V
        return-object v0
    """
    )
}

private fun installQueueDisplayAccess(
    manager: MutableClass,
    displays: QueueDisplaysAbi,
    storage: QueueStorageAbi,
) {
    installDisplayAccess(manager, displays.primary, storage, "DisplayedList", "Display")
    installDisplayAccess(manager, displays.autoplay, storage, "DisplayedAutoplay", "Autoplay")
    listOf(displays.primary, displays.autoplay)
        .distinctBy { it.type }
        .forEach { display -> installDisplayInterception(display) }
}

private fun installDisplayAccess(
    manager: MutableClass,
    display: QueueDisplayAbi,
    storage: QueueStorageAbi,
    property: String,
    refresh: String,
) {
    manager.addPatchInterface(
        ACCESS,
        "patch_jam$property",
        """
            iget-object v0, p0, ${display.managerField}
            iget-object v0, v0, ${display.list}
            return-object v0
        """,
        parameters = emptyList(),
    )
    manager.addPatchInterface(
        ACCESS,
        "patch_jam$property",
        """
            iget-object v0, p0, ${display.managerField}
            iget-object v1, v0, ${display.list}
            if-eqz v1, :set
            ${storage.detachListener.invokeOpcode} {v1, v0}, ${storage.detachListener}
            :set
            check-cast p1, ${storage.laneType}
            iput-object p1, v0, ${display.list}
            ${storage.attachListener.invokeOpcode} {p1, v0}, ${storage.attachListener}
            ${display.refresh.invokeOpcode} {v0}, ${display.refresh}
            return-void
        """,
        parameters = listOf("Ljava/lang/Object;"),
    )
    manager.addPatchInterface(
        ACCESS,
        "patch_jamRefresh$refresh",
        """
            iget-object v0, p0, ${display.managerField}
            ${display.refresh.invokeOpcode} {v0}, ${display.refresh}
            return-void
        """
    )
    if (property == "DisplayedList") {
        // 9.49+ declares the handler private, and the manager reads it from another class.
        display.handler.makePublic()
        manager.addPatchInterface(
            ACCESS,
            "patch_jamViewThread",
            """
                iget-object v0, p0, ${display.managerField}
                iget-object v0, v0, ${display.handler}
                invoke-virtual {v0, p1}, Landroid/os/Handler;->post(Ljava/lang/Runnable;)Z
                return-void
            """
        )
    }
}

private fun installDisplayInterception(display: QueueDisplayAbi) {
    val controller = mutableClassDefBy(display.type)
    val current = display.currentIndex.getMutableMethod()
    val currentName = current.name
    current.setName("patch_jamLocalCurrent")
    controller.addMethod(
        name = currentName,
        accessFlags = AccessFlags.getAccessFlagsForMethod(current.accessFlags).toList(),
        returnType = "I",
        smali = """
            iget-object v0, p0, ${display.list}
            invoke-static {v0}, $JAM_MIRROR->current(Ljava/lang/Object;)I
            move-result v0
            const/4 v1, -0x2
            if-ne v0, v1, :done
            ${display.currentIndex.invokeOpcode} {p0}, $current
            move-result v0
            :done
            return v0
        """
    )
    val move = display.commitMove.getMutableMethod()
    val moveName = move.name
    move.setName("patch_jamLocalMove")
    controller.addMethod(
        name = moveName,
        accessFlags = AccessFlags.getAccessFlagsForMethod(move.accessFlags).toList(),
        parameters = listOf("I", "I"),
        smali = """
            iget-object v0, p0, ${display.list}
            invoke-static {v0, p1, p2}, $JAM_MIRROR->move(Ljava/lang/Object;II)Z
            move-result v0
            if-eqz v0, :local
            const/4 v0, 0x0
            iput-object v0, p0, ${display.pendingMove}
            return-void
            :local
            ${display.commitMove.invokeOpcode} {p0, p1, p2}, $move
            return-void
        """
    )
}

private fun installQueueOperations(manager: MutableClass, queue: JamQueueAbi) {
    val remove = queue.remove.getMutableMethod()
    val removeName = remove.name
    remove.setName("patch_jamLocalRemove")
    manager.addMethod(
        name = removeName,
        accessFlags = AccessFlags.getAccessFlagsForMethod(remove.accessFlags).toList(),
        parameters = listOf(queue.item.type),
        smali = """
            invoke-static {p1}, $JAM_MIRROR->remove(Ljava/lang/Object;)Z
            move-result v0
            if-nez v0, :done
            ${queue.remove.invokeOpcode} {p0, p1}, $remove
            :done
            return-void
        """
    )
    manager.addPatchInterface(
        ACCESS,
        "patch_jamRemoveItem",
        remove
    )
    manager.addPatchInterface(
        ACCESS,
        "patch_jamMoveLane",
        """
            iget-object v0, p0, ${queue.storage.field}
            ${queue.storage.lane.invokeOpcode} {v0, p1}, ${queue.storage.lane}
            move-result-object v0
            ${queue.storage.laneMove.invokeOpcode} {v0, p2, p3}, ${queue.storage.laneMove}
            return-void
        """
    )
    val comparable = queue.mutation.move.parameters().first()
    manager.addPatchInterface(
        ACCESS,
        "patch_jamNotifyMove",
        """
            check-cast p1, $comparable
            check-cast p2, $comparable
            iget-object v0, p0, ${queue.mutation.provider}
            ${queue.mutation.providerMethod.invokeOpcode} {v0}, ${queue.mutation.providerMethod}
            move-result-object v0
            check-cast v0, ${queue.mutation.notifierType}
            ${queue.mutation.move.invokeOpcode} {v0, p1, p2}, ${queue.mutation.move}
            return-void
        """
    )
}

private fun installQueueMenu(manager: MutableClass, queue: JamQueueAbi) {
    manager.addPatchInterface(
        ACCESS,
        "patch_jamRequestMenu",
        queue.command.decode("p1", "v0") + """
        iget-object v1, p0, ${queue.menu.dispatcher}
        invoke-virtual {p0}, ${manager.type}->patch_jamExecutor()Ljava/util/concurrent/Executor;
        move-result-object v2
        ${queue.menu.dispatch.invokeOpcode} {v1, v0, v2}, ${queue.menu.dispatch}
        move-result-object v0
        return-object v0
    """
    )
    manager.addPatchInterface(
        ACCESS,
        "patch_jamMenuItems",
        """
            check-cast p1, ${queue.menu.responseType}
            iget-object p1, p1, ${queue.menu.responseItems}
            invoke-interface {p1}, Ljava/util/List;->toArray()[Ljava/lang/Object;
            move-result-object p1
            return-object p1
        """
    )
}

private fun installQueueSelection(queue: JamQueueAbi) {
    val owner = mutableClassDefBy(queue.selection.definingClass)
    val local = queue.selection.getMutableMethod()
    val name = local.name
    local.setName("patch_jamLocalSelection")
    owner.addMethod(
        name = name,
        accessFlags = AccessFlags.getAccessFlagsForMethod(local.accessFlags).toList(),
        returnType = "Z",
        parameters = listOf(queue.item.type, "Z"),
        smali = """
            invoke-static {p1}, $JAM_MIRROR->selection(Ljava/lang/Object;)I
            move-result v0
            if-gez v0, :done
            ${queue.selection.invokeOpcode} {p0, p1, p2}, $local
            move-result v0
            :done
            return v0
        """
    )
}

private fun installQueueCallback(queue: JamQueueAbi) {
    val callback = mutableClassDefBy(queue.callback.type)
    val constructor = queue.callback.constructor.getMutableMethod()
    constructor.findInstructionIndicesReversedOrThrow(Opcode.RETURN_VOID).forEach { index ->
        constructor.addInstructions(
            index,
            "invoke-static {p0}, $JAM_COMPLETION->attach(Ljava/lang/Object;)V",
        )
    }
    installCallbackBridge(callback, queue.callback.success, queue, true)
    installCallbackBridge(callback, queue.callback.failure, queue, false)
}

private fun installCallbackBridge(
    callback: MutableClass,
    reference: MethodReference,
    queue: JamQueueAbi,
    succeeds: Boolean,
) {
    val native = reference.getMutableMethod()
    val name = native.name
    native.setName(if (succeeds) "patch_jamLocalSuccess" else "patch_jamLocalFailure")
    val completion = if (succeeds)
        """
            check-cast p1, ${queue.callback.responseType}
            iget-object v0, p1, ${queue.callback.responseItems}
            iget-object v1, p0, ${queue.callback.manager}
            invoke-static {p0, v0, v1}, $JAM_COMPLETION->succeeded(Ljava/lang/Object;Ljava/util/List;$ACCESS)V
        """
    else
        "invoke-static {p0}, $JAM_COMPLETION->failed(Ljava/lang/Object;)V"

    callback.addMethod(
        name = name,
        accessFlags = AccessFlags.getAccessFlagsForMethod(native.accessFlags).toList(),
        parameters = reference.parameters(),
        smali = """
            ${reference.invokeOpcode} {p0, p1}, $native
            $completion
            return-void
        """
    )
}

private fun installNativeQueueListAdapter(storage: QueueStorageAbi) {
    val nativeList = mutableClassDefBy(NATIVE_LIST)
    listOf(
        storage.laneMove to "invoke-virtual {p0, p1, p2}, $NATIVE_LIST->move(II)V",
        // JamMirror refreshes the outer displayed list after replacing these items or applying
        // an optimistic edit. That list notifies its own listeners, so this backing list keeps
        // no listeners and does not notify a second time for the same update.
        storage.attachListener to "",
        storage.detachListener to "",
    ).forEach { (native, call) ->
        nativeList.addPatchInterface(
            storage.laneType,
            native.name,
            """
                $call
                return-void
            """,
            native.parameters(),
        )
    }
}

private fun installQueueItemAccess(item: QueueItemAbi) {
    val menuPayload =
        requireNotNull(item.menuPayload) { "Unable to install Jam queue-item menu payload bridge" }
    val metadataAccess = $$"Lapp/morphe/extension/music/patches/jam/YouTubeMusicBridge$MetadataAccess;"
    item.implementations.forEach { implementation ->
        val nativeItem = mutableClassDefBy(implementation.type)
        listOf("patch_jamTitle" to item.title, "patch_jamArtist" to item.artist).forEach {
            (name, accessor) ->
            nativeItem.addPatchInterface(metadataAccess, name, accessor)
        }
        check(implementsType(nativeItem.type, menuPayload.type)) {
            "Jam queue item ${nativeItem.type} cannot provide the resolved menu payload"
        }
        nativeItem.addPatchInterface(ITEM_ACCESS, "patch_jamArtwork", item.artwork)
        nativeItem.addPatchInterface(
            ITEM_ACCESS,
            "patch_jamMenuPayload",
            """
                check-cast p0, ${menuPayload.type}
                return-object p0
            """
        )
    }
    val artwork = mutableClassDefBy(item.artwork.returnType)
    artwork.addPatchInterface(
        ARTWORK_ACCESS,
        "patch_jamThumbnailEntries",
        """
            iget-object v0, p0, ${item.artworkList}
            invoke-interface {v0}, Ljava/util/List;->toArray()[Ljava/lang/Object;
            move-result-object v0
            return-object v0
        """
    )
    val thumbnail = mutableClassDefBy(item.thumbnailType)
    thumbnail.addPatchInterface(THUMBNAIL_ACCESS, "patch_jamThumbnailUrl", item.thumbnailUrl)
}

private fun installQueueManagerCapture(queue: JamQueueAbi) {
    installQueueConstructorCapture(queue.constructor, "$BRIDGE->capture($ACCESS)V")
}

/**
 * Calls [captureMethod] with the new queue manager before every return of its constructor.
 * The current mutable method is cloned, so a capture added by another patch is kept.
 */
internal fun installQueueConstructorCapture(
    constructorMethod: MethodReference,
    captureMethod: String,
) {
    val constructor = constructorMethod.getMutableMethod().cloneParameters()
    constructor.findInstructionIndicesReversedOrThrow(Opcode.RETURN_VOID).forEach { index ->
        constructor.addInstructions(
            index,
            "invoke-static { p0 }, $captureMethod",
        )
    }
}

private fun MethodReference.parameters(): List<String> = parameterTypes.map { it.toString() }

private fun FieldReference.makePublic() {
    val field = mutableClassDefBy(definingClass).fields.single { it.name == name && it.type == type }
    field.accessFlags = field.accessFlags.toPublicAccessFlags()
}
