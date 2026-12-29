/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.video.audio.loudness

import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.music.interaction.casting.audioSinkWriteHookPatch
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.playermenu.addPlayerMenuItem
import app.morphe.patches.music.misc.playermenu.playerMenuItemPatch
import app.morphe.patches.music.misc.playservice.is_9_20_or_greater
import app.morphe.patches.music.misc.playservice.is_9_39_or_greater
import app.morphe.patches.music.misc.playservice.versionCheckPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.noTitleUnsortedPreferenceCategory
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/SmartLoudnessPatch;"
private const val MENU_EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/SmartLoudnessMenuPatch;"
private const val SOUND_FX_EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/SoundFxEngine;"
private const val SOUND_STUDIO_BUTTON_VIEW_TAG =
    "app.morphe.extension.music.patches.SoundStudioPlayerButton"
private const val PLAYER_ACCESS_INTERFACE =
    $$"Lapp/morphe/extension/music/patches/SmartLoudnessPatch$PlayerAccess;"
private const val RENDERER_ACCESS_INTERFACE =
    $$"Lapp/morphe/extension/music/patches/SmartLoudnessPatch$RendererAccess;"
private const val SINK_DELEGATE_INTERFACE =
    $$"Lapp/morphe/extension/music/patches/SmartLoudnessPatch$SinkDelegate;"

private val soundStudioButtonResourcePatch = patch(
    description = "Adds the Sound Studio button to the top bar of the player."
) {
    dependsOn(versionCheckPatch)

    execute {
        val playerLayouts = mutableListOf("res/layout/watch_while_layout.xml")
        if (is_9_39_or_greater) {
            // Inflated instead of the layout above when a server flag defers the player.
            playerLayouts += "res/layout/watch_while_layout_player.xml"
        }

        playerLayouts.forEach { playerLayout ->
            resourceXml(playerLayout).use { layout ->
                // After the Cast button, before the overflow menu.
                val castButton = layout.elementByAttribute("android:id", "@id/cast_button_container")
                val topBar = castButton.parent!!

                topBar.insertChild(castButton.index + 1, SOUND_STUDIO_BUTTON_VIEW_TAG) {
                    setAttribute("android:id", "@+id/morphe_sound_studio_player_button")
                    setAttribute("android:layout_width", "@dimen/remix_generic_button_size")
                    setAttribute("android:layout_height", "@dimen/remix_generic_button_size")
                    setAttribute("android:scaleType", "center")
                    setAttribute("style", "@style/MusicPlayerButton")
                }
            }
        }
    }
}

@Suppress("unused")
val smartLoudnessPatch = patch(
    name = "Smart loudness control",
    description = "Adds an option to change the loudness target of loudness normalization from the player menu, " +
            "to raise the volume of quiet tracks, and to change the sound with an equalizer, effects and 8D audio.",
    default = false,
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        versionCheckPatch,
        playerMenuItemPatch,
        audioSinkWriteHookPatch,
        soundStudioButtonResourcePatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.AUDIO.addPreferences(
            noTitleUnsortedPreferenceCategory(
                SwitchPreference("morphe_music_smart_loudness", summary = true),
                SwitchPreference("morphe_music_show_sound_studio_player_button", summary = true)
            )
        )

        addPlayerMenuItem(MENU_EXTENSION_CLASS, "SmartLoudness")

        // region Find the audio sinks of a player.

        ExoPlayerRenderersFingerprint.let {
            it.classDef.addPatchInterface(
                PLAYER_ACCESS_INTERFACE,
                "patch_getLoudnessRenderers",
                it.instructionMatches[2].fieldReference
            )
        }

        listOf(
            MediaCodecAudioRendererConstructorFingerprint,
            DecoderAudioRendererConstructorFingerprint
        ).forEach {
            it.classDef.addPatchInterface(
                RENDERER_ACCESS_INTERFACE,
                "patch_getLoudnessSink",
                it.instructionMatches.first().fieldReference
            )
        }

        ForwardingAudioSinkHandleBufferFingerprint.let {
            it.classDef.addPatchInterface(
                SINK_DELEGATE_INTERFACE,
                "patch_getLoudnessDelegate",
                it.instructionMatches.first().fieldReference
            )
        }

        // endregion

        // region Pass the loudness of each track with its player.

        val statsFields = VolumeStatsToStringFingerprint.instructionMatches
        val modeField = statsFields[1].fieldReference
        val loudnessField = statsFields[3].fieldReference
        val gainField = statsFields[5].fieldReference

        val reportStatsMethod = VolumeStatsToStringFingerprint.classDef.addMethod(
            name = "patch_reportSmartLoudness",
            parameters = listOf("Ljava/lang/Object;"),
            smali = """
                iget-object v0, p0, $loudnessField
                iget-object v1, p0, $gainField
                iget v2, p0, $modeField
                invoke-static { p1, v0, v1, v2 }, $EXTENSION_CLASS->onNormalization(Ljava/lang/Object;Ljava/lang/Float;Ljava/lang/Float;I)V
                return-void
            """
        )

        val applyVolumeFingerprint = if (is_9_20_or_greater) {
            ApplyNormalizedVolumeFingerprint
        } else {
            ApplyNormalizedVolumeLegacyFingerprint
        }
        applyVolumeFingerprint.let {
            val firstFilterIndex = if (is_9_20_or_greater) 2 else 0
            val volumeRead = it.instructionMatches[firstFilterIndex]
            val playerRead = it.instructionMatches[firstFilterIndex + 1]

            val reportMethod = it.classDef.addMethod(
                name = "patch_reportSmartLoudness",
                parameters = listOf(VolumeStatsToStringFingerprint.originalClassDef.type),
                smali = """
                    iget-object v0, p0, ${playerRead.fieldReference}
                    invoke-virtual { p1, v0 }, $reportStatsMethod
                    return-void
                """
            )

            val ownerRegister = playerRead.getInstruction<TwoRegisterInstruction>().registerB
            val statsRegister = volumeRead.getInstruction<TwoRegisterInstruction>().registerB
            it.method.addInstructionsAtControlFlowLabel(
                volumeRead.index,
                "invoke-virtual { v$ownerRegister, v$statsRegister }, $reportMethod"
            )
        }

        // endregion

        // region Apply the volume of the audio sink.

        AudioSinkApplyVolumeFingerprint.let {
            val (outputRead, volumeRead, trackRead) = it.instructionMatches
            val outputType = trackRead.fieldReference.definingClass

            val setVolumeMethod = it.classDef.addMethod(
                name = "patch_setSmartLoudnessVolume",
                returnType = "Z",
                smali = """
                    iget-object v0, p0, ${outputRead.fieldReference}
                    instance-of v1, v0, $outputType
                    if-eqz v1, :original
                    check-cast v0, $outputType
                    iget-object v0, v0, ${trackRead.fieldReference}
                    if-eqz v0, :original
                    iget v1, p0, ${volumeRead.fieldReference}
                    invoke-static { p0, v0, v1 }, $EXTENSION_CLASS->setVolume(Ljava/lang/Object;${AUDIO_TRACK}F)Z
                    move-result v0
                    return v0
                    :original
                    const/4 v0, 0x0
                    return v0
                """
            )

            val sinkRegister = outputRead.getInstruction<TwoRegisterInstruction>().registerB
            // Overwritten by the instruction the code goes before.
            val freeRegister = outputRead.getInstruction<TwoRegisterInstruction>().registerA
            it.method.addInstructionsAtControlFlowLabel(
                outputRead.index,
                """
                    invoke-virtual { v$sinkRegister }, $setVolumeMethod
                    move-result v$freeRegister
                    if-eqz v$freeRegister, :original
                    return-void
                    :original
                    nop
                """
            )
        }

        // endregion

        // region Track the AudioTracks that play.

        mapOf(
            AudioSinkPlayFingerprint to "startAudioTrack",
            AudioSinkStopFingerprint to "stopAudioTrack",
            AudioTrackReleaseFingerprint to "releaseAudioTrack",
        ).forEach { (fingerprint, methodName) ->
            fingerprint.matchAll().forEach { match ->
                val call = match.instructionMatches.single()
                val register = call.instruction.registersUsed.single()

                match.method.replaceInstruction(
                    call.index,
                    "invoke-static { v$register }, " +
                            "$EXTENSION_CLASS->$methodName($AUDIO_TRACK)V"
                )
            }
        }

        // endregion

        // The Sound Studio effects change the audio in the AudioTrack write hook.
        setExtensionIsPatchIncluded(SOUND_FX_EXTENSION_CLASS)
    }
}
