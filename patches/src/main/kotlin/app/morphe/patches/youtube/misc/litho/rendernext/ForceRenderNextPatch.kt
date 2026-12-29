/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6685
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.litho.rendernext

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.getReference
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.litho.filter.renderNextFilterPatch
import app.morphe.patches.youtube.misc.playservice.is_21_50_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.util.indexOfFirstInstructionReversed
import app.morphe.util.insertLiteralOverride
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/ForceRenderNextPatch;"

private const val EXTENSION_ELEMENTS_SERVICES_DECORATOR_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/ForceRenderNextPatch$ElementsServicesDecoratorInterface;"

/**
 * The flag of RenderNext that draws the texts with a paragraph of native code.
 */
private const val TEXT_ENGINE_FLAG = 45900114L

val forceRenderNextPatch = patch(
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
        // Forcing RenderNext is more stable with the latest versions than with the earlier ones.
        if (!is_21_50_or_greater) {
            return@execute
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)

        // The elements of the lists, such as the feed.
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

        // The elements that the app draws with RenderNext in a view of their own, such as the
        // headers of the You tab and of the channels. Their presentation can lack the services
        // of RenderNext, and then the element stays empty.
        RenderNextElementsViewPresenterFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.last().index
                val servicesRegister = getInstruction<OneRegisterInstruction>(index).registerA
                // The context of the view of the element.
                val contextField = it.classDef.fields.single { field ->
                    field.type == "Landroid/content/Context;"
                }

                addInstructionsAtControlFlowLabel(
                    index,
                    """
                        iget-object t0, p0, $contextField
                        invoke-static { v$servicesRegister, t0 }, $EXTENSION_CLASS->getElementsServices(Ljava/lang/Object;Landroid/content/Context;)Ljava/lang/Object;
                        move-result-object v$servicesRegister
                        check-cast v$servicesRegister, Lcom/google/android/libraries/multiplatform/elements/ElementsServices;
                    """
                )
            }
        }

        // The lists give the services to their elements with a decorator, which is created with the
        // list and before any element is presented.
        ElementsServicesDecoratorConstructorFingerprint.let {
            val supplierMatch = it.instructionMatches.first()
            val getServicesMethod = RenderNextElementsViewPresenterFingerprint
                .instructionMatches.first().methodReference

            it.classDef.addPatchInterface(
                EXTENSION_ELEMENTS_SERVICES_DECORATOR_INTERFACE,
                "patch_getElementsServices",
                """
                    iget-object v0, p0, ${supplierMatch.fieldReference}
                    invoke-interface { v0 }, $getServicesMethod
                    move-result-object v0
                    return-object v0
                """
            )

            it.method.addInstruction(
                supplierMatch.index + 1,
                "invoke-static { p0 }, $EXTENSION_CLASS->" +
                        "setElementsServicesDecorator($EXTENSION_ELEMENTS_SERVICES_DECORATOR_INTERFACE)V"
            )
        }

        // The configuration of RenderNext, the features of the drawing of the elements.
        // Each flag is turned on where it is read, but the flag that draws the texts with a paragraph
        // of native code, which is turned off: the paragraph is released once laid out, and the
        // patches can't read or replace these texts, such as the likes and the views of the videos,
        // the titles of DeArrow and the dislikes of the player.
        RenderNextConfigFingerprint.method.apply {
            implementation!!.instructions.withIndex().filter { (_, instruction) ->
                val reference = (instruction as? ReferenceInstruction)?.reference as? MethodReference
                // A read of a flag: its id and its default value.
                reference?.returnType == "Z" && reference.parameterTypes.takeLast(2) == listOf("J", "Z")
            }.map { (index, _) -> index }.reversed().forEach { index ->
                val instruction = getInstruction(index)
                // The register of the id of the flag, before the one of the default value.
                val flagRegister = when (instruction) {
                    is RegisterRangeInstruction -> instruction.startRegister + instruction.registerCount - 3
                    else -> (instruction as FiveRegisterInstruction).let {
                        listOf(it.registerC, it.registerD, it.registerE, it.registerF, it.registerG)[it.registerCount - 3]
                    }
                }
                val flagIndex = indexOfFirstInstructionReversed(index) {
                    this is WideLiteralInstruction && (this as OneRegisterInstruction).registerA == flagRegister
                }
                val isTextEngineFlag = flagIndex >= 0 &&
                        getInstruction<WideLiteralInstruction>(flagIndex).wideLiteral == TEXT_ENGINE_FLAG
                val register = getInstruction<OneRegisterInstruction>(index + 1).registerA

                addInstructions(
                    index + 2,
                    """
                        invoke-static { v$register }, $EXTENSION_CLASS->${
                            if (isTextEngineFlag) "disableRenderTextEngineFlag" else "forceRenderConfigFlag"
                        }(Z)Z
                        move-result v$register
                    """
                )
            }
        }

        // Some lists, such as the menu of the player, have no presenter for the elements drawn
        // with RenderNext, and draw them as an empty space. These lists are given the presenter
        // of the other lists, as the app does when it draws these lists with RenderNext.
        val renderNextElementClass = HybridElementPresenterFingerprint.instructionMatches.first()
            .instruction.getReference<TypeReference>()!!.type

        PresenterViewPoolConstructorFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.first().index + 1
                val firstMapRegister = implementation!!.registerCount - parameters.size

                addInstructions(
                    index,
                    """
                        const-class t0, $renderNextElementClass
                        invoke-static { v$firstMapRegister, v${firstMapRegister + 1}, t0 }, $EXTENSION_CLASS->setRenderNextPresenterProvider(Ljava/util/Map;Ljava/util/Map;Ljava/lang/Class;)V
                    """
                )
            }
        }

        val registerFactoryMethod = RegisterPresenterFactoryFingerprint.method
        val providerFactoryMethod = ProviderPresenterFactoryFingerprint.method
        val factoryClass = providerFactoryMethod.definingClass
        val providerType = providerFactoryMethod.implementation!!.instructions.first()
            .getReference<FieldReference>()!!.type

        PresenterViewTypeFingerprint.let {
            it.method.apply {
                val viewTypesIndex = it.instructionMatches.first().index
                val viewTypesInstruction = getInstruction<TwoRegisterInstruction>(viewTypesIndex)
                val registryRegister = viewTypesInstruction.registerB
                val classRegister = getInstruction<FiveRegisterInstruction>(viewTypesIndex + 1).registerD

                addInstructionsAtControlFlowLabel(
                    viewTypesIndex,
                    """
                        iget-object t0, v$registryRegister, ${viewTypesInstruction.getReference<FieldReference>()}
                        const-class t1, $renderNextElementClass
                        invoke-static { t0, v$classRegister, t1 }, $EXTENSION_CLASS->getMissingRenderNextPresenterProvider(Ljava/util/Map;Ljava/lang/Class;Ljava/lang/Class;)Ljava/lang/Object;
                        move-result-object t0
                        if-eqz t0, :has_presenter
                        check-cast t0, $providerType
                        new-instance t1, $factoryClass
                        invoke-direct { t1, t0 }, $factoryClass-><init>($providerType)V
                        invoke-virtual { v$registryRegister, v$classRegister, t1 }, $registerFactoryMethod
                        :has_presenter
                        nop
                    """
                )
            }
        }

        // The images are loaded with the application context, which has no theme of the app. The color
        // of a tinted icon, such as the one of a like notification, is of the theme, and the app
        // crashes without it.
        ImageSourceTintFingerprint.let {
            it.method.apply {
                val index = it.instructionMatches.first().index
                val contextRegister = getInstruction<FiveRegisterInstruction>(index).registerC

                addInstructionsAtControlFlowLabel(
                    index,
                    """
                        invoke-static { v$contextRegister }, $EXTENSION_CLASS->getThemedContext(Landroid/content/Context;)Landroid/content/Context;
                        move-result-object v$contextRegister
                    """
                )
            }
        }

        // A touch can remove a touch listener of a list, but the lists read the number of listeners only
        // once before the loop that calls them, and the app crashes. Read the number again each time.
        RecyclerViewItemTouchListenersFingerprint.matchAll().forEach { match ->
            match.method.apply {
                val listRegister = getInstruction<FiveRegisterInstruction>(
                    match.instructionMatches.first().index
                ).registerC
                val loopIndex = match.instructionMatches[2].index
                val sizeRegister = getInstruction<TwoRegisterInstruction>(loopIndex).registerB

                addInstructionsAtControlFlowLabel(
                    loopIndex,
                    """
                        invoke-virtual { v$listRegister }, Ljava/util/ArrayList;->size()I
                        move-result v$sizeRegister
                    """
                )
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

                addInstructionsAtControlFlowLabel(
                    getModeIndex,
                    """
                        move-object/from16 t0, v$containerRegister
                        move/from16 t1, v$widthSpecRegister
                        invoke-static { t0, t1 }, $EXTENSION_CLASS->getRenderNextUiWidthSpec(Landroid/view/ViewGroup;I)I
                        move-result t1
                        move/from16 v$widthSpecRegister, t1
                    """
                )
            }
        }

        // The flags are turned on where they are defined, as the Shorts player also reads them
        // to keep its overlay.
        listOf(
            RenderNextUIFeatureFlagFingerprint,
            RenderNextShortsOverlayFeatureFlagFingerprint
        ).forEach {
            it.method.insertLiteralOverride(
                it.instructionMatches.first().index,
                "$EXTENSION_CLASS->forceRenderNextUi(Z)Z"
            )
        }
    }
}
