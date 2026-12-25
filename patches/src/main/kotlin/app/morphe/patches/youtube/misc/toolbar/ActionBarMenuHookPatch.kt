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
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch

private const val ACTION_BAR_MENU_CLASS = "Lapp/morphe/extension/youtube/shared/ActionBarMenu;"
private const val ACTION_BAR_INTERFACE = $$"Lapp/morphe/extension/youtube/shared/ActionBarMenu$ActionBarInterface;"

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

        // Home and the Shorts player each have an action bar, but the icons of both have one color. An action bar
        // shown again does not set its color if its own did not change, so the icons kept the white of Shorts.
        ActionBarIconColorFingerprint.let {
            it.classDef.addPatchInterface(
                ACTION_BAR_INTERFACE,
                "patch_setIconColor",
                """
                    invoke-direct { p0, p1 }, ${it.classDef.type}->${it.method.name}(I)V
                    return-void
                """
            )
            it.method.addInstruction(
                0,
                "invoke-static { p0, p1 }, $ACTION_BAR_MENU_CLASS->onActionBarIconColor(${ACTION_BAR_INTERFACE}I)V"
            )
        }
        ActionBarShowFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p0 .. p0 }, $ACTION_BAR_MENU_CLASS->onActionBarShown($ACTION_BAR_INTERFACE)V"
        )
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
