/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 * https://github.com/MorpheApp/morphe-patches/pull/6142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.shared.interaction.discordrpc

import app.morphe.patcher.patch.PatchDefinition
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patches.shared.misc.mediasession.addSetMetadataHook
import app.morphe.patches.shared.misc.mediasession.addSetPlaybackStateHook
import app.morphe.patches.shared.misc.mediasession.mediaSessionHookPatch
import app.morphe.patches.shared.misc.settings.preference.BasePreference
import app.morphe.patches.shared.misc.settings.preference.BasePreferenceScreen
import app.morphe.patches.shared.misc.settings.preference.InputType
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.TextPreference
import app.morphe.patches.shared.misc.settings.preference.screenInfoPreferenceCategory

private const val EXTENSION_CLASS = "Lapp/morphe/extension/shared/discordrpc/DiscordRpcPatch;"
private const val LOGIN_ACTIVITY_CLASS_NAME =
    "app.morphe.extension.shared.discordrpc.DiscordLoginActivity"
private const val LOGIN_REDIRECT_ACTIVITY_CLASS_NAME =
    "app.morphe.extension.shared.discordrpc.DiscordLoginRedirectActivity"

/**
 * @param extensionClass App specific extension class, with an `onSetMetadata(MediaMetadata)`
 *                       method that passes the playing track to the shared extension class.
 * @param preferenceScreen Screen of the Discord Rich Presence settings.
 * @param redirectPath Path of the login redirect URI of this app. Must match `DiscordAuth.REDIRECT_URI`.
 * @param extraDisplayPreferences App specific preferences shown after the other display preferences.
 */
internal fun discordRpcPatch(
    extensionClass: String,
    preferenceScreen: BasePreferenceScreen.Screen,
    redirectPath: String,
    extraDisplayPreferences: Set<BasePreference> = emptySet(),
    block: PatchDefinition.() -> Unit,
) = patch(
    name = "Discord Rich Presence",
    description = "Adds an option to show the playing song or video on your Discord profile."
) {
    block()

    dependsOn(mediaSessionHookPatch)

    execute {
        preferenceScreen.addPreferences(
            SwitchPreference("morphe_discord_rpc_enabled"),
            NonInteractivePreference(
                key = "morphe_discord_rpc_account",
                summaryKey = null,
                tag = "app.morphe.extension.shared.settings.preference.DiscordAccountPreference",
                selectable = true
            ),
            PreferenceCategory(
                key = "morphe_discord_rpc_display_category",
                preferences = setOf(
                    SwitchPreference("morphe_discord_rpc_show_timestamps", summary = true),
                    SwitchPreference("morphe_discord_rpc_show_buttons", summary = true),
                    SwitchPreference("morphe_discord_rpc_link_title", summary = true),
                    SwitchPreference("morphe_discord_rpc_link_author", summary = true),
                    SwitchPreference("morphe_discord_rpc_hide_when_paused", summary = true),
                    SwitchPreference("morphe_discord_rpc_timestamps_when_paused", summary = true),
                    TextPreference(
                        "morphe_discord_rpc_excluded_authors",
                        inputType = InputType.TEXT_MULTI_LINE
                    ),
                    SwitchPreference("morphe_discord_rpc_animated_artwork", summary = true),
                ) + extraDisplayPreferences,
                sorting = Sorting.UNSORTED
            ),
            PreferenceCategory(
                key = "morphe_discord_rpc_templates_category",
                preferences = setOf(
                    ListPreference("morphe_discord_rpc_activity_name"),
                    TextPreference(
                        "morphe_discord_rpc_custom_activity_name",
                        summaryKey = "morphe_discord_rpc_placeholders_summary"
                    ),
                    TextPreference(
                        "morphe_discord_rpc_details_template",
                        summaryKey = "morphe_discord_rpc_placeholders_summary"
                    ),
                    TextPreference(
                        "morphe_discord_rpc_state_template",
                        summaryKey = "morphe_discord_rpc_placeholders_summary"
                    ),
                    ListPreference("morphe_discord_rpc_status_text"),
                    TextPreference("morphe_discord_rpc_button_label")
                ),
                sorting = Sorting.UNSORTED
            ),
            screenInfoPreferenceCategory(
                key = "morphe_discord_rpc_about_category",
                preferences = setOf(
                    NonInteractivePreference(
                        key = "morphe_discord_rpc_about",
                        titleKey = null,
                    )
                )
            )
        )

        addSetPlaybackStateHook("$EXTENSION_CLASS->onSetPlaybackState(Landroid/media/session/PlaybackState;)V")
        addSetMetadataHook("$extensionClass->onSetMetadata(Landroid/media/MediaMetadata;)V")

        resourceXml("AndroidManifest.xml").use { manifest ->
            // Since Android 11, the Discord app and its RPC service are only visible if declared.
            val queries = manifest.elements("queries").firstOrNull() ?: manifest.root.appendChild("queries")
            queries.appendChild("package") {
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
                    appendChild("data") {
                        setAttribute("android:scheme", "morphediscord")
                        setAttribute("android:host", "oauth2")
                        setAttribute("android:path", redirectPath)
                    }
                }
            }
        }
    }
}
