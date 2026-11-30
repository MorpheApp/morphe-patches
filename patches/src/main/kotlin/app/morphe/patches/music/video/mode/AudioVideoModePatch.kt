/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.video.mode

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Field

private const val AUDIO_VIDEO_MODE_INTERFACE =
    "Lapp/morphe/extension/music/shared/AudioVideoModeAccess;"
private const val PLAYBACK_MODE_STATE_INTERFACE =
    $$"Lapp/morphe/extension/music/shared/AudioVideoModeAccess$PlaybackModeStateAccess;"
private const val STATE_BROADCAST_INTERFACE =
    $$"Lapp/morphe/extension/music/shared/AudioVideoModeAccess$StateBroadcastAccess;"

/**
 * Adds the methods of AudioVideoModeAccess to the audio/video switch dispatcher.
 */
internal val audioVideoModePatch = patch(
    description = "Adds access to the song and music video mode of YouTube Music."
) {
    dependsOn(sharedExtensionPatch)

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        val dispatcherClass = AudioVideoToggleFingerprint.classDef
        val getStateMethod = AudioVideoToggleFingerprint.instructionMatches[1].methodReference
        val setStateMethod = AudioVideoToggleFingerprint.instructionMatches[2].methodReference
        val stateProviderField = dispatcherClass.fields.first { it.type == setStateMethod.definingClass }
        val isAudioModeMethod = IsAudioModeStateFingerprint.originalMethod

        dispatcherClass.addPatchInterface(
            AUDIO_VIDEO_MODE_INTERFACE,
            "patch_isAudioMode",
            """
                iget-object v0, p0, $stateProviderField
                invoke-virtual { v0 }, $getStateMethod
                move-result-object v0
                invoke-static { v0 }, $isAudioModeMethod
                move-result v0
                return v0
            """
        )

        // ATV_PREFERRED (audio) is the first constant and OMV_PREFERRED (video) the second.
        val (audioPreferredField, videoPreferredField) =
            classDefBy(playbackModeStateType).fields.filter { field ->
                field.type == playbackModeStateType
                        && AccessFlags.STATIC.isSet(field.accessFlags)
                        && AccessFlags.FINAL.isSet(field.accessFlags)
            }

        // setState notifies a subscriber that fires stopVideo(5) and breaks loading on repeated
        // video to audio crossfades, so the broadcast's internal setter is used to skip notifying.
        val stateBroadcastField = SetPlaybackModeStateFingerprint.instructionMatches.first().fieldReference
        val broadcastMethod = SetPlaybackModeStateFingerprint.instructionMatches.last().methodReference
        val stateBroadcastFingerprint = Fingerprint(
            definingClass = broadcastMethod.definingClass,
            name = broadcastMethod.name,
            returnType = "V",
            parameters = listOf("Ljava/lang/Object;"),
            filters = listOf(
                methodCall(
                    opcodes = listOf(Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_INTERFACE),
                    returnType = "V",
                    parameters = listOf("Ljava/lang/Object;"),
                )
            )
        )
        stateBroadcastFingerprint.classDef.addPatchInterface(
            STATE_BROADCAST_INTERFACE,
            "patch_silentSet",
            stateBroadcastFingerprint.instructionMatches.first().methodReference
        )
        // 9.28+ types the broadcast field as Object.
        SetPlaybackModeStateFingerprint.classDef.addPatchInterface(
            PLAYBACK_MODE_STATE_INTERFACE,
            "patch_silentSetState",
            """
                iget-object v0, p0, $stateBroadcastField
                check-cast v0, $STATE_BROADCAST_INTERFACE
                invoke-interface { v0, p1 }, $STATE_BROADCAST_INTERFACE->patch_silentSet(Ljava/lang/Object;)V
                return-void
            """
        )

        fun addSetStateBridge(bridgeName: String, stateField: Field, invokeSetter: String) {
            dispatcherClass.addPatchInterface(
                AUDIO_VIDEO_MODE_INTERFACE,
                bridgeName,
                """
                    iget-object v0, p0, $stateProviderField
                    sget-object v1, $stateField
                    $invokeSetter
                    return-void
                """
            )
        }

        val invokeSilentSet = "invoke-interface { v0, v1 }, " +
                "$PLAYBACK_MODE_STATE_INTERFACE->patch_silentSetState(Ljava/lang/Object;)V"
        val invokeSet = "invoke-virtual { v0, v1 }, $setStateMethod"
        addSetStateBridge("patch_forceAudioModeSilent", audioPreferredField, invokeSilentSet)
        addSetStateBridge("patch_restoreVideoModeSilent", videoPreferredField, invokeSilentSet)
        // Broadcasting variants, so subscribers left stale by silent changes resync. Otherwise, the
        // next video toggle is skipped as a no-op and shows a black screen.
        addSetStateBridge("patch_restoreVideoMode", videoPreferredField, invokeSet)
        addSetStateBridge("patch_setAudioMode", audioPreferredField, invokeSet)
    }
}
