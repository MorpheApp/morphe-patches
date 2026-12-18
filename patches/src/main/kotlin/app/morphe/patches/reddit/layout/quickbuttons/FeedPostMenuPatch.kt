/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6570
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.quickbuttons

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.reddit.misc.extension.sharedExtensionPatch
import app.morphe.patches.reddit.misc.version.is_2026_40_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch

private const val EXTENSION_FEED_POST_MENU_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/QuickButtonsPatch$FeedPostMenu;"
private const val EXTENSION_FEED_POST_MENU_HANDLER_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/QuickButtonsPatch$FeedPostMenuHandler;"
private const val EXTENSION_FEED_POST_MENU_ITEM_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/QuickButtonsPatch$FeedPostMenuItem;"

/**
 * Hooks the overflow menu of feed posts so patches can run menu items without showing the sheet.
 */
internal val feedPostMenuPatch = patch {
    dependsOn(sharedExtensionPatch, versionCheckPatch)

    execute {
        if (!is_2026_40_0_or_greater) return@execute

        hookFeedPostMenu()
        hookFeedPostMenuItems()
    }
}

/**
 * Runs the chosen action in place of showing the post menu.
 */
private fun hookFeedPostMenu() = ShowActionSheetFingerprint.let {
    val handlerField = it.instructionMatches.first().fieldReference
    val unitField = it.instructionMatches[1].fieldReference
    val linkField = ShowActionSheetLinkFingerprint.instructionMatches.first().fieldReference

    it.classDef.apply {
        addPatchInterface(
            EXTENSION_FEED_POST_MENU_INTERFACE,
            "patch_getHandler",
            handlerField
        )
        addPatchInterface(
            EXTENSION_FEED_POST_MENU_INTERFACE,
            "patch_getLink",
            linkField
        )
    }

    mutableClassDefBy(handlerField.type).apply {
        addPatchInterface(
            EXTENSION_FEED_POST_MENU_HANDLER_INTERFACE,
            "patch_getMenuItems",
            HandleActionFingerprint.instructionMatches.first().fieldReference
        )
        addPatchInterface(
            EXTENSION_FEED_POST_MENU_HANDLER_INTERFACE,
            "patch_handleAction",
            HandleActionFingerprint.method
        )
    }

    it.method.addInstructions(
        0,
        """
            invoke-static { p0 }, $EXTENSION_CLASS->runFeedMenuAction($EXTENSION_FEED_POST_MENU_INTERFACE)Z
            move-result t0
            if-eqz t0, :show
            sget-object t0, $unitField
            return-object t0
            :show
            nop
        """
    )
}

private fun hookFeedPostMenuItems() = OverflowItemToStringFingerprint.let {
    val matches = it.instructionMatches
    it.classDef.apply {
        addPatchInterface(
            EXTENSION_FEED_POST_MENU_ITEM_INTERFACE,
            "patch_getText",
            matches[2].fieldReference
        )
        addPatchInterface(
            EXTENSION_FEED_POST_MENU_ITEM_INTERFACE,
            "patch_getContentDescription",
            matches[4].fieldReference
        )
    }
}
