/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6073
 * https://github.com/MorpheApp/morphe-patches/pull/6093
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.dailylimit

import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.settings.preference.InputType
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.TextPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.navigation.EXTENSION_BROWSE_PAGE_INTERFACE
import app.morphe.patches.youtube.misc.navigation.addBrowsePageHook
import app.morphe.patches.youtube.misc.navigation.addBrowseViewHook
import app.morphe.patches.youtube.misc.navigation.browseIdHookPatch
import app.morphe.patches.youtube.misc.playertype.playerTypeHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.video.information.videoInformationPatch
import app.morphe.patches.youtube.video.videoid.hookBackgroundPlayVideoId
import app.morphe.patches.youtube.video.videoid.hookVideoId
import app.morphe.patches.youtube.video.videoid.videoIdPatch

private const val EXTENSION_MANAGER_CLASS =
    "Lapp/morphe/extension/youtube/patches/DailyLimitManager;"

private const val EXTENSION_FEED_BLOCKER_CLASS =
    "Lapp/morphe/extension/youtube/patches/DailyLimitFeedBlocker;"

@Suppress("unused")
val dailyVideoLimitPatch = patch(
    name = "Daily video limit",
    description = "Adds an option to hide the Home and Subscriptions feeds " +
            "once a number of videos is watched in a day."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        browseIdHookPatch,
        playerTypeHookPatch,
        videoIdPatch,
        videoInformationPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.FEED.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_daily_video_limit_screen",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference("morphe_daily_video_limit_enabled", summary = true),
                    TextPreference("morphe_daily_video_limit_max", inputType = InputType.NUMBER)
                )
            )
        )

        hookVideoId("$EXTENSION_MANAGER_CLASS->setVideoId(Ljava/lang/String;)V")
        hookBackgroundPlayVideoId("$EXTENSION_MANAGER_CLASS->setVideoId(Ljava/lang/String;)V")

        addBrowseViewHook(
            "$EXTENSION_FEED_BLOCKER_CLASS->onBrowseViewCreated(${EXTENSION_BROWSE_PAGE_INTERFACE}Landroid/view/View;)V"
        )
        addBrowsePageHook(
            "$EXTENSION_FEED_BLOCKER_CLASS->setBrowsePage(${EXTENSION_BROWSE_PAGE_INTERFACE}Ljava/lang/String;)V"
        )
    }
}
