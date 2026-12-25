/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6285
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.toolbar

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction

/**
 * Adds a button to the toolbar: a hidden menu item before the account button, which the extension shows.
 *
 * @param menuItemId Name of the id resource of the menu item.
 * @param titleString Name of the string resource of the title of the menu item.
 * @param extensionMethod Static method with the menu as its only parameter, which shows the menu item.
 * @param first If the button is shown before the buttons of the app, instead of before the avatar.
 */
internal fun addToolbarButton(
    menuItemId: String,
    titleString: String,
    extensionMethod: String,
    first: Boolean = false
) {
    resourceXml("res/menu/main_menu.xml").use { menu ->
        val avatarItem = menu.elementByAttribute("android:id", "@id/action_avatar")
        // The namespace prefix of the app attributes depends on the resource decoder.
        val showAsActionAttribute = avatarItem.attributeNames.single { it.endsWith(":showAsAction") }

        avatarItem.parent!!.insertChild(avatarItem.index, "item") {
            setAttribute("android:id", "@+id/$menuItemId")
            setAttribute("android:title", "@string/$titleString")
            val avatarOrder = avatarItem.attribute("android:orderInCategory")!!
            setAttribute(
                "android:orderInCategory",
                if (first) (avatarOrder.toInt() - 1).toString() else avatarOrder
            )
            setAttribute("android:visible", "false")
            setAttribute(showAsActionAttribute, "always")
        }
    }

    MusicActivityOnCreateOptionsMenuFingerprint.let {
        // Another button can have changed the method already.
        it.clearMatch()

        it.method.apply {
            val menuRegister = it.instructionMatches[1].getInstruction<FiveRegisterInstruction>().registerE

            // After the app sets the icons of the menu items, so the extension can use their icons.
            // Some app versions set the icons only with a flag, and the branch around them jumps
            // to this index.
            addInstructionsAtControlFlowLabel(
                it.instructionMatches.last().index,
                "invoke-static { v$menuRegister }, $extensionMethod"
            )
        }
    }

    // Pages with buttons from the server can remove all the buttons of the menu before adding theirs.
    ToolbarServerButtonsFingerprint.let {
        it.clearMatch()

        it.method.addInstruction(
            it.instructionMatches.last().index + 1,
            "invoke-static { p1 }, $extensionMethod"
        )
    }
}
