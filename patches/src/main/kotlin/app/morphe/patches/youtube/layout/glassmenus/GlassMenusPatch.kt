/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5107
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.glassmenus

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.shared.layout.glassmenus.GLASS_MENUS_EXTENSION_CLASS
import app.morphe.patches.shared.layout.glassmenus.glassMenusPatch
import app.morphe.patches.youtube.layout.flyout.flyoutPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_21_30_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.findInstructionIndicesReversedOrThrow
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

@Suppress("unused")
val glassMenusPatch = glassMenusPatch(
    block = {
        dependsOn(
            sharedExtensionPatch,
            settingsPatch,
            versionCheckPatch,
            // The popup menus are passed on by the flyout menu hooks.
            flyoutPatch,
        )

        compatibleWith(COMPATIBILITY_YOUTUBE)
    },
    executeBlock = {
        fun MutableMethod.passReturnedView(extensionMethod: String) {
            findInstructionIndicesReversedOrThrow(Opcode.RETURN_OBJECT).forEach { index ->
                val register = getInstruction<OneRegisterInstruction>(index).registerA
                // A jump to the return must also reach the call.
                addInstructionsAtControlFlowLabel(
                    index,
                    "invoke-static { v$register }, $GLASS_MENUS_EXTENSION_CLASS->$extensionMethod(Landroid/view/View;)V",
                )
            }
        }

        // The sheet to save a video to a playlist, which is a dialog of its own.
        AddToPlaylistCreateViewFingerprint.method.passReturnedView("onAddToPlaylistView")

        // The account switcher, a dialog fragment whose window background is not the color of its panel.
        AccountSwitcherCreateViewFingerprint.method.passReturnedView("onAccountSwitcherView")

        // The touch feedback drawable sets the callback of the background it wraps before it has a callback
        // itself, so the background has none, and the view that draws it cannot be found from it.
        TouchFeedbackDrawableConstructorFingerprint.let {
            it.method.addInstruction(
                it.instructionMatches.first().index + 1,
                "invoke-static { p0, p1 }, $GLASS_MENUS_EXTENSION_CLASS->" +
                        "onWrappedDrawable(Landroid/graphics/drawable/Drawable;Landroid/graphics/drawable/Drawable;)V"
            )
        }

        // The menus shown as a list popup, which is not a popup window of the flyout menus.
        MenuListPopupWindowShowFingerprint.matchAll().forEach { match ->
            val showCall = match.instructionMatches.last()
            val popupRegister = showCall.instruction.registersUsed[0]
            match.method.addInstruction(
                showCall.index + 1,
                "invoke-static { v$popupRegister }, $GLASS_MENUS_EXTENSION_CLASS->" +
                        "onListPopupWindow(Landroid/widget/ListPopupWindow;)V",
            )
        }

        // The "Please wait" progress dialog before the download quality menu, which is not a dialog fragment.
        DownloadProgressDialogFingerprint.matchAll().forEach { match ->
            val showCall = match.instructionMatches.last()
            val dialogRegister = showCall.instruction.registersUsed[0]
            match.method.addInstruction(
                showCall.index + 1,
                "invoke-static { v$dialogRegister }, $GLASS_MENUS_EXTENSION_CLASS->" +
                        "onProgressDialogShown(Landroid/app/Dialog;)V",
            )
        }
    },
    useModernLithoColorHook = { is_21_30_or_greater },
    preferenceScreen = PreferenceScreen.GLASS_MENUS,
)
