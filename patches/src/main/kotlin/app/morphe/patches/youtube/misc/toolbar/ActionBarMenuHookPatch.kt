/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.toolbar

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch

private const val ACTION_BAR_MENU_CLASS = "Lapp/morphe/extension/youtube/shared/ActionBarMenu;"

internal val actionBarMenuHookPatch = patch(
    description = "Hooks the creation of the action bar menu and the color of its icons."
) {
    dependsOn(sharedExtensionPatch)

    execute {
        // The third parameter tints the icons with the fifth, and is null if the icons keep their own color.
        // The action bar creates its menu again whenever the color changes, such as while a playlist page scrolls.
        ActionBarCreateMenuFingerprint.let {
            it.method.addInstruction(
                0,
                "invoke-static { p2, p4 }, $ACTION_BAR_MENU_CLASS->setIconColor(Ljava/lang/Object;I)V"
            )
            it.method.addInstructionsAtControlFlowLabel(
                it.instructionMatches.last().index,
                "invoke-static { p0 }, $ACTION_BAR_MENU_CLASS->setMenu(Landroid/view/Menu;)V"
            )
        }
    }
}

/**
 * Calls the extension method with the menu of the action bar of a page, which a playlist page has of its own,
 * after the menu is created. Every patch that adds an item hooks the same return, so the match is redone
 * after the instructions of the patches before it.
 *
 * @param descriptor Static method that takes the menu, such as "Lfoo;->addMenuItem(Landroid/view/Menu;)V".
 */
internal fun addActionBarMenuHook(descriptor: String) {
    ActionBarCreateMenuFingerprint.let {
        it.clearMatch()
        it.method.addInstructionsAtControlFlowLabel(
            it.instructionMatches.last().index,
            "invoke-static { p0 }, $descriptor"
        )
    }
}
