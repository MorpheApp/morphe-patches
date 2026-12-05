/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.video.audio

import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.matchAllMethodIndicesForEach
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.noTitleUnsortedPreferenceCategory
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.ResourceGroup
import app.morphe.util.copyResources
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.Opcode

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/audio/ReduceBackgroundMusicPatch;"

@Suppress("unused")
val reduceBackgroundMusicPatch = patch(
    name = "Reduce background music",
    description = "Adds an option to reduce or mute background music in videos while keeping speech clear."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        copyResources(
            "musicreduction",
            ResourceGroup("raw", "morphe_rnnoise_weights.bin")
        )

        PreferenceScreen.VIDEO_AUDIO.addPreferences(
            noTitleUnsortedPreferenceCategory(
                SwitchPreference("morphe_reduce_background_music", summary = true),
                NonInteractivePreference(
                    key = "morphe_background_music_volume",
                    tag = "app.morphe.extension.shared.settings.preference.SeekBarPreference",
                    selectable = true
                )
            )
        )

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }

    finalize {
        // Run in finalize so other patches that fingerprint AudioTrack.write during execute
        // still see the original virtual call.
        AudioTrackWriteFingerprint.matchAllMethodIndicesForEach { index ->
            val instruction = getInstruction(index)
            val registers = instruction.registersUsed
            val invoke = if (instruction.opcode == Opcode.INVOKE_VIRTUAL_RANGE) {
                "invoke-static/range { v${registers.first()} .. v${registers.last()} }"
            } else {
                "invoke-static { ${registers.joinToString(", ") { "v$it" }} }"
            }

            replaceInstruction(
                index,
                "$invoke, $EXTENSION_CLASS->writeAudio(Landroid/media/AudioTrack;Ljava/nio/ByteBuffer;II)I"
            )
        }

        AudioTrackFlushFingerprint.matchAllMethodIndicesForEach(requireMatches = false) { index ->
            val instruction = getInstruction(index)
            val trackRegister = instruction.registersUsed.single()
            val invoke = if (instruction.opcode == Opcode.INVOKE_VIRTUAL_RANGE) {
                "invoke-static/range { v$trackRegister .. v$trackRegister }"
            } else {
                "invoke-static { v$trackRegister }"
            }

            replaceInstruction(
                index,
                "$invoke, $EXTENSION_CLASS->flushAudio(Landroid/media/AudioTrack;)V"
            )
        }
    }
}
