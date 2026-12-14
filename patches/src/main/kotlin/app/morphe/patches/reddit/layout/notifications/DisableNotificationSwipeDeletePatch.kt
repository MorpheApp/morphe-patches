/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.notifications

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.patch
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/DisableNotificationSwipeDeletePatch;"
private const val APPEARANCE = "Lcom/reddit/ui/compose/ds/SwipeActionAppearance;"

/**
 * InboxRowRplKt.SwipeActionsContainer builds More first, then checks whether
 * to create the delete action. Older versions read the flag from the row model.
 */
private object InboxSwipeActionsFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/notification/impl/ui/notifications/compose/widgets/",
    returnType = "V",
    filters = listOf(
        fieldAccess(opcode = Opcode.SGET_OBJECT, smali = "$APPEARANCE->Secondary:$APPEARANCE"),
        methodCall(name = "<init>", parameters = listOf("L", APPEARANCE, "L", "L")),
        opcode(Opcode.IF_EQZ),
        fieldAccess(opcode = Opcode.SGET_OBJECT, smali = "$APPEARANCE->Danger:$APPEARANCE")
    )
)

@Suppress("unused")
val disableNotificationSwipeDeletePatch = patch(
    name = "Disable swipe to delete notifications",
    description = "Adds an option to disable swiping left to delete Inbox notifications."
) {
    compatibleWith(COMPATIBILITY_REDDIT)
    dependsOn(settingsPatch)

    execute {
        // Use Reddit's own path for rows without a delete action.
        InboxSwipeActionsFingerprint.method.apply {
            val index = InboxSwipeActionsFingerprint.instructionMatches[2].index
            val flag = getInstruction<OneRegisterInstruction>(index).registerA
            addInstructions(
                index,
                """
                    invoke-static/range { v$flag .. v$flag }, $EXTENSION_CLASS->allowSwipeDelete(Z)Z
                    move-result v$flag
                """
            )
        }
        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
