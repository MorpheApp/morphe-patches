/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5532
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.interaction.seekbar

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_21_30_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.video.information.SeekFingerprint
import app.morphe.patches.youtube.video.information.videoInformationPatch
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/SmoothSeekbarPatch;"

private const val EXTENSION_PROGRESS_BAR_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/SmoothSeekbarPatch$ProgressBar;"

val smoothSeekbarPatch = patch(
    description = "Moves the seekbar progress continuously while the video plays, unless the animations are forced off."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        versionCheckPatch,
        // The playback time and the seeks of the player.
        videoInformationPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        // The scale of the seekbar: the played part is drawn at the time played since the time
        // of the last progress update.
        SeekbarProgressScaleFingerprint.let {
            val boundsField = it.instructionMatches[1].fieldReference
            val thumbDraggedGetter = it.instructionMatches[7].methodReference
            val durationHolderField = it.instructionMatches[10].fieldReference
            val durationField = it.instructionMatches.last().fieldReference
            val timeGetter = it.instructionMatches[3].methodReference

            it.classDef.apply {
                addPatchInterface(EXTENSION_PROGRESS_BAR_INTERFACE, "patch_getProgressBarBounds", boundsField)
                addPatchInterface(
                    EXTENSION_PROGRESS_BAR_INTERFACE,
                    "patch_getProgressDuration",
                    """
                        iget-object v0, p0, $durationHolderField
                        iget-wide v0, v0, $durationField
                        return-wide v0
                    """
                )
                addPatchInterface(EXTENSION_PROGRESS_BAR_INTERFACE, "patch_getProgressTime", timeGetter)
                addPatchInterface(EXTENSION_PROGRESS_BAR_INTERFACE, "patch_isThumbDragged", thumbDraggedGetter)
            }
        }

        // Seeks of some sources move the played part with a transition.
        SeekFingerprint.method.addInstruction(
            0,
            "invoke-static { p3 }, $EXTENSION_CLASS->onSeek(Ljava/lang/Enum;)V"
        )

        SeekbarCopyPlayedRectFingerprint.let {
            it.method.apply {
                val seekbarRegister = getInstruction<TwoRegisterInstruction>(
                    it.instructionMatches.first().index
                ).registerB
                val copyIndex = it.instructionMatches.last().index
                val playedRectRegister = getInstruction<OneRegisterInstruction>(copyIndex).registerA

                // The later index first, so the earlier one is not shifted.
                addInstruction(
                    copyIndex + 1,
                    "invoke-static { v$seekbarRegister, v$playedRectRegister }, $EXTENSION_CLASS->" +
                            "setPlayedRect(Landroid/view/View;Landroid/graphics/Rect;)V"
                )

                // The buffered part is drawn from a copy, which moves with a transition,
                // as the seekbar also limits the thumb to the buffered part it keeps.
                val bufferedIndex = it.instructionMatches[1].index
                val bufferedRectRegister = getInstruction<TwoRegisterInstruction>(bufferedIndex).registerA
                addInstructions(
                    bufferedIndex,
                    """
                        invoke-static { v$seekbarRegister, v$bufferedRectRegister }, $EXTENSION_CLASS->getBufferedRect(Landroid/view/View;Landroid/graphics/Rect;)Landroid/graphics/Rect;
                        move-result-object v$bufferedRectRegister
                    """
                )
            }
        }

        // The pill with the seeked seconds follows the thumb position the seekbar publishes.
        // It is published on every draw as well, so the pill moves with the drawn thumb.
        val publishThumbPositionMethod = if (is_21_30_or_greater) {
            SeekbarPublishThumbPositionFingerprint.let {
                it.method.apply {
                    val index = it.instructionMatches.first().index
                    val instruction = getInstruction<TwoRegisterInstruction>(index)
                    addInstructions(
                        index + 1,
                        """
                            invoke-static { v${instruction.registerB}, v${instruction.registerA} }, $EXTENSION_CLASS->getPublishedThumbX(Landroid/view/View;I)I
                            move-result v${instruction.registerA}
                        """
                    )
                }
            }
        } else null

        // Other patches change the drawing method.
        SeekbarOnDrawThumbXFingerprint.clearMatch()
        SeekbarOnDrawThumbXFingerprint.let {
            it.classDef.addPatchInterface(
                EXTENSION_PROGRESS_BAR_INTERFACE,
                "patch_getThumbX",
                it.instructionMatches[1].fieldReference
            )

            it.method.apply {
                // The later index first, so the earlier one is not shifted.
                val thumbXIndex = it.instructionMatches[1].index
                val thumbXInstruction = getInstruction<TwoRegisterInstruction>(thumbXIndex)
                val thumbXRegister = thumbXInstruction.registerA
                val publishThumbPosition = publishThumbPositionMethod?.let { publishMethod ->
                    "invoke-direct { v${thumbXInstruction.registerB} }, $publishMethod"
                } ?: ""

                addInstructions(
                    thumbXIndex + 1,
                    """
                        invoke-static { v${thumbXInstruction.registerB}, v$thumbXRegister }, $EXTENSION_CLASS->getThumbX(Landroid/view/View;I)I
                        move-result v$thumbXRegister
                        $publishThumbPosition
                    """
                )

                // After the checks that skip the drawing, so a seekbar that draws nothing schedules no redraw.
                addInstructionsAtControlFlowLabel(
                    it.instructionMatches.first().index,
                    "invoke-static { p0 }, $EXTENSION_CLASS->onSeekbarDraw(Landroid/view/View;)V"
                )
            }
        }
    }
}
