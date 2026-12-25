/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.downloads

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel

/**
 * Calls the extension method when a song or video is removed from the downloads.
 *
 * @param methodDescriptor Static extension method with the video id as a String parameter.
 */
internal fun hookOfflineVideoRemoved(methodDescriptor: String) {
    val callExtension = "invoke-static { p1 }, $methodDescriptor"

    MusicRemoveOfflineTrackFingerprint.method.addInstruction(0, callExtension)

    MusicRemoveOfflineTrackActionFingerprint.let {
        it.method.addInstructionsAtControlFlowLabel(
            it.instructionMatches.first().index + 1,
            callExtension
        )
    }
}
