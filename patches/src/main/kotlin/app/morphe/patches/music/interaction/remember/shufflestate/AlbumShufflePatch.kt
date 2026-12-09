/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.music.interaction.remember.shufflestate

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.music.interaction.jam.installNativeAccessor
import app.morphe.patches.music.interaction.jam.installQueueConstructorCapture
import app.morphe.patches.music.interaction.jam.invokeKind
import app.morphe.patches.music.interaction.jam.resolveJamQueueAbi
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.music.video.information.musicVideoTimeHook
import app.morphe.patches.music.video.playerresponse.Hook
import app.morphe.patches.music.video.playerresponse.addPlayerResponseMethodHook
import app.morphe.patches.music.video.playerresponse.musicPlayerResponseMethodHookPatch
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference

private const val EXTENSION = "Lapp/morphe/extension/music/patches/AlbumShufflePatch;"
private const val ACCESS = $$"Lapp/morphe/extension/music/patches/AlbumShufflePatch$QueueAccess;"

val albumShufflePatch = patch(
    name = "Shuffle only unplayed album tracks",
    description = "When turning on shuffle during an album, shuffles only tracks that have yet to play in the current queue.",
    default = false,
) {
    dependsOn(rememberShuffleStatePatch, musicPlayerResponseMethodHookPatch)
    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.PLAYER.addPreferences(
            SwitchPreference("morphe_music_shuffle_unplayed_albums", summary = true),
        )
        val queue = resolveJamQueueAbi()
        val manager = mutableClassDefBy(queue.managerType)
        val storage = queue.storage
        val mutation = queue.mutation
        manager.addPatchInterface(ACCESS, "patch_albumShuffleExecutor", queue.executor)
        installNativeAccessor(manager, ACCESS, "patch_albumShuffleCurrent", storage.currentIndex, receiverField = storage.field)
        installNativeAccessor(manager, ACCESS, "patch_albumShuffleItemId", queue.item.persistentId, opaqueReceiver = true)
        installNativeAccessor(manager, ACCESS, "patch_albumShuffleVideoId", queue.item.videoId, opaqueReceiver = true)
        manager.addPatchInterface(ACCESS, "patch_albumShuffleItems", """
            iget-object v0, p0, ${storage.field}
            const/4 v1, 0x0
            ${invokeKind(storage.items)} {v0, v1}, ${storage.items}
            move-result-object v0
            return-object v0
        """)
        manager.addPatchInterface(ACCESS, "patch_albumShuffleLocal", """
            iget-object v0, p0, ${storage.field}
            ${invokeKind(storage.mode)} {v0}, ${storage.mode}
            move-result-object v0
            sget-object v1, ${storage.localMode}
            if-ne v0, v1, :remote
            const/4 v0, 0x1
            return v0
            :remote
            const/4 v0, 0x0
            return v0
        """)
        manager.addPatchInterface(ACCESS, "patch_albumShuffleMove", """
            iget-object v0, p0, ${storage.field}
            const/4 v1, 0x0
            ${invokeKind(storage.lane)} {v0, v1}, ${storage.lane}
            move-result-object v0
            ${invokeKind(storage.laneMove)} {v0, p1, p2}, ${storage.laneMove}
            return-void
        """)
        val comparable = mutation.move.parameterTypes.first()
        manager.addPatchInterface(ACCESS, "patch_albumShuffleNotifyMove", """
            check-cast p1, $comparable
            check-cast p2, $comparable
            iget-object v0, p0, ${mutation.provider}
            ${invokeKind(mutation.providerMethod)} {v0}, ${mutation.providerMethod}
            move-result-object v0
            check-cast v0, ${mutation.notifierType}
            ${invokeKind(mutation.move)} {v0, p1, p2}, ${mutation.move}
            return-void
        """)
        installQueueConstructorCapture(queue.constructor, "$EXTENSION->setQueue($ACCESS)V")
        addPlayerResponseMethodHook(Hook.VideoIdAndPlaylistId("$EXTENSION->onPlaylist(Ljava/lang/String;Ljava/lang/String;I)V"))
        musicVideoTimeHook(EXTENSION, "onPlaybackTime")
        ShuffleOnClickFingerprint.method.addInstruction(0, "invoke-static {}, $EXTENSION->onShuffleClick()V")
    }
}
