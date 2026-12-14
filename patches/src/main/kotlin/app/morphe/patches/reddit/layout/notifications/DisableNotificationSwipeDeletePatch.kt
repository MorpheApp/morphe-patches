/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6398
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.notifications

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.patch
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_40_0_or_greater
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/DisableNotificationSwipeDeletePatch;"
private const val APPEARANCE = "Lcom/reddit/ui/compose/ds/SwipeActionAppearance;"
private const val ACTION = "Lcom/reddit/notification/domain/model/InboxNotificationAction;"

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

// Both menus check for DELETE before hiding the action when More was opened by swiping.
private fun deleteActionFilters() = listOf(
    fieldAccess(opcode = Opcode.SGET_OBJECT, smali = "$ACTION->DELETE:$ACTION"),
    methodCall(
        smali = "Ljava/util/List;->contains(Ljava/lang/Object;)Z",
        location = MatchAfterWithin(3)
    ),
    opcode(Opcode.MOVE_RESULT, MatchAfterImmediately()),
    opcode(Opcode.IF_EQZ, MatchAfterImmediately()),
    opcode(Opcode.IF_NEZ, MatchAfterImmediately())
)

private object NotificationMenuFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.STRING, "option_delete_notification_single"),
        resourceLiteral(ResourceType.STRING, "redesign_option_hide_notification_single")
    ) + deleteActionFilters()
)

// Older menus choose the label first, then check showHideNotificationOption before DELETE.
private object LegacyNotificationMenuFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    parameters = listOf("Landroid/content/Context;", "L", "Z", "Z", "Z", "Z", "Z"),
    filters = listOf(
        opcode(Opcode.IF_EQZ),
        resourceLiteral(ResourceType.STRING, "option_delete_notification_single"),
        resourceLiteral(ResourceType.STRING, "redesign_option_hide_notification_single"),
        opcode(Opcode.IF_NEZ),
        opcode(Opcode.IF_EQZ),
        opcode(Opcode.IGET_BOOLEAN, MatchAfterImmediately()),
        opcode(Opcode.IF_NEZ, MatchAfterImmediately())
    ) + deleteActionFilters()
)

private object GroupedNotificationMenuFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/notification/impl/ui/notifications/compose/event/",
    filters = listOf(
        resourceLiteral(ResourceType.STRING, "option_delete_notification_single")
    ) + deleteActionFilters()
)

private fun Fingerprint.flagRegister(index: Int) =
    method.getInstruction<OneRegisterInstruction>(index).registerA

private fun Fingerprint.filterSwipeFlag(index: Int = instructionMatches.last().index) {
    val flag = flagRegister(index)
    method.addInstructions(
        index,
        """
            invoke-static/range { v$flag .. v$flag }, $EXTENSION_CLASS->filterSwipeFlag(Z)Z
            move-result v$flag
        """
    )
}

private fun patchLegacyNotificationMenu() = LegacyNotificationMenuFingerprint.apply {
    val checkHide = flagRegister(instructionMatches[4].index)
    val useDelete = flagRegister(instructionMatches.first().index)
    val fromSwipe = flagRegister(instructionMatches.last().index)
    check(checkHide + 1 == useDelete && useDelete + 1 == fromSwipe) {
        "Unexpected notification menu flag order"
    }

    filterSwipeFlag()
    method.addInstructions(
        0,
        """
            invoke-static/range { v$checkHide .. v$fromSwipe }, $EXTENSION_CLASS->checkHideOption(ZZZ)Z
            move-result v$checkHide
        """
    )
}

@Suppress("unused")
val disableNotificationSwipeDeletePatch = patch(
    name = "Disable swipe to delete notifications",
    description = "Adds an option to disable swipe-to-delete and move notification deletion to the More menu."
) {
    compatibleWith(COMPATIBILITY_REDDIT)
    dependsOn(settingsPatch)

    execute {
        InboxSwipeActionsFingerprint.apply {
            filterSwipeFlag(instructionMatches[2].index)
        }
        if (is_2026_40_0_or_greater) {
            NotificationMenuFingerprint.filterSwipeFlag()
            GroupedNotificationMenuFingerprint.filterSwipeFlag()
        } else {
            patchLegacyNotificationMenu()
        }
        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
