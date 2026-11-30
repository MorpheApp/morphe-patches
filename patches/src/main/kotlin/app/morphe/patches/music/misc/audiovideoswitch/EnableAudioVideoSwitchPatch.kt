/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3471
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.audiovideoswitch

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.getMutableMethod
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.mediasession.addSetMetadataWithSessionHook
import app.morphe.patches.music.misc.mediasession.addSetPlaybackStateWithSessionHook
import app.morphe.patches.music.misc.mediasession.mediaSessionHookPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.music.video.information.VideoEndFingerprint
import app.morphe.patches.music.video.information.musicVideoInformationPatch
import app.morphe.patches.music.video.playerresponse.Hook
import app.morphe.patches.music.video.playerresponse.addPlayerResponseMethodHook
import app.morphe.patches.music.video.playerresponse.musicPlayerResponseMethodHookPatch
import app.morphe.patches.shared.misc.request.buildRequestPatch
import app.morphe.patches.shared.misc.request.hookBuildRequest
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.noTitleUnsortedPreferenceCategory
import app.morphe.util.findInstructionIndicesReversedOrThrow
import com.android.tools.smali.dexlib2.Opcode

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/EnableAudioVideoSwitchPatch;"
internal const val AUTO_SONG_VERSION_CLASS =
    "Lapp/morphe/extension/music/patches/AutoSongVersionPatch;"

val enableAudioVideoSwitchPatch = patch(
    name = "Enable audio/video switch",
    description = "Adds an option to switch between the audio and the video version of a track by redirecting videoId."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        musicVideoInformationPatch,
        mediaSessionHookPatch,
        buildRequestPatch,
        musicPlayerResponseMethodHookPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.PLAYER.addPreferences(
            noTitleUnsortedPreferenceCategory(
                SwitchPreference("morphe_music_enable_audio_video_switch", summary = true),
                SwitchPreference("morphe_music_auto_song_version", summary = true),
                NonInteractivePreference(
                    key = "morphe_music_smart_video_cache",
                    summaryKey = null,
                    tag = "app.morphe.extension.music.settings.preference.SmartVideoCachePreference",
                    selectable = true,
                )
            )
        )

        val playback = "Lapp/morphe/extension/music/patches/AudioVideoSwitchPlayback;"
        val mediaSession = "Landroid/media/session/MediaSession;"
        addSetMetadataWithSessionHook("$playback->metadata(${mediaSession}Landroid/media/MediaMetadata;)V")
        addSetPlaybackStateWithSessionHook("$playback->playback(${mediaSession}Landroid/media/session/PlaybackState;)V")

        // The in-app scrubber can bypass the platform MediaSession callback.
        VideoEndFingerprint.method.addInstruction(0, "invoke-static/range {p3 .. p3}, $playback->nativeSeek(Ljava/lang/Object;)V")
        // Distinguish a newer position from a newer play/pause preference.
        val transportCommands = mapOf(
            "onPlay" to emptyList(), "onPause" to emptyList(), "onSeekTo" to listOf("J"),
            "onSkipToPrevious" to emptyList(), "onSkipToQueueItem" to listOf("J"),
        )
        classDefByOrNull { owner ->
            owner.superclass == "Landroid/media/session/MediaSession\$Callback;" &&
                transportCommands.all { (name, params) ->
                    owner.methods.any { it.name == name && it.parameterTypes == params && it.returnType == "V" }
                }
        }?.methods?.forEach { command ->
            if (transportCommands[command.name] == command.parameterTypes && command.returnType == "V") {
                val hook = if (command.name == "onPlay" || command.name == "onPause") "playStateChanged" else "transportChanged"
                command.getMutableMethod().addInstruction(0, "invoke-static {}, $playback->$hook()V")
            }
        }

        hookBuildRequest(
            "$EXTENSION_CLASS->capturePlayerSession",
            first = true,
        )

        installAudioVideoPillHook(EXTENSION_CLASS)

        installAudioVideoSwitchQueue(resolveAudioVideoQueue())

        addPlayerResponseMethodHook(
            Hook.VideoIdAndPlaylistId(
                "$AUTO_SONG_VERSION_CLASS->trackPlaylist(Ljava/lang/String;Ljava/lang/String;I)V"
            )
        )

        AccountPreferencesConstructorFingerprint.method.apply {
            findInstructionIndicesReversedOrThrow(Opcode.RETURN_VOID).forEach { index ->
                addInstruction(
                    index,
                    "invoke-static { p0 }, $AUTO_SONG_VERSION_CLASS->" +
                            "setAccountPreferences(Landroid/content/SharedPreferences;)V"
                )
            }
        }
    }
}
