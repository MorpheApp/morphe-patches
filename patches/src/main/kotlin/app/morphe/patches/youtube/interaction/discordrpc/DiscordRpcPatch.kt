/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.interaction.discordrpc

import app.morphe.patches.shared.interaction.discordrpc.discordRpcPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.video.information.videoInformationPatch

@Suppress("unused")
val discordRpcPatch = discordRpcPatch(
    extensionClass = "Lapp/morphe/extension/youtube/patches/DiscordRpcPatch;",
    preferenceScreen = PreferenceScreen.DISCORD_RPC,
    redirectPath = "/youtube",
    block = {
        dependsOn(
            sharedExtensionPatch,
            settingsPatch,
            videoInformationPatch
        )

        compatibleWith(COMPATIBILITY_YOUTUBE)
    }
)
