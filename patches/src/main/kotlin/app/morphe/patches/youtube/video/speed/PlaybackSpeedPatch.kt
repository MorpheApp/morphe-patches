/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.video.speed

import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.settings.preference.BasePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import app.morphe.patches.shared.misc.settings.preference.noTitleUnsortedPreferenceCategory
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.video.information.EXTENSION_CLASS
import app.morphe.patches.youtube.video.speed.button.playbackSpeedButtonPatch
import app.morphe.patches.youtube.video.speed.custom.customPlaybackSpeedPatch
import app.morphe.patches.youtube.video.speed.remainingtime.remainingTimePatch
import app.morphe.patches.youtube.video.speed.remember.rememberPlaybackSpeedPatch
import app.morphe.patches.youtube.video.speed.shorts.shortsPlaybackSpeedFlyoutPatch
import app.morphe.patches.youtube.video.speed.shorts.shortsSpeedLockPatch
import app.morphe.util.setExtensionIsPatchIncluded

/**
 * Speed menu settings. Used to organize all speed related settings together.
 */
internal val settingsMenuVideoSpeedGroup = mutableSetOf<BasePreference>()

/**
 * Shorts speed settings. Used to keep the Shorts speed settings together in the Shorts settings.
 */
internal val settingsMenuShortsSpeedGroup = mutableSetOf<BasePreference>()

val playbackSpeedPatch = patch(
    name = "Playback speed",
    description = "Adds options to customize available playback speeds, set a default playback speed, " +
        "show a speed dialog button in the video player, " +
        "and show the remaining time at the current playback speed.",
) {
    dependsOn(
        customPlaybackSpeedPatch,
        rememberPlaybackSpeedPatch,
        remainingTimePatch,
        playbackSpeedButtonPatch,
        shortsPlaybackSpeedFlyoutPatch,
        shortsSpeedLockPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        setExtensionIsPatchIncluded(EXTENSION_CLASS)

        PreferenceScreen.VIDEO_SPEED.addPreferences(
            PreferenceCategory(
                titleKey = null,
                sorting = Sorting.UNSORTED,
                tag = "app.morphe.extension.shared.settings.preference.NoTitlePreferenceCategory",
                preferences = settingsMenuVideoSpeedGroup
            )
        )

        PreferenceScreen.SHORTS.addPreferences(
            noTitleUnsortedPreferenceCategory(settingsMenuShortsSpeedGroup)
        )
    }
}
