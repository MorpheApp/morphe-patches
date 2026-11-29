/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5546
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.shortsactionbuttons

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.returnEarly
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.textcomponent.hookLithoSpannableString
import app.morphe.patches.shared.misc.textcomponent.lithoSpannableStringPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_21_20_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.video.information.videoInformationPatch
import app.morphe.util.ResourceGroup
import app.morphe.util.copyResources

internal const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/ShortsActionButtonsPatch;"

private const val EXTENSION_REEL_WATCH_FRAGMENT_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/ShortsActionButtonsPatch$ReelWatchFragment;"

@Suppress("unused")
val shortsActionButtonsPatch = patch(
    name = "Shorts action buttons",
    description = "Adds clear screen and download buttons to the Shorts player, " +
        "and an option to hide the labels of the Shorts action buttons. " +
        "The clear screen button works with YouTube 21.20 and newer.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        videoInformationPatch,
        lithoSpannableStringPatch,
        versionCheckPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.addShortsPlayerPreferences(
            SwitchPreference("morphe_shorts_download_action_button", summary = true),
            SwitchPreference("morphe_shorts_hide_action_button_labels"),
        )

        // Hides the labels of the action buttons.
        hookLithoSpannableString(EXTENSION_CLASS)

        // The buttons are placed over the overlays of the Shorts in the view of the Shorts fragment.
        ShortsFragmentViewCreatedFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p1 .. p1 }, $EXTENSION_CLASS->onShortsViewCreated(Landroid/view/View;)V"
        )

        // region Clear screen.

        // Older versions have no clear screen.
        if (!is_21_20_or_greater) return@execute

        PreferenceScreen.addShortsPlayerPreferences(
            SwitchPreference("morphe_shorts_clear_screen_button", summary = true),
        )

        copyResources(
            "shortsactionbuttons",
            ResourceGroup("drawable", "morphe_shorts_clear_screen.xml")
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
        }

        ReelWatchFragmentStartPlaybackFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->" +
                "setReelWatchFragment($EXTENSION_REEL_WATCH_FRAGMENT_INTERFACE)V"
        )

        IsClearScreenIncludedFingerprint.method.returnEarly(true)

        // endregion
    }
}
