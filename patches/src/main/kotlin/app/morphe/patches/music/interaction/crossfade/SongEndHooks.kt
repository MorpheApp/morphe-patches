/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.crossfade

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.validate
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.p0Register
import app.morphe.patcher.util.registersUsed

internal const val TRANSITION_CLASS = "$EXTENSION_PACKAGE/GaplessTransition;"
private const val GAPLESS_SOURCE_INTERFACE = $$"$$EXTENSION_PACKAGE/GaplessTransition$GaplessSource;"
private const val PLAYBACK_STREAMS_CLASS = "$EXTENSION_PACKAGE/PlaybackStreams;"

// gapless media source wraps the current song in a clipping period, ended where the director wants the next one to take over
internal fun hookSongEnds() {

    val gaplessSource = GaplessMediaSourceFingerprint.classDef
    val currentSlot = GaplessMediaSourceConstructorFingerprint.instructionMatches.last().fieldReference
    val republish = RepublishTimelineFingerprint.method
    // end setter reclips its period (start, end), the start setter has no such call
    val setEnd = Fingerprint(
        definingClass = currentSlot.type,
        returnType = "Z",
        parameters = listOf("J"),
        filters = listOf(methodCall(parameters = listOf("J", "J")))
    ).originalMethod

    gaplessSource.addPatchInterface(
        GAPLESS_SOURCE_INTERFACE,
        "patch_clipCurrent",
        """
            iget-object v0, p0, $currentSlot
            invoke-virtual { v0, p1, p2 }, $setEnd
            move-result v1
            invoke-direct { p0 }, $republish
            return v1
        """
    )
    gaplessSource.addPatchInterface(
        GAPLESS_SOURCE_INTERFACE,
        "patch_handler",
        gaplessSource.fields.single { !it.isStatic() && it.type == "Landroid/os/Handler;" }
    )
    GaplessMediaSourceConstructorFingerprint.method.addInstructionsBeforeReturns(
        "invoke-static { p0 }, $TRANSITION_CLASS->onSource(Ljava/lang/Object;)V"
    )
    QueueNextFingerprint.method.addInstruction(
        0,
        "invoke-static/range { p0 .. p5 }, $TRANSITION_CLASS->onQueueNext(Ljava/lang/Object;Ljava/lang/Object;JJ)V"
    )

    MediaSegmentToStringFingerprint.constructors().forEach {
        it.addInstructionsBeforeReturns("invoke-static { p0 }, $TRANSITION_CLASS->onSegment(Ljava/lang/Object;)V")
    }

    // which songs sabr feeds, the playback's one boolean parameter
    PlaybackConstructorFingerprint.method.apply {
        val (_, sabr, streamingData, videoId) = PlaybackConstructorFingerprint.instructionMatches
        if (validate) {
            val types = parameterTypes.map { it.toString() }
            val sabrParameter = types.indexOf("Z")
            check(sabrParameter >= 0 && types.lastIndexOf("Z") == sabrParameter) { "Playback has no single boolean parameter" }
            val sabrRegister = p0Register + 1 +
                    types.take(sabrParameter).sumOf { if (it == "J" || it == "D") 2L else 1L }.toInt()
            check(sabr.instruction.registersUsed.first() == sabrRegister) { "Playback does not keep its boolean parameter" }
        }
        addInstructionsBeforeReturns(
            """
                iget-object v0, p0, ${streamingData.fieldReference}
                iget-object v0, v0, ${videoId.fieldReference}
                iget-boolean v1, p0, ${sabr.fieldReference}
                invoke-static { v0, v1 }, $PLAYBACK_STREAMS_CLASS->onPlayback(Ljava/lang/String;Z)V
            """
        )
    }
}
