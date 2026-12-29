/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3412
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.video.audio

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.InstructionLocation.MatchFirst
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import app.morphe.patches.shared.misc.audio.tracks.VideoFormatsMaxFrameRateFlagFingerprint
import com.android.tools.smali.dexlib2.Opcode

/**
 * Media3 DefaultAudioSink, where the audio session id of a newly created AudioTrack is read.
 */
internal object AudioTrackSessionIdFingerprint : Fingerprint(
    classFingerprint = Fingerprint(
        filters = listOf(
            string("Invalid output channel config (isOffload=")
        )
    ),
    filters = listOf(
        methodCall(smali = "Landroid/media/AudioTrack;->getAudioSessionId()I"),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately())
    )
)

/**
 * 21.50 and older.
 */
internal object AudioTrackSessionIdLegacyFingerprint : Fingerprint(
    classFingerprint = Fingerprint(
        filters = listOf(
            string("ExoPlayer:AudioTrackReleaseThread")
        )
    ),
    filters = listOf(
        methodCall(smali = "Landroid/media/AudioTrack;->getAudioSessionId()I"),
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
 * PlaybackAudioManager$AudioFocusChangeListener.onAudioFocusChange(int).
 * Matches after the casting return-void guard so casting continues to abandon audio focus.
 */
internal object AudioFocusChangeListenerFingerprint : Fingerprint(
    name = "onAudioFocusChange",
    returnType = "V",
    parameters = listOf("I"),
    filters = listOf(
        string("onAudioFocusChange: %d, since we are casting, abandon audio focus anyways."),
        opcode(Opcode.RETURN_VOID, location = MatchAfterWithin(12)),
        string("AudioFocus loss; Will %s; shouldResumeOnAudioFocusGain=%b")
    )
)

/**
 * PlaybackAudioManager runnable that requests audio focus via AudioManagerCompat.
 */
internal object PlaybackAudioFocusRequestFingerprint : Fingerprint(
    name = "run",
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        string("AudioFocus Requested"),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            returnType = "I",
            parameters = listOf("Landroid/media/AudioManager;", "L")
        ),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        string("AudioFocus Granted"),
        string("AudioFocus DENIED")
    )
)
