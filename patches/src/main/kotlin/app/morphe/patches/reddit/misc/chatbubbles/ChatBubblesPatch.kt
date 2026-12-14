/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6426
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.misc.chatbubbles

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resource.resourceId
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_45_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import java.util.logging.Logger

private const val QUICK_ACTION_PIN_TYPE =
    "Lcom/reddit/matrix/feature/chats/actions/QuickActionType\$Pin;"
private const val MAIN_ACTIVITY_NAME = "com.reddit.launch.main.MainActivity"
private const val BUBBLE_ACTIVITY_NAME = "app.morphe.extension.reddit.patches.ChatBubbleActivity"

@Suppress("unused")
val chatBubblesPatch = patch(
    name = "Chat bubbles",
    description = "Adds an option to open a chat in a floating bubble from the long-press menu of a chat. " +
        "This patch works with Reddit 2026.45.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        if (!is_2026_45_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning(
                "'Chat bubbles' requires Reddit 2026.45.0 or newer"
            )
        }

        ChatQuickActionsSheetConstructorFingerprint.let {
            val iputMatch = it.instructionMatches.last()
            val listRegister = iputMatch.getInstruction<TwoRegisterInstruction>().registerA
            val field = iputMatch.fieldReference

            // Pin has no own constructor; instantiate a second Pin to identify the bubble action by reference.
            it.method.addInstructions(
                iputMatch.index + 1,
                """
                    new-instance t0, $QUICK_ACTION_PIN_TYPE
                    invoke-direct { t0 }, Ljava/lang/Object;-><init>()V
                    invoke-static { v$listRegister, t0 }, $EXTENSION_CLASS->addBubbleAction(Ljava/util/ArrayList;Ljava/lang/Object;)Ljava/util/ArrayList;
                    move-result-object v$listRegister
                    iput-object v$listRegister, p0, $field
                """
            )
        }

        ChatQuickActionLabelFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p0 }, $EXTENSION_CLASS->getActionLabel(Ljava/lang/Object;)Ljava/lang/String;
                move-result-object t0
                if-eqz t0, :original
                return-object t0
                :original
                nop
            """
        )

        ChatQuickActionIconFingerprint.method.let { iconMethod ->
            val iconType = iconMethod.returnType
            val iconConstructor = IconConstructorFingerprint.match(classDefBy(iconType)).originalMethod
            val iconExternalId = resourceId(ResourceType.DRAWABLE, "icon_external").toInt()

            iconMethod.addInstructions(
                0,
                """
                    invoke-static { p0 }, $EXTENSION_CLASS->isBubbleAction(Ljava/lang/Object;)Z
                    move-result v0
                    if-eqz v0, :original
                    new-instance v0, $iconType
                    const-wide v1, 0x1400000014L
                    const v3, 0x${Integer.toHexString(iconExternalId)}
                    const/4 p2, 0x1
                    invoke-direct { v0, v1, v2, v3, p2 }, $iconConstructor
                    return-object v0
                    :original
                    nop
                """
            )
        }

        hookQuickActionTap(ChatsScreenQuickActionFingerprint.method)
        hookQuickActionTap(UnreadChatsScreenQuickActionFingerprint.method)

        val activityGetter = ChatScreenPermissionResultFingerprint.instructionMatches[1].methodReference
        ChatScreenDestroyFingerprint.method.addInstructions(
            0,
            """
                invoke-virtual { p0 }, $activityGetter
                move-result-object t0
                invoke-static { t0 }, $EXTENSION_CLASS->onChatScreenClosed(Landroid/app/Activity;)V
            """
        )

        val matrixChatMethod = MatrixChatIntentFingerprint.originalMethod
        ChatBubbleIntentStubFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p0, p1 }, $matrixChatMethod
                move-result-object p0
                return-object p0
            """
        )

        MainActivityConstructorFingerprint.classDef.apply {
            setAccessFlags(accessFlags and AccessFlags.FINAL.value.inv())
        }
        ChatBubbleActivityConstructorFingerprint.let {
            it.classDef.setSuperClass(MAIN_ACTIVITY_TYPE)
            it.method.replaceInstruction(
                it.instructionMatches.first().index,
                "invoke-direct { p0 }, $MAIN_ACTIVITY_TYPE-><init>()V"
            )
        }

        configureManifest()

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}

private fun hookQuickActionTap(method: MutableMethod) {
    method.addInstructions(
        0,
        """
            invoke-static { p1, p2 }, $EXTENSION_CLASS->onQuickAction(Ljava/lang/String;Ljava/lang/Object;)Z
            move-result t0
            if-eqz t0, :original
            return-void
            :original
            nop
        """
    )
}

private fun configureManifest() {
    resourceXml("AndroidManifest.xml").use { manifest ->
        val application = manifest.elements("application").first()
        val mainActivity = application.elements("activity").first {
            it.attribute("android:name") == MAIN_ACTIVITY_NAME
        }

        // MainActivity is singleTop, so bubble launches need a dedicated activity with documentLaunchMode=always.
        application.appendChild("activity") {
            setAttribute("android:name", BUBBLE_ACTIVITY_NAME)
            setAttribute("android:exported", "false")
            setAttribute("android:resizeableActivity", "true")
            setAttribute("android:allowEmbedded", "true")
            setAttribute("android:documentLaunchMode", "always")
            for (attr in listOf("android:theme", "android:configChanges", "android:windowSoftInputMode")) {
                mainActivity.attribute(attr)?.let { setAttribute(attr, it) }
            }
        }
    }
}
