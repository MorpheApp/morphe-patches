/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/1274
 * https://github.com/MorpheApp/morphe-patches/pull/4016
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.interaction.savetowatchlater

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.noTitleUnsortedPreferenceCategory
import app.morphe.patches.youtube.layout.buttons.overlay.addPlayerOverlayPreferences
import app.morphe.patches.youtube.layout.buttons.overlay.playerOverlayButtonsSettingsPatch
import app.morphe.patches.youtube.layout.flyout.flyoutPatch
import app.morphe.patches.youtube.layout.hide.player.flyoutmenu.addPlayerFlyoutMenuPreferences
import app.morphe.patches.youtube.layout.hide.player.flyoutmenu.playerFlyoutPreferences
import app.morphe.patches.youtube.layout.player.icons.copyPlayerIconStyles
import app.morphe.patches.youtube.misc.auth.authHookPatch
import app.morphe.patches.youtube.misc.commandrouter.commandRouterHookPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.loadvideo.loadVideoHookPatch
import app.morphe.patches.youtube.misc.playercontrols.addPlayerTopButton
import app.morphe.patches.youtube.misc.playercontrols.playerTopButtonsPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.video.information.videoInformationPatch
import app.morphe.util.setExtensionIsPatchIncluded

private const val EXTENSION_BUTTON =
    "Lapp/morphe/extension/youtube/videoplayer/SaveToWatchLaterButton;"
private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/SaveToWatchLaterPatch;"

val saveToWatchLaterButtonPatch = patch(
    name = "Save to Watch later",
    description = "Adds an option to display save to Watch later button in the video player, " +
        "and adds a setting to redirect Watch later saves to a playlist of your choice.",
) {
    dependsOn(
        settingsPatch,
        playerTopButtonsPatch,
        playerOverlayButtonsSettingsPatch,
        sharedExtensionPatch,
        videoInformationPatch,
        authHookPatch,
        commandRouterHookPatch,
        flyoutPatch,
        loadVideoHookPatch,
        playerFlyoutPreferences
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        // The thin and bold icons are in the app.
        copyPlayerIconStyles(
            "savetowatchlaterbutton",
            "morphe_save_to_watch_later_button",
            "morphe_add_to_queue_button"
        )

        addPlayerOverlayPreferences(
            noTitleUnsortedPreferenceCategory(
                SwitchPreference("morphe_save_to_watch_later_button", summary = true),
                SwitchPreference("morphe_swap_save_and_queue_actions", summary = true),
                SwitchPreference("morphe_queue_restore", summary = true)
            )
        )

        addPlayerFlyoutMenuPreferences(
            SwitchPreference("morphe_save_to_watch_later_flyout_button", summary = true)
        )

        PreferenceScreen.PLAYER.addPreferences(
            NonInteractivePreference(
                "morphe_save_to_watch_later_redirect_playlist_id",
                summaryKey = "morphe_watch_later",
                tag = "app.morphe.extension.youtube.settings.preference.WatchLaterPlaylistPreference",
                selectable = true
            )
        )

        addPlayerTopButton(EXTENSION_BUTTON)

        setExtensionIsPatchIncluded(EXTENSION_CLASS)

        EditPlaylistRequestBuildFingerprint.let {
            val playlistIdField = it.instructionMatches[0].fieldReference
            val actionsField = it.instructionMatches[1].fieldReference

            it.method.addInstructions(
                0,
                """
                    iget-object v0, p0, $playlistIdField
                    iget-object v1, p0, $actionsField
                    invoke-static { v0, v1 }, $EXTENSION_CLASS->getEditPlaylistId(Ljava/lang/String;Ljava/util/List;)Ljava/lang/String;
                    move-result-object v0
                    iput-object v0, p0, $playlistIdField
                """
            )
        }
    }
}
