/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.playermenu

import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.music.interaction.downloads.hookMenuItemClick
import app.morphe.patches.music.layout.hide.flyoutmenu.MenuItemFingerprint
import app.morphe.patches.music.layout.hide.flyoutmenu.MenuItemIconFingerprint
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.video.speed.MenuItemSetIconFingerprint
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.shared.misc.fix.proto.parseByteArrayMethodRef
import app.morphe.patches.shared.misc.fix.proto.protoDefaultInstanceFingerprint
import app.morphe.util.findInstructionIndicesReversedOrThrow
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val APPEND_ITEM_METHOD =
    "Lapp/morphe/extension/music/patches/MenuItems;->append(Ljava/util/List;Ljava/lang/Object;)Ljava/util/List;"

internal val playerMenuItemPatch = patch(
    description = "Hooks the items of the player menu.",
) {
    dependsOn(sharedExtensionPatch, fixProtoLibraryPatch)
}

/**
 * Adds an item of an extension to the items that the app adds to the end of the player menu.
 * The patch calling this must depend on [playerMenuItemPatch].
 *
 * The extension class has these injection points:
 * - `byte[] get<name>MenuItem(List)`: the menu item renderer, or null if the menu gets no item.
 * - `void onMenuItemClick(Object)`: called with the item renderer of every clicked menu item.
 *
 * @param addItemMethod Method that gets the items and the parsed item, and returns the items with the item added.
 */
internal fun addPlayerMenuItem(
    extensionClass: String,
    name: String,
    addItemMethod: String = APPEND_ITEM_METHOD
) {
    PlayerMenuAppItemsFingerprint.let {
        // Another item can have changed the method already.
        it.clearMatch()

        val menuItemType = it.instructionMatches.last().methodReference.returnType
        val menuItemDefaultInstance =
            protoDefaultInstanceFingerprint(menuItemType).instructionMatches.first().fieldReference

        val addMenuItemMethod = it.classDef.addMethod(
            name = "patch_add${name}MenuItem",
            accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
            returnType = "Ljava/util/List;",
            parameters = listOf("Ljava/util/List;"),
            smali = """
                invoke-static { p0 }, $extensionClass->get${name}MenuItem(Ljava/util/List;)[B
                move-result-object v0
                if-eqz v0, :no_item
                sget-object v1, $menuItemDefaultInstance
                invoke-static { v1, v0 }, ${parseByteArrayMethodRef.get()!!}
                move-result-object v0
                invoke-static { p0, v0 }, $addItemMethod
                move-result-object p0
                :no_item
                return-object p0
            """
        )

        it.method.apply {
            findInstructionIndicesReversedOrThrow(Opcode.RETURN_OBJECT).forEach { index ->
                val register = getInstruction<OneRegisterInstruction>(index).registerA

                // The loop jumps to the return when it ends, so the code goes at its label.
                addInstructionsAtControlFlowLabel(
                    index,
                    """
                        invoke-static { v$register }, $addMenuItemMethod
                        move-result-object v$register
                    """
                )
            }
        }
    }

    // The item has no command, so the app only closes the menu when it is clicked.
    hookMenuItemClick("$extensionClass->onMenuItemClick(Ljava/lang/Object;)V")
}

/**
 * Lets an extension set the icon of its menu item, for icons the app has no drawable for.
 * The extension class has the injection point `void setMenuItemIcon(Object, ImageView)`.
 */
internal fun addMenuItemIconHook(extensionClass: String) {
    MenuItemSetIconFingerprint.let {
        // Another patch can have changed the method.
        it.clearMatch()
        val menuItemRendererField = MenuItemIconFingerprint.instructionMatches[1].fieldReference
        val setNoIcon = it.instructionMatches.last()
        val imageViewRegister = setNoIcon.instruction.registersUsed.first()

        // After both the icon and no icon branches.
        it.method.addInstructionsAtControlFlowLabel(
            setNoIcon.index + 1,
            """
                move-object/from16 t0, p0
                iget-object t0, t0, $menuItemRendererField
                invoke-static { t0, v$imageViewRegister }, $extensionClass->setMenuItemIcon(Ljava/lang/Object;Landroid/widget/ImageView;)V
            """
        )

        // Before 9.44 this is the same method as the menu item, so its matches are outdated.
        it.clearMatch()
        MenuItemIconFingerprint.clearMatch()
        MenuItemFingerprint.clearMatch()
    }
}
