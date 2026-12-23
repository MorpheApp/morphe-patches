/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.downloads

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions

/**
 * Calls the extension method when an item of a native menu is clicked. The items added by the patches
 * have no command, so the app only closes the menu.
 *
 * @param methodDescriptor Static extension method with an Object parameter, the renderer of the menu item.
 */
internal fun hookMenuItemClick(methodDescriptor: String) {
    MenuItemClickFingerprint.let {
        val menuItemField = it.instructionMatches.first().fieldReference

        it.method.addInstructions(
            0,
            """
                iget-object t0, p0, $menuItemField
                invoke-static { t0 }, $methodDescriptor
            """
        )
    }
}
