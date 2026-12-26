/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7157
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.thumbnails

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.glide.GlideRequestBuilderLoadGenericFingerprint
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.imageurlhook.addImageURLHook
import app.morphe.patches.youtube.misc.imageurlhook.cronetImageURLHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/UncensorThumbnailsPatch;"

val uncensorThumbnailsPatch = patch(
    name = "Uncensor thumbnails",
    description = "Adds an option to show the thumbnails that YouTube blurs as sensitive content without the blur.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        cronetImageURLHookPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.FEED.addPreferences(
            SwitchPreference("morphe_uncensor_thumbnails", summary = true),
        )

        // Before the other hooks, such as DeArrow, which does not replace blurred thumbnails.
        addImageURLHook(EXTENSION_CLASS, highPriority = true)

        // Thumbnails are loaded with Glide, which caches them by the URL before it's replaced.
        GlideRequestBuilderLoadGenericFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p1 }, $EXTENSION_CLASS->overrideImageModel(Ljava/lang/Object;)Ljava/lang/Object;
                move-result-object p1
            """
        )
    }
}
