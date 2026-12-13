/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.interaction.loop

import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.layout.buttons.overlay.addPlayerOverlayPreferences
import app.morphe.patches.youtube.layout.buttons.overlay.playerOverlayButtonsSettingsPatch
import app.morphe.patches.youtube.layout.player.buttons.playerOverlayButtonsHookPatch
import app.morphe.patches.youtube.layout.player.icons.copyPlayerButtonIcons
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playercontrols.addPlayerTopButton
import app.morphe.patches.youtube.misc.playercontrols.playerTopButtonsPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.hookVideoStarted
import app.morphe.patches.youtube.shared.startVideoInformerPatch

private const val EXTENSION_BUTTON =
    "Lapp/morphe/extension/youtube/videoplayer/LoopVideoButton;"

internal val loopVideoButtonPatch = patch(
    description = "Adds an option to display loop video button in the video player."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        startVideoInformerPatch,
        playerOverlayButtonsSettingsPatch,
        playerTopButtonsPatch,
        playerOverlayButtonsHookPatch
    )

    execute {
        copyPlayerButtonIcons(
            "loopvideobutton",
            "morphe_loop_video_button_on",
            "morphe_loop_video_button_off",
            "morphe_loop_video_button_range"
        )

        addPlayerOverlayPreferences(
            SwitchPreference("morphe_loop_video_button")
        )

        addPlayerTopButton(EXTENSION_BUTTON)
        hookVideoStarted("$EXTENSION_BUTTON->resetLoopButton()V")
    }
}
