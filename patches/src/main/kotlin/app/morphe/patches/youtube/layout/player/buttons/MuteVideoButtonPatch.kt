/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2624
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.player.buttons

import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.layout.buttons.overlay.addPlayerOverlayPreferences
import app.morphe.patches.youtube.layout.buttons.overlay.playerOverlayButtonsSettingsPatch
import app.morphe.patches.youtube.layout.player.icons.copyPlayerIconStyles
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playercontrols.addLegacyBottomControl
import app.morphe.patches.youtube.misc.playercontrols.initializeLegacyBottomControl
import app.morphe.patches.youtube.misc.playercontrols.legacyPlayerControlsPatch
import app.morphe.patches.youtube.misc.playservice.is_21_44_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.shared.hookVideoStarted
import app.morphe.patches.youtube.shared.startVideoInformerPatch
import app.morphe.patches.youtube.video.volume.playerVolumeHookPatch
import app.morphe.util.insertLiteralOverride

private const val EXTENSION_BUTTON =
    "Lapp/morphe/extension/youtube/videoplayer/MuteVideoButton;"

private val muteVideoButtonResourcePatch = patch {
    dependsOn(
        settingsPatch,
        legacyPlayerControlsPatch
    )

    execute {
        // The thin and bold icons are in the app.
        copyPlayerIconStyles("mutevideobutton", "morphe_mute_video_button_off", "morphe_mute_video_button_on")

        addLegacyBottomControl("mutevideobutton")
    }
}

val muteVideoButtonPatch = patch(
    name = "Mute button",
    description = "Adds an option to show a player button that mutes the video audio.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        versionCheckPatch,
        startVideoInformerPatch,
        playerOverlayButtonsSettingsPatch,
        playerOverlayButtonsHookPatch,
        legacyPlayerControlsPatch,
        playerVolumeHookPatch,
        muteVideoButtonResourcePatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        addPlayerOverlayPreferences(
            SwitchPreference("morphe_mute_video_button")
        )

        addPlayerBottomButton(EXTENSION_BUTTON)
        initializeLegacyBottomControl(EXTENSION_BUTTON)

        // Mute is per video, not a saved setting.
        hookVideoStarted("$EXTENSION_BUTTON->resetMuteButton()V")

        if (is_21_44_or_greater) {
            NativeMuteButtonFeatureFlagFingerprint.matchAll().forEach {
                // Overrides every read of the flag in the method.
                it.method.insertLiteralOverride(
                    it.instructionMatches.first().index,
                    "$EXTENSION_BUTTON->useNativeMuteButton(Z)Z"
                )
            }
        }
    }
}
