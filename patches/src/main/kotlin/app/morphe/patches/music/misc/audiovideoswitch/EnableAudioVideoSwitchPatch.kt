/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3471
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.audiovideoswitch

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.playservice.is_9_30_or_greater
import app.morphe.patches.music.misc.playservice.versionCheckPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.music.video.information.musicVideoInformationPatch
import app.morphe.patches.music.video.mode.AudioVideoToggleFingerprint
import app.morphe.patches.music.video.mode.AudioVideoUnavailableFingerprint
import app.morphe.patches.music.video.mode.audioVideoModePatch
import app.morphe.patches.music.video.playerresponse.Hook
import app.morphe.patches.music.video.playerresponse.addPlayerResponseMethodHook
import app.morphe.patches.music.video.playerresponse.musicPlayerResponseMethodHookPatch
import app.morphe.patches.shared.misc.mediasession.addSetMetadataWithSessionHook
import app.morphe.patches.shared.misc.mediasession.mediaSessionHookPatch
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.noTitleUnsortedPreferenceCategory
import app.morphe.util.findInstructionIndicesReversedOrThrow
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/EnableAudioVideoSwitchPatch;"
private const val SWITCH_ACCESS =
    $$"Lapp/morphe/extension/music/patches/EnableAudioVideoSwitchPatch$SwitchAccess;"
internal const val AUTO_SONG_VERSION_CLASS =
    "Lapp/morphe/extension/music/patches/AutoSongVersionPatch;"

val enableAudioVideoSwitchPatch = patch(
    name = "Enable audio/video switch",
    description = "Adds an option to switch between the song and the music video of a track without YouTube Music Premium, " +
            "and for tracks the app has no other version for."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        musicVideoInformationPatch,
        musicPlayerResponseMethodHookPatch,
        audioVideoModePatch,
        mediaSessionHookPatch,
        versionCheckPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.PLAYER.addPreferences(
            noTitleUnsortedPreferenceCategory(
                SwitchPreference("morphe_music_enable_audio_video_switch", summary = true),
                SwitchPreference("morphe_music_background_audio_video_search", summary = true),
                SwitchPreference("morphe_music_background_audio_video_wifi_only", summary = true),
                SwitchPreference("morphe_music_auto_song_version", summary = true)
            )
        )

        // Without Premium, the switch shows a paywall. The first call of the switch is that check.
        AudioVideoToggleFingerprint.let {
            it.classDef.addPatchInterface(
                SWITCH_ACCESS,
                "patch_canSwitchNatively",
                it.instructionMatches.first().getMethodCalled()
            )

            it.method.addInstructions(
                0,
                """
                    invoke-static { p0 }, $EXTENSION_CLASS->onSwitchClicked(Ljava/lang/Object;)Z
                    move-result v0
                    if-eqz v0, :stock
                    return-void
                    :stock
                    nop
                """
            )
        }

        // Tracks the app has no other version for.
        AudioVideoUnavailableFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p0 }, $EXTENSION_CLASS->onSwitchUnavailable(Ljava/lang/Object;)Z
                move-result v0
                if-eqz v0, :stock
                return-void
                :stock
                nop
            """
        )

        // Shows if the background search found a music video. The child views exist already.
        AudioVideoSwitchViewOnFinishInflateFingerprint.method.addInstruction(
            0,
            "invoke-static { p0 }, $EXTENSION_CLASS->onSwitchViewInflated(Landroid/view/View;)V"
        )

        // The switch of a track the app has no other version for is dimmed,
        // but the patch can search for the other version.
        AudioVideoSwitchSetAvailableFingerprint.let {
            val setAlpha = it.instructionMatches.first()
            val registers = setAlpha.instruction.registersUsed

            it.method.replaceInstruction(
                setAlpha.index,
                "invoke-static { v${registers[0]}, v${registers[1]} }, " +
                        "$EXTENSION_CLASS->setSwitchAlpha(Landroid/view/View;F)V"
            )
        }

        if (is_9_30_or_greater) {
            AudioVideoSwitchIconTintFingerprint.let {
                val availableField = it.instructionMatches.first()
                val register = availableField.getInstruction<TwoRegisterInstruction>().registerA

                it.method.addInstructions(
                    availableField.index + 1,
                    """
                        invoke-static { v$register }, $EXTENSION_CLASS->isSwitchAvailable(Z)Z
                        move-result v$register
                    """
                )
            }
        }

        // Restoring the playback state after a switch must not undo what the user did meanwhile.
        addSetMetadataWithSessionHook(
            "$EXTENSION_CLASS->setMediaSession(Landroid/media/session/MediaSession;Landroid/media/MediaMetadata;)V"
        )
        mapOf(
            "onPlay" to listOf(),
            "onPause" to listOf(),
            "onSeekTo" to listOf("J")
        ).forEach { (name, parameters) ->
            mediaSessionCallbackFingerprint(name, parameters).method.addInstruction(
                0,
                "invoke-static { }, $EXTENSION_CLASS->onTransportCommand()V"
            )
        }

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
