/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5546
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.shortsactionbuttons

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.getMutableMethod
import app.morphe.patcher.util.returnEarly
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.layout.hide.shorts.ShortsPlayerViewCreatedFingerprint
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.litho.rendernext.renderNextHookPatch
import app.morphe.patches.youtube.misc.playservice.is_21_20_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_23_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.video.information.videoInformationPatch
import app.morphe.util.setExtensionIsPatchIncluded

internal const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/ShortsActionButtonsPatch;"

private const val EXTENSION_REEL_WATCH_FRAGMENT_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/ShortsActionButtonsPatch$ReelWatchFragment;"

/**
 * Places the added buttons over the overlays of the Shorts in the view of the Shorts fragment,
 * and moves the action buttons closer together when the Hide Shorts components patch hides their labels.
 */
internal val shortsActionButtonsLayoutPatch = patch {
    dependsOn(sharedExtensionPatch)

    execute {
        ShortsPlayerViewCreatedFingerprint.method.addInstruction(
            0,
            "invoke-static { p1 }, $EXTENSION_CLASS->onShortsViewCreated(Landroid/view/View;)V"
        )
    }
}

@Suppress("unused")
val shortsActionButtonsPatch = patch(
    name = "Shorts action buttons",
    description = "Adds Clear Screen and Download buttons and the view count to the Shorts player. " +
        "The Clear Screen button works with YouTube 21.20 and newer.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        videoInformationPatch,
        versionCheckPatch,
        shortsActionButtonsLayoutPatch,
        renderNextHookPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        setExtensionIsPatchIncluded(EXTENSION_CLASS)

        // region Clear screen.

        // Older versions have no clear screen.
        if (is_21_20_or_greater) {
            PreferenceScreen.SHORTS_PLAYER_OVERLAY.addPreferences(
                SwitchPreference("morphe_shorts_clear_screen_button"),
            )

            val activeStateField = ClearScreenStateEnumFingerprint.instructionMatches.last().fieldReference

            // Turns the clear screen on the same way as the command of its item in the Shorts player menu.
            SetClearScreenStateFingerprint.let {
                it.classDef.addPatchInterface(
                    EXTENSION_REEL_WATCH_FRAGMENT_INTERFACE,
                    "patch_enterClearScreen",
                    """
                        sget-object v0, $activeStateField
                        invoke-virtual { p0, v0 }, ${it.method}
                        return-void
                    """
                )

                // The added buttons are hidden while the clear screen hides the action buttons.
                val controllerField = it.instructionMatches.first().fieldReference
                it.classDef.addPatchInterface(
                    EXTENSION_REEL_WATCH_FRAGMENT_INTERFACE,
                    "patch_isClearScreenActive",
                    """
                        iget-object v0, p0, $controllerField
                        if-eqz v0, :inactive
                        invoke-virtual { v0 }, ${IsClearScreenActiveFingerprint.method}
                        move-result v0
                        return v0
                        :inactive
                        const/4 v0, 0x0
                        return v0
                    """
                )
            }

            ReelWatchFragmentStartPlaybackFingerprint.method.addInstruction(
                0,
                "invoke-static { p0 }, $EXTENSION_CLASS->" +
                    "setReelWatchFragment($EXTENSION_REEL_WATCH_FRAGMENT_INTERFACE)V"
            )

            IsClearScreenIncludedFingerprint.method.returnEarly(true)
        }

        // endregion

        // region Saved Shorts.

        // Older versions do not show the saved Shorts this way.
        if (is_21_23_or_greater) {
            ShowSavedShortFingerprint.instructionMatches.first().methodReference
                .getMutableMethod().addInstructionsWithLabels(
                    0,
                    """
                        invoke-static { }, $EXTENSION_CLASS->hideSavedShort()Z
                        move-result v0
                        if-eqz v0, :show
                        const/4 v0, 0x0
                        return v0
                        :show
                        nop
                    """
                )
        }

        // endregion

        PreferenceScreen.SHORTS_PLAYER_BUTTONS.addPreferences(
            SwitchPreference("morphe_shorts_download_action_button"),
            SwitchPreference("morphe_shorts_view_count", summary = true),
        )
    }
}
