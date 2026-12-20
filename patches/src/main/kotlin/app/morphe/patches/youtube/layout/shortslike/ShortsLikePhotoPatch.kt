/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.layout.shortslike

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.youtube.layout.shortsactionbuttons.shortsActionButtonsLayoutPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE

private const val LIKE_EXT =
    "Lapp/morphe/extension/youtube/patches/liquidglass/ShortsCustomLikePatch;"

@Suppress("unused")
val shortsLikePhotoPatch = patch(
    name = "Shorts custom liked heart",
    description = "Lets you pick any PNG or photo to fill the red liked heart only on YouTube Shorts.",
    default = false
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        shortsActionButtonsLayoutPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.SHORTS_PLAYER_BUTTONS.addPreferences(
            NonInteractivePreference(
                key = "morphe_shorts_like_photo",
                tag = "app.morphe.extension.youtube.settings.preference.ShortsLikePhotoPreference",
                selectable = true
            )
        )
    }

    finalize {
        classDefByOrNull("Lapp/morphe/extension/youtube/patches/ShortsActionButtonsPatch;")?.let { cls ->
            mutableClassDefBy(cls).methods.firstOrNull {
                it.name == "onShortsViewCreated" && it.parameterTypes == listOf("Landroid/view/View;")
            }?.addInstructions(
                0,
                "invoke-static { p0 }, $LIKE_EXT->onShortsViewCreated(Landroid/view/View;)V"
            )
        }
    }
}
