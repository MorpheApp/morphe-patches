/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4891
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.casting

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patches.music.interaction.audioducking.AudioFocusChangeFingerprint
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.shared.MdxMediaRouteButtonPerformClickFingerprint
import app.morphe.patches.shared.misc.mediasession.addSetMetadataWithSessionHook
import app.morphe.patches.shared.misc.mediasession.addSetPlaybackStateHook
import app.morphe.patches.shared.misc.mediasession.mediaSessionHookPatch
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.fiveRegisters
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS = "Lapp/morphe/extension/music/patches/casting/CastingPatch;"

/**
 * Replaces the AudioTrack write of the ExoPlayer audio sink, for Casting and the Sound Studio
 * effects of Smart loudness control.
 */
internal val audioSinkWriteHookPatch = patch {
    dependsOn(sharedExtensionPatch)

    execute {
        AudioSinkWriteFingerprint.let {
            val index = it.instructionMatches.first().index

            it.method.replaceInstruction(
                index,
                "invoke-static { ${it.method.fiveRegisters(index)} }, " +
                        "$EXTENSION_CLASS->writeAudio(Landroid/media/AudioTrack;Ljava/nio/ByteBuffer;II)I"
            )
        }
    }
}

@Suppress("unused")
val castingPatch = patch(
    name = "Casting",
    description = "Adds an option to cast without ads to Cast devices, and to stream the audio to Sonos " +
            "and other UPnP speakers on the same Wi-Fi network, from the Cast button."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        mediaSessionHookPatch,
        audioSinkWriteHookPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.PLAYER.addPreferences(
            PreferenceCategory(
                key = "morphe_music_casting_category",
                titleKey = null,
                sorting = Sorting.UNSORTED,
                tag = "app.morphe.extension.shared.settings.preference.NoTitlePreferenceCategory",
                preferences = setOf(
                    SwitchPreference("morphe_music_casting", summary = true),
                    ListPreference(
                        "morphe_music_casting_upnp_track_change",
                        entryValuesKey = "morphe_music_casting_track_change_entry_values"
                    ),
                    ListPreference(
                        "morphe_music_casting_cast_track_change",
                        entryValuesKey = "morphe_music_casting_track_change_entry_values"
                    ),
                    ListPreference("morphe_music_casting_track_start_correction")
                )
            )
        )

        // Show the Cast button even with no Cast devices, as speakers can still be available.
        MediaRouteButtonControllerUpdateFingerprint.let {
            val isAvailableRegister = it.instructionMatches[1].getInstruction<OneRegisterInstruction>().registerA

            // Other code paths that decide the value also jump to this instruction.
            it.method.addInstructionsAtControlFlowLabel(
                it.instructionMatches[2].index,
                """
                    invoke-static { v$isAvailableRegister }, $EXTENSION_CLASS->isCastButtonAvailable(Z)Z
                    move-result v$isAvailableRegister
                """
            )
        }

        // Show the speaker sheet instead of the Cast dialog.
        MdxMediaRouteButtonPerformClickFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p0 }, $EXTENSION_CLASS->onCastButtonClick(Landroid/view/View;)Z
                move-result v0
                if-eqz v0, :show_cast_dialog
                return v0
                :show_cast_dialog
                nop
            """
        )

        // Keep the phone muted while connected.
        AudioSinkSetVolumeFingerprint.match(AudioSinkWriteFingerprint.classDef).let {
            val index = it.instructionMatches.first().index

            it.method.replaceInstruction(
                index,
                "invoke-static { ${it.method.fiveRegisters(index)} }, " +
                        "$EXTENSION_CLASS->setVolume(Landroid/media/AudioTrack;F)I"
            )
        }

        // Keep playing on the speaker when another app plays on the phone.
        AudioFocusChangeFingerprint.method.addInstructions(
            0,
            $$"""
                invoke-static { p0, p1 }, $$EXTENSION_CLASS->deferAudioFocusChange(Landroid/media/AudioManager$OnAudioFocusChangeListener;I)Z
                move-result v0
                if-eqz v0, :handle
                return-void
                :handle
                nop
            """
        )

        addSetMetadataWithSessionHook(
            "$EXTENSION_CLASS->onSetMetadata(Landroid/media/session/MediaSession;Landroid/media/MediaMetadata;)V"
        )

        // Show the Cast icon as connected while streaming to a speaker.
        CastButtonDrawableStateFingerprint.method.apply {
            findInstructionIndicesReversedOrThrow(Opcode.RETURN_OBJECT).forEach { index ->
                val register = getInstruction<OneRegisterInstruction>(index).registerA

                addInstructionsAtControlFlowLabel(
                    index,
                    """
                        invoke-static/range { v$register .. v$register }, $EXTENSION_CLASS->getCastButtonState([I)[I
                        move-result-object v$register
                    """
                )
            }

            addInstructions(
                0,
                "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->onCreateCastButtonState(Landroid/view/View;)V"
            )
        }

        // Restart the stream on the speaker after a seek.
        addSetPlaybackStateHook("$EXTENSION_CLASS->onSetPlaybackState(Landroid/media/session/PlaybackState;)V")
    }
}
