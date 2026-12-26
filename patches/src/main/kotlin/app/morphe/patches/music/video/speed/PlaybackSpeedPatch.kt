/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3295
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.video.speed

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.playermenu.addMenuItemIconHook
import app.morphe.patches.music.misc.playermenu.addPlayerMenuItem
import app.morphe.patches.music.misc.playermenu.playerMenuItemPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.video.information.addExoPlayerHooks
import app.morphe.util.ResourceGroup
import app.morphe.util.copyResources
import app.morphe.util.setExtensionIsPatchIncluded

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/PlaybackSpeedPatch;"

private const val MENU_EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/PlaybackSpeedMenuPatch;"

val playbackSpeedPatch = patch(
    name = "Playback speed",
    description = "Adds options to change the playback speed and pitch of tracks.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        playerMenuItemPatch,
        // The app has no drawable for the speed icon of the menu item.
        patch {
            execute {
                copyResources("swipecontrols", ResourceGroup("drawable", "morphe_ic_sc_speed.xml"))
            }
        },
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.PLAYER.addPreferences(
            SwitchPreference("morphe_music_playback_speed_enabled", summary = true),
        )

        addExoPlayerHooks(EXTENSION_CLASS, overridePlaybackParameters = true)
        // The Sound Studio of Smart loudness control also changes the speed.
        setExtensionIsPatchIncluded(EXTENSION_CLASS)

        addPlayerMenuItem(MENU_EXTENSION_CLASS, "PlaybackSpeed")

        addMenuItemIconHook(MENU_EXTENSION_CLASS)

        // Show the playback speed sheet in place of the one of the app.
        PlaybackSpeedButtonClickFingerprint.method.addInstructions(
            0,
            """
                invoke-static {}, $MENU_EXTENSION_CLASS->showPlaybackSpeedSheet()Z
                move-result t0
                if-eqz t0, :show_app_sheet
                return-void
                :show_app_sheet
                nop
            """
        )
    }
}
