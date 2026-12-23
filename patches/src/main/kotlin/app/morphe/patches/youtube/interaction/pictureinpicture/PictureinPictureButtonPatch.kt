/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3397
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.interaction.pictureinpicture

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.registersUsed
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
import app.morphe.patches.youtube.misc.playservice.is_21_26_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.insertLiteralOverride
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
        flyoutPatch,
        versionCheckPatch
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

        // If picture-in-picture is turned off in the YouTube settings, the app does not set the actions.
        if (is_21_26_or_greater) {
            SetUpPipActionsOnEnterFeatureFlagFingerprint.let {
                it.method.insertLiteralOverride(
                    it.instructionMatches.first().index,
                    "$EXTENSION_CLASS->setUpPipActionsOnEnter(Z)Z"
                )
            }

            ApplyPipParamsFingerprint.let {
                it.method.apply {
                    val match = it.instructionMatches[1]
                    val enabledRegister = match.instruction.registersUsed[0]

                    addInstructions(
                        match.index + 1,
                        """
                            invoke-static { v$enabledRegister }, $EXTENSION_CLASS->applyPipParams(Z)Z
                            move-result v$enabledRegister
                        """
                    )
                }
            }
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
