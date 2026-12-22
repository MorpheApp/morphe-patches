/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3412
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.video.audio

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_21_51_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS_DESCRIPTOR = "Lapp/morphe/extension/youtube/patches/SoundBoostPatch;"

val soundBoostPatch = patch(
    description = "Adds an option to swipe the volume above the maximum level."
) {
    dependsOn(
        sharedExtensionPatch,
        versionCheckPatch
    )

    execute {
        val audioTrackSessionIdFingerprint = if (is_21_51_or_greater) {
            AudioTrackSessionIdFingerprint
        } else {
            AudioTrackSessionIdLegacyFingerprint
        }

        audioTrackSessionIdFingerprint.let {
            it.method.apply {
                val resultIndex = it.instructionMatches.last().index
                val register = getInstruction<OneRegisterInstruction>(resultIndex).registerA

                addInstruction(
                    resultIndex + 1,
                    "invoke-static { v$register }, $EXTENSION_CLASS_DESCRIPTOR->onAudioSessionId(I)V"
                )
            }
        }
    }
}
