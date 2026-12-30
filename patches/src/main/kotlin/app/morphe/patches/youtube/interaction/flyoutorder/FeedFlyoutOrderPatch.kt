/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */
package app.morphe.patches.youtube.interaction.flyoutorder

import app.morphe.patcher.patch.patch
import app.morphe.patches.all.misc.resources.addResourcesPatch
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.youtube.layout.flyout.flyoutPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.setExtensionIsPatchIncluded

val feedFlyoutOrderPatch = patch(
    name = "Customize feed video menu order",
    description = "Adds a drag-and-drop editor to rearrange native and Morphe-added feed video menu items.",
) {
    dependsOn(sharedExtensionPatch, flyoutPatch, settingsPatch, addResourcesPatch)
    compatibleWith(COMPATIBILITY_YOUTUBE)
    execute {
        PreferenceScreen.FEED_VIDEO_MENU.addPreferences(
            NonInteractivePreference(
                "morphe_feed_flyout_order",
                tag = "app.morphe.extension.youtube.settings.preference.FeedFlyoutOrderPreference",
                selectable = true,
            )
        )
        setExtensionIsPatchIncluded("Lapp/morphe/extension/youtube/patches/FeedFlyoutOrderPatch;")
    }
}
