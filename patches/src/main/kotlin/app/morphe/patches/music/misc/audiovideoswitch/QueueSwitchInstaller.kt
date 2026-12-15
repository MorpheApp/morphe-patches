/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3471
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.audiovideoswitch

import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.music.interaction.jam.decode
import app.morphe.patches.music.interaction.jam.installIsLocalQueue
import app.morphe.patches.music.interaction.jam.installNativeAccessor
import app.morphe.patches.music.interaction.jam.installQueueConstructorCapture
import app.morphe.patches.music.interaction.jam.installQueueListener
import app.morphe.patches.music.interaction.jam.invokeOpcode

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/EnableAudioVideoSwitchPatch;"
private const val ACCESS =
    $$"Lapp/morphe/extension/music/patches/EnableAudioVideoSwitchPatch$QueueAccess;"
private const val QUEUE_LISTENER =
    $$"Lapp/morphe/extension/music/patches/AutoSongVersionPatch$QueueListener;"

/**
 * Every bridge is named patch_atv* and the original queue operations are never renamed here, so
 * enabling both patches never collides.
 */
internal fun installAudioVideoSwitchQueue(queue: AudioVideoQueueAbi) {
    val manager = mutableClassDefBy(queue.managerType)

    manager.addPatchInterface(
        ACCESS,
        "patch_atvEnqueue",
        queue.command.decode("p1", "v0") + """
        ${queue.enqueue.invokeOpcode} {p0, v0}, ${queue.enqueue}
        return-void
    """
    )
    manager.addPatchInterface(ACCESS, "patch_atvExecutor", queue.executor)
    installNativeAccessor(
        manager,
        ACCESS,
        "patch_atvCurrentIndex",
        queue.storage.currentIndex,
        receiverField = queue.storage.field,
    )
    manager.addPatchInterface(
        ACCESS,
        "patch_atvItems",
        """
            iget-object v0, p0, ${queue.storage.field}
            const/4 v1, 0x0
            ${queue.storage.items.invokeOpcode} {v0, v1}, ${queue.storage.items}
            move-result-object v0
            invoke-interface {v0}, Ljava/util/List;->toArray()[Ljava/lang/Object;
            move-result-object v0
            return-object v0
        """
    )
    installNativeAccessor(
        manager,
        ACCESS,
        "patch_atvVideoId",
        queue.videoId,
        opaqueReceiver = true,
    )
    manager.addPatchInterface(
        ACCESS,
        "patch_atvRemove",
        queue.remove
    )
    manager.addPatchInterface(
        ACCESS,
        "patch_atvMove",
        """
            iget-object v0, p0, ${queue.storage.field}
            const/4 v1, 0x0
            ${queue.storage.lane.invokeOpcode} {v0, v1}, ${queue.storage.lane}
            move-result-object v0
            ${queue.storage.laneMove.invokeOpcode} {v0, p1, p2}, ${queue.storage.laneMove}
            return-void
        """
    )
    manager.addPatchInterface(
        ACCESS,
        "patch_atvPrimaryLane",
        """
            iget-object v0, p0, ${queue.storage.field}
            const/4 v1, 0x0
            ${queue.storage.lane.invokeOpcode} {v0, v1}, ${queue.storage.lane}
            move-result-object v0
            return-object v0
        """
    )
    manager.addPatchInterface(
        ACCESS,
        "patch_atvAddListener",
        """
            check-cast p1, ${queue.storage.laneType}
            check-cast p2, ${queue.storage.listenerType}
            ${queue.storage.attachListener.invokeOpcode} {p1, p2}, ${queue.storage.attachListener}
            return-void
        """
    )
    installIsLocalQueue(manager, ACCESS, "patch_atvLocal", queue.storage)

    installQueueListener(queue.storage.listenerType, QUEUE_LISTENER, "$AUTO_SONG_VERSION_CLASS->onQueueChanged()V")
    installAudioVideoSwitchCapture(queue)
}

private fun installAudioVideoSwitchCapture(queue: AudioVideoQueueAbi) {
    installQueueConstructorCapture(queue.constructor, "$EXTENSION_CLASS->capture($ACCESS)V")
}
