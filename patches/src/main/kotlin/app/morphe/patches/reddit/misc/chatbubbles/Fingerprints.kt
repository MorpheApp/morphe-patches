/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6426
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.misc.chatbubbles

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

internal const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/ChatBubblesPatch;"
private const val QUICK_ACTION_TYPE =
    "Lcom/reddit/matrix/feature/chats/actions/QuickActionType;"
private const val CHAT_SCREEN_TYPE = "Lcom/reddit/matrix/feature/chat/ChatScreen;"

/**
 * Constructor of the chat long-press menu that reads its list of quick actions.
 */
internal object ChatQuickActionsSheetConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/matrix/feature/chats/sheets/quickactions/ChatQuickActionsBottomSheetScreen;",
    name = "<init>",
    parameters = listOf("Landroid/os/Bundle;"),
    filters = listOf(
        string("arg_actions"),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            type = "Ljava/util/ArrayList;"
        )
    )
)

/**
 * Label of a quick action.
 */
internal object ChatQuickActionLabelFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "Ljava/lang/String;",
    parameters = listOf(QUICK_ACTION_TYPE, "L"),
    filters = listOf(
        resourceLiteral(ResourceType.STRING, "matrix_chats_mute"),
        resourceLiteral(ResourceType.STRING, "matrix_chats_pin")
    )
)

/**
 * Icon of a quick action.
 */
internal object ChatQuickActionIconFingerprint : Fingerprint(
    classFingerprint = ChatQuickActionLabelFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf(QUICK_ACTION_TYPE, "L", "I"),
    filters = listOf(
        fieldAccess(
            definingClass = "Lcom/reddit/ui/compose/icons/IconStyle;",
            name = "Filled"
        ),
        fieldAccess(
            definingClass = "Lcom/reddit/ui/compose/icons/IconStyle;",
            name = "Outlined"
        )
    )
)

/**
 * Constructor of the icon class that [ChatQuickActionIconFingerprint] returns.
 */
internal object IconConstructorFingerprint : Fingerprint(
    name = "<init>",
    returnType = "V",
    parameters = listOf("J", "I", "Z")
)

/**
 * Handles a quick action tap in the chats tab.
 */
internal object ChatsScreenQuickActionFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/matrix/feature/chats/ChatsScreen;",
    returnType = "V",
    parameters = listOf("Ljava/lang/String;", QUICK_ACTION_TYPE)
)

/**
 * Handles a quick action tap in the unread chats list.
 */
internal object UnreadChatsScreenQuickActionFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/matrix/feature/chats/unread/UnreadChatsScreen;",
    returnType = "V",
    parameters = listOf("Ljava/lang/String;", QUICK_ACTION_TYPE)
)

/**
 * Called when a chat screen is closed.
 */
internal object ChatScreenDestroyFingerprint : Fingerprint(
    definingClass = CHAT_SCREEN_TYPE,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        opcode(Opcode.INVOKE_SUPER),
        methodCall(
            definingClass = "Landroid/os/SystemClock;",
            name = "uptimeMillis"
        )
    )
)
