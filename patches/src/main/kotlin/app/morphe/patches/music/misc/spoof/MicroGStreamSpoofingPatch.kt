/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2618
 * https://github.com/MorpheApp/morphe-patches/pull/7017
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.spoof

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.request.mediaRequestPatch
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.music.video.information.musicVideoInformationPatch
import app.morphe.patches.music.video.information.musicVideoTimeHook
import app.morphe.patches.shared.misc.mediasession.addSetPlaybackStateHook
import app.morphe.patches.shared.misc.mediasession.mediaSessionHookPatch
import app.morphe.patches.shared.misc.request.hookMediaRequest
import app.morphe.patches.shared.misc.request.hookMediaResponseChunk
import app.morphe.patches.shared.misc.spoof.ReloadPlayerResponseFingerprint
import app.morphe.patches.shared.misc.spoof.ReturnPoTokenFingerprint
import app.morphe.patches.shared.misc.spoof.hookTokenReceived
import app.morphe.patches.shared.misc.spoof.microGStreamSpoofingPatch

private const val EXTENSION_CLASS = "Lapp/morphe/extension/music/patches/ReloadSongWithoutTokenPatch;"
private const val EXTENSION_REJECTED_TOKEN_CLASS = "Lapp/morphe/extension/music/patches/DetectRejectedTokenPatch;"
private const val EXTENSION_SONG_PLAYER_INTERFACE =
    $$"Lapp/morphe/extension/music/patches/ReloadSongWithoutTokenPatch$SongPlayer;"

/**
 * A song only uses the token the app has when the song starts. If there was none yet, the song is loaded again
 * when the token arrives. Not needed for YouTube, which asks again until it has a token.
 */
private val reloadSongWithoutTokenPatch = bytecodePatch(
    description = "reloadSongWithoutTokenPatch"
) {
    dependsOn(sharedExtensionPatch, musicVideoInformationPatch)

    execute {
        val tokenClass = classDefBy(ReturnPoTokenFingerprint.method.returnType)
        val tokenBytesField = tokenClass.fields.single { it.type == "[B" }

        hookTokenReceived("$EXTENSION_CLASS->onTokenReceived([B)V")

        SongPlayerConstructorFingerprint.let {
            val songTokenField = classDefBy(it.method.parameterTypes.first().toString()).fields.single { field ->
                field.type == tokenClass.type
            }

            it.method.addInstructionsWithLabels(
                it.instructionMatches.first().index + 1,
                """
                    iget-object v0, p1, $songTokenField
                    if-eqz v0, :no_token
                    iget-object v0, v0, $tokenBytesField
                    goto :started
                    :no_token
                    const/4 v0, 0x0
                    :started
                    invoke-static { p0, v0 }, $EXTENSION_CLASS->onSongStarted($EXTENSION_SONG_PLAYER_INTERFACE[B)V
                """
            )
        }

        SongPlayerCloseFingerprint.method.addInstructions(
            0,
            "invoke-static { p0 }, $EXTENSION_CLASS->onSongClosed($EXTENSION_SONG_PLAYER_INTERFACE)V"
        )

        val reloadMethod = ReloadPlayerResponseFingerprint.method
        val reloadParameterType = reloadMethod.parameterTypes.first().toString()
        val defaultReloadField = classDefBy(reloadParameterType).staticFields.single { field ->
            field.type == reloadParameterType
        }

        ReloadPlayerResponseFingerprint.classDef.addPatchInterface(
            EXTENSION_SONG_PLAYER_INTERFACE,
            "patch_reloadSong",
            """
                sget-object v0, $defaultReloadField
                invoke-virtual { p0, v0 }, $reloadMethod
                return-void
            """
        )

        musicVideoTimeHook(EXTENSION_CLASS, "onVideoTimeChanged")
    }
}

/**
 * YouTube Music shows no error if the token is rejected, and keeps loading. The media responses tell
 * if no more of the song is sent. The YouTube app has an error for this, which the shared patch uses.
 */
private val detectRejectedTokenPatch = bytecodePatch(
    description = "detectRejectedTokenPatch"
) {
    dependsOn(
        sharedExtensionPatch,
        mediaRequestPatch,
        mediaSessionHookPatch,
        musicVideoInformationPatch
    )

    execute {
        hookMediaRequest("$EXTENSION_REJECTED_TOKEN_CLASS->onMediaRequest")
        hookMediaResponseChunk("$EXTENSION_REJECTED_TOKEN_CLASS->onMediaResponseChunk")
        addSetPlaybackStateHook(
            "$EXTENSION_REJECTED_TOKEN_CLASS->onSetPlaybackState(Landroid/media/session/PlaybackState;)V"
        )
    }
}

internal val microGStreamSpoofingPatch = microGStreamSpoofingPatch(
    originalAppPackageName = COMPATIBILITY_YOUTUBE_MUSIC.packageName!!,
    block = {
        dependsOn(
            sharedExtensionPatch,
            settingsPatch,
            reloadSongWithoutTokenPatch,
            detectRejectedTokenPatch
        )
    }
)
