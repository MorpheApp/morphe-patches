/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3471
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.audiovideoswitch

import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.music.interaction.jam.concreteImplementationsOf
import app.morphe.patches.music.interaction.jam.resolveQueueTextMetadata
import app.morphe.patches.music.interaction.jam.decode
import app.morphe.patches.music.interaction.jam.installNativeAccessor
import app.morphe.patches.music.interaction.jam.installQueueConstructorCapture
import app.morphe.patches.music.interaction.jam.invokeKind
import com.android.tools.smali.dexlib2.AccessFlags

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
        ${invokeKind(queue.enqueue)} {p0, v0}, ${queue.enqueue}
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
            ${invokeKind(queue.storage.items)} {v0, v1}, ${queue.storage.items}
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
            ${invokeKind(queue.storage.lane)} {v0, v1}, ${queue.storage.lane}
            move-result-object v0
            ${invokeKind(queue.storage.laneMove)} {v0, p1, p2}, ${queue.storage.laneMove}
            return-void
        """
    )
    manager.addPatchInterface(
        ACCESS,
        "patch_atvPrimaryLane",
        """
            iget-object v0, p0, ${queue.storage.field}
            const/4 v1, 0x0
            ${invokeKind(queue.storage.lane)} {v0, v1}, ${queue.storage.lane}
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
            ${invokeKind(queue.storage.attachListener)} {p1, p2}, ${queue.storage.attachListener}
            return-void
        """
    )
    manager.addPatchInterface(
        ACCESS,
        "patch_atvLocal",
        """
            iget-object v0, p0, ${queue.storage.field}
            ${invokeKind(queue.storage.mode)} {v0}, ${queue.storage.mode}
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

    val textMetadata = runCatching { resolveQueueTextMetadata(queue.itemType) }.getOrNull()
    if (textMetadata != null) {
        val (contract, title, artist) = textMetadata
        val metadataAccess = $$"Lapp/morphe/extension/music/patches/EnableAudioVideoSwitchPatch$TrackMetadata;"
        concreteImplementationsOf(contract.type).forEach { implementation ->
            val metadata = mutableClassDefBy(implementation.type)
            metadata.addPatchInterface(metadataAccess, "patch_atvTitle", title)
            metadata.addPatchInterface(metadataAccess, "patch_atvArtist", artist)
        }
    }
    installQueueListener(queue.storage.listenerType)
    installAudioVideoSwitchCapture(queue)
}

/**
 * All the listener callbacks do the same thing, tell us the queue changed.
 */
private fun installQueueListener(listenerType: String) {
    val listener = mutableClassDefBy(QUEUE_LISTENER)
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
                    invoke-static {}, $AUTO_SONG_VERSION_CLASS->onQueueChanged()V
                    $returnDefault
                """,
                callback.parameterTypes.map { it.toString() },
            )
        }
}

private fun installAudioVideoSwitchCapture(queue: AudioVideoQueueAbi) {
    installQueueConstructorCapture(queue.constructor, "$EXTENSION_CLASS->capture($ACCESS)V")
}
