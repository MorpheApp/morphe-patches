/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.video.audio.loudness

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.anyInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import app.morphe.patches.music.interaction.crossfade.ExoPlayerImplFingerprint
import app.morphe.patches.shared.misc.audio.drc.VolumeNormalizationConfigFingerprint
import app.morphe.patches.shared.misc.audio.drc.VolumeNormalizationConfigLegacyFingerprint
import com.android.tools.smali.dexlib2.Opcode

private const val EXO_PLAYER = "Landroidx/media3/exoplayer/ExoPlayer;"
internal const val AUDIO_TRACK = "Landroid/media/AudioTrack;"

/**
 * The loudness normalization values of the current track.
 * Matches the field reads of normalization mode, loudness, normalization gain and final volume.
 */
internal object VolumeStatsToStringFingerprint : Fingerprint(
    name = "toString",
    filters = listOf(
        string("VolumeStats(normalizationMode="),
        fieldAccess(type = "I", opcode = Opcode.IGET, location = MatchAfterWithin(4)),
        string(", loudnessForNormalization="),
        fieldAccess(type = "Ljava/lang/Float;", opcode = Opcode.IGET_OBJECT, location = MatchAfterWithin(3)),
        string(", absoluteNormalizationGain="),
        fieldAccess(type = "Ljava/lang/Float;", opcode = Opcode.IGET_OBJECT, location = MatchAfterWithin(3)),
        string(", finalVolume="),
        fieldAccess(type = "F", opcode = Opcode.IGET, location = MatchAfterWithin(3)),
    ),
)

/**
 * Reads the final volume of the volume stats and applies it to the player.
 * The match is before the player skips the volume if it is unchanged.
 */
private val applyNormalizedVolumeFilters = listOf(
    fieldAccess(
        reference = { VolumeStatsToStringFingerprint.instructionMatches[7].fieldReference },
        opcode = Opcode.IGET
    ),
    fieldAccess(type = EXO_PLAYER, opcode = Opcode.IGET_OBJECT, location = MatchAfterWithin(8)),
    methodCall(
        definingClass = EXO_PLAYER,
        parameters = listOf("F"),
        returnType = "V",
        location = MatchAfterImmediately()
    ),
)

internal object ApplyNormalizedVolumeFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("F"),
    filters = listOf(
        methodCall(reference = { VolumeNormalizationConfigFingerprint.originalMethod }),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
    ) + applyNormalizedVolumeFilters,
)

/**
 * Before 9.20 the normalization config is inlined in the same class.
 */
internal object ApplyNormalizedVolumeLegacyFingerprint : Fingerprint(
    classFingerprint = VolumeNormalizationConfigLegacyFingerprint,
    returnType = "V",
    parameters = listOf("F"),
    filters = applyNormalizedVolumeFilters,
)

/**
 * Constructor of ExoPlayerImpl that stores the renderers of the renderers factory.
 */
internal object ExoPlayerRenderersFingerprint : Fingerprint(
    classFingerprint = ExoPlayerImplFingerprint,
    name = "<init>",
    filters = listOf(
        methodCall(
            parameters = listOf("Landroid/os/Handler;", "L", "L", "L", "L"),
            returnType = "[L",
            opcodes = listOf(Opcode.INVOKE_INTERFACE, Opcode.INVOKE_INTERFACE_RANGE),
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", location = MatchAfterImmediately()),
    ),
)

/**
 * DefaultAudioSink.handleBuffer().
 */
internal object AudioSinkHandleBufferFingerprint : Fingerprint(
    returnType = "Z",
    parameters = listOf("Ljava/nio/ByteBuffer;", "J", "I"),
    filters = listOf(
        methodCall(smali = "$AUDIO_TRACK->getAudioSessionId()I"),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
    ),
)

private val audioSinkField = fieldAccess(
    definingClass = "this",
    type = { AudioSinkHandleBufferFingerprint.originalClassDef.interfaces.single() },
    opcode = Opcode.IPUT_OBJECT,
)

/**
 * MediaCodecAudioRenderer.getName().
 */
internal object MediaCodecAudioRendererNameFingerprint : Fingerprint(
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("MediaCodecAudioRenderer"),
        opcode(Opcode.RETURN_OBJECT, location = MatchAfterImmediately())
    ),
)

internal object MediaCodecAudioRendererConstructorFingerprint : Fingerprint(
    classFingerprint = MediaCodecAudioRendererNameFingerprint,
    name = "<init>",
    filters = listOf(audioSinkField),
)

/**
 * DecoderAudioRenderer, the superclass of the Opus renderer.
 */
internal object DecoderAudioRendererStreamChangesFingerprint : Fingerprint(
    filters = listOf(
        string("Too many stream changes, so dropping offset: ")
    ),
)

internal object DecoderAudioRendererConstructorFingerprint : Fingerprint(
    classFingerprint = DecoderAudioRendererStreamChangesFingerprint,
    name = "<init>",
    filters = listOf(audioSinkField),
)

/**
 * ForwardingAudioSink.handleBuffer().
 */
internal object ForwardingAudioSinkHandleBufferFingerprint : Fingerprint(
    returnType = "Z",
    parameters = listOf("Ljava/nio/ByteBuffer;", "J", "I"),
    filters = listOf(
        fieldAccess(
            definingClass = "this",
            type = { AudioSinkHandleBufferFingerprint.originalClassDef.interfaces.single() },
            opcode = Opcode.IGET_OBJECT
        ),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf("Ljava/nio/ByteBuffer;", "J", "I"),
            returnType = "Z",
            location = MatchAfterImmediately()
        ),
    ),
)

/**
 * DefaultAudioSink method that applies the volume to the AudioTrack.
 */
internal object AudioSinkApplyVolumeFingerprint : Fingerprint(
    classFingerprint = AudioSinkHandleBufferFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        // The output that holds the AudioTrack.
        fieldAccess(definingClass = "this", opcode = Opcode.IGET_OBJECT),
        // The volume.
        fieldAccess(definingClass = "this", type = "F", opcode = Opcode.IGET, location = MatchAfterImmediately()),
        fieldAccess(type = AUDIO_TRACK, opcode = Opcode.IGET_OBJECT, location = MatchAfterWithin(3)),
        anyInstruction(
            methodCall(smali = "$AUDIO_TRACK->setVolume(F)I"),
            // Casting patch.
            methodCall(
                smali = "Lapp/morphe/extension/music/patches/casting/CastingPatch;->setVolume(${AUDIO_TRACK}F)I"
            ),
            location = MatchAfterImmediately(),
        ),
    ),
)

internal object AudioSinkPlayFingerprint : Fingerprint(
    classFingerprint = AudioSinkHandleBufferFingerprint,
    filters = listOf(methodCall(smali = "$AUDIO_TRACK->play()V")),
)

internal object AudioSinkStopFingerprint : Fingerprint(
    classFingerprint = AudioSinkHandleBufferFingerprint,
    filters = listOf(methodCall(smali = "$AUDIO_TRACK->stop()V")),
)

/**
 * All releases of an AudioTrack of the app.
 */
internal object AudioTrackReleaseFingerprint : Fingerprint(
    filters = listOf(methodCall(smali = "$AUDIO_TRACK->release()V")),
    // The extension releases the AudioTrack itself.
    custom = { _, classDef -> !classDef.type.startsWith("Lapp/morphe/") },
)

/**
 * AudioTrack.write(ByteBuffer, int, int) in the ExoPlayer audio sink for SoundFxEngine PCM DSP.
 */
internal object AudioSinkWriteSoundFxFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        anyInstruction(
            methodCall(
                definingClass = AUDIO_TRACK,
                name = "write",
                parameters = listOf("Ljava/nio/ByteBuffer;", "I", "I"),
                returnType = "I"
            ),
            methodCall(
                definingClass = "Lapp/morphe/extension/music/patches/casting/CastingPatch;",
                name = "writeAudio",
                parameters = listOf(AUDIO_TRACK, "Ljava/nio/ByteBuffer;", "I", "I"),
                returnType = "I"
            )
        )
    )
)
