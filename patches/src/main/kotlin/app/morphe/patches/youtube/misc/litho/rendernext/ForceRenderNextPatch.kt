/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6685
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.litho.rendernext

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.getFreeRegisterProvider
import app.morphe.patches.shared.misc.proto.RenderNextEnablementCheckFingerprint
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.litho.filter.renderNextFilterPatch
import app.morphe.patches.youtube.misc.playservice.is_21_33_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.findInstructionIndicesReversedOrThrow
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/ForceRenderNextPatch;"

val forceRenderNextPatch = patch(
    name = "Force RenderNext",
    description = "Adds an option to draw the layout components with RenderNext instead of Litho."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        versionCheckPatch,
        // The elements that a Litho filter hides stay in Litho.
        renderNextFilterPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.MISC.addPreferences(
            SwitchPreference("morphe_force_rendernext")
        )

        // The elements of the lists, such as the feed.
        val enablementCheck = RenderNextEnablementCheckFingerprint.method
        if (enablementCheck.parameterTypes.firstOrNull() == "[B") {
            // 20.26 checks the bytes of the element.
            enablementCheck.apply {
                findInstructionIndicesReversedOrThrow(Opcode.RETURN).forEach { index ->
                    val register = getInstruction<OneRegisterInstruction>(index).registerA

                    addInstructionsAtControlFlowLabel(
                        index,
                        """
                            invoke-static { v$register }, $EXTENSION_CLASS->forceRenderNextElement(Z)Z
                            move-result v$register
                        """
                    )
                }
            }
        } else {
            // Later versions check an input stream of the bytes, in each converter of the elements.
            RenderNextEnablementCheckResultFingerprint.matchAll().forEach { match ->
                match.method.apply {
                    val index = match.instructionMatches.last().index
                    val register = getInstruction<OneRegisterInstruction>(index).registerA

                    addInstructions(
                        index + 1,
                        """
                            invoke-static { v$register }, $EXTENSION_CLASS->forceRenderNextElement(Z)Z
                            move-result v$register
                        """
                    )
                }
            }
        }

        // The elements that the app draws with RenderNext in a view of their own, such as the
        // header of the You tab. Their presentation can lack the services of RenderNext,
        // and then the element stays empty.
        RenderNextElementsViewPresenterFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.last().index
                val servicesRegister = getInstruction<OneRegisterInstruction>(index).registerA
                // The context of the view of the element.
                val contextField = it.classDef.fields.single { field ->
                    field.type == "Landroid/content/Context;"
                }
                val contextRegister = getFreeRegisterProvider(index, 1).getFreeRegister()

                addInstructionsAtControlFlowLabel(
                    index,
                    """
                        iget-object v$contextRegister, p0, $contextField
                        invoke-static { v$servicesRegister, v$contextRegister }, $EXTENSION_CLASS->getElementsServices(Ljava/lang/Object;Landroid/content/Context;)Ljava/lang/Object;
                        move-result-object v$servicesRegister
                        check-cast v$servicesRegister, Lcom/google/android/libraries/multiplatform/elements/ElementsServices;
                    """
                )
            }
        }

        // The configuration of RenderNext, the features of the drawing of the elements.
        // Each flag is turned on where it is read.
        if (is_21_33_or_greater) {
            RenderNextConfigFingerprint.method.apply {
                implementation!!.instructions.withIndex().filter { (_, instruction) ->
                    val reference = (instruction as? ReferenceInstruction)?.reference as? MethodReference
                    // A read of a flag: its id and its default value.
                    reference?.returnType == "Z" && reference.parameterTypes.takeLast(2) == listOf("J", "Z")
                }.map { (index, _) -> index }.reversed().forEach { index ->
                    val register = getInstruction<OneRegisterInstruction>(index + 1).registerA

                    addInstructions(
                        index + 2,
                        """
                            invoke-static/range { v$register .. v$register }, $EXTENSION_CLASS->forceRenderConfigFlag(Z)Z
                            move-result v$register
                        """
                    )
                }
            }
        }

        // The elements outside of the lists, such as the overlay of the Shorts player.
        RenderNextUiPresenterFingerprint.let {
            it.method.apply {
                // The width of the element, given to RenderNext. The Litho branch uses it too,
                // so it's only changed in the RenderNext branch.
                val getModeIndex = it.instructionMatches.last().index
                val widthSpecRegister = getInstruction<RegisterRangeInstruction>(getModeIndex).startRegister
                // The first parameter is the container of the element.
                val containerRegister = implementation!!.registerCount - parameters.size

                val registerProvider = getFreeRegisterProvider(getModeIndex, 2)
                val freeContainerRegister = registerProvider.getFreeRegister()
                val freeWidthSpecRegister = registerProvider.getFreeRegister()

                addInstructionsAtControlFlowLabel(
                    getModeIndex,
                    """
                        move-object/from16 v$freeContainerRegister, v$containerRegister
                        move/from16 v$freeWidthSpecRegister, v$widthSpecRegister
                        invoke-static { v$freeContainerRegister, v$freeWidthSpecRegister }, $EXTENSION_CLASS->getRenderNextUiWidthSpec(Landroid/view/ViewGroup;I)I
                        move-result v$freeWidthSpecRegister
                        move/from16 v$widthSpecRegister, v$freeWidthSpecRegister
                    """
                )

                // The flag that lets the app draw the element with RenderNext.
                val flagIndex = it.instructionMatches[1].index
                val flagRegister = getInstruction<OneRegisterInstruction>(flagIndex).registerA

                addInstructions(
                    flagIndex + 1,
                    """
                        invoke-static { v$flagRegister }, $EXTENSION_CLASS->forceRenderNextUi(Z)Z
                        move-result v$flagRegister
                    """
                )
            }
        }
    }
}
