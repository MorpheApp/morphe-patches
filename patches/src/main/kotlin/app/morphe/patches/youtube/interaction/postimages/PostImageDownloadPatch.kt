/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3966
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.interaction.postimages

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patches.all.misc.resources.addResourcesPatch
import app.morphe.patches.shared.misc.proto.hookElement
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.interaction.feedactions.FeedComponentHostTouchFingerprint
import app.morphe.patches.youtube.layout.flyout.flyoutPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.feedcards.feedVideoCardsHookPatch
import app.morphe.patches.youtube.misc.litho.rendernext.PaintUnitOwnerTouchFingerprint
import app.morphe.patches.youtube.misc.playservice.is_20_51_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.proto.elementProtoParserHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.setExtensionIsPatchIncluded

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/PostImageDownloadPatch;"

val postImageDownloadPatch = patch(
    name = "Download post images",
    description = "Adds a button and a menu item to download the images and GIFs of posts.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        addResourcesPatch,
        elementProtoParserHookPatch,
        // Adds the item to the menu of the post.
        flyoutPatch,
        // Finds the root host of each post when it is laid out.
        feedVideoCardsHookPatch,
        versionCheckPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.FEED_POSTS.addPreferences(
            SwitchPreference("morphe_post_image_download", summary = true),
        )

        // The element of a post includes the urls of its images and the texts it shows.
        hookElement("$EXTENSION_CLASS->onElementLoaded")

        // The download button is drawn on the overlay of the root host of the post,
        // so the touches of the root host decide if it was tapped.
        // RenderNext draws posts too, with a root view that dispatches its touches itself since 20.51.
        val renderNextTouchMethods = if (is_20_51_or_greater) {
            PaintUnitOwnerTouchFingerprint.matchAll().map { it.method }
        } else {
            emptyList()
        }
        (listOf(FeedComponentHostTouchFingerprint.method) + renderNextTouchMethods).forEach { method ->
            method.addInstructions(
                0,
                """
                    invoke-static { p0, p1 }, $EXTENSION_CLASS->onComponentHostTouch(Landroid/view/ViewGroup;Landroid/view/MotionEvent;)Z
                    move-result t0
                    if-eqz t0, :original
                    return t0
                    :original
                    nop
                """
            )
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
