/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.discordrpc

import app.morphe.patcher.patch.patch
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.mediasession.addSetMetadataHook
import app.morphe.patches.music.misc.mediasession.addSetPlaybackStateHook
import app.morphe.patches.music.misc.mediasession.mediaSessionHookPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.music.video.information.musicVideoInformationPatch
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.TextPreference
import app.morphe.patches.shared.misc.settings.preference.screenInfoPreferenceCategory

private const val EXTENSION_CLASS = "Lapp/morphe/extension/music/patches/discordrpc/DiscordRpcPatch;"

@Suppress("unused")
val discordRpcPatch = patch(
    name = "Discord Rich Presence",
    description = "Adds Discord Rich Presence support to display currently playing tracks on Discord."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        mediaSessionHookPatch,
        musicVideoInformationPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.MISC.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_music_discord_rpc_screen",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference("morphe_music_discord_rpc_enabled"),
                    NonInteractivePreference(
                        key = "morphe_music_discord_rpc_token",
                        titleKey = "morphe_music_discord_rpc_token_title",
                        summaryKey = null,
                        tag = "app.morphe.extension.music.settings.preference.DiscordTokenPreference",
                        selectable = true
                    ),
                    PreferenceCategory(
                        key = "morphe_music_discord_rpc_display_category",
                        preferences = setOf(
                            SwitchPreference("morphe_music_discord_rpc_show_timestamps", summary = true),
                            SwitchPreference("morphe_music_discord_rpc_show_album", summary = true),
                            SwitchPreference("morphe_music_discord_rpc_show_buttons", summary = true),
                            SwitchPreference("morphe_music_discord_rpc_hide_when_paused", summary = true),
                            SwitchPreference("morphe_music_discord_rpc_metadata_cleanup", summary = true)
                        ),
                        sorting = Sorting.UNSORTED
                    ),
                    PreferenceCategory(
                        key = "morphe_music_discord_rpc_templates_category",
                        preferences = setOf(
                            TextPreference("morphe_music_discord_rpc_details_template"),
                            TextPreference("morphe_music_discord_rpc_state_template"),
                            TextPreference("morphe_music_discord_rpc_button_label")
                        ),
                        sorting = Sorting.UNSORTED
                    ),
                    screenInfoPreferenceCategory(
                        key = "morphe_music_discord_rpc_about_category",
                        preferences = setOf(
                            NonInteractivePreference(
                                key = "morphe_music_discord_rpc_about",
                                titleKey = null,
                                summaryKey = "morphe_music_discord_rpc_about_summary"
                            )
                        )
                    )
                )
            )
        )

        addSetPlaybackStateHook("$EXTENSION_CLASS->onSetPlaybackState(Landroid/media/session/PlaybackState;)V")
        addSetMetadataHook("$EXTENSION_CLASS->onSetMetadata(Landroid/media/MediaMetadata;)V")
    }
}
