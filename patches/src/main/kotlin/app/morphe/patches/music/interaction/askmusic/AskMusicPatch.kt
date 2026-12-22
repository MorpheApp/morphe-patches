/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6285
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.askmusic

import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.misc.toolbar.addToolbarButton
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.TextPreference

private const val EXTENSION_CLASS = "Lapp/morphe/extension/music/patches/askmusic/AskMusicPatch;"

@Suppress("unused")
val askMusicPatch = patch(
    name = "Ask Music",
    description = "Adds a button to the toolbar that opens a chat with an AI of your choice, " +
            "which finds songs, makes playlists and explains lyrics."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        // Voice input in the chat needs package visibility of the speech recognition service.
        // Root installations keep the original manifest, and open the speech recognizer instead.
        patch {
            execute {
                resourceXml("AndroidManifest.xml").use { manifest ->
                    val queries = manifest.elements("queries").firstOrNull() ?: manifest.root.appendChild("queries")
                    queries.appendChild("intent") {
                        appendChild("action") {
                            setAttribute("android:name", "android.speech.RecognitionService")
                        }
                    }
                }
            }
        },
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.GENERAL.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_music_ask_music_screen",
                sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference("morphe_music_ask_music_enabled", summary = true),
                    NonInteractivePreference(
                        key = "morphe_music_ask_music_open_studio",
                        tag = "app.morphe.extension.music.settings.preference.AskMusicStudioPreference",
                        selectable = true
                    ),
                    NonInteractivePreference(
                        key = "morphe_music_ask_music_ai_endpoint",
                        tag = "app.morphe.extension.music.settings.preference.AskMusicAiPreference",
                        selectable = true
                    ),
                    NonInteractivePreference(
                        key = "morphe_music_ask_music_track_count",
                        tag = "app.morphe.extension.shared.settings.preference.SeekBarPreference"
                    ),
                    TextPreference("morphe_music_ask_music_youtube_token"),
                    ListPreference("morphe_music_ask_music_youtube_privacy")
                )
            )
        )

        addToolbarButton(
            "morphe_ask_music_menu_item",
            "morphe_music_ask_music_screen_title",
            "$EXTENSION_CLASS->showToolbarButton(Landroid/view/Menu;)V"
        )
    }
}
