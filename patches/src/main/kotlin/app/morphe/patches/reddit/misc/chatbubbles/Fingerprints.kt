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
internal const val MAIN_ACTIVITY_TYPE = "Lcom/reddit/launch/main/MainActivity;"
internal const val BUBBLE_ACTIVITY_TYPE =
    "Lapp/morphe/extension/reddit/patches/ChatBubbleActivity;"
internal const val QUICK_ACTION_TYPE =
    "Lcom/reddit/matrix/feature/chats/actions/QuickActionType;"
private const val CHAT_SCREEN_TYPE = "Lcom/reddit/matrix/feature/chat/ChatScreen;"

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

internal object ChatQuickActionLabelFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "Ljava/lang/String;",
    parameters = listOf(QUICK_ACTION_TYPE, "L"),
    filters = listOf(
        resourceLiteral(ResourceType.STRING, "matrix_chats_mute"),
        resourceLiteral(ResourceType.STRING, "matrix_chats_pin")
    )
)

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

internal object IconConstructorFingerprint : Fingerprint(
    name = "<init>",
    returnType = "V",
    parameters = listOf("J", "I", "Z")
)

internal object ChatsScreenQuickActionFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/matrix/feature/chats/ChatsScreen;",
    returnType = "V",
    parameters = listOf("Ljava/lang/String;", QUICK_ACTION_TYPE)
)

internal object UnreadChatsScreenQuickActionFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/matrix/feature/chats/unread/UnreadChatsScreen;",
    returnType = "V",
    parameters = listOf("Ljava/lang/String;", QUICK_ACTION_TYPE)
)

internal object ChatScreenPermissionResultFingerprint : Fingerprint(
    definingClass = CHAT_SCREEN_TYPE,
    returnType = "V",
    parameters = listOf("I", "[Ljava/lang/String;", "[I"),
    filters = listOf(
        string("arg_image_selection_state"),
        methodCall(
            returnType = "Landroid/app/Activity;",
            parameters = listOf()
        ),
        fieldAccess(
            definingClass = "Lcom/reddit/screen/util/PermissionUtil\$Permission;",
            name = "STORAGE"
        )
    )
)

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

internal object MatrixChatIntentFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/matrix/deeplink/MatrixDeepLinkModule;",
    name = "matrixChat",
    isStatic = true,
    parameters = listOf("Landroid/content/Context;", "Landroid/os/Bundle;"),
    returnType = "Landroid/content/Intent;"
)

internal object MainActivityConstructorFingerprint : Fingerprint(
    definingClass = MAIN_ACTIVITY_TYPE,
    name = "<init>",
    parameters = listOf()
)

internal object ChatBubbleActivityConstructorFingerprint : Fingerprint(
    definingClass = BUBBLE_ACTIVITY_TYPE,
    name = "<init>",
    filters = listOf(
        methodCall(
            definingClass = "Landroid/app/Activity;",
            name = "<init>"
        )
    )
)

internal object ChatBubbleIntentStubFingerprint : Fingerprint(
    definingClass = EXTENSION_CLASS,
    name = "createMatrixChatIntent"
)
