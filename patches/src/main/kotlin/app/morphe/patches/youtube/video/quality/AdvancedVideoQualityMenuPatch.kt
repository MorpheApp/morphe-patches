/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.video.quality

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.findFreeRegister
import app.morphe.patches.shared.misc.litho.filter.addLithoFilter
import app.morphe.patches.shared.misc.proto.hookElement
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.commandrouter.commandRouterHookPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.litho.filter.lithoFilterPatch
import app.morphe.patches.youtube.misc.playertype.playerTypeHookPatch
import app.morphe.patches.youtube.misc.proto.elementProtoParserHookPatch
import app.morphe.patches.youtube.misc.recyclerviewtree.addRecyclerViewTreeHook
import app.morphe.patches.youtube.misc.recyclerviewtree.recyclerViewTreeHookPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_FILTER =
    "Lapp/morphe/extension/youtube/patches/components/AdvancedVideoQualityMenuFilter;"
private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/playback/quality/AdvancedVideoQualityMenuPatch;"
private const val EXTENSION_QUALITY_MENU_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/playback/quality/AdvancedVideoQualityMenuPatch$QualityMenu;"

internal val advancedVideoQualityMenuPatch = patch {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        lithoFilterPatch,
        recyclerViewTreeHookPatch,
        elementProtoParserHookPatch,
        commandRouterHookPatch,
        // The quality item of Shorts uses the state of the Shorts player.
        playerTypeHookPatch,
    )

    execute {
        settingsMenuVideoQualityGroup.add(
            SwitchPreference("morphe_advanced_video_quality_menu", summary = true)
        )

        // The quality menu of the player opens the list of the qualities instead of the quick menu.
        // Each player has its own menu, so the menu that opens must be the menu that was tapped.
        ShortsQualityMenuFingerprint.let {
            it.classDef.apply {
                addPatchInterface(
                    EXTENSION_QUALITY_MENU_INTERFACE,
                    "patch_isAvailable",
                    """
                        iget-boolean v0, p0, ${it.instructionMatches.first().fieldReference}
                        return v0
                    """
                )
                addPatchInterface(
                    EXTENSION_QUALITY_MENU_INTERFACE,
                    "patch_openAdvancedQualityMenu",
                    """
                        const/4 v0, 0x1
                        invoke-virtual { p0, v0 }, ${it.method}
                        return-void
                    """
                )
            }

            it.method.addInstructions(
                0,
                """
                    invoke-static { p0 }, $EXTENSION_CLASS->openAvailableQualityMenu($EXTENSION_QUALITY_MENU_INTERFACE)Z
                    move-result v0
                    if-eqz v0, :open
                    return-void
                    :open
                    invoke-static { p1 }, $EXTENSION_CLASS->openAdvancedQualityMenu(Z)Z
                    move-result p1
                """
            )
        }

        QualityMenuConstructorFingerprint.let {
            it.method.addInstruction(
                it.instructionMatches.first().index + 1,
                "invoke-static { p0, p1 }, $EXTENSION_CLASS->" +
                        "setQualityMenu(${EXTENSION_QUALITY_MENU_INTERFACE}Landroid/app/Activity;)V"
            )
        }

        // The quick quality menu opens its list of the qualities, which it builds from the qualities of the video.
        addRecyclerViewTreeHook(EXTENSION_CLASS)
        addLithoFilter(EXTENSION_FILTER)

        // The quality item of Shorts shows the quick quality menu of the player menu of regular videos.
        hookElement("$EXTENSION_CLASS->setShortsQuickQualityMenu")

        // The list of the qualities shows the current quality above the qualities,
        // which the server gives only to some accounts.
        QualityListStyleFingerprint.let {
            val styleIndex = it.instructionMatches[1].index
            val styleRegister = it.method.getInstruction<TwoRegisterInstruction>(styleIndex).registerA

            it.method.addInstructions(
                styleIndex + 1,
                """
                    invoke-static { v$styleRegister }, $EXTENSION_CLASS->getQualityListStyle(I)I
                    move-result v$styleRegister
                """
            )
        }

        // The list of the qualities has the drag handle of the other sheets.
        QualityListMenuViewFingerprint.let {
            val viewIndex = it.instructionMatches.first().index + 1
            val viewRegister = it.method.getInstruction<OneRegisterInstruction>(viewIndex).registerA

            it.method.addInstruction(
                viewIndex + 1,
                "invoke-static { v$viewRegister }, $EXTENSION_CLASS->addDragHandle(Landroid/view/View;)V"
            )
        }

        // On wide screens, such as a phone in landscape, the list of the qualities is as wide as the other sheets
        // of the player. The window is laid out by a superclass of the sheets, so only the list is changed.
        SheetWindowLayoutFingerprint.let {
            val layoutIndex = it.instructionMatches[2].index
            val layoutInstruction = it.method.getInstruction<FiveRegisterInstruction>(layoutIndex)
            val windowRegister = layoutInstruction.registerC
            val widthRegister = layoutInstruction.registerD
            val freeRegister = it.method.findFreeRegister(
                layoutIndex, windowRegister, widthRegister, layoutInstruction.registerE
            )

            it.method.addInstructions(
                layoutIndex,
                """
                    instance-of v$freeRegister, p0, ${QualityListMenuFingerprint.originalClassDef.type}
                    if-eqz v$freeRegister, :layout
                    invoke-static { v$windowRegister, v$widthRegister }, $EXTENSION_CLASS->getQualityListMenuWidth(Landroid/view/Window;I)I
                    move-result v$widthRegister
                    :layout
                    nop
                """
            )
        }
    }
}
