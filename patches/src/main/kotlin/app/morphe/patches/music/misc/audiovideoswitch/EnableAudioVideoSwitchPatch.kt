/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3471
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.audiovideoswitch

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.methodCall
import app.morphe.patcher.fieldAccess
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.util.getMutableMethod
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patches.music.misc.mediasession.addSetMetadataWithSessionHook
import app.morphe.patches.music.misc.mediasession.mediaSessionHookPatch
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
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
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.noTitleUnsortedPreferenceCategory
import app.morphe.util.findInstructionIndicesReversedOrThrow
import com.android.tools.smali.dexlib2.Opcode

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

            it.method.addInstructionsWithLabels(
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
        AudioVideoUnavailableFingerprint.method.addInstructionsWithLabels(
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

        val switchView = AudioVideoSwitchViewOnFinishInflateFingerprint.classDef.type
        Fingerprint(parameters = listOf("Z"), returnType = "V",
            filters = listOf(methodCall(definingClass = switchView, name = "setAlpha",
                parameters = listOf("F"), returnType = "V", opcode = Opcode.INVOKE_VIRTUAL)),
        ).matchAllOrNull()?.singleOrNull()?.let { match ->
            val index = match.instructionMatches.single().index
            match.method.apply {
                val call = getInstruction<FiveRegisterInstruction>(index)
                replaceInstruction(index, "invoke-static {v${call.registerC}, v${call.registerD}}, " +
                        "$EXTENSION_CLASS->applyAvailabilityAlpha(Landroid/view/View;F)V")
            }
        }

        // Some layouts dim icons in a color selector instead of the whole view.
        Fingerprint(definingClass = switchView, parameters = listOf("Z"),
            returnType = "Landroid/content/res/ColorStateList;",
            filters = listOf(fieldAccess(definingClass = switchView, type = "Z", opcode = Opcode.IGET_BOOLEAN)),
        ).matchAllOrNull()?.singleOrNull()?.let { match ->
            val index = match.instructionMatches.single().index
            match.method.apply {
                val code = implementation ?: return@apply
                if (code.instructions.count { it.opcode == Opcode.IGET_BOOLEAN } != 1) return@apply
                val field = getInstruction<TwoRegisterInstruction>(index)
                if (field.registerB != code.registerCount - 2 || field.registerA == field.registerB) return@apply
                addInstructionsWithLabels(index + 1, """
                    invoke-static {v${field.registerA}}, $EXTENSION_CLASS->availableAppearance(Z)Z
                    move-result v${field.registerA}
                """)
            }
        }

        addSetMetadataWithSessionHook("$EXTENSION_CLASS->capturePlaybackSession(" +
                "Landroid/media/session/MediaSession;Landroid/media/MediaMetadata;)V")
        val transportCommands = mapOf("onPlay" to emptyList(), "onPause" to emptyList(), "onSeekTo" to listOf("J"))
        classDefByOrNull { owner ->
            owner.superclass == "Landroid/media/session/MediaSession\$Callback;" &&
                    transportCommands.all { (name, params) ->
                        owner.methods.any { it.name == name && it.parameterTypes == params && it.returnType == "V" }
                    }
        }?.methods?.forEach { method ->
            if (transportCommands[method.name] == method.parameterTypes && method.returnType == "V") {
                method.getMutableMethod().addInstruction(0, "invoke-static {}, $EXTENSION_CLASS->onTransportChanged()V")
            }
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
