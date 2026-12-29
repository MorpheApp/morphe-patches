/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7298
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.shared.misc.audio.focus

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.Opcode

/**
 * Listener of audio focus changes. If playback is casting, it gives up audio focus and ignores the change.
 * The first match reads if playback is casting.
 */
internal object PlaybackAudioFocusChangeFingerprint : Fingerprint(
    name = "onAudioFocusChange",
    returnType = "V",
    parameters = listOf("I"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_BOOLEAN),
        string("onAudioFocusChange: %d, since we are casting, abandon audio focus anyways.")
    )
)

/**
 * Requests audio focus, unless playback is casting. The first match reads if playback is casting.
 *
 * YouTube 21.51+ and YT Music 9.51+ have a second method that also accepts a delayed audio focus gain,
 * and a server flag selects which one is used. Use only with matchAll().
 */
internal object PlaybackAudioFocusRequestFingerprint : Fingerprint(
    name = "run",
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(
            reference = { PlaybackAudioFocusChangeFingerprint.instructionMatches.first().fieldReference },
            opcode = Opcode.IGET_BOOLEAN
        ),
        string("AudioFocus Requested")
    )
)
