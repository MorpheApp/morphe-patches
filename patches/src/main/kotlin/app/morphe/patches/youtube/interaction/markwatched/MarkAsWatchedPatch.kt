/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/issues/2002
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.interaction.markwatched

import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.layout.flyout.flyoutPatch
import app.morphe.patches.youtube.misc.auth.authHookPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.ResourceGroup
import app.morphe.util.copyResources
import app.morphe.util.setExtensionIsPatchIncluded

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/MarkAsWatchedPatch;"

private val markAsWatchedResourcePatch = patch {
    execute {
        copyResources(
            "markaswatched",
            ResourceGroup("drawable", "morphe_mark_as_watched_flyout.xml")
        )
    }
}

@Suppress("unused")
val markAsWatchedPatch = patch(
    name = "Mark as watched",
    description = "Adds an item to the menus of videos in the feeds that adds the video to your watch history " +
        "without playing it.",
) {
    dependsOn(
        markAsWatchedResourcePatch,
        settingsPatch,
        sharedExtensionPatch,
        // Requests are sent with the account that is signed in.
        authHookPatch,
        flyoutPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.FEED.addPreferences(
            SwitchPreference("morphe_mark_as_watched_flyout_button", summary = true)
        )

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
