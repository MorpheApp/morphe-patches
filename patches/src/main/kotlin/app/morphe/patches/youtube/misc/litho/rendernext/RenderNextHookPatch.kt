/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.litho.rendernext

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.findRegisterSource
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.shared.misc.litho.context.EXTENSION_CONTEXT_INTERFACE
import app.morphe.patches.shared.misc.litho.hosts.lithoHostsPatch
import app.morphe.patches.shared.misc.proto.ParsedMessageEncodeFingerprint
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_20_51_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_13_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_17_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_23_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_28_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_32_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_42_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_43_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.indexOfFirstInstructionOrThrow
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/shared/patches/RenderNextElementsPatch;"

private const val EXTENSION_PAINT_UNITS_INTERFACE =
    $$"Lapp/morphe/extension/shared/patches/RenderNextElementsPatch$PaintUnitsInterface;"

private const val EXTENSION_PAINT_UNIT_INTERFACE =
    $$"Lapp/morphe/extension/shared/patches/RenderNextElementsPatch$PaintUnitInterface;"

private const val EXTENSION_IMAGE_PAINT_UNIT_INTERFACE =
    $$"Lapp/morphe/extension/shared/patches/RenderNextElementsPatch$ImagePaintUnitInterface;"

private const val EXTENSION_ANIMATION_PAINT_UNIT_INTERFACE =
    $$"Lapp/morphe/extension/shared/patches/RenderNextElementsPatch$AnimationPaintUnitInterface;"

private const val EXTENSION_NODE_VIEW_INTERFACE =
    $$"Lapp/morphe/extension/shared/patches/RenderNextElementsPatch$NodeViewInterface;"

private const val EXTENSION_SINGLE_PAINT_UNIT_INTERFACE =
    $$"Lapp/morphe/extension/shared/patches/RenderNextElementsPatch$SinglePaintUnitInterface;"

private const val EXTENSION_BACKGROUND_PAINT_UNIT_INTERFACE =
    $$"Lapp/morphe/extension/shared/patches/RenderNextElementsPatch$BackgroundPaintUnitInterface;"

private const val EXTENSION_PAINT_UNIT_LAYER_INTERFACE =
    $$"Lapp/morphe/extension/shared/patches/RenderNextElementsPatch$PaintUnitLayerInterface;"

private const val EXTENSION_NODE_TREE_PROCESSOR_INTERFACE =
    $$"Lapp/morphe/extension/shared/patches/RenderNextElementsPatch$NodeTreeProcessorInterface;"

private const val EXTENSION_ROOT_VIEW_INTERFACE =
    $$"Lapp/morphe/extension/shared/patches/RenderNextElementsPatch$RootViewInterface;"

private const val EXTENSION_PARSED_MESSAGE_INTERFACE =
    $$"Lapp/morphe/extension/shared/patches/RenderNextElementsPatch$ParsedMessageInterface;"

private const val EXTENSION_TEXT_PAINT_UNIT_INTERFACE =
    $$"Lapp/morphe/extension/shared/patches/RenderNextElementsPatch$TextPaintUnitInterface;"

/**
 * Lets the extension read the texts drawn by the views of the app, which are rendered either
 * with Litho or with RenderNext. RenderNext draws the texts and images as paint units of the views.
 */
val renderNextHookPatch = patch(
    description = "Adds support to read the texts and paint units drawn by RenderNext views."
) {
    dependsOn(
        sharedExtensionPatch,
        versionCheckPatch,
        lithoHostsPatch
    )

    execute {
        PaintUnitOwnerOnDrawFingerprint.matchAll().forEach {
            it.classDef.addPatchInterface(
                EXTENSION_PAINT_UNITS_INTERFACE,
                "patch_getPaintUnits",
                it.instructionMatches.first().fieldReference
            )
        }

        // Some node views draw a single paint unit of their own after their other paint units.
        // 20.26 has no such views.
        if (is_20_51_or_greater) {
            SinglePaintUnitOwnerOnDrawFingerprint.matchAll().forEach {
                it.classDef.addPatchInterface(
                    EXTENSION_SINGLE_PAINT_UNIT_INTERFACE,
                    "patch_getPaintUnit",
                    it.instructionMatches[1].fieldReference
                )
            }
        }

        // 21.43+ draws some paint units in layers.
        if (is_21_43_or_greater) {
            PaintUnitLayerGetPaintUnitsFingerprint.let {
                it.classDef.addPatchInterface(
                    EXTENSION_PAINT_UNITS_INTERFACE,
                    "patch_getPaintUnits",
                    it.method
                )
                it.classDef.addPatchInterface(
                    EXTENSION_PAINT_UNIT_LAYER_INTERFACE,
                    "patch_getRenderNode",
                    it.classDef.instanceFields.first { field -> field.type == "Landroid/graphics/RenderNode;" }
                )
                it.classDef.addPatchInterface(
                    EXTENSION_PAINT_UNIT_LAYER_INTERFACE,
                    "patch_getOwner",
                    it.classDef.instanceFields.first { field -> field.type == PAINT_UNIT_OWNER_CLASS }
                )
            }
        }

        // Every paint unit has bounds, relative to the view that draws it, and draws itself there.
        PaintUnitDrawFingerprint.let {
            it.classDef.addPatchInterface(
                EXTENSION_PAINT_UNIT_INTERFACE,
                "patch_draw",
                it.method
            )
            it.classDef.addPatchInterface(
                EXTENSION_PAINT_UNIT_INTERFACE,
                "patch_getNodeId",
                PaintUnitGetNodeIdFingerprint.method
            )
        }
        // 20.26 has no bounds.
        if (!is_20_51_or_greater) {
            PaintUnitDrawFingerprint.classDef.addPatchInterface(
                EXTENSION_PAINT_UNIT_INTERFACE,
                "patch_getBounds",
                """
                    const/4 v0, 0x0
                    return-object v0
                """
            )
        } else {
            PaintUnitGetBoundsFingerprint.let {
                if (it.method.returnType == "Landroid/graphics/Rect;") {
                    it.classDef.addPatchInterface(
                        EXTENSION_PAINT_UNIT_INTERFACE,
                        "patch_getBounds",
                        it.method
                    )
                } else {
                    it.classDef.addPatchInterface(
                        EXTENSION_PAINT_UNIT_INTERFACE,
                        "patch_getBounds",
                        """
                            invoke-interface { p0 }, $PAINT_UNIT_CLASS->${it.method.name}()Landroid/graphics/RectF;
                            move-result-object v0
                            if-eqz v0, :no_bounds
                            new-instance v1, Landroid/graphics/Rect;
                            invoke-direct { v1 }, Landroid/graphics/Rect;-><init>()V
                            invoke-virtual { v0, v1 }, Landroid/graphics/RectF;->roundOut(Landroid/graphics/Rect;)V
                            return-object v1
                            :no_bounds
                            const/4 v1, 0x0
                            return-object v1
                        """
                    )
                }
            }
        }

        BackgroundPaintUnitDrawFingerprint.let {
            it.classDef.addPatchInterface(
                EXTENSION_BACKGROUND_PAINT_UNIT_INTERFACE,
                "patch_getOwner",
                it.classDef.instanceFields.first { field -> field.type == PAINT_UNIT_OWNER_CLASS }
            )

            // The paint unit draws its color, its border, which draws itself, and its drawable.
            val setColorCall = it.instructionMatches.last()
            val colorField = it.method.findRegisterSource(
                setColorCall.index,
                setColorCall.instruction.registersUsed[1],
                fieldAccess(opcode = Opcode.IGET)
            ).fieldReference
            val drawableField = it.classDef.instanceFields.single { field ->
                field.type == "Landroid/graphics/drawable/Drawable;"
            }
            val borderField = it.method.instructions.firstNotNullOf { instruction ->
                val reference = instruction.getReference<MethodReference>()
                if (instruction.opcode == Opcode.INVOKE_VIRTUAL && reference?.returnType == "V"
                    && reference.parameterTypes == listOf("Landroid/graphics/Canvas;")
                ) {
                    it.classDef.instanceFields.singleOrNull { field ->
                        field != drawableField && field.type == reference.definingClass
                    }
                } else {
                    null
                }
            }
            it.classDef.addPatchInterface(
                EXTENSION_BACKGROUND_PAINT_UNIT_INTERFACE,
                "patch_drawsNothing",
                """
                    iget v0, p0, $colorField
                    const/high16 v1, -0x1000000
                    and-int/2addr v0, v1
                    if-nez v0, :draws
                    iget-object v0, p0, $borderField
                    if-nez v0, :draws
                    iget-object v0, p0, $drawableField
                    if-nez v0, :draws
                    const/4 v0, 0x1
                    return v0
                    :draws
                    const/4 v0, 0x0
                    return v0
                """
            )
        }

        // The name of the icon of an image source, as the icon has no resource name or description.
        // Before 21.42 the loading of the icon is not passed the image source.
        val imageSourceType = if (is_21_42_or_greater) {
            // An image source with the name of a resource, such as the icons of some feed cards, is also loaded
            // without the method of the fingerprint, but every load gets the id of the resource.
            val getResource = ImageSourceIconFingerprint.instructionMatches.last().methodReference
            mutableClassDefBy(getResource.definingClass).methods.single {
                it.name == getResource.name && it.parameterTypes == getResource.parameterTypes
            }.apply {
                findInstructionIndicesReversedOrThrow(Opcode.RETURN).forEach { index ->
                    val register = getInstruction<OneRegisterInstruction>(index).registerA
                    addInstructionsAtControlFlowLabel(
                        index,
                        "invoke-static { v$register }, $EXTENSION_CLASS->setLoadingResource(I)V"
                    )
                }
                // The method overwrites the register of the image source.
                addInstruction(
                    0,
                    "invoke-static { p1 }, $EXTENSION_CLASS->setLoadingImageSource(Ljava/lang/Object;)V"
                )
            }

            ImageSourceIconFingerprint.let {
                val iconTypeIndex = it.instructionMatches[1].index
                val iconTypeRegister = it.method.getInstruction<OneRegisterInstruction>(iconTypeIndex).registerA
                it.method.addInstructions(
                    iconTypeIndex + 1,
                    """
                        invoke-static { p1 }, $EXTENSION_CLASS->setLoadingImageSource(Ljava/lang/Object;)V
                        invoke-static { v$iconTypeRegister }, $EXTENSION_CLASS->setLoadingIcon(Ljava/lang/Object;)V
                    """
                )
                it.method.parameterTypes[1].toString()
            }
        } else {
            null
        }

        ImagePaintUnitDrawFingerprint.matchAll().forEach {
            it.classDef.addPatchInterface(
                EXTENSION_IMAGE_PAINT_UNIT_INTERFACE,
                "patch_getDrawable",
                it.instructionMatches.first().fieldReference
            )

            // A unit keeps its image sources, or an image that has them, such as the current and the next image.
            // Smali that puts a source in v1.
            val sources = if (imageSourceType == null) emptyList() else it.classDef.instanceFields.flatMap { field ->
                val getField = "iget-object v1, p0, ${field.definingClass}->${field.name}:${field.type}"
                if (field.type == imageSourceType) return@flatMap listOf(getField)

                generateSequence(classDefByOrNull(field.type)) { classDef ->
                    classDef.superclass?.let { superclass -> classDefByOrNull(superclass) }
                }.flatMap { classDef -> classDef.methods }.filter { getter ->
                    getter.returnType == imageSourceType && getter.parameterTypes.isEmpty()
                            && AccessFlags.PUBLIC.isSet(getter.accessFlags)
                            && !AccessFlags.STATIC.isSet(getter.accessFlags)
                }.mapIndexed { getterIndex, getter ->
                    """
                        $getField
                        if-eqz v1, :no_image_${field.name}_$getterIndex
                        invoke-virtual { v1 }, ${getter.definingClass}->${getter.name}()${getter.returnType}
                        move-result-object v1
                        :no_image_${field.name}_$getterIndex
                    """.trimIndent()
                }.toList()
            }

            it.classDef.addPatchInterface(
                EXTENSION_IMAGE_PAINT_UNIT_INTERFACE,
                "patch_getImageSources",
                buildString {
                    append("const/16 v0, ${sources.size}\n")
                    append("new-array v0, v0, [Ljava/lang/Object;\n")
                    sources.forEachIndexed { index, getSource ->
                        append(getSource + "\n")
                        append("const/16 v2, $index\n")
                        append("aput-object v1, v0, v2\n")
                    }
                    append("return-object v0")
                }
            )
        }

        AnimationPaintUnitLoadFingerprint.classDef.interfaces.add(EXTENSION_ANIMATION_PAINT_UNIT_INTERFACE)

        TextPaintUnitSetLayoutFingerprint.let {
            if (is_21_32_or_greater) {
                it.classDef.addPatchInterface(
                    EXTENSION_TEXT_PAINT_UNIT_INTERFACE,
                    "patch_getText",
                    TextPaintUnitGetTextFingerprint.method
                )
            } else {
                it.classDef.addPatchInterface(
                    EXTENSION_TEXT_PAINT_UNIT_INTERFACE,
                    "patch_getText",
                    """
                        iget-object v0, p0, ${it.instructionMatches[2].fieldReference}
                        if-eqz v0, :no_layout
                        invoke-virtual { v0 }, Landroid/text/Layout;->getText()Ljava/lang/CharSequence;
                        move-result-object v0
                        :no_layout
                        return-object v0
                    """
                )
            }
        }

        // The layout of a text unit, which can be replaced with a layout of another text, such as a translation.
        TextPaintUnitSetLayoutFingerprint.let {
            val layoutField = it.instructionMatches[2].fieldReference
            it.classDef.addPatchInterface(
                EXTENSION_TEXT_PAINT_UNIT_INTERFACE,
                "patch_getLayout",
                layoutField
            )
            // The text is recorded once in a render node, which is recorded again only once cleared.
            val renderNodeField = it.classDef.fields.firstOrNull { field ->
                field.type == "Landroid/graphics/RenderNode;"
            }
            val clearRenderNode = if (renderNodeField == null) "" else """
                const/4 v0, 0x0
                iput-object v0, p0, $renderNodeField
            """
            it.classDef.addPatchInterface(
                EXTENSION_TEXT_PAINT_UNIT_INTERFACE,
                "patch_setLayout",
                """
                    iput-object p1, p0, $layoutField
                    $clearRenderNode
                    return-void
                """
            )
        }

        // The path of element keys of a node view tells which node of the element it draws,
        // such as the second button of a row of buttons.
        if (is_21_23_or_greater) {
            val getProcessor = NodeViewGetProcessorFingerprint.method
            val getKeyPath = NodeViewGetKeyPathFingerprint.method
            NodeViewOnLayoutFingerprint.matchAll().forEach {
                // The node view of a leaf node (a View and not a ViewGroup) has no key path:
                // its implementation only throws, or newer versions don't implement it at all.
                val keyPathImplementation = it.classDef.methods.firstOrNull { method ->
                    method.name == getKeyPath.name && method.parameters.map { p -> p.type } == getKeyPath.parameters.map { p -> p.type }
                }?.implementation
                if (keyPathImplementation == null ||
                    keyPathImplementation.instructions.any { instruction -> instruction.opcode == Opcode.THROW }
                ) {
                    return@forEach
                }

                it.classDef.addPatchInterface(
                    EXTENSION_NODE_VIEW_INTERFACE,
                    "patch_getElementKeyPath",
                    """
                        invoke-interface { p0 }, $NODE_VIEW_INTERFACE->${getProcessor.name}()${getProcessor.returnType}
                        move-result-object v0
                        if-eqz v0, :no_processor
                        invoke-interface { p0, v0 }, $NODE_VIEW_INTERFACE->${getKeyPath.name}(${getProcessor.returnType})Ljava/lang/String;
                        move-result-object v0
                        return-object v0
                        :no_processor
                        const/4 v1, 0x0
                        return-object v1
                    """
                )
            }
        }

        // RenderNext keeps the properties of an element in its native code, so the extension keeps
        // the element of each root view, to find which element a root view draws.
        if (is_21_13_or_greater) {
            // The lists pass the element with the width of the list, and 21.28+ also without it.
            // 21.17 - 21.26 have two methods that pass the element with the width.
            val setElementMethod = if (is_21_28_or_greater) NodeTreeProcessorSetElementFingerprint.methodOrNull else null
            val setElementMethods = NodeTreeProcessorSetMeasuredElementFingerprint.matchAll().map { it.method } +
                    listOfNotNull(setElementMethod)
            setElementMethods.forEach {
                it.addInstruction(
                    0,
                    "invoke-static/range { p0 .. p1 }, " +
                            "$EXTENSION_CLASS->setProcessorElement(Ljava/lang/Object;[B)V"
                )
            }

            // Whether the method without the width is inlined differs by build, and not by version.
            if (is_21_28_or_greater && setElementMethod == null) {
                NodeTreeProcessorInlinedSetElementFingerprint.let {
                    val elementRegister = it.instructionMatches[1].instruction.registersUsed[1]
                    val castMatch = it.instructionMatches.last()
                    val processorRegister = castMatch.getInstruction<OneRegisterInstruction>().registerA

                    it.method.addInstruction(
                        castMatch.index + 1,
                        "invoke-static { v$processorRegister, v$elementRegister }, " +
                                "$EXTENSION_CLASS->setProcessorElement(Ljava/lang/Object;[B)V"
                    )
                }
            }

            // 21.17+ passes the items of some lists already parsed, such as the items of a horizontal shelf.
            if (is_21_17_or_greater) {
                ParsedMessageEncodeFingerprint.let {
                    it.classDef.addPatchInterface(
                        EXTENSION_PARSED_MESSAGE_INTERFACE,
                        "patch_encode",
                        it.method
                    )
                }

                NodeTreeProcessorSetParsedElementFingerprint.matchAll().forEach {
                    it.method.addInstruction(
                        0,
                        "invoke-static/range { p0 .. p1 }, " +
                                "$EXTENSION_CLASS->setProcessorParsedElement(Ljava/lang/Object;Ljava/lang/Object;)V"
                    )
                }
            }

            NodeTreeProcessorRelayoutNodeFingerprint.let {
                it.classDef.addPatchInterface(
                    EXTENSION_NODE_TREE_PROCESSOR_INTERFACE,
                    "patch_relayoutNode",
                    """
                        const/4 v0, 0x0
                        invoke-virtual { p0, p1, v0 }, ${it.method}
                        return-void
                    """
                )
            }

            // An element can be measured too high after one of its texts is measured again.
            RootViewOnMeasureFingerprint.let {
                it.classDef.addPatchInterface(
                    EXTENSION_ROOT_VIEW_INTERFACE,
                    "patch_setMeasuredSize",
                    """
                        invoke-virtual { p0, p1, p2 }, ${it.classDef.type}->setMeasuredDimension(II)V
                        return-void
                    """
                )
                it.method.apply {
                    findInstructionIndicesReversedOrThrow(Opcode.RETURN_VOID).forEach { index ->
                        addInstructionsAtControlFlowLabel(
                            index,
                            "invoke-static/range { p0 .. p0 }, " +
                                    "$EXTENSION_CLASS->onRootViewMeasured(Landroid/view/View;)V"
                        )
                    }
                }
            }

            NodeTreeProcessorAttachFingerprint.let {
                // The animation of the size of an element can stop if the element is detached from its root view meanwhile.
                it.classDef.addPatchInterface(
                    EXTENSION_NODE_TREE_PROCESSOR_INTERFACE,
                    "patch_resumeAnimation",
                    """
                        iget-object v0, p0, ${it.instructionMatches[0].fieldReference}
                        iget-wide v1, p0, ${it.instructionMatches[1].fieldReference}
                        invoke-virtual { v0, v1, v2 }, $ELEMENTS_RUNTIME_CLASS->scheduleAnimation(J)V
                        return-void
                    """
                )
                it.classDef.addPatchInterface(
                    EXTENSION_NODE_TREE_PROCESSOR_INTERFACE,
                    "patch_getNativePointer",
                    """
                        iget-wide v0, p0, ${it.instructionMatches[1].fieldReference}
                        return-wide v0
                    """
                )
                it.method.apply {
                    addInstruction(
                        it.instructionMatches.last().index + 1,
                        "invoke-static/range { p0 .. p0 }, " +
                                "$EXTENSION_CLASS->onProcessorAttached(Ljava/lang/Object;)V"
                    )
                    addInstruction(
                        0,
                        "invoke-static/range { p0 .. p1 }, " +
                                "$EXTENSION_CLASS->setProcessorRootView(Ljava/lang/Object;Landroid/view/View;)V"
                    )
                }
            }

            // RenderNext lays out the texts of an element from the native code of its processor,
            // so the processor that runs on a thread tells which element a text is of.
            NodeTreeProcessorNativeCallFingerprint.matchAll().filter {
                // The processor can't be passed on before its constructor initializes it.
                it.method.name != "<init>"
            }.forEach {
                it.method.addInstruction(
                    0,
                    "invoke-static { p0 }, $EXTENSION_CLASS->setRunningProcessor(Ljava/lang/Object;)V"
                )
            }

            // The native code also lays out an element without a method of its processor,
            // such as after a vote of the user, but always tells which processor it measures a node for.
            RenderNextMeasureNodeFingerprint.matchAll().forEach {
                it.method.addInstructions(
                    0,
                    "invoke-static/range { p11 .. p12 }, $EXTENSION_CLASS->onNodeMeasured(J)V"
                )
            }
        }
    }
}

/**
 * Calls a static method with the RenderNext view group, the root view of an element or a node view group in it,
 * once it has laid out its children.
 *
 * @param methodDescriptor A method that takes a [android.view.ViewGroup] and returns void.
 */
internal fun hookRenderNextLayout(methodDescriptor: String) {
    PaintUnitOwnerLayoutFingerprint.matchAll().forEach {
        it.method.apply {
            findInstructionIndicesReversedOrThrow(Opcode.RETURN_VOID).forEach { index ->
                addInstruction(index, "invoke-static { p0 }, $methodDescriptor")
            }
        }
    }
}

/**
 * Calls a static method with the touches of the RenderNext view groups, before they are given to their children.
 * The view groups dispatch their touches themselves since 20.51. The patch must depend on [renderNextHookPatch].
 *
 * @param methodDescriptor A method that takes the [android.view.ViewGroup] and the [android.view.MotionEvent],
 *                         and returns if the touch was handled and must not be given to the children.
 */
internal fun hookRenderNextTouch(methodDescriptor: String) {
    if (!is_20_51_or_greater) return

    PaintUnitOwnerTouchFingerprint.matchAll().forEach {
        it.method.hookTouch(methodDescriptor)
    }
}

/**
 * Calls a static method at the start of a method that dispatches the touches of a view group,
 * see [hookRenderNextTouch].
 */
internal fun MutableMethod.hookTouch(methodDescriptor: String) {
    addInstructions(
        0,
        """
            invoke-static { p0, p1 }, $methodDescriptor
            move-result t0
            if-eqz t0, :original
            return t0
            :original
            nop
        """
    )
}

/**
 * Hooks the background colors that RenderNext draws, like
 * [app.morphe.patches.shared.layout.theme.lithoDrawableColorHook] does for Litho.
 * The color is hooked every time it is drawn, so a view is invalidated to choose its colors again.
 * The patch must depend on [renderNextHookPatch].
 *
 * @param methodDescriptor A method that takes the background paint unit and its color, and returns the color to draw.
 */
internal fun hookRenderNextBackgroundColor(methodDescriptor: String) {
    BackgroundPaintUnitDrawFingerprint.let {
        it.method.apply {
            val paintIndex = it.instructionMatches.first().index
            val setColor = getInstruction<FiveRegisterInstruction>(indexOfBackgroundSetColor(paintIndex))
            // The paint is read into its register after the hook.
            val freeRegister = setColor.registerC
            val colorRegister = setColor.registerD

            addInstructionsAtControlFlowLabel(
                paintIndex,
                """
                    move-object/from16 v$freeRegister, p0
                    invoke-static { v$freeRegister, v$colorRegister }, $methodDescriptor
                    move-result v$colorRegister
                """
            )
        }
    }
}

/**
 * Hooks the background colors that RenderNext draws after the hooks of [hookRenderNextBackgroundColor], like
 * [app.morphe.patches.shared.layout.theme.lithoColorOverrideHook] does for Litho.
 * The patch must depend on [renderNextHookPatch].
 *
 * @param methodDescriptor A method that takes the color and returns the color to draw.
 */
internal fun overrideRenderNextBackgroundColor(methodDescriptor: String) {
    BackgroundPaintUnitDrawFingerprint.let {
        it.method.apply {
            val setColorIndex = indexOfBackgroundSetColor(it.instructionMatches.first().index)
            val colorRegister = getInstruction<FiveRegisterInstruction>(setColorIndex).registerD

            // The other hooks are added before the paint is read.
            addInstructions(
                setColorIndex,
                """
                    invoke-static { v$colorRegister }, $methodDescriptor
                    move-result v$colorRegister
                """
            )
        }
    }
}

/**
 * The index of the color of the background paint unit, which the hooks that are already added have moved.
 */
private fun MutableMethod.indexOfBackgroundSetColor(paintIndex: Int) =
    indexOfFirstInstructionOrThrow(paintIndex) {
        getReference<MethodReference>()?.toString() == "Landroid/graphics/Paint;->setColor(I)V"
    }

/**
 * Hooks the images that RenderNext draws. The patch must depend on [renderNextHookPatch].
 *
 * @param methodDescriptor A method that takes the image paint unit and the [android.graphics.Canvas],
 *                         and returns if RenderNext must not draw the image.
 */
internal fun hookRenderNextImageDraw(methodDescriptor: String) {
    ImagePaintUnitDrawFingerprint.matchAll().forEach {
        it.method.addInstructions(
            0,
            """
                invoke-static/range { p0 .. p1 }, $methodDescriptor
                move-result v0
                if-eqz v0, :draw_image
                return-void
                :draw_image
                nop
            """
        )
    }
}

/**
 * Hooks the texts that RenderNext lays out, like [app.morphe.patches.shared.misc.textcomponent.hookLithoSpannableString]
 * does for Litho. The extension method gets the context of the whole element, see
 * RenderNextElementsPatch.getRunningProcessorContext(), and is not called for a text without one.
 * The patch must depend on [renderNextHookPatch].
 */
internal fun hookRenderNextSpannableString(
    classDescriptor: String,
    methodName: String = "onLithoTextLoaded",
) {
    // The element of a processor is known only from 21.13.
    if (!is_21_13_or_greater) return

    RenderNextStyledTextFingerprint.matchAll().forEach { match ->
        match.method.apply {
            findInstructionIndicesReversedOrThrow(Opcode.RETURN_OBJECT).forEach { index ->
                val register = getInstruction<OneRegisterInstruction>(index).registerA
                addInstructionsAtControlFlowLabel(
                    index,
                    """
                        invoke-static { }, $EXTENSION_CLASS->getRunningProcessorContext()$EXTENSION_CONTEXT_INTERFACE
                        move-result-object t0
                        if-eqz t0, :no_context_$index
                        invoke-static { t0, v$register }, $classDescriptor->$methodName(${EXTENSION_CONTEXT_INTERFACE}Ljava/lang/CharSequence;)Ljava/lang/CharSequence;
                        move-result-object v$register
                        :no_context_$index
                        nop
                    """
                )
            }
        }
    }
}
