/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.cloneParameters
import app.morphe.patches.all.misc.resources.addResourcesPatch
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.layout.flyout.flyoutPatch
import app.morphe.patches.youtube.layout.sponsorblock.ControlsOverlayFingerprint
import app.morphe.patches.youtube.layout.sponsorblock.RectangleFieldInvalidatorFingerprint
import app.morphe.patches.youtube.misc.auth.authHookPatch
import app.morphe.patches.youtube.misc.chapters.chaptersHookPatch
import app.morphe.patches.youtube.misc.engagement.engagementPanelHookPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playercontrols.playerControlsOverlayVisibilityPatch
import app.morphe.patches.youtube.misc.playertype.playerTypeHookPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.video.information.videoInformationPatch
import app.morphe.util.ResourceGroup
import app.morphe.util.copyResources
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/captions/TranscriptSearchPatch;"

internal val transcriptSearchPatch = patch(
    description = "Adds spoken word search to the video transcript panel and player menu.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        addResourcesPatch,
        engagementPanelHookPatch,
        videoInformationPatch,
        playerTypeHookPatch,
        playerControlsOverlayVisibilityPatch,
        chaptersHookPatch,
        flyoutPatch,
        authHookPatch,
        patch {
            execute {
                copyResources(
                    "transcriptsearch",
                    ResourceGroup(
                        "drawable",
                        "morphe_transcript_search_button.xml",
                        "morphe_transcript_search_button_active.xml",
                        "morphe_transcript_search_button_idle.xml",
                    ),
                )
            }
        },
    )

    execute {
        settingsMenuCaptionGroup.addAll(
            listOf(
                SwitchPreference("morphe_transcript_search", summary = true),
                SwitchPreference("morphe_transcript_search_flyout", summary = true),
            )
        )

        setExtensionIsPatchIncluded(EXTENSION_CLASS)

        ControlsOverlayFingerprint.let {
            it.clearMatch()
            it.method.apply {
                val checkCastIndex = it.instructionMatches.last().index
                val frameLayoutRegister = getInstruction<OneRegisterInstruction>(checkCastIndex).registerA
                addInstruction(
                    checkCastIndex + 1,
                    "invoke-static { v$frameLayoutRegister }, $EXTENSION_CLASS->initializeOverlay(Landroid/view/ViewGroup;)V",
                )
            }
        }

        val rectangleField = RectangleFieldInvalidatorFingerprint.let {
            it.clearMatch()
            it.instructionMatches.last().fieldReference
        }

        // Capture seekbar bounds on layout rather than inside onDraw so inactive playback adds zero per-frame work.
        SeekbarOnLayoutFingerprint.let {
            it.clearMatch()
            it.method.cloneParameters().apply {
                findInstructionIndicesReversedOrThrow(Opcode.RETURN_VOID).forEach { index ->
                    addInstructionsAtControlFlowLabel(
                        index,
                        """
                            move-object/from16 t0, p0
                            iget-object t1, t0, $rectangleField
                            invoke-static { t0, t1 }, $EXTENSION_CLASS->onSeekbarLayout(Landroid/view/View;Landroid/graphics/Rect;)V
                        """,
                    )
                }
            }
        }

        SeekbarOnTouchEventFingerprint.let {
            it.clearMatch()
            it.method.addInstruction(
                0,
                "invoke-static/range { p0 .. p1 }, $EXTENSION_CLASS->onSeekbarTouchEvent(Landroid/view/View;Landroid/view/MotionEvent;)V",
            )
        }
    }
}
