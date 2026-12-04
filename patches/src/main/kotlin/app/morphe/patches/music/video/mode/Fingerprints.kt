/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.video.mode

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.Opcode

/**
 * The preferred mode enum. The first constant is ATV_PREFERRED (song) and the second OMV_PREFERRED (music video).
 */
internal object PlaybackModeStateEnumFingerprint : Fingerprint(
    name = "<clinit>",
    strings = listOf("ATV_PREFERRED_USER_TRIGGERED", "OMV_PREFERRED_USER_TRIGGERED")
)

internal val playbackModeStateType: String
    get() = PlaybackModeStateEnumFingerprint.originalClassDef.type

/**
 * Switches between the song and the music video. The class is the audio/video switch dispatcher.
 *
 * Matches:
 * 0. The check if the user may switch (Premium), otherwise a paywall is shown.
 * 1. The state getter of the mode state provider.
 * 2. The state setter of the mode state provider, which broadcasts the new state.
 */
internal object AudioVideoToggleFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(
            definingClass = "this",
            returnType = "Z",
            parameters = listOf()
        ),
        methodCall(
            returnType = { playbackModeStateType },
            parameters = listOf()
        ),
        methodCall(
            returnType = "V",
            parameters = { listOf(playbackModeStateType) }
        ),
        string("Failed to update user last selected audio")
    )
)

/**
 * Shows that the current track has no other version to switch to.
 */
internal object AudioVideoUnavailableFingerprint : Fingerprint(
    classFingerprint = AudioVideoToggleFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        resourceLiteral(ResourceType.STRING, "av_switch_video_unavailable")
    )
)

private val playbackModeStateSetter
    get() = AudioVideoToggleFingerprint.instructionMatches[2].methodReference

/**
 * If the state is one of the song states. The music video check compares only 2 states.
 */
internal object IsAudioModeStateFingerprint : Fingerprint(
    definingClass = { playbackModeStateSetter.definingClass },
    isStatic = true,
    returnType = { "Z" },
    parameters = { listOf(playbackModeStateType) },
    filters = List(3) {
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            definingClass = { playbackModeStateType },
            type = { playbackModeStateType }
        )
    }
)

/**
 * The state setter. Matches the field that holds the state broadcast and its broadcast call.
 */
internal object SetPlaybackModeStateFingerprint : Fingerprint(
    definingClass = { playbackModeStateSetter.definingClass },
    isStatic = false,
    returnType = { "V" },
    parameters = { listOf(playbackModeStateType) },
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this"),
        methodCall(opcodes = listOf(Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_INTERFACE))
    )
)
