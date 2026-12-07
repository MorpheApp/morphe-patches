/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6059
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.interaction.playlistcleanup

import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patches.all.misc.resources.addResourcesPatch
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.interaction.playlistsearch.ActionBarCreateMenuFingerprint
import app.morphe.patches.youtube.layout.flyout.flyoutPatch
import app.morphe.patches.youtube.misc.auth.authHookPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.navigation.addBrowseIdHook
import app.morphe.patches.youtube.misc.navigation.addSearchResultsHook
import app.morphe.patches.youtube.misc.navigation.browseIdHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.ResourceGroup
import app.morphe.util.copyResources
import app.morphe.util.setExtensionIsPatchIncluded

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/PlaylistCleanupPatch;"

@Suppress("unused")
val playlistCleanupPatch = patch(
    name = "Playlist cleanup",
    description = "Adds an item to the menus of playlists and to the settings that removes many videos " +
        "of a playlist at once.",
) {
    compatibleWith(COMPATIBILITY_YOUTUBE)

    dependsOn(
        addResourcesPatch,
        settingsPatch,
        sharedExtensionPatch,
        // Requests are sent with the account that is signed in.
        authHookPatch,
        flyoutPatch,
        browseIdHookPatch,
    )

    execute {
        PreferenceScreen.GENERAL.addPreferences(
            SwitchPreference("morphe_playlist_cleanup", summary = true),
            NonInteractivePreference(
                key = "morphe_playlist_cleanup_open",
                tag = "app.morphe.extension.youtube.settings.preference.PlaylistCleanupPreference",
                selectable = true,
                dependency = "morphe_playlist_cleanup"
            )
        )

        copyResources(
            "playlistcleanup",
            ResourceGroup("drawable", "morphe_playlist_cleanup_flyout.xml")
        )

        // A playlist page browses by the playlist id, which is the playlist that is cleaned up.
        addBrowseIdHook("$EXTENSION_CLASS->setBrowseId(Ljava/lang/String;)V")

        // Leaving a playlist for the search feed shows no browse page, so nothing would
        // otherwise replace the browse id of the playlist.
        addSearchResultsHook("$EXTENSION_CLASS->clearBrowseId()V")

        // The overflow menu of a playlist page belongs to an action bar of its own.
        // Playlist search hooks the same return, so the match is redone after its instructions.
        ActionBarCreateMenuFingerprint.clearMatch()
        ActionBarCreateMenuFingerprint.let {
            it.method.addInstructionsAtControlFlowLabel(
                it.instructionMatches.last().index,
                "invoke-static { p0 }, $EXTENSION_CLASS->addMenuItem(Landroid/view/Menu;)V"
            )
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
