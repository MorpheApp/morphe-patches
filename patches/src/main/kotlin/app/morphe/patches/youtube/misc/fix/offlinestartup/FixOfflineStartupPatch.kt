/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7228
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.fix.offlinestartup

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.patch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.util.findInstructionIndicesReversedOrThrow
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/FixOfflineStartupPatch;"

internal val fixOfflineStartupPatch = patch(
    description = "Fixes a black screen for several seconds when the app is opened without a connection."
) {
    dependsOn(sharedExtensionPatch)

    execute {
        // The last group of startup tasks waits until a video plays on the first page, or for a timeout.
        // One of these tasks loads the downloads. Without a connection no video plays, and the first page
        // is not shown until the downloads are loaded, so the screen is black until the timeout (#7207).
        // The timeout is 4 seconds in 21.41+. In older versions the server sets the timeout,
        // and if the tasks wait at all.
        StartupTasksWaitFingerprint.let {
            val firstPageMethod = it.instructionMatches.first().methodReference

            it.method.apply {
                // 21.40 and older get the first page twice.
                findInstructionIndicesReversedOrThrow(methodCall(firstPageMethod)).forEach { index ->
                    val resultIndex = index + 1
                    val register = getInstruction<OneRegisterInstruction>(resultIndex).registerA

                    addInstructions(
                        resultIndex + 1,
                        """
                            invoke-static { v$register }, $EXTENSION_CLASS->getFirstPageToWaitFor(I)I
                            move-result v$register
                        """
                    )
                }
            }
        }
    }
}
