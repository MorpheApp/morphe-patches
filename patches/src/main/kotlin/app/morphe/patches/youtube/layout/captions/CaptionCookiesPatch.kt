package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addMethod
import app.morphe.patches.shared.misc.settings.preference.InputType
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.TextPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.auth.authHookPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/captions/CaptionCookiesPatch;"

internal val captionCookiesPatch = patch(
    description = "Adds an option to set cookies in Timed Text API (Caption Data API) requests.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        authHookPatch,
    )

    execute {
        settingsMenuCaptionGroup.addAll(listOf(
            SwitchPreference("morphe_set_caption_cookies", summary = true),
            TextPreference(
                "morphe_caption_cookies",
                tag = "app.morphe.extension.youtube.settings.preference.captions.CaptionCookiesTextPreference",
                inputType = InputType.TEXT_MULTI_LINE
            ),
            NonInteractivePreference(
                key = "morphe_get_caption_cookies",
                dependency = "morphe_set_caption_cookies",
                tag = "app.morphe.extension.youtube.settings.preference.captions.GetCaptionCookiesPreference",
            )
        ))

        TimedTextUrlFingerprint.let {
            it.clearMatch() // Fingerprint is shared and indexes may no longer be correct.
            val call = it.instructionMatches.first()
            val registers = call.getInstruction<FiveRegisterInstruction>()
            val nativeBuilder = call.methodReference
            val parameters = listOf(nativeBuilder.definingClass) + nativeBuilder.parameterTypes.map(CharSequence::toString)
            it.method.apply {
                val helperMethod = it.classDef.addMethod(
                    name = "patch_buildCaptionRequest",
                    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
                    parameters = parameters,
                    returnType = nativeBuilder.returnType,
                    smali = $$"""
                            invoke-virtual { p0, p1, p2, p3 }, $$nativeBuilder
                            move-result-object v2
                            invoke-static { p1 }, $$EXTENSION_CLASS->getCookiesForRequest(Ljava/lang/String;)Ljava/lang/String;
                            move-result-object v1
                            if-eqz v1, :disabled

                            # Set Cookie.
                            const-string v0, "Cookie"
                            invoke-virtual { v2, v0, v1 }, Lorg/chromium/net/UrlRequest$Builder;->addHeader(Ljava/lang/String;Ljava/lang/String;)Lorg/chromium/net/UrlRequest$Builder;

                            # Set User-Agent.
                            const-string v0, "User-Agent"
                            invoke-static { }, $$EXTENSION_CLASS->getUserAgent()Ljava/lang/String;
                            move-result-object v1

                            # Set Header.
                            invoke-virtual { v2, v0, v1 }, Lorg/chromium/net/UrlRequest$Builder;->addHeader(Ljava/lang/String;Ljava/lang/String;)Lorg/chromium/net/UrlRequest$Builder;

                            :disabled
                            return-object v2
                        """
                )

                replaceInstruction(
                    call.index,
                    "invoke-static { v${registers.registerC}, v${registers.registerD}, " +
                            "v${registers.registerE}, v${registers.registerF} }, $helperMethod"
                )
            }
        }
    }
}
