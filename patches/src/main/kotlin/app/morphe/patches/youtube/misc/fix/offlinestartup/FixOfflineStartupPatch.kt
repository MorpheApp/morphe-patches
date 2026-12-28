/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7228
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.fix.offlinestartup

import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.getReference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_21_30_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/FixOfflineStartupPatch;"

internal val fixOfflineStartupPatch = patch(
    description = "Fixes a black screen for several seconds when the app is opened without a connection."
) {
    dependsOn(
        sharedExtensionPatch,
        versionCheckPatch
    )

    execute {
        if (!is_21_30_or_greater) return@execute

        // The last group of startup tasks waits for the content of the first page. One of these tasks
        // loads the downloads, and without a connection the first page is not created until the downloads
        // are loaded, so both wait for each other until a timeout (#7207).
        // The timeout is 4 seconds in 21.45+, and is set by the server in older versions.
        StartupTasksWaitFingerprint.method.apply {
            val completedField = instructions.firstNotNullOf { instruction ->
                instruction.takeIf { it.opcode == Opcode.SGET_OBJECT }
                    ?.getReference<FieldReference>()
                    ?.takeIf { it.type == returnType }
            }

            addInstructionsWithLabels(
                0,
                """
                    invoke-static { }, $EXTENSION_CLASS->skipStartupTasksWait()Z
                    move-result v0
                    if-eqz v0, :wait
                    sget-object v0, $completedField
                    return-object v0
                    :wait
                    nop
                """
            )
        }
    }
}
