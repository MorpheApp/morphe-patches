/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7298
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.video.audio

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/IgnoreAudioFocusPatch;"

@Suppress("unused")
val ignoreAudioFocusPatch = patch(
    name = "Ignore audio focus",
    description = "Adds an option to play at the same time as other apps that play or record sound."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.VIDEO_AUDIO.addPreferences(
            SwitchPreference("morphe_ignore_audio_focus", summary = true)
        )

        // The app does not use audio focus while casting, so do the same as if playback is casting.
        // Audio focus is then never seen as granted, and the app requests it again
        // the next time playback starts if the setting is turned off.
        PlaybackAudioFocusChangeFingerprint.let {
            val match = it.instructionMatches.first()
            val register = match.getInstruction<TwoRegisterInstruction>().registerA

            it.method.addInstructions(
                match.index + 1,
                """
                    invoke-static { v$register, p1 }, $EXTENSION_CLASS->ignoreAudioFocusChange(ZI)Z
                    move-result v$register
                """
            )
        }

        PlaybackAudioFocusRequestFingerprint.matchAll(1..2).forEach {
            val match = it.instructionMatches.first()
            val register = match.getInstruction<TwoRegisterInstruction>().registerA

            it.method.addInstructions(
                match.index + 1,
                """
                    invoke-static { v$register }, $EXTENSION_CLASS->skipAudioFocusRequest(Z)Z
                    move-result v$register
                """
            )
        }
    }
}
