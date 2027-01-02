/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6339
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.playercontrols

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patches.youtube.layout.player.buttons.playerOverlayButtonsHookPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

/**
 * Adds a button to the top of the player. The order of the buttons is set by the extension.
 *
 * @param extensionClass Class of the button.
 * @param extensionMethod Method that is given the root view of the player controls and adds the button.
 */
internal fun addPlayerTopButton(extensionClass: String, extensionMethod: String = "initializeTopButton") {
    PlayerTopControlsInflateFingerprint.let {
        // Other patches can insert code before the insertion point.
        it.clearMatch()
        val inflatedView = it.instructionMatches.last()
        val register = inflatedView.getInstruction<OneRegisterInstruction>().registerA

        it.method.addInstruction(
            inflatedView.index + 1,
            "invoke-static { v$register }, $extensionClass->$extensionMethod(Landroid/view/View;)V"
        )
    }
}

internal val playerTopButtonsPatch = patch(
    description = "Allows adding buttons to the top of the player with addPlayerTopButton()."
) {
    dependsOn(
        sharedExtensionPatch,
        // Turns off the new top controls of the app, which have no place for the buttons.
        legacyPlayerControlsPatch,
        // The buttons can be moved to the bottom.
        playerOverlayButtonsHookPatch
    )
}
