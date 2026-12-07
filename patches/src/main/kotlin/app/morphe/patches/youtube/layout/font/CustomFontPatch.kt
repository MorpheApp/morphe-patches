/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3579
 * https://github.com/MorpheApp/morphe-patches/pull/3673
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.font

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.findFreeRegister
import app.morphe.patches.shared.layout.font.EXTENSION_CLASS
import app.morphe.patches.shared.layout.font.baseCustomFontPatch
import app.morphe.patches.youtube.misc.extension.hooks.YouTubeApplicationInitFingerprint
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_21_32_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction

@Suppress("unused")
val customFontPatch = baseCustomFontPatch(
    preferenceScreen = PreferenceScreen.APPEARANCE,
    applicationInitFingerprint = YouTubeApplicationInitFingerprint,
    block = {
        dependsOn(
            sharedExtensionPatch,
            settingsPatch,
            versionCheckPatch,
        )

        compatibleWith(COMPATIBILITY_YOUTUBE)
    },
    executeBlock = {
        // Typeface registry does not exist before 21.32.
        if (is_21_32_or_greater) {
            TypefaceRegistryFingerprint.let {
                it.method.apply {
                    val index = it.instructionMatches.first().index
                    val call = getInstruction<FiveRegisterInstruction>(index)
                    val weightRegister = call.registerE
                    val styleRegister = call.registerF
                    val resultRegister = getInstruction<OneRegisterInstruction>(index + 1).registerA

                    val fontNameIndex = it.instructionMatches.last().index
                    val fontNameMethod = getInstruction<ReferenceInstruction>(fontNameIndex).reference
                    val fontTypeRegister = getInstruction<FiveRegisterInstruction>(fontNameIndex).registerC
                    if (resultRegister in listOf(weightRegister, styleRegister, fontTypeRegister)) {
                        throw PatchException("Font provider result overwrites a parameter register")
                    }
                    val fontNameRegister = findFreeRegister(
                        index + 2,
                        resultRegister,
                        weightRegister,
                        styleRegister,
                        fontTypeRegister
                    )

                    addInstructions(
                        index + 2,
                        """
                            invoke-static { v$fontTypeRegister }, $fontNameMethod
                            move-result-object v$fontNameRegister
                            invoke-static { v$resultRegister, v$fontNameRegister, v$weightRegister, v$styleRegister }, $EXTENSION_CLASS->getCustomTypeface(Landroid/graphics/Typeface;Ljava/lang/String;II)Landroid/graphics/Typeface;
                            move-result-object v$resultRegister
                        """
                    )
                }
            }
        }
    }
)
