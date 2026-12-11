/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6166
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.music.interaction.remember.shufflestate

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.music.interaction.jam.DisplayedQueueMoveFingerprint
import app.morphe.patches.music.interaction.jam.QueueEnqueueFingerprint
import app.morphe.patches.music.interaction.jam.QueueRemovalFingerprint
import app.morphe.patches.music.interaction.jam.QueueVideoIdFingerprint
import app.morphe.patches.music.interaction.jam.installNativeAccessor
import app.morphe.patches.music.interaction.jam.installQueueConstructorCapture
import app.morphe.patches.music.interaction.jam.invokeKind
import app.morphe.patches.music.interaction.jam.resolveMutation
import app.morphe.patches.music.interaction.jam.resolveQueueManagerConstructor
import app.morphe.patches.music.interaction.jam.resolveStorage
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.music.video.information.musicVideoInformationPatch
import app.morphe.patches.music.video.information.musicVideoTimeHook
import app.morphe.patches.music.video.playerresponse.Hook
import app.morphe.patches.music.video.playerresponse.addPlayerResponseMethodHook
import app.morphe.patches.music.video.playerresponse.musicPlayerResponseMethodHookPatch
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/AlbumShufflePatch;"
private const val QUEUE_ACCESS =
    $$"Lapp/morphe/extension/music/patches/AlbumShufflePatch$QueueAccess;"

private const val EXECUTOR = "Ljava/util/concurrent/Executor;"

@Suppress("unused")
val albumShufflePatch = patch(
    name = "Shuffle only unplayed album tracks",
    description = "Adds an option to shuffle only the album tracks that have not played yet " +
            "when shuffle is turned on during an album."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        musicVideoInformationPatch,
        musicPlayerResponseMethodHookPatch,
        // Hooks the shuffle click listener by its match index too, so it must patch first.
        rememberShuffleStatePatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.PLAYER.addPreferences(
            SwitchPreference("morphe_music_shuffle_unplayed_albums", summary = true),
        )

        // The queue members are resolved the same way as in Jam queue sharing.
        val manager = QueueEnqueueFingerprint.classDef
        val storage = resolveStorage(manager)
        val mutation = resolveMutation(
            QueueRemovalFingerprint.match(),
            DisplayedQueueMoveFingerprint.instructionMatches[1].methodReference,
        )
        val executor = manager.fields.singleOrNull { it.type == EXECUTOR }
            ?: error("Missing or ambiguous queue executor")

        manager.addPatchInterface(QUEUE_ACCESS, "patch_albumShuffleExecutor", executor)
        installNativeAccessor(
            manager,
            QUEUE_ACCESS,
            "patch_albumShuffleVideoId",
            QueueVideoIdFingerprint.originalMethod,
            opaqueReceiver = true,
        )
        // Lane 0 is the main queue. Lane 1 is the autoplay queue.
        manager.addPatchInterface(
            QUEUE_ACCESS,
            "patch_albumShuffleItems",
            """
                iget-object v0, p0, ${storage.field}
                const/4 v1, 0x0
                ${invokeKind(storage.items)} { v0, v1 }, ${storage.items}
                move-result-object v0
                return-object v0
            """
        )
        manager.addPatchInterface(
            QUEUE_ACCESS,
            "patch_albumShuffleIsLocal",
            """
                iget-object v0, p0, ${storage.field}
                ${invokeKind(storage.mode)} { v0 }, ${storage.mode}
                move-result-object v0
                sget-object v1, ${storage.localMode}
                if-ne v0, v1, :remote
                const/4 v0, 0x1
                return v0
                :remote
                const/4 v0, 0x0
                return v0
            """
        )
        manager.addPatchInterface(
            QUEUE_ACCESS,
            "patch_albumShuffleMove",
            """
                iget-object v0, p0, ${storage.field}
                const/4 v1, 0x0
                ${invokeKind(storage.lane)} { v0, v1 }, ${storage.lane}
                move-result-object v0
                ${invokeKind(storage.laneMove)} { v0, p1, p2 }, ${storage.laneMove}
                return-void
            """
        )
        // Tells the native queue the new predecessor of a moved item, like a drag in the queue does.
        val itemType = mutation.move.parameterTypes.first()
        manager.addPatchInterface(
            QUEUE_ACCESS,
            "patch_albumShuffleNotifyMove",
            """
                check-cast p1, $itemType
                check-cast p2, $itemType
                iget-object v0, p0, ${mutation.provider}
                ${invokeKind(mutation.providerMethod)} { v0 }, ${mutation.providerMethod}
                move-result-object v0
                check-cast v0, ${mutation.notifierType}
                ${invokeKind(mutation.move)} { v0, p1, p2 }, ${mutation.move}
                return-void
            """
        )
        installQueueConstructorCapture(
            resolveQueueManagerConstructor(),
            "$EXTENSION_CLASS->setQueue($QUEUE_ACCESS)V"
        )

        // The playlist of each track, so only albums are changed.
        addPlayerResponseMethodHook(
            Hook.VideoIdAndPlaylistId(
                "$EXTENSION_CLASS->onPlaylistLoaded(Ljava/lang/String;Ljava/lang/String;I)V"
            )
        )

        musicVideoTimeHook(EXTENSION_CLASS, "onPlaybackTime")

        ShuffleOnClickFingerprint.let {
            it.method.apply {
                val stateMatch = it.instructionMatches[1]
                val stateRegister = stateMatch.getInstruction<OneRegisterInstruction>().registerA

                addInstruction(
                    stateMatch.index + 1,
                    "invoke-static { v$stateRegister }, " +
                            "$EXTENSION_CLASS->onShuffleStateChanged(Ljava/lang/Enum;)V"
                )

                // The click changes the shuffle state, and can replace the queue, before the new
                // state is read.
                addInstruction(0, "invoke-static { }, $EXTENSION_CLASS->onShuffleClick()V")
            }
        }
    }
}
