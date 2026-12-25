/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7062
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.spectrogram

import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patches.music.interaction.casting.audioSinkWriteHookPatch
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.playservice.is_9_39_or_greater
import app.morphe.patches.music.misc.playservice.versionCheckPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference

private const val BUTTON_VIEW_TAG =
    "app.morphe.extension.music.patches.SpectrogramPlayerButton"

private val spectrogramButtonResourcePatch = patch(
    description = "Adds the Spectrogram button to the top bar of the player."
) {
    dependsOn(versionCheckPatch)

    execute {
        val playerLayouts = mutableListOf("res/layout/watch_while_layout.xml")
        if (is_9_39_or_greater) {
            // Inflated instead of the layout above when a server flag defers the player.
            playerLayouts += "res/layout/watch_while_layout_player.xml"
        }

        playerLayouts.forEach { playerLayout ->
            resourceXml(playerLayout).use { layout ->
                val castButton = layout.elementByAttribute("android:id", "@id/cast_button_container")
                val topBar = castButton.parent!!

                topBar.insertChild(castButton.index, BUTTON_VIEW_TAG) {
                    setAttribute("android:id", "@+id/morphe_spectrogram_player_button")
                    setAttribute("android:layout_width", "@dimen/remix_generic_button_size")
                    setAttribute("android:layout_height", "@dimen/remix_generic_button_size")
                    setAttribute("android:scaleType", "center")
                    setAttribute("style", "@style/MusicPlayerButton")
                }
            }
        }
    }
}

@Suppress("unused")
val spectrogramPatch = patch(
    name = "Spectrogram",
    description = "Adds an option to show a live spectrogram of the song from a button in the player.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        audioSinkWriteHookPatch,
        spectrogramButtonResourcePatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.PLAYER.addPreferences(
            SwitchPreference("morphe_music_spectrogram", summary = true)
        )
    }
}
