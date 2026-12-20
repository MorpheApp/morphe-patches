/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.shortslike

import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.youtube.layout.shortsactionbuttons.shortsActionButtonsLayoutPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.setExtensionIsPatchIncluded

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/liquidglass/ShortsCustomLikePatch;"

@Suppress("unused")
val shortsLikePhotoPatch = patch(
    name = "Shorts custom liked heart",
    description = "Adds an option to fill the liked heart of the Shorts player with a picked photo or PNG.",
    default = false
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        // Passes on the views of the Shorts player.
        shortsActionButtonsLayoutPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        setExtensionIsPatchIncluded(EXTENSION_CLASS)

        PreferenceScreen.SHORTS_PLAYER_BUTTONS.addPreferences(
            NonInteractivePreference(
                key = "morphe_shorts_like_photo",
                tag = "app.morphe.extension.youtube.settings.preference.ShortsLikePhotoPreference",
                selectable = true
            )
        )
    }
}
