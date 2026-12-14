/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6402
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.layout.viewcount

import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.playservice.is_9_39_or_greater
import app.morphe.patches.music.misc.playservice.versionCheckPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.music.video.information.musicVideoIdHook
import app.morphe.patches.music.video.information.musicVideoInformationPatch
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/PlayerViewCountPatch;"

private const val VIEW_COUNT_VIEW_TAG =
    "app.morphe.extension.music.patches.PlayerViewCountView"

private val playerViewCountResourcePatch = patch(
    description = "Adds the view that shows the view count beside the action bar of the player."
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
                val actionBar = layout.elementByAttribute("android:id", "@id/video_action_bar")
                actionBar.parent!!.insertChild(actionBar.index + 1, VIEW_COUNT_VIEW_TAG) {
                    setAttribute("android:layout_width", "0dp")
                    setAttribute("android:layout_height", "0dp")
                    setAttribute("android:visibility", "gone")
                }
            }
        }
    }
}

@Suppress("unused")
val playerViewCountPatch = patch(
    name = "Player view count",
    description = "Adds an option to show the view count of the song or video before the like button of the player.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        musicVideoInformationPatch,
        playerViewCountResourcePatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.PLAYER.addPreferences(
            SwitchPreference("morphe_music_player_view_count", summary = true),
        )

        musicVideoIdHook("$EXTENSION_CLASS->newVideoLoaded(Ljava/lang/String;)V")
    }
}
