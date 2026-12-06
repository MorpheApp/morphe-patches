/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.playercontrols

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.shared.MediaSessionSetCallbackFingerprint
import app.morphe.patches.shared.MediaSessionSetPlaybackStateFingerprint
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch

private const val EXTENSION_PLAYBACK_PAUSER_CLASS =
    "Lapp/morphe/extension/youtube/patches/PlaybackPauser;"

/**
 * Lets the extension pause and resume playback, and know whether the video is playing.
 */
internal val playbackPauserPatch = bytecodePatch {
    dependsOn(sharedExtensionPatch)

    execute {
        // The player controller the extension already talks to can seek but not pause. The media
        // session callback can, and it is the same one a headphone button reaches.
        MediaSessionSetCallbackFingerprint.hookMediaSessionArgument(
            "$EXTENSION_PLAYBACK_PAUSER_CLASS->setMediaSessionCallback(Landroid/media/session/MediaSession\$Callback;)V"
        )

        // Whether the video is playing. The app writes down its own answer only when the play and
        // pause button is built, so a video opened without the controls ever being shown has no
        // answer to read. The session is told whatever happens, because the notification and the
        // lock screen show it.
        MediaSessionSetPlaybackStateFingerprint.hookMediaSessionArgument(
            "$EXTENSION_PLAYBACK_PAUSER_CLASS->setMediaSessionPlaybackState(Landroid/media/session/PlaybackState;)V"
        )
    }
}

/**
 * Passes the argument of the matched `MediaSession` call to an extension method, before the call
 * itself runs. The call must be the last filter of the fingerprint.
 */
context(_: BytecodePatchContext)
private fun Fingerprint.hookMediaSessionArgument(extensionMethod: String) {
    // Other patches can change the same method, which shifts the index of the call.
    clearMatch()

    val call = instructionMatches.last()
    // The first register is the session, the second the argument.
    val register = call.instruction.registersUsed[1]
    method.addInstruction(call.index, "invoke-static { v$register }, $extensionMethod")
}
