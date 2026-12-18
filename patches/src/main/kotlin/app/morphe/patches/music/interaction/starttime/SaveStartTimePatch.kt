/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6642
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.starttime

import app.morphe.patcher.patch.patch
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.playermenu.addPlayerMenuItem
import app.morphe.patches.music.misc.playermenu.playerMenuItemPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.music.video.information.musicVideoIdHook
import app.morphe.patches.music.video.information.musicVideoInformationPatch
import app.morphe.patches.music.video.information.musicVideoTimeHook
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/SaveStartTimePatch;"

@Suppress("unused")
val saveStartTimePatch = patch(
    name = "Save start time",
    description = "Adds an option to set a custom start time for each song, " +
            "which is used whenever the song plays again."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        playerMenuItemPatch,
        musicVideoInformationPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.PLAYER.addPreferences(
            SwitchPreference("morphe_music_save_start_time", summary = true)
        )

        addPlayerMenuItem(EXTENSION_CLASS, "StartTime")
        musicVideoIdHook("$EXTENSION_CLASS->onVideoIdChanged(Ljava/lang/String;)V")
        musicVideoTimeHook(EXTENSION_CLASS, "onVideoTimeChanged")
    }
}
