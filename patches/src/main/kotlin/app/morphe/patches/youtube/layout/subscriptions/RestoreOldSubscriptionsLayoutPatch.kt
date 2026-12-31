/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7363
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.subscriptions

import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.request.buildRequestPatch
import app.morphe.patches.shared.misc.request.hookBuildRequest
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/RestoreOldSubscriptionsLayoutPatch;"

@Suppress("unused")
val restoreOldSubscriptionsLayoutPatch = patch(
    name = "Restore old Subscriptions layout",
    description = "Adds an option to show the posts of the subscribed channels when the Subscriptions tab is refreshed, " +
            "if YouTube replaces them with shelves of community posts.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        buildRequestPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.FEED.addPreferences(
            SwitchPreference("morphe_restore_old_subscriptions_layout", summary = true)
        )

        hookBuildRequest("$EXTENSION_CLASS->overrideRequestBody", hookBody = true)
    }
}
