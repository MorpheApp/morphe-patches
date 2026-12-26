/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6988
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.misc.autocaptions

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.methodCall

/**
 * Writes the sound of a video to the audio track. The first call is only used for tunneled playback,
 * which gets no captions. The parameters are not matched, because their order differs between app versions.
 */
internal object AudioTrackWriteFingerprint : Fingerprint(
    returnType = "Z",
    filters = listOf(
        methodCall(
            definingClass = "Landroid/media/AudioTrack;",
            name = "write",
            parameters = listOf("Ljava/nio/ByteBuffer;", "I", "I", "J")
        ),
        methodCall(
            definingClass = "Landroid/media/AudioTrack;",
            name = "write",
            parameters = listOf("Ljava/nio/ByteBuffer;", "I", "I")
        )
    )
)

/**
 * Shows the captions a video comes with.
 */
internal object SubtitleViewSetCuesFingerprint : Fingerprint(
    name = "setCues",
    returnType = "V",
    parameters = listOf("Ljava/util/List;")
)
