/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5712
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.automaticmix

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags

/**
 * Puts the songs of a server reply in the queue. Method of the queue class, whose static initializer
 * holds its class path. Takes the reply's song list, a holder of the parsed songs (a list, an optional
 * autoplay command and the index of the current song) and a callback.
 */
internal object QueueLoadFingerprint : Fingerprint(
    classFingerprint = Fingerprint(
        name = "<clinit>",
        returnType = "V",
        parameters = listOf(),
        filters = listOf(
            string("com/google/android/apps/youtube/music/player/queue/MusicPlaybackQueue")
        )
    ),
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L", "L", "L"),
    filters = listOf(
        string("maybeUpdateCurrentPlaybackItem")
    )
)
