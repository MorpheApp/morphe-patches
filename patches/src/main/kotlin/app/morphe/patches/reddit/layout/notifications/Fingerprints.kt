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
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

private const val APPEARANCE = "Lcom/reddit/ui/compose/ds/SwipeActionAppearance;"
private const val ACTION = "Lcom/reddit/notification/domain/model/InboxNotificationAction;"

/**
 * InboxRowRplKt.SwipeActionsContainer builds More first, then checks the row flag
 * that decides whether to add the delete action.
 */
internal object InboxSwipeActionsFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/notification/impl/ui/notifications/compose/widgets/",
    returnType = "V",
    filters = listOf(
        fieldAccess(opcode = Opcode.SGET_OBJECT, smali = "$APPEARANCE->Secondary:$APPEARANCE"),
        methodCall(name = "<init>", parameters = listOf("L", APPEARANCE, "L", "L")),
        opcode(Opcode.IF_EQZ),
        fieldAccess(opcode = Opcode.SGET_OBJECT, smali = "$APPEARANCE->Danger:$APPEARANCE")
    )
)

/**
 * The menus only show Delete if More was not opened by swiping.
 * The last match is the branch on that swipe flag.
 */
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

internal object NotificationMenuFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.STRING, "option_delete_notification_single"),
        resourceLiteral(ResourceType.STRING, "redesign_option_hide_notification_single")
    ) + deleteActionFilters()
)

internal object GroupedNotificationMenuFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/notification/impl/ui/notifications/compose/event/",
    filters = listOf(
        resourceLiteral(ResourceType.STRING, "option_delete_notification_single")
    ) + deleteActionFilters()
)

/**
 * Menu before 2026.40. Parameters 2 to 4 are: check showHideNotificationOption,
 * label the action Delete instead of Hide, and opened by swiping.
 */
internal object LegacyNotificationMenuFingerprint : Fingerprint(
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
