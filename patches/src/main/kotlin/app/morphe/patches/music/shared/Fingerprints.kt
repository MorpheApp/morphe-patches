/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.music.shared

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.string

internal const val YOUTUBE_MUSIC_MAIN_ACTIVITY_CLASS_TYPE = "Lcom/google/android/apps/youtube/music/activities/MusicActivity;"
internal const val MUSIC_PLAYBACK_CONTROLS_TIME_BAR_CLASS_TYPE =
    "Lcom/google/android/apps/youtube/music/watchpage/MusicPlaybackControlsTimeBar;"

internal object MusicActivityOnCreateFingerprint : Fingerprint(
    definingClass = YOUTUBE_MUSIC_MAIN_ACTIVITY_CLASS_TYPE,
    name = "onCreate",
    returnType = "V",
    parameters = listOf("Landroid/os/Bundle;")
)

/**
 * The Cast button. Its click opens the device picker, or the controller of a running cast.
 */
internal object MdxMediaRouteButtonPerformClickFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/libraries/youtube/mdx/mediaroute/MdxMediaRouteButton;",
    name = "performClick",
    returnType = "Z",
    parameters = listOf()
)

/**
 * MedialibPlayer.seekTo(positionMillis, ...), for seeks from the app and from the media session.
 */
internal object MedialibPlayerSeekToFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("J", "L"),
    filters = listOf(
        string("MedialibPlayer.seekTo(positionMillis=%d)")
    )
)
