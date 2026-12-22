package app.morphe.patches.youtube.misc.debugging

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patches.shared.misc.debugging.enableDebuggingPatch
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.litho.rendernext.forceRenderNextPatch
import app.morphe.patches.youtube.misc.litho.rendernext.hookRenderNextLayout
import app.morphe.patches.youtube.misc.litho.rendernext.renderNextHookPatch
import app.morphe.patches.youtube.misc.playservice.is_20_40_or_greater
import app.morphe.patches.youtube.misc.playservice.is_20_41_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_35_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_42_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.shared.PushNotificationReceivedFingerprint

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/SavePushNotificationsPatch;"

private const val EXTENSION_RENDER_NEXT_LOGGING_CLASS =
    "Lapp/morphe/extension/youtube/patches/RenderNextLoggingPatch;"

val enableDebuggingPatch = enableDebuggingPatch(
    block = {
        dependsOn(
            sharedExtensionPatch,
            settingsPatch,
            versionCheckPatch,
            renderNextHookPatch,
            forceRenderNextPatch
        )

        compatibleWith(COMPATIBILITY_YOUTUBE)

        // Done in finalize, so notifications are saved before the hooks
        // of other patches can hide them.
        finalize {
            PushNotificationReceivedFingerprint.method.addInstruction(
                0,
                "invoke-static { p2 }, $EXTENSION_CLASS->savePushNotification(Lcom/google/protobuf/MessageLite;)V"
            )
        }
    },
    executeBlock = {
        hookRenderNextLayout("$EXTENSION_RENDER_NEXT_LOGGING_CLASS->onRenderNextLayout(Landroid/view/ViewGroup;)V")
    },
    hookIndexedBooleanFeatureFlag = { is_21_42_or_greater },
    hookStringFeatureFlag = { true },
    // 20.40 has changes not worth supporting.
    hookLongFeatureFlag = { !is_20_40_or_greater || is_20_41_or_greater},
    hookDoubleFeatureFlag = { !is_20_40_or_greater || is_20_41_or_greater},
    hookHotFeatureFlags = { is_21_35_or_greater },
    preferenceScreen = PreferenceScreen.MISC,
    additionalDebugPreferences = listOf(
        ListPreference("morphe_debug_litho"),
        SwitchPreference("morphe_debug_render_next", summary = true),
        SwitchPreference("morphe_debug_save_push_notifications", summary = true),
        NonInteractivePreference(
            "morphe_debug_saved_push_notifications",
            tag = "app.morphe.extension.youtube.settings.preference.SavedPushNotificationsPreference",
            selectable = true
        )
    )
)
