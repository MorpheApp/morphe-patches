/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.interaction.reload

import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.layout.buttons.overlay.addPlayerOverlayPreferences
import app.morphe.patches.youtube.layout.buttons.overlay.playerOverlayButtonsSettingsPatch
import app.morphe.patches.youtube.layout.player.icons.copyPlayerButtonIcons
import app.morphe.patches.youtube.misc.loadvideo.loadVideoHookPatch
import app.morphe.patches.youtube.misc.playercontrols.addPlayerTopButton
import app.morphe.patches.youtube.misc.playercontrols.playerTopButtonsPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.video.information.videoInformationPatch

private const val EXTENSION_BUTTON =
    "Lapp/morphe/extension/youtube/videoplayer/ReloadVideoButton;"

val reloadVideoButtonPatch = patch(
    name = "Reload video",
    description = "Adds an option to display reload video button in the video player.",
) {
    dependsOn(
        settingsPatch,
        playerTopButtonsPatch,
        videoInformationPatch,
        playerOverlayButtonsSettingsPatch,
        loadVideoHookPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        copyPlayerButtonIcons("reloadbutton", "morphe_reload_video_button")

        addPlayerOverlayPreferences(
            SwitchPreference("morphe_reload_video_button")
        )

        addPlayerTopButton(EXTENSION_BUTTON)
    }
}
