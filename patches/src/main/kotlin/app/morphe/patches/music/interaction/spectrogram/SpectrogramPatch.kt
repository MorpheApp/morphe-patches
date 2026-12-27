/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7062
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.spectrogram

import app.morphe.patcher.patch.patch
import app.morphe.patches.music.interaction.casting.audioSinkWriteHookPatch
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.playermenu.addMenuItemIconHook
import app.morphe.patches.music.misc.playermenu.addPlayerMenuItem
import app.morphe.patches.music.misc.playermenu.playerMenuItemPatch
import app.morphe.patches.music.misc.playertopbar.addPlayerTopBarButton
import app.morphe.patches.music.misc.playservice.versionCheckPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.shared.misc.mediasession.addSetMetadataWithSessionHook
import app.morphe.patches.shared.misc.mediasession.mediaSessionHookPatch
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/SpectrogramPatch;"

private const val MENU_EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/SpectrogramMenuPatch;"

private const val BUTTON_VIEW_TAG =
    "app.morphe.extension.music.patches.SpectrogramPlayerButton"

private val spectrogramButtonResourcePatch = patch(
    description = "Adds the Spectrogram button to the top bar of the player."
) {
    dependsOn(versionCheckPatch)

    execute {
        addPlayerTopBarButton(BUTTON_VIEW_TAG, "morphe_spectrogram_player_button")
    }
}

@Suppress("unused")
val spectrogramPatch = patch(
    name = "Spectrogram",
    description = "Adds an option to show a live spectrogram of the song from the player menu or a button in the player.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        audioSinkWriteHookPatch,
        mediaSessionHookPatch,
        spectrogramButtonResourcePatch,
        playerMenuItemPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.PLAYER.addPreferences(
            SwitchPreference("morphe_music_spectrogram", summary = true),
            SwitchPreference("morphe_music_spectrogram_top_bar_button", summary = true)
        )

        addPlayerMenuItem(MENU_EXTENSION_CLASS, "Spectrogram")
        addMenuItemIconHook(MENU_EXTENSION_CLASS)

        // The playback buttons of the page control the media session of the app.
        addSetMetadataWithSessionHook(
            "$EXTENSION_CLASS->onSetMetadata(Landroid/media/session/MediaSession;Landroid/media/MediaMetadata;)V"
        )
    }
}
