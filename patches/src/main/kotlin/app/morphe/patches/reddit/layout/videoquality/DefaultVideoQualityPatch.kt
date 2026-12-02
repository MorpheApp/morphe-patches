/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5590
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.videoquality

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.findFreeRegister
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_47_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/DefaultVideoQualityPatch;"
private const val EXTENSION_VIDEO_FORMAT_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/DefaultVideoQualityPatch$VideoFormat;"

@Suppress("unused")
val defaultVideoQualityPatch = patch(
    name = "Default video quality",
    description = "Adds options to set the default video quality on Wi-Fi and mobile networks."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        val bitrateMatch = AdaptiveTrackSelectionIdealIndexFingerprint.instructionMatches.last()

        // Add an interface to the format, to get its size and bitrate in the extension.
        FormatToStringFingerprint.let {
            it.classDef.apply {
                addPatchInterface(
                    EXTENSION_VIDEO_FORMAT_INTERFACE,
                    "patch_getWidth",
                    it.instructionMatches[2].fieldReference
                )
                addPatchInterface(
                    EXTENSION_VIDEO_FORMAT_INTERFACE,
                    "patch_getHeight",
                    it.instructionMatches[3].fieldReference
                )
                addPatchInterface(
                    EXTENSION_VIDEO_FORMAT_INTERFACE,
                    "patch_getBitrate",
                    bitrateMatch.fieldReference
                )
            }
        }

        // The track selection selects the first track, from the highest bitrate to the lowest,
        // whose bitrate the available bandwidth allows. The bitrate of each track is read from
        // the extension instead, so the track of the default quality is selected.
        AdaptiveTrackSelectionIdealIndexFingerprint.method.apply {
            val index = bitrateMatch.index
            val instruction = bitrateMatch.getInstruction<TwoRegisterInstruction>()
            val bitrateRegister = instruction.registerA
            val formatRegister = instruction.registerB

            replaceInstruction(
                index,
                "invoke-static/range { v$formatRegister .. v$formatRegister }, " +
                        "$EXTENSION_CLASS->getTrackBitrate($EXTENSION_VIDEO_FORMAT_INTERFACE)I"
            )
            addInstruction(
                index + 1,
                "move-result v$bitrateRegister"
            )
        }

        // The video size limit of the Data Saver would exclude the tracks of a higher default quality.
        DataSaverVideoLimitFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.first().index
                val register = getInstruction<TwoRegisterInstruction>(index).registerA

                addInstructions(
                    index + 1,
                    """
                        invoke-static/range { v$register .. v$register }, $EXTENSION_CLASS->isDataSaverVideoLimitEnabled(Z)Z
                        move-result v$register
                    """
                )
            }
        }

        // The cache-aware track selection can select an already cached track
        // instead of the track of the default quality.
        if (is_2026_47_0_or_greater) {
            CacheAwareTrackSelectionUpdateFingerprint.let {
                it.method.apply {
                    val index = it.instructionMatches.last().index + 1
                    val register = findFreeRegister(index)

                    addInstructionsWithLabels(
                        index,
                        """
                            invoke-static { }, $EXTENSION_CLASS->isCacheAwareTrackSelectionEnabled()Z
                            move-result v$register
                            if-nez v$register, :cache_aware
                            return-void
                            :cache_aware
                            nop
                        """
                    )
                }
            }
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
