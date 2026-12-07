/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5895
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.fix.searchfocus

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patches.youtube.misc.playservice.is_20_51_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

internal val fixSearchFocusPatch = patch(
    description = "Fixes the search bar not focused when the app is opened from the Search shortcut."
) {
    dependsOn(versionCheckPatch)

    execute {
        if (!is_20_51_or_greater) return@execute

        // If the server enables it, the toolbar is updated after a delay. When the app starts from
        // the Search shortcut, the delayed update of the toolbar comes after the search bar is focused
        // and takes the focus away, so the keyboard is shown but types nothing (#5874).
        // The updates are not delayed, as if the server does not enable it.
        ToolbarDelayedUpdatesFingerprint.let {
            val moveResultIndex = it.instructionMatches[2].index
            val register = it.method.getInstruction<OneRegisterInstruction>(moveResultIndex).registerA

            it.method.addInstruction(
                moveResultIndex + 1,
                "const/4 v$register, 0x0"
            )
        }
    }
}
