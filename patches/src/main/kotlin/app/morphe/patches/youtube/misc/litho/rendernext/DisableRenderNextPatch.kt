/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.misc.litho.rendernext

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.getFreeRegisterProvider
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.returnEarly
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.fix.imagegradient.fixImageGradientEdgesPatch
import app.morphe.patches.youtube.misc.playservice.is_20_29_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_30_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_35_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_46_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_49_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.util.indexOfFirstInstructionReversedOrThrow
import app.morphe.util.insertLiteralOverride
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/DisableRenderNextPatch;"

/**
 * RenderNext (ElementsView) is a Google UI library alternative to Litho, enabled by some A/B tests.
 * Items rendered with it are not seen by the Litho filters and hooks, so it's disabled,
 * except for the elements styled with CSS that Litho cannot style, which keep the server choice.
 */
val disableRenderNextPatch = patch(
    description = "Disables RenderNext, so the app is rendered with Litho.",
) {
    dependsOn(
        sharedExtensionPatch,
        versionCheckPatch,
        // Litho does not draw some images as RenderNext does.
        fixImageGradientEdgesPatch
    )

    execute {
        // Do not provide ElementsServices to the section list, required to convert Litho components.
        // The flag is inlined in 21.30+, so it's overridden only where the section list uses it.
        // 21.49+ never provides ElementsServices to the section list.
        if (!is_21_49_or_greater) {
            (if (is_21_30_or_greater) {
                RenderNextPresentContextFeatureFlagFingerprint
            } else {
                RenderNextFeatureFlagFingerprint
            }).let {
                it.method.insertLiteralOverride(
                    it.instructionMatches.first().index,
                    false
                )
            }
        }

        // Do not present elements with RenderNext, even if the server enables it.
        // An element is RenderNext if the enablement check of its proto
        // or the RenderNext field of its config is true.
        // The elements styled with CSS keep the check, as Litho cannot style them, and they are
        // presented with RenderNext as the stock app does. The other elements are checked as an empty
        // element, so they are never RenderNext. Some versions, such as 20.51 and 21.45, pass the bytes
        // of the element to the check, the others a proto reader created from the bytes.
        val checksBytes = RenderNextEnablementCheckFingerprint.method.parameterTypes.first() == "[B"
        (if (checksBytes) {
            RenderNextEnablementCheckBytesCallerFingerprint
        } else {
            RenderNextEnablementCheckCallerFingerprint
        }).matchAll().forEach {
            it.method.apply {
                val index = it.instructionMatches.first().index
                val register = if (checksBytes) {
                    getInstruction<FiveRegisterInstruction>(index).registerC
                } else {
                    getInstruction<TwoRegisterInstruction>(index).registerB
                }

                addInstructions(
                    index,
                    """
                        invoke-static { v$register }, $EXTENSION_CLASS->getRenderNextCheckElement([B)[B
                        move-result-object v$register
                    """
                )
            }
        }

        // Every read of the config field decides if an element is RenderNext,
        // and the field is kept only for the elements styled with CSS.
        val configType = RenderNextConfigFieldFingerprint.instructionMatches.first().fieldReference!!.definingClass
        RenderNextConfigFieldReadFingerprint.matchAll().forEach {
            it.method.apply {
                val readIndex = it.instructionMatches.first().index
                val readInstruction = getInstruction<TwoRegisterInstruction>(readIndex)
                val renderNextRegister = readInstruction.registerA

                // The element the config is read from. Its register can be reused for the config,
                // and then the element is kept in a free register until the field is read.
                val configIndex = indexOfFirstInstructionReversedOrThrow(readIndex) {
                    opcode == Opcode.IGET_OBJECT && getReference<FieldReference>()?.type == configType
                }
                val elementRegister = getInstruction<TwoRegisterInstruction>(configIndex).registerB
                val written = implementation!!.instructions.subList(configIndex, readIndex + 1)
                    .filter { instruction -> instruction.opcode.setsRegister() }
                    .map { instruction -> (instruction as OneRegisterInstruction).registerA }
                val keptElementRegister = if (elementRegister in written) {
                    getFreeRegisterProvider(configIndex, 1, written + elementRegister).getFreeRegister4Bit()
                } else {
                    elementRegister
                }

                addInstructions(
                    readIndex + 1,
                    """
                        invoke-static { v$renderNextRegister, v$keptElementRegister }, $EXTENSION_CLASS->isRenderNextConfigEnabled(ZLjava/lang/Object;)Z
                        move-result v$renderNextRegister
                    """
                )
                if (keptElementRegister != elementRegister) {
                    addInstruction(
                        configIndex,
                        "move-object/from16 v$keptElementRegister, v$elementRegister"
                    )
                }
            }
        }

        if (is_20_29_or_greater && !is_21_49_or_greater) {
            // Do not convert Litho components to RenderNext.
            // 21.49+ no longer converts them.
            RenderNextTemplateCheckFingerprint.method.returnEarly(false)
        }

        if (is_21_35_or_greater) {
            // Do not open the Home with the page fragment, which renders the whole page with RenderNext
            // if the server sends it as an element. The Home is opened with the browse fragment instead.
            PageFragmentRouteFingerprint.let {
                it.method.insertLiteralOverride(
                    it.instructionMatches[1].index,
                    false
                )
            }
        }

        if (is_21_46_or_greater) {
            // Do not send the Elements runtime metadata with the requests. With it, the server sends
            // elements materialized by the app from a component template, which can style them with
            // CSS that Litho cannot style.
            ElementsRuntimeMetadataFingerprint.let {
                it.method.insertLiteralOverride(
                    it.instructionMatches.first().index,
                    false
                )
            }
        }
    }
}
