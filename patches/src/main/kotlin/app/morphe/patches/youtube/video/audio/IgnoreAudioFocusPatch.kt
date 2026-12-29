/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.video.audio

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction35c
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference

private const val EXTENSION_CLASS_DESCRIPTOR =
    "Lapp/morphe/extension/youtube/patches/IgnoreAudioFocusPatch;"
private const val TRAMPOLINE_METHOD_NAME = "patch_ignoreOrRequestAudioFocus"

@Suppress("unused")
val ignoreAudioFocusPatch = patch(
    name = "Ignore audio focus",
    description = "Adds an option to ignore Android audio focus so YouTube can play alongside other audio or recording apps."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.VIDEO_AUDIO.addPreferences(
            SwitchPreference("morphe_ignore_audio_focus", summary = true)
        )

        // Ignore audio focus changes after the casting guard so casting still abandons focus.
        AudioFocusChangeListenerFingerprint.let {
            val returnIndex = it.instructionMatches[1].index
            it.method.addInstructions(
                returnIndex + 1,
                """
                    invoke-static { }, $EXTENSION_CLASS_DESCRIPTOR->ignoreAudioFocus()Z
                    move-result t0
                    if-eqz t0, :audio_focus_enabled
                    return-void
                    :audio_focus_enabled
                    nop
                """
            )
        }

        // Redirect requestAudioFocus to a private static trampoline so argument registers
        // at the call site are never clobbered when arg and move-result share a register.
        PlaybackAudioFocusRequestFingerprint.let {
            val requestClass = it.classDef
            val requestMethod = it.method
            val invokeIndex = it.instructionMatches[1].index
            val invokeInsn = requestMethod.getInstruction<FiveRegisterInstruction>(invokeIndex)
            val origRef = (invokeInsn as ReferenceInstruction).reference as MethodReference
            val paramTypes = origRef.parameterTypes.map { type -> type.toString() }

            val trampolineMethod = ImmutableMethod(
                requestClass.type,
                TRAMPOLINE_METHOD_NAME,
                paramTypes.map { type -> ImmutableMethodParameter(type, null, null) },
                origRef.returnType,
                AccessFlags.PRIVATE.value or AccessFlags.STATIC.value,
                null,
                null,
                ImmutableMethodImplementation(3, emptyList(), null, null)
            ).toMutable()

            trampolineMethod.addInstructions(
                0,
                """
                    invoke-static { }, $EXTENSION_CLASS_DESCRIPTOR->ignoreAudioFocus()Z
                    move-result v0
                    if-eqz v0, :call_orig
                    const/4 v0, 0x1
                    return v0
                    :call_orig
                    invoke-static { p0, p1 }, ${origRef.definingClass}->${origRef.name}(${paramTypes.joinToString("")})${origRef.returnType}
                    move-result v0
                    return v0
                """
            )
            requestClass.methods.add(trampolineMethod)

            val trampolineRef = ImmutableMethodReference(
                requestClass.type,
                TRAMPOLINE_METHOD_NAME,
                origRef.parameterTypes,
                origRef.returnType
            )
            requestMethod.replaceInstruction(
                invokeIndex,
                BuilderInstruction35c(
                    Opcode.INVOKE_STATIC,
                    invokeInsn.registerCount,
                    invokeInsn.registerC,
                    invokeInsn.registerD,
                    invokeInsn.registerE,
                    invokeInsn.registerF,
                    invokeInsn.registerG,
                    trampolineRef
                )
            )
        }
    }
}
