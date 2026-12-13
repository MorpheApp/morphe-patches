/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3397
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.interaction.pictureinpicture

import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.layout.buttons.overlay.addPlayerOverlayPreferences
import app.morphe.patches.youtube.layout.buttons.overlay.playerOverlayButtonsSettingsPatch
import app.morphe.patches.youtube.layout.flyout.flyoutPatch
import app.morphe.patches.youtube.layout.hide.player.flyoutmenu.addPlayerFlyoutMenuPreferences
import app.morphe.patches.youtube.layout.hide.player.flyoutmenu.playerFlyoutPreferences
import app.morphe.patches.youtube.layout.player.icons.copyPlayerIconStyles
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playercontrols.addPlayerTopButton
import app.morphe.patches.youtube.misc.playercontrols.playerTopButtonsPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.setExtensionIsPatchIncluded

private const val EXTENSION_BUTTON = "Lapp/morphe/extension/youtube/videoplayer/PictureinPictureButton;"
private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/PictureinPictureButtonPatch;"

val pictureinPictureButtonPatch = patch(
    name = "Picture-in-picture button",
    description = "Adds an option to display a picture-in-picture button in the video player."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        playerTopButtonsPatch,
        playerOverlayButtonsSettingsPatch,
        playerFlyoutPreferences,
        flyoutPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        // The thin and bold icons are in the app.
        copyPlayerIconStyles("pictureinpicturebutton", "morphe_pip_button")

        addPlayerOverlayPreferences(
            SwitchPreference("morphe_pip_button_overlay")
        )
        addPlayerFlyoutMenuPreferences(
            SwitchPreference("morphe_pip_button_flyout")
        )

        addPlayerTopButton(EXTENSION_BUTTON)

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
