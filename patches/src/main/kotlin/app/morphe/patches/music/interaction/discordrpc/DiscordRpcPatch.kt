/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.discordrpc

import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.mediasession.addSetMetadataHook
import app.morphe.patches.music.misc.mediasession.addSetPlaybackStateHook
import app.morphe.patches.music.misc.mediasession.mediaSessionHookPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.music.video.information.musicVideoInformationPatch
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.TextPreference
import app.morphe.patches.shared.misc.settings.preference.screenInfoPreferenceCategory

private const val EXTENSION_CLASS = "Lapp/morphe/extension/music/patches/discordrpc/DiscordRpcPatch;"
private const val LOGIN_ACTIVITY_CLASS_NAME =
    "app.morphe.extension.music.patches.discordrpc.DiscordLoginActivity"
private const val LOGIN_REDIRECT_ACTIVITY_CLASS_NAME =
    "app.morphe.extension.music.patches.discordrpc.DiscordLoginRedirectActivity"

@Suppress("unused")
val discordRpcPatch = patch(
    name = "Discord Rich Presence",
    description = "Adds an option to show the playing track on your Discord profile."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        mediaSessionHookPatch,
        musicVideoInformationPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.GENERAL.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_music_discord_rpc_screen",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference("morphe_music_discord_rpc_enabled"),
                    NonInteractivePreference(
                        key = "morphe_music_discord_rpc_account",
                        titleKey = "morphe_music_discord_rpc_account_title",
                        summaryKey = null,
                        tag = "app.morphe.extension.music.settings.preference.DiscordAccountPreference",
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
                            ListPreference("morphe_music_discord_rpc_activity_name"),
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

        resourceXml("AndroidManifest.xml").use { manifest ->
            // Since Android 11, the Discord app and its RPC service are only visible if declared.
            manifest.elements("queries").first().appendChild("package") {
                setAttribute("android:name", "com.discord")
            }

            val application = manifest.elements("application").first()
            // Opens the Discord login page in the browser, and stays below it.
            application.appendChild("activity") {
                setAttribute("android:name", LOGIN_ACTIVITY_CLASS_NAME)
                setAttribute("android:exported", "false")
                setAttribute("android:excludeFromRecents", "true")
                setAttribute("android:theme", "@android:style/Theme.Translucent.NoTitleBar")
            }
            // Receives the redirect of the Discord login page.
            application.appendChild("activity") {
                setAttribute("android:name", LOGIN_REDIRECT_ACTIVITY_CLASS_NAME)
                setAttribute("android:exported", "true")
                setAttribute("android:excludeFromRecents", "true")
                setAttribute("android:noHistory", "true")
                // The activity finishes before it is shown.
                setAttribute("android:theme", "@android:style/Theme.NoDisplay")
                appendChild("intent-filter") {
                    appendChild("action") {
                        setAttribute("android:name", "android.intent.action.VIEW")
                    }
                    appendChild("category") {
                        setAttribute("android:name", "android.intent.category.DEFAULT")
                    }
                    appendChild("category") {
                        setAttribute("android:name", "android.intent.category.BROWSABLE")
                    }
                    // Must match the redirect URI of DiscordAuth.
                    appendChild("data") {
                        setAttribute("android:scheme", "morphediscord")
                        setAttribute("android:host", "oauth2")
                        setAttribute("android:path", "/callback")
                    }
                }
            }
        }
    }
}
