package app.morphe.patches.youtube.misc.links

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.matchAllMethodIndicesForEach
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_20_51_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.indexOfFirstInstructionReversedOrThrow
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/OpenLinksExternallyPatch;"

val openLinksExternallyPatch = patch(
    name = "Open links externally",
    description = "Adds an option to always open links in your browser instead of with the in-app browser.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        versionCheckPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.PRIVACY.addPreferences(
            SwitchPreference("morphe_external_browser", summary = true),
        )

        CustomTabsServiceActionFingerprint.matchAllMethodIndicesForEach { index ->
            val register = getInstruction<OneRegisterInstruction>(index).registerA

            addInstructions(
                index + 1,
                """
                    invoke-static { v$register }, $EXTENSION_CLASS->getIntent(Ljava/lang/String;)Ljava/lang/String;
                    move-result-object v$register
                """
            )
        }

        if (is_20_51_or_greater) {
            // The app method that opens a link with the default browser, false if there is none.
            val openInBrowserMethod = DescriptionAndPostUriFingerprint.method

            ShowWebViewBrowserFingerprint.let {
                it.method.apply {
                    // The renderer is null checked right before the log of the missing renderer.
                    val nullCheckIndex = indexOfFirstInstructionReversedOrThrow(
                        it.instructionMatches.first().index, Opcode.IF_NEZ
                    )
                    val rendererRegister = getInstruction<OneRegisterInstruction>(nullCheckIndex).registerA

                    addInstructionsAtControlFlowLabel(
                        nullCheckIndex,
                        """
                            invoke-static/range { v$rendererRegister .. v$rendererRegister }, $EXTENSION_CLASS->getInAppBrowserLink(Lcom/google/protobuf/MessageLite;)Landroid/net/Uri;
                            move-result-object t0
                            if-eqz t0, :in_app_browser
                            invoke-static { }, Lapp/morphe/extension/shared/Utils;->getContext()Landroid/content/Context;
                            move-result-object t1
                            invoke-static { t1, t0 }, $openInBrowserMethod
                            move-result t0
                            if-eqz t0, :in_app_browser
                            return-void
                            :in_app_browser
                            nop
                        """
                    )
                }
            }
        }
    }
}
