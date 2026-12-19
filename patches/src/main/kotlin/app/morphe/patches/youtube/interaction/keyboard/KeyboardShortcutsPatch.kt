/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5993
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.interaction.keyboard

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.shared.misc.mediasession.addSetMetadataWithSessionHook
import app.morphe.patches.shared.misc.mediasession.mediaSessionHookPatch
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.layout.player.fullscreen.openVideosFullscreenHookPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playertype.playerTypeHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.video.information.videoInformationPatch

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/keyboard/KeyboardShortcutsPatch;"

private const val EXTENSION_CONTROLS_HIDER_CLASS =
    "Lapp/morphe/extension/youtube/patches/keyboard/PlayerControlsHider;"

private const val EXTENSION_PLAYER_CONTROLS_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/keyboard/PlayerControlsHider$PlayerControls;"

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
        mediaSessionHookPatch,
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
                    SwitchPreference("morphe_keyboard_shortcuts", summary = true),
                    SwitchPreference("morphe_keyboard_shortcut_play_pause"),
                    SwitchPreference("morphe_keyboard_shortcut_hold_speed", summary = true),
                    SwitchPreference("morphe_keyboard_shortcut_seek"),
                    ListPreference("morphe_keyboard_shortcut_seek_length"),
                    SwitchPreference("morphe_keyboard_shortcut_speed", summary = true),
                    SwitchPreference("morphe_keyboard_shortcut_step", summary = true),
                    SwitchPreference("morphe_keyboard_shortcut_start_end"),
                    SwitchPreference("morphe_keyboard_shortcut_percentage", summary = true),
                    SwitchPreference("morphe_keyboard_shortcut_volume", summary = true),
                    SwitchPreference("morphe_keyboard_shortcut_mute", summary = true),
                    SwitchPreference("morphe_keyboard_shortcut_fullscreen"),
                    SwitchPreference("morphe_keyboard_shortcut_miniplayer", summary = true),
                    SwitchPreference("morphe_keyboard_shortcut_next_previous", summary = true),
                    SwitchPreference("morphe_keyboard_shortcut_search"),
                    SwitchPreference("morphe_keyboard_shortcut_refresh", summary = true),
                    SwitchPreference("morphe_keyboard_shortcuts_show_list", summary = true),
                    SwitchPreference("morphe_keyboard_shortcuts_hide_controls", summary = true),
                )
            )
        )

        MainActivityDispatchKeyEventFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p0, p1 }, $EXTENSION_CLASS->handleKeyEvent(Landroid/app/Activity;Landroid/view/KeyEvent;)Z
                move-result t0
                if-eqz t0, :not_used
                return t0
                :not_used
                nop
            """
        )

        // Play and pause use the media session.
        addSetMetadataWithSessionHook(
            "$EXTENSION_CLASS->onSetMetadata(Landroid/media/session/MediaSession;Landroid/media/MediaMetadata;)V"
        )

        PlayerControlsShowFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p0 }, $EXTENSION_CONTROLS_HIDER_CLASS->preventShowingControls($EXTENSION_PLAYER_CONTROLS_INTERFACE)Z
                move-result t0
                if-eqz t0, :show
                return-void
                :show
                nop
            """
        )

        PlayerControlsHideFingerprint.classDef.addPatchInterface(
            EXTENSION_PLAYER_CONTROLS_INTERFACE,
            "patch_hideControls",
            PlayerControlsHideFingerprint.method
        )
    }
}
