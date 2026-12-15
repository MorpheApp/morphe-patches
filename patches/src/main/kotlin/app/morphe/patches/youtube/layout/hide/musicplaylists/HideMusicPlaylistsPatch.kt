/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6056
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.hide.musicplaylists

import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patches.all.misc.resources.addResourcesPatch
import app.morphe.patches.shared.misc.litho.filter.addLithoFilter
import app.morphe.patches.shared.misc.settings.preference.InputType
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.TextPreference
import app.morphe.patches.youtube.interaction.playlistsearch.ActionBarCreateMenuFingerprint
import app.morphe.patches.youtube.misc.litho.filter.lithoFilterPatch
import app.morphe.patches.youtube.misc.navigation.addBrowseIdHook
import app.morphe.patches.youtube.misc.navigation.addSearchResultsHook
import app.morphe.patches.youtube.misc.navigation.browseIdHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/HideMusicPlaylistsPatch;"
private const val EXTENSION_FILTER_CLASS = "Lapp/morphe/extension/youtube/patches/components/MusicPlaylistsFilter;"

@Suppress("unused")
val hideMusicPlaylistsPatch = patch(
    name = "Hide music playlists",
    description = "Adds an option to hide music playlists from the Save to playlist menu. " +
            "Music playlists are selected in the settings or marked with the menu of a playlist page, " +
            "or have one of a list of words in their name.",
) {
    compatibleWith(COMPATIBILITY_YOUTUBE)

    dependsOn(
        addResourcesPatch,
        settingsPatch,
        lithoFilterPatch,
        browseIdHookPatch,
    )

    execute {
        PreferenceScreen.GENERAL.addPreferences(
            SwitchPreference("morphe_hide_music_playlists", summary = true),
            TextPreference("morphe_music_playlist_words", inputType = InputType.TEXT_MULTI_LINE),
            NonInteractivePreference(
                "morphe_music_playlists_select",
                tag = "app.morphe.extension.youtube.settings.preference.MusicPlaylistsPreference",
                selectable = true,
                dependency = "morphe_hide_music_playlists"
            )
        )

        addLithoFilter(EXTENSION_FILTER_CLASS)

        // The menu of a playlist page marks the playlist, by the playlist id of the page.
        addBrowseIdHook("$EXTENSION_CLASS->setBrowseId(Ljava/lang/String;)V")

        // Leaving a playlist for the search feed shows no browse page, so nothing would
        // otherwise replace the browse id of the playlist.
        addSearchResultsHook("$EXTENSION_CLASS->clearBrowseId()V")

        // A playlist page shows its menu in an action bar of its own, not in the toolbar of the app.
        ActionBarCreateMenuFingerprint.let {
            // Playlist search also changes this method.
            it.clearMatch()
            it.method.addInstructionsAtControlFlowLabel(
                it.instructionMatches.last().index,
                "invoke-static { p0 }, $EXTENSION_CLASS->addMenuItem(Landroid/view/Menu;)V"
            )
        }
    }
}
