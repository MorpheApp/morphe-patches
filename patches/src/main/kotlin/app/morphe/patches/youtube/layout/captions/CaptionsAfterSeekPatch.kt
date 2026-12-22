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
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.util.cloneMutable
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod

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
            val original = it.method
            val loadChunkMethod = original.cloneMutable(name = "patch_loadCaptionChunk")
            // Three locals for the predecessor and comparison, plus receiver and long time.
            val wrapper = with(original) {
                ImmutableMethod(
                    definingClass, name, parameters, returnType, accessFlags, annotations,
                    hiddenApiRestrictions, MutableMethodImplementation(6)
                ).toMutable()
            }
            wrapper.addInstructions(
                0,
                """
                    invoke-virtual { p0, p1, p2 }, $loadChunkMethod
                    sget-boolean v0, $CAPTIONS_ACTIVE
                    if-eqz v0, :done
                    iget-object v0, p0, $captionWindowsField
                    iget-object v0, v0, $captionTimesField
                    invoke-static { v0, p1, p2 }, $EXTENSION_CLASS->getCaptionStartTime(Ljava/util/List;J)J
                    move-result-wide v0
                    cmp-long v2, p1, v0
                    if-eqz v2, :done
                    move-wide p1, v0
                    invoke-virtual { p0, p1, p2 }, $loadChunkMethod
                    :done
                    return-void
                """
            )
            it.classDef.methods.apply {
                check(remove(original))
                add(loadChunkMethod)
                add(wrapper)
            }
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
                        sget-boolean v$flagRegister, $CAPTIONS_ACTIVE
                        if-eqz v$flagRegister, :enabled
                        instance-of v$flagRegister, v${castInstruction.registerA}, $captionCueType
                        :enabled
                        nop
                    """
                )
            }
        }
    }
}
