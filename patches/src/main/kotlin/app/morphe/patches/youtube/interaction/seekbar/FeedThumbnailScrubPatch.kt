/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6213
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.interaction.seekbar

import app.morphe.patcher.patch.patch
import app.morphe.patches.all.misc.resources.addResourcesPatch
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.interaction.feedactions.feedVideoActionsHookPatch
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
            PreferenceScreenPreference(
                key = "morphe_feed_thumbnail_scrub_screen",
                titleKey = "morphe_feed_thumbnail_scrub_title",
                summaryKey = "morphe_feed_thumbnail_scrub_summary",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference("morphe_feed_thumbnail_scrub", summary = true),
                    SwitchPreference("morphe_feed_thumbnail_scrub_open_on_release", summary = true),
                ),
            ),
        )

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
