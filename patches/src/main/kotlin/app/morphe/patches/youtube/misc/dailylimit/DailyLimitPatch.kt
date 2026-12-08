/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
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
import app.morphe.patches.youtube.misc.navigation.addBrowseIdHook
import app.morphe.patches.youtube.misc.navigation.addBrowseViewHook
import app.morphe.patches.youtube.misc.navigation.browseIdHookPatch
import app.morphe.patches.youtube.misc.navigation.navigationBarHookPatch
import app.morphe.patches.youtube.misc.playertype.playerTypeHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.video.videoid.hookBackgroundPlayVideoId
import app.morphe.patches.youtube.video.videoid.hookVideoId
import app.morphe.patches.youtube.video.videoid.videoIdPatch

private const val EXTENSION_MANAGER_CLASS =
    "Lapp/morphe/extension/youtube/patches/DailyLimitManager;"

private const val EXTENSION_BLOCKER_CLASS =
    "Lapp/morphe/extension/youtube/patches/DailyLimitFeedBlocker;"

@Suppress("unused")
val dailyLimitPatch = patch(
    name = "Daily video limit",
    description = "Adds an option to limit the number of unique videos watched per day, " +
            "hiding Home and Subscriptions feeds once the limit is reached while keeping Search active."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        browseIdHookPatch,
        navigationBarHookPatch,
        playerTypeHookPatch,
        videoIdPatch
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

        hookVideoId("$EXTENSION_MANAGER_CLASS->recordVideoId(Ljava/lang/String;)V")
        hookBackgroundPlayVideoId("$EXTENSION_MANAGER_CLASS->recordVideoId(Ljava/lang/String;)V")

        addBrowseViewHook(
            "$EXTENSION_BLOCKER_CLASS->onBrowseViewCreated(${EXTENSION_BROWSE_PAGE_INTERFACE}Landroid/view/View;)V"
        )
        addBrowseIdHook(
            "$EXTENSION_BLOCKER_CLASS->onBrowseIdChanged(Ljava/lang/String;)V"
        )
    }
}
