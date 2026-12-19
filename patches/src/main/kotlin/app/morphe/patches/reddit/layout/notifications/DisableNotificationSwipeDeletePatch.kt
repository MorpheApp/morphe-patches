/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6398
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.notifications

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_40_0_or_greater
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/DisableNotificationSwipeDeletePatch;"

/**
 * Filters the boolean register that the instruction at [index] branches on.
 */
private fun Fingerprint.filterSwipeFlag(index: Int) {
    val flagRegister = method.getInstruction<OneRegisterInstruction>(index).registerA

    method.addInstructions(
        index,
        """
            invoke-static/range { v$flagRegister .. v$flagRegister }, $EXTENSION_CLASS->filterSwipeFlag(Z)Z
            move-result v$flagRegister
        """
    )
}

@Suppress("unused")
val disableNotificationSwipeDeletePatch = patch(
    name = "Disable swipe to delete notifications",
    description = "Adds an option to disable swiping to delete notifications, and to delete them from the More menu instead."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch)

    execute {
        InboxSwipeActionsFingerprint.let {
            it.filterSwipeFlag(it.instructionMatches[2].index)
        }

        if (is_2026_40_0_or_greater) {
            listOf(NotificationMenuFingerprint, GroupedNotificationMenuFingerprint).forEach {
                it.filterSwipeFlag(it.instructionMatches.last().index)
            }
        } else {
            LegacyNotificationMenuFingerprint.let {
                it.filterSwipeFlag(it.instructionMatches.last().index)

                it.method.addInstructions(
                    0,
                    """
                        invoke-static/range { p2 .. p4 }, $EXTENSION_CLASS->checkHideOption(ZZZ)Z
                        move-result p2
                    """
                )
            }
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
