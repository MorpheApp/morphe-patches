/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3295
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.video.speed

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.music.layout.hide.flyoutmenu.MenuItemFingerprint
import app.morphe.patches.music.layout.hide.flyoutmenu.MenuItemIconFingerprint
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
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

        // Set the icon of the menu item.
        MenuItemSetIconFingerprint.let {
            // Another patch can have changed the method.
            it.clearMatch()
            val menuItemRendererField = MenuItemIconFingerprint.instructionMatches[1].fieldReference
            val setNoIcon = it.instructionMatches.last()
            val imageViewRegister = setNoIcon.instruction.registersUsed.first()

            // After both the icon and no icon branches.
            it.method.addInstructionsAtControlFlowLabel(
                setNoIcon.index + 1,
                """
                    move-object/from16 t0, p0
                    iget-object t0, t0, $menuItemRendererField
                    invoke-static { t0, v$imageViewRegister }, $MENU_EXTENSION_CLASS->setMenuItemIcon(Ljava/lang/Object;Landroid/widget/ImageView;)V
                """
            )

            // Before 9.44 this is the same method as the menu item, so its matches are outdated.
            it.clearMatch()
            MenuItemIconFingerprint.clearMatch()
            MenuItemFingerprint.clearMatch()
        }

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
