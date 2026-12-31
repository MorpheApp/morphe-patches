/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7379
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.video.speed.remainingtime

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.cloneParameters
import app.morphe.patcher.util.numberOfParameterRegistersLogical
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.layout.sponsorblock.AppendTimeFingerprint
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.video.information.videoInformationPatch
import app.morphe.patches.youtube.video.speed.settingsMenuVideoSpeedGroup
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/playback/speed/RemainingTimePatch;"

internal val remainingTimePatch = patch(
    description = "Adds an option to show the remaining time at the current playback speed in the video player.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        videoInformationPatch,
    )

    execute {
        settingsMenuVideoSpeedGroup.add(
            SwitchPreference("morphe_show_remaining_time", summary = true)
        )

        AppendTimeFingerprint.let {
            it.clearMatch() // Fingerprint is shared and indexes may no longer be correct.

            // The register of the remaining time is overwritten before the total time text is created.
            it.method.cloneParameters().apply {
                // Must offset match index since cloning adds additional move instructions.
                val index = it.instructionMatches.last().index + numberOfParameterRegistersLogical
                val register = getInstruction<OneRegisterInstruction>(index).registerA

                addInstructions(
                    index + 1,
                    """
                        invoke-static { v$register, p2 }, $EXTENSION_CLASS->appendRemainingTime(Ljava/lang/String;Ljava/lang/CharSequence;)Ljava/lang/String;
                        move-result-object v$register
                    """
                )
            }
        }
    }
}
