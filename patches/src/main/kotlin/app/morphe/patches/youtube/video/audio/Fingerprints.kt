/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3412
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.video.audio

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchFirst
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import app.morphe.patches.shared.misc.audio.tracks.VideoFormatsMaxFrameRateFlagFingerprint
import com.android.tools.smali.dexlib2.Opcode

private const val AUDIO_TRACK = "Landroid/media/AudioTrack;"

/**
 * Media3 DefaultAudioSink, where the audio session id of a newly created AudioTrack is read.
 */
internal object AudioTrackSessionIdFingerprint : Fingerprint(
    classFingerprint = Fingerprint(
        filters = listOf(
            string("ExoPlayer:AudioTrackReleaseThread")
        )
    ),
    filters = listOf(
        methodCall(smali = "$AUDIO_TRACK->getAudioSessionId()I"),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately())
    )
)

/**
 * YT 20.51 - 21.44
 * Getter of the frame rate the decoder operating rate is set for, in the class the method of
 * [VideoFormatsMaxFrameRateFlagFingerprint] creates. It returns 0 when the flag is off.
 * The first instruction match reads the flag.
 */
internal object VideoFormatsMaxFrameRateGetterFingerprint : Fingerprint(
    definingClass = { VideoFormatsMaxFrameRateFlagFingerprint.method.returnType },
    returnType = "F",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_BOOLEAN, definingClass = "this", location = MatchFirst()),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        fieldAccess(
            opcode = Opcode.IGET,
            definingClass = "this",
            type = "F",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * All calls to AudioTrack.write(ByteBuffer, int, int) outside of the Morphe extension.
 */
internal object AudioTrackWriteFingerprint : Fingerprint(
    filters = listOf(
        methodCall(smali = "$AUDIO_TRACK->write(Ljava/nio/ByteBuffer;II)I")
    ),
    custom = { _, classDef ->
        !classDef.type.startsWith("Lapp/morphe/")
    }
)

/**
 * All calls to AudioTrack.flush() outside of the Morphe extension.
 */
internal object AudioTrackFlushFingerprint : Fingerprint(
    filters = listOf(
        methodCall(smali = "$AUDIO_TRACK->flush()V")
    ),
    custom = { _, classDef ->
        !classDef.type.startsWith("Lapp/morphe/")
    }
)
