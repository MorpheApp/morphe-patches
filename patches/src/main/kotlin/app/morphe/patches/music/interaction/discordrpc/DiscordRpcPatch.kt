/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.discordrpc

import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.music.video.information.musicVideoInformationPatch
import app.morphe.patches.shared.interaction.discordrpc.discordRpcPatch
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference

@Suppress("unused")
val discordRpcPatch = discordRpcPatch(
    extensionClass = "Lapp/morphe/extension/music/patches/discordrpc/DiscordRpcPatch;",
    preferenceScreen = PreferenceScreen.DISCORD_RPC,
    redirectPath = "/callback",
    extraDisplayPreferences = setOf(
        SwitchPreference("morphe_discord_rpc_show_album", summary = true),
        SwitchPreference("morphe_music_discord_rpc_metadata_cleanup", summary = true)
    ),
    block = {
        dependsOn(
            sharedExtensionPatch,
            settingsPatch,
            musicVideoInformationPatch
        )

        compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)
    }
)
