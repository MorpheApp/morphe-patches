/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3986
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.util.cloneMutable
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/captions/CaptionsAfterSeekPatch;"

/**
 * Captions are timed cues that replace the caption on screen when they start.
 * After a long seek, the caption from before the seek stays on screen until the next cue starts:
 * - Captions are loaded in chunks of the cues that start in them, so the cue at the new
 *   position is missing if it started in an earlier chunk. Load the chunk where it starts too.
 * - The cue at the new position is loaded after the seek. YouTube shows cues added while the
 *   video time is inside them only with a server flag, so do that for caption cues.
 */
internal val captionsAfterSeekPatch = patch(
    description = "Shows the current caption after seeking.",
) {
    dependsOn(sharedExtensionPatch)

    execute {
        val captionTimesField = CaptionWindowsConstructorFingerprint.instructionMatches.last()
            .fieldReference
        val captionWindowsField = CaptionChunkLoaderConstructorFingerprint.instructionMatches.last()
            .fieldReference

        CaptionChunkLoaderFingerprint.let {
            val loadChunkMethod = it.method.cloneMutable(name = "patch_loadCaptionChunk")
            it.classDef.methods.add(loadChunkMethod)

            // Preserve the seek time until the previous cue time has been compared.
            it.method.addInstructions(
                0,
                """
                    invoke-virtual { p0, p1, p2 }, $loadChunkMethod
                    iget-object t0, p0, $captionWindowsField
                    iget-object t0, t0, $captionTimesField
                    invoke-static { t0, p1, p2 }, $EXTENSION_CLASS->getCaptionStartTime(Ljava/util/List;J)J
                    move-result-wide t0
                    cmp-long t2, p1, t0
                    if-eqz t2, :done
                    move-wide p1, t0
                    invoke-virtual { p0, p1, p2 }, $loadChunkMethod
                    :done
                    return-void
                """
            )
        }

        AddCueRangesFingerprint.let {
            it.method.apply {
                val castInstruction = it.instructionMatches[1].getInstruction<OneRegisterInstruction>()
                val captionCueType = CaptionCueRangeConstructorFingerprint.originalClassDef.type

                val flagResultIndex = it.instructionMatches.last().index
                val flagRegister = getInstruction<OneRegisterInstruction>(flagResultIndex).registerA

                addInstructions(
                    flagResultIndex + 1,
                    """
                        if-nez v$flagRegister, :enabled
                        instance-of v$flagRegister, v${castInstruction.registerA}, $captionCueType
                        :enabled
                        nop
                    """
                )
            }
        }
    }
}
