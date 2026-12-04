/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5843
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.video.quality

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.music.interaction.downloads.MenuItemClickFingerprint
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.shared.misc.fix.proto.parseByteArrayMethodRef
import app.morphe.patches.shared.misc.fix.proto.protoDefaultInstance
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/ModernVideoQualityMenuPatch;"
private const val EXTENSION_MENU_SHEET_INTERFACE =
    $$"Lapp/morphe/extension/music/patches/ModernVideoQualityMenuPatch$MenuSheet;"

/**
 * Shows the qualities in the sheet of the player menu, instead of the old list of the qualities.
 */
internal val modernVideoQualityMenuPatch = patch {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        fixProtoLibraryPatch,
    )

    execute {
        settingsMenuVideoQualityGroup.add(
            SwitchPreference("morphe_music_modern_video_quality_menu")
        )

        // The sheet of the player menu shows a menu built by the extension, with the object and
        // the logger of the last menu it showed, which is the player menu that has the Quality item.
        MenuSheetShowMenuFingerprint.let {
            val menuRendererType = it.originalMethod.parameterTypes[0].toString()

            it.classDef.addPatchInterface(
                EXTENSION_MENU_SHEET_INTERFACE,
                "patch_showMenu",
                """
                    sget-object v0, ${protoDefaultInstance(menuRendererType)}
                    invoke-static { v0, p1 }, ${parseByteArrayMethodRef.get()!!}
                    move-result-object v0
                    check-cast v0, $menuRendererType
                    check-cast p3, ${it.originalMethod.parameterTypes[3]}
                    const/4 v1, 0x0
                    invoke-virtual { p0, v0, p2, v1, p3 }, ${it.method}
                    return-void
                """
            )

            it.method.addInstruction(
                0,
                "invoke-static { p0, p2, p4 }, $EXTENSION_CLASS->" +
                        "setMenuSheet(${EXTENSION_MENU_SHEET_INTERFACE}Ljava/lang/Object;Ljava/lang/Object;)V"
            )
        }

        // The qualities and the selected quality, after the default quality is set.
        VideoQualityMenuSetQualitiesFingerprint.method.addInstruction(
            0,
            "invoke-static { p0, p1, p2 }, $EXTENSION_CLASS->" +
                    "setQualities(Ljava/lang/Object;[Ljava/lang/Object;I)V"
        )

        // The Quality item of the player menu shows the qualities in the sheet of the player menu.
        VideoQualityPickerCommandFingerprint.method.addInstructions(
            0,
            """
                invoke-static { }, $EXTENSION_CLASS->openQualityMenu()Z
                move-result v0
                if-eqz v0, :show_quality_list
                return-void
                :show_quality_list
                nop
            """
        )

        // The quality items have no command, so the app only closes the menu when one is clicked.
        MenuItemClickFingerprint.let {
            it.method.addInstructions(
                0,
                """
                    iget-object v0, p0, ${it.instructionMatches.first().fieldReference}
                    invoke-static { v0 }, $EXTENSION_CLASS->onMenuItemClick(Ljava/lang/Object;)V
                """
            )
        }
    }
}
