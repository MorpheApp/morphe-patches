/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.video.volume

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction

internal const val PLAYER_VOLUME_CLASS_DESCRIPTOR =
    "Lapp/morphe/extension/youtube/patches/PlayerVolumePatch;"

// Scales the video playback volume at the ExoPlayer audio sink.
internal val playerVolumeHookPatch = patch(
    description = "Hooks the AudioTrack volume of the AudioSink and the AudioTrack wrapper constructor to adjust video playback volume."
) {
    dependsOn(sharedExtensionPatch)

    execute {
        // Scale only the volume given to the AudioTrack. The sink keeps the volume of its public
        // setVolume and sets it again for each new AudioTrack, such as after a seek. A scaled volume
        // must not be stored there, as it would still be used after the scaling has ended.
        AudioSinkApplyVolumeFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.first().index
                val volumeRegister = getInstruction<FiveRegisterInstruction>(index).registerD

                addInstructions(
                    index,
                    """
                        invoke-static { v$volumeRegister }, $PLAYER_VOLUME_CLASS_DESCRIPTOR->getAudioMultiplier(F)F
                        move-result v$volumeRegister
                    """
                )
            }
        }

        // Captures the AudioTrack reference for immediate re-application.
        AudioTrackWrapperInitFingerprint.method.addInstruction(
            0,
            "invoke-static { p1 }, $PLAYER_VOLUME_CLASS_DESCRIPTOR->setAudioTrack(Landroid/media/AudioTrack;)V"
        )
    }
}
