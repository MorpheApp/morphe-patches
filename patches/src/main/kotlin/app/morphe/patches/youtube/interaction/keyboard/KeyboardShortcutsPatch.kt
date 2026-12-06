/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.interaction.keyboard

import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.layout.player.fullscreen.openVideosFullscreenHookPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playercontrols.playbackPauserPatch
import app.morphe.patches.youtube.misc.playercontrols.playerControlsHiderPatch
import app.morphe.patches.youtube.misc.playertype.playerTypeHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.video.information.videoInformationPatch

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/keyboard/KeyboardShortcutsPatch;"

@Suppress("unused")
val keyboardShortcutsPatch = bytecodePatch(
    name = "Keyboard shortcuts",
    description = "Adds options to control the player from a hardware keyboard, " +
            "using the same keys the website does.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        playerTypeHookPatch,
        playerControlsHiderPatch,
        playbackPauserPatch,
        videoInformationPatch,
        openVideosFullscreenHookPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.GENERAL.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_keyboard_shortcuts_screen",
                sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference("morphe_keyboard_shortcuts"),
                    SwitchPreference("morphe_keyboard_shortcut_play_pause"),
                    SwitchPreference("morphe_keyboard_shortcut_hold_speed"),
                    SwitchPreference("morphe_keyboard_shortcut_seek"),
                    ListPreference("morphe_keyboard_shortcut_seek_length"),
                    SwitchPreference("morphe_keyboard_shortcut_speed"),
                    SwitchPreference("morphe_keyboard_shortcut_step"),
                    SwitchPreference("morphe_keyboard_shortcut_start_end"),
                    SwitchPreference("morphe_keyboard_shortcut_percentage"),
                    SwitchPreference("morphe_keyboard_shortcut_volume"),
                    SwitchPreference("morphe_keyboard_shortcut_mute"),
                    SwitchPreference("morphe_keyboard_shortcut_fullscreen"),
                    SwitchPreference("morphe_keyboard_shortcut_miniplayer"),
                    SwitchPreference("morphe_keyboard_shortcut_next_previous"),
                    SwitchPreference("morphe_keyboard_shortcut_search"),
                    SwitchPreference("morphe_keyboard_shortcut_refresh"),
                    SwitchPreference("morphe_keyboard_shortcuts_show_list"),
                    SwitchPreference("morphe_keyboard_shortcuts_hide_controls"),
                )
            )
        )

        // Every key the window receives passes through here on its way to whatever holds the
        // focus, so a shortcut is answered before the app has a chance to answer it differently.
        // The activity is handed over as well, because whether the focus is a text field is the
        // difference between a shortcut and someone typing.
        MainActivityDispatchKeyEventFingerprint.method.addInstructionsWithLabels(
            0,
            """
                invoke-static { p0, p1 }, $EXTENSION_CLASS->handleKeyEvent(Landroid/app/Activity;Landroid/view/KeyEvent;)Z
                move-result t0
                if-eqz t0, :not_a_shortcut
                return t0
                :not_a_shortcut
                nop
            """
        )
    }
}
