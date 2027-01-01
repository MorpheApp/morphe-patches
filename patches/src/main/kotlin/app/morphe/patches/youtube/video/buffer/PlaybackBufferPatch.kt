/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3386
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.video.buffer

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.shared.misc.request.hookMediaRequest
import app.morphe.patches.shared.misc.request.hookMediaResponseChunk
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playertype.playerTypeHookPatch
import app.morphe.patches.youtube.misc.playservice.is_21_17_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.request.mediaRequestPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.video.information.videoInformationPatch
import app.morphe.util.findInstructionIndicesReversedOrThrow
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val PLAYBACK_BUFFER_CLASS_DESCRIPTOR =
    "Lapp/morphe/extension/youtube/patches/PlaybackBufferPatch;"

val playbackBufferPatch = patch( // TODO: Make this an internal patch of "Video quality" patch?
    name = "Playback buffer",
    description = "Adds an option to change the video playback buffer size."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        mediaRequestPatch,
        videoInformationPatch,
        playerTypeHookPatch,
        fixProtoLibraryPatch,
        versionCheckPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.VIDEO_PLAYBACK.addPreferences(
            ListPreference("morphe_playback_buffer_size")
        )

        // The native code of SABR streams does not use the limits below,
        // and buffers what the server tells it to. Older versions do not clear the buffered media
        // when the quality is changed, so the new quality would play only after all of it.
        if (is_21_17_or_greater) {
            hookMediaRequest("$PLAYBACK_BUFFER_CLASS_DESCRIPTOR->onMediaRequest", replacesRequest = true)
            hookMediaResponseChunk("$PLAYBACK_BUFFER_CLASS_DESCRIPTOR->onMediaResponseChunk", replacesChunk = true)
        }

        ShouldContinueLoadingFingerprint.let {
            it.method.apply {
                findInstructionIndicesReversedOrThrow(
                    fieldAccess(it.instructionMatches.first().fieldReference)
                ).forEach { bufferedIndex ->
                    val register = getInstruction<TwoRegisterInstruction>(bufferedIndex).registerA

                    addInstructions(
                        bufferedIndex + 1,
                        """
                            invoke-static/range { v$register .. v${register + 1} }, $PLAYBACK_BUFFER_CLASS_DESCRIPTOR->scaleBufferedDurationUs(J)J
                            move-result-wide v$register
                        """
                    )
                }
            }
        }

        TracksSelectedFingerprint.let {
            it.method.apply {
                val limitIndex = it.instructionMatches.last().index
                val register = getInstruction<TwoRegisterInstruction>(limitIndex).registerA

                addInstructions(
                    limitIndex + 1,
                    """
                        invoke-static { v$register }, $PLAYBACK_BUFFER_CLASS_DESCRIPTOR->scaleByteLimit(I)I
                        move-result v$register
                    """
                )
            }
        }
    }
}
