/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6213
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.interaction.seekbar

import app.morphe.patcher.patch.patch
import app.morphe.patches.all.misc.resources.addResourcesPatch
import app.morphe.patches.shared.misc.settings.preference.EXPLAINED_LIST_PREFERENCE
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.youtube.interaction.feedactions.feedVideoActionsHookPatch
import app.morphe.patches.youtube.misc.auth.authHookPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.loadvideo.loadVideoHookPatch
import app.morphe.patches.youtube.misc.playertype.playerTypeHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.video.information.videoInformationPatch
import app.morphe.util.setExtensionIsPatchIncluded

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/FeedThumbnailScrubPatch;"

/**
 * Has no hooks of its own. The touches of feed cards are given to the extension
 * by the touch hook of [feedVideoActionsHookPatch], which starts the scrub.
 */
internal val feedThumbnailScrubPatch = patch(
    description = "Adds an option to scrub through the storyboard of feed video thumbnails " +
            "and open the video at the selected time.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        addResourcesPatch,
        // Keep the storyboard cache off disk while browsing incognito.
        authHookPatch,
        // Gives the touches of the feed cards to the extension.
        feedVideoActionsHookPatch,
        // Opens the video at the selected time.
        loadVideoHookPatch,
        // Finds the video playing inline in the feed, and seeks it if it is already open.
        playerTypeHookPatch,
        videoInformationPatch,
    )

    execute {
        PreferenceScreen.FEED_THUMBNAILS.addPreferences(
            ListPreference(
                key = "morphe_feed_thumbnail_scrub_mode",
                titleKey = "morphe_feed_thumbnail_scrub_title",
                tag = EXPLAINED_LIST_PREFERENCE
            )
        )

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
