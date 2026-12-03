/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4149
 * Additional adaptations from https://github.com/itolkien/morphe-universal-captions
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.removeInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.p0Register
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.shared.misc.litho.node.hookTreeNodeResult
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.layout.flyout.FeedBottomSheetFlyoutFingerprint
import app.morphe.patches.youtube.misc.litho.node.treeNodeElementHookPatch
import app.morphe.patches.youtube.misc.playservice.is_21_15_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.util.cloneMutable
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.indexOfFirstInstructionReversedOrThrow
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/captions/StableCaptionBlocks;"
private const val EXTENSION_MENU_CLASS =
    "Lapp/morphe/extension/youtube/patches/captions/CaptionMenu;"
private const val EXTENSION_OVERLAY_CLASS =
    "Lapp/morphe/extension/youtube/patches/captions/DualCaptionOverlay;"
private const val EXTENSION_STATE_CLASS =
    $$"Lapp/morphe/extension/youtube/patches/captions/StableCaptionBlocks$State;"
private const val EXTENSION_FRAME_CLASS =
    $$"Lapp/morphe/extension/youtube/patches/captions/StableCaptionBlocks$Frame;"
private const val EXTENSION_CUE_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/captions/StableCaptionBlocks$Cue;"
private const val EXTENSION_ROW_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/captions/StableCaptionBlocks$Row;"
private const val EXTENSION_WINDOW_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/captions/StableCaptionBlocks$Window;"
private const val EXTENSION_VIEWPORT_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/captions/CaptionPosition$Viewport;"
private const val EXTENSION_TIMELINE_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/captions/StableCaptionBlocks$Timeline;"

internal val stableCaptionBlocksPatch = patch(
    description = "Shows automatic captions in stable blocks with optional bilingual translation.",
) {
    // The window measure method must be patched first, since this inserts instructions before it.
    dependsOn(
        versionCheckPatch,
        translatedCaptionPensPatch,
        captionTrackCapturePatch,
        captionWindowMeasurePatch,
        treeNodeElementHookPatch,
    )

    execute {
        if (!is_21_15_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning(
                "Stable caption blocks requires YouTube 21.15+"
            )
        }

        settingsMenuCaptionGroup.addAll(listOf(
            SwitchPreference("morphe_stable_caption_blocks", summary = true),
            ListPreference(
                "morphe_secondary_caption_language",
                tag = "app.morphe.extension.youtube.settings.preference.captions.CaptionLanguagePreference",
                entriesKey = null,
                entryValuesKey = null,
            ),
        ))

        // Bilingual captions toggle of the old captions bottom sheet.
        CaptionsBottomSheetListFingerprint.matchAll(1..2).forEach { match ->
            val list = match.instructionMatches.first()

            match.method.addInstruction(
                list.index + 1,
                "invoke-static { v${list.getInstruction<OneRegisterInstruction>().registerA} }, " +
                        "$EXTENSION_MENU_CLASS->addToggle(Landroid/widget/ListView;)V"
            )
        }

        // Bilingual captions toggle of the Litho captions bottom sheet.
        hookTreeNodeResult("$EXTENSION_MENU_CLASS->onCaptionSheet", isLazilyConvertedElement = false)

        FeedBottomSheetFlyoutFingerprint.method.apply {
            findInstructionIndicesReversedOrThrow(Opcode.RETURN_OBJECT).forEach { index ->
                val register = getInstruction<OneRegisterInstruction>(index).registerA

                addInstruction(
                    index,
                    "invoke-static { v$register }, $EXTENSION_MENU_CLASS->onDialog(Landroid/app/Dialog;)V"
                )
            }
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)

        // Cue fields in the order: id, time, visible text, full text, settings.
        val cueFields = CaptionCueToStringFingerprint.instructionMatches.take(5).map {
            it.fieldReference
        }
        val (idField, timeField, visibleTextField, fullTextField, settingsField) = cueFields
        val cueType = idField.definingClass
        val cueConstructor = CaptionCueConstructorFingerprint.method
        val defaultSettingsField = CaptionDefaultSettingsFingerprint.instructionMatches.first().fieldReference

        val settingsFields = CaptionSettingsPlacementFingerprint
            .instructionMatches.take(5).map { it.fieldReference }
        val visibleSettingsField = settingsFields[3]
        val anchorFields = settingsFields.take(3) + settingsFields[4]
        check(anchorFields.distinct().size == anchorFields.size)

        // Recenter generated blocks while retaining publisher-authored cue settings.
        mutableClassDefBy(cueType).apply {
            addPatchInterface(
                EXTENSION_CUE_INTERFACE,
                "patch_getCaptionId",
                idField
            )

            addPatchInterface(
                EXTENSION_CUE_INTERFACE,
                "patch_isCaptionVisible",
                """
                    iget-object v0, p0, $settingsField
                    iget-boolean v0, v0, $visibleSettingsField
                    return v0
                """
            )

            val authoredBackground = getCaptionAuthoredBackgroundFingerprint(cueType, settingsField.type)
                .matchAllOrNull()?.singleOrNull()
            if (authoredBackground != null) {
                val background = authoredBackground.instructionMatches
                check(background[1].fieldReference == settingsField)
                val style = background[2].fieldReference
                val color = background[3].fieldReference
                val opacity = background[5].fieldReference
                check(style.type == color.definingClass && style.type == opacity.definingClass && color != opacity)
                addPatchInterface(
                    EXTENSION_CUE_INTERFACE,
                    "patch_hasAuthoredCaptionBackground",
                    """
                        iget-object v0, p0, $settingsField
                        if-eqz v0, :absent
                        iget-object v0, v0, $style
                        if-eqz v0, :absent
                        iget-object v1, v0, $color
                        if-nez v1, :authored
                        iget-object v1, v0, $opacity
                        if-eqz v1, :absent
                        :authored
                        const/4 v0, 0x1
                        return v0
                        :absent
                        const/4 v0, 0x0
                        return v0
                    """,
                )
            }

            val compareAnchors = anchorFields.joinToString("\n") { field ->
                val read = if (field.type == "Z") "iget-boolean" else "iget"
                """
                    $read v2, v0, $field
                    $read v3, v1, $field
                    if-ne v2, v3, :authored
                """.trimIndent()
            }
            addPatchInterface(
                EXTENSION_CUE_INTERFACE,
                "patch_hasDefaultCaptionPlacement",
                """
                    iget-object v0, p0, $settingsField
                    if-eqz v0, :authored
                    sget-object v1, $defaultSettingsField
                    $compareAnchors
                    const/4 v0, 0x1
                    return v0
                    :authored
                    const/4 v0, 0x0
                    return v0
                """
            )

            addPatchInterface(
                EXTENSION_CUE_INTERFACE,
                "patch_hasDefaultCaptionHorizontalPlacement",
                """
                    iget-object v0, p0, $settingsField
                    if-eqz v0, :authored
                    sget-object v1, $defaultSettingsField
                    iget v2, v0, ${anchorFields[0]}
                    iget v3, v1, ${anchorFields[0]}
                    and-int/lit8 v2, v2, 0x7
                    and-int/lit8 v3, v3, 0x7
                    if-ne v2, v3, :authored
                    iget v2, v0, ${anchorFields[1]}
                    iget v3, v1, ${anchorFields[1]}
                    if-ne v2, v3, :authored
                    iget-boolean v2, v0, ${anchorFields[3]}
                    iget-boolean v3, v1, ${anchorFields[3]}
                    if-ne v2, v3, :authored
                    const/4 v0, 0x1
                    return v0
                    :authored
                    const/4 v0, 0x0
                    return v0
                """
            )

            addPatchInterface(
                EXTENSION_CUE_INTERFACE,
                "patch_getOriginalCaptionVisible",
                visibleTextField
            )

            addPatchInterface(
                EXTENSION_CUE_INTERFACE,
                "patch_getOriginalCaptionFull",
                fullTextField
            )

            addPatchInterface(
                EXTENSION_CUE_INTERFACE,
                "patch_getBlockFrame",
                """
                    iget-object v0, p0, $fullTextField
                    invoke-static { v0 }, $EXTENSION_CLASS->frameOf(Ljava/lang/CharSequence;)$EXTENSION_FRAME_CLASS
                    move-result-object v0
                    return-object v0
                """
            )

            addPatchInterface(
                EXTENSION_CUE_INTERFACE,
                "patch_copyBlockFrame",
                """
                    iget-object v6, p0, $settingsField
                    invoke-virtual { p1 }, $EXTENSION_FRAME_CLASS->usesDefaultBlockPlacement()Z
                    move-result v0
                    if-eqz v0, :settings_ready
                    sget-object v6, $defaultSettingsField
                    :settings_ready
                    # Reuse this cue if its frame and placement already match.
                    iget-object v0, p0, $settingsField
                    if-ne v6, v0, :copy_frame
                    invoke-virtual { p0 }, $type->patch_getBlockFrame()$EXTENSION_FRAME_CLASS
                    move-result-object v0
                    if-ne v0, p1, :copy_frame
                    iget-object v0, p0, $visibleTextField
                    invoke-static { v0 }, $EXTENSION_CLASS->frameOf(Ljava/lang/CharSequence;)$EXTENSION_FRAME_CLASS
                    move-result-object v0
                    if-ne v0, p1, :copy_frame
                    return-object p0
                    :copy_frame
                    new-instance v0, $type
                    iget v1, p0, $idField
                    invoke-virtual { p1, v1 }, $EXTENSION_FRAME_CLASS->captionId(I)I
                    move-result v1
                    iget-wide v2, p0, $timeField
                    iget-object v4, p0, $visibleTextField
                    iget-object v5, p0, $fullTextField
                    invoke-static { v4, p1 }, $EXTENSION_CLASS->carryFrame(Ljava/lang/CharSequence;$EXTENSION_FRAME_CLASS)Ljava/lang/CharSequence;
                    move-result-object v4
                    invoke-static { v5, p1 }, $EXTENSION_CLASS->carryFrame(Ljava/lang/CharSequence;$EXTENSION_FRAME_CLASS)Ljava/lang/CharSequence;
                    move-result-object v5
                    invoke-direct/range { v0 .. v6 }, $cueConstructor
                    return-object v0
                """
            )
        }

        // Row used to measure caption text.
        val rowType = CaptionRowLayoutFingerprint.classDef.type
        val rowPaddingFlag = CaptionRowTextWidthFingerprint.instructionMatches[1].fieldReference
        mutableClassDefBy(rowType).apply {
            addPatchInterface(
                EXTENSION_ROW_INTERFACE,
                "patch_usesCaptionRowPadding",
                rowPaddingFlag
            )

            addPatchInterface(
                EXTENSION_ROW_INTERFACE,
                "patch_getCaptionLayout",
                CaptionRowLayoutFingerprint.method
            )

            addPatchInterface(
                EXTENSION_ROW_INTERFACE,
                "patch_setCaptionText",
                CaptionRowSetTextFingerprint.method
            )
        }

        // Fill and outline text layouts of blocks use balanced line breaks.
        CaptionRowLayoutFactoryFingerprint.matchAll().forEach { match ->
            val newInstanceIndex = match.instructionMatches[0].index
            val constructorIndex = match.instructionMatches[1].index
            val register = match.method.getInstruction<OneRegisterInstruction>(newInstanceIndex).registerA

            match.method.apply {
                replaceInstruction(
                    constructorIndex,
                    "invoke-static/range { v${register + 1} .. v${register + 7} }, " +
                            "$EXTENSION_CLASS->createLayout($CAPTION_STATIC_LAYOUT_PARAMETERS)Landroid/text/StaticLayout;"
                )
                addInstruction(constructorIndex + 1, "move-result-object v$register")
                removeInstruction(newInstanceIndex)
            }
        }

        CaptionRowMeasuredWidthFingerprint.let { width ->
            val callIndex = width.instructionMatches.first().index
            val registers = width.method.getInstruction(callIndex).registersUsed
            width.method.replaceInstruction(
                callIndex,
                "invoke-static { v${registers[0]}, v${registers[1]} }, " +
                        "$EXTENSION_CLASS->measuredLineWidth(Landroid/text/StaticLayout;I)F"
            )
        }

        // Window lines are replaced with the block text before the window is measured.
        CaptionWindowSetterFingerprint.let {
            val windowFields = listOf(
                "patch_getCaptionCue" to it.instructionMatches[0],
                "patch_getVisibleCaptionLines" to it.instructionMatches[1],
                "patch_getFullCaptionLines" to it.instructionMatches[3],
            ).map { (name, match) -> name to match.fieldReference } +
                    ("patch_getCaptionMeasureRow" to CaptionWindowConstructorFingerprint
                        .instructionMatches.first().fieldReference)

            val backgroundColor = CaptionWindowBackgroundColorFingerprint.method
            val backgroundCall = if (backgroundColor.accessFlags and AccessFlags.PRIVATE.value != 0)
                "invoke-direct" else "invoke-virtual"
            mutableClassDefBy(SUBTITLE_WINDOW_VIEW_CLASS).apply {
                addPatchInterface(
                    EXTENSION_WINDOW_INTERFACE,
                    "patch_getCaptionBackgroundColor",
                    """
                        $backgroundCall { p0 }, $backgroundColor
                        move-result v0
                        return v0
                    """
                )

                addPatchInterface(
                    EXTENSION_WINDOW_INTERFACE,
                    "patch_setCaptionMeasuredSize",
                    """
                        invoke-virtual { p0, p1, p2 }, Landroid/view/View;->setMeasuredDimension(II)V
                        return-void
                    """
                )

                windowFields.forEach { (name, field) ->
                    addPatchInterface(EXTENSION_WINDOW_INTERFACE, name, field)
                }
            }
        }

        CaptionWindowMeasureFingerprint.method.let { nativeMeasure ->
            // Keep the same width and height specs for the exceptional retry. The stock
            // body may overwrite its parameter registers, so call it from a small wrapper.
            val nativeBody = nativeMeasure.cloneMutable(
                name = "patch_measureNativeCaption",
                accessFlags = AccessFlags.PRIVATE.value or AccessFlags.FINAL.value,
            )
            val wrapper = ImmutableMethod(
                nativeMeasure.definingClass, nativeMeasure.name, nativeMeasure.parameters,
                nativeMeasure.returnType, nativeMeasure.accessFlags, nativeMeasure.annotations,
                nativeMeasure.hiddenApiRestrictions, MutableMethodImplementation(4),
            ).toMutable().apply {
                addInstructions(
                    0,
                    """
                        invoke-static { p0, p1 }, Lapp/morphe/extension/youtube/patches/captions/CaptionViewportPatch;->limitWindowWidth(Landroid/view/View;I)I
                        move-result p1
                        invoke-static { p0, p1 }, $EXTENSION_CLASS->prepare(Landroid/view/View;I)V
                        invoke-direct { p0, p1, p2 }, $nativeBody
                        invoke-static { p0 }, $EXTENSION_CLASS->restoreAfterLayoutMismatch(Landroid/view/View;)Z
                        move-result v0
                        if-eqz v0, :overlay
                        invoke-direct { p0, p1, p2 }, $nativeBody
                        :overlay
                        invoke-static { p0 }, $EXTENSION_OVERLAY_CLASS->afterMeasure(Landroid/view/View;)V
                        return-void
                    """
                )
            }
            mutableClassDefBy(nativeMeasure.definingClass).methods.apply {
                remove(nativeMeasure)
                add(nativeBody)
                add(wrapper)
            }
        }

        CaptionWindowLayoutFingerprint.method.apply {
            findInstructionIndicesReversedOrThrow(Opcode.RETURN_VOID).forEach { index ->
                addInstruction(
                    index,
                    "invoke-static/range { p0 .. p0 }, $EXTENSION_OVERLAY_CLASS->afterLayout(Landroid/view/View;)V"
                )
            }
        }

        // Player subclasses can recreate the cue placement.
        getCaptionOverlayPresenterFingerprint(cueType).method.addInstructions(
            0,
            """
                invoke-static { p1 }, $EXTENSION_CLASS->centerBlocks(Ljava/util/List;)Ljava/util/List;
                move-result-object p1
            """
        )

        // The overlay can shrink without a new layout of its caption windows,
        // such as in picture-in-picture while the video is paused.
        val viewportLayout = getCaptionOverlayLayoutFingerprint(cueType)
        val dimensions = viewportLayout.instructionMatches.take(4)
        val (xInset, yInset, innerWidth, innerHeight) = dimensions.map { it.methodReference }
        val (xInsetCall, yInsetCall, widthCall, heightCall) = dimensions.map {
            it.getInstruction<FiveRegisterInstruction>()
        }
        check(xInset == yInset && innerWidth == innerHeight && xInset != innerWidth &&
                dimensions.all {
                    it.instruction.opcode == Opcode.INVOKE_VIRTUAL &&
                        it.getInstruction<FiveRegisterInstruction>().registerCount == 2
                } &&
                listOf(xInsetCall, yInsetCall, widthCall, heightCall).all {
                    it.registerC == xInsetCall.registerC
                } && xInsetCall.registerD == widthCall.registerD &&
                yInsetCall.registerD == heightCall.registerD && xInsetCall.registerD != yInsetCall.registerD) {
            "Caption viewport layout no longer applies matching inset/size calls on both axes"
        }
        mutableClassDefBy(viewportLayout.classDef.type).apply {
            listOf("patch_getCaptionSafeInset" to yInset, "patch_getCaptionSafeSize" to innerHeight)
                .forEach { (name, method) ->
                    addPatchInterface(
                        EXTENSION_VIEWPORT_INTERFACE,
                        name,
                        """
                            invoke-virtual { p0, p1 }, $method
                            move-result v0
                            return v0
                        """
                    )
                }
        }
        viewportLayout.method.apply {
            findInstructionIndicesReversedOrThrow(Opcode.RETURN_VOID).forEach { index ->
                addInstructionsAtControlFlowLabel(
                    index,
                    "invoke-static/range { p0 .. p0 }, $EXTENSION_OVERLAY_CLASS->afterViewportLayout(Landroid/view/View;)V"
                )
            }
        }

        // Each parsed track keeps the block state of its source captions.
        CaptionWindowsConstructorFingerprint.let {
            val timelineType = it.classDef.type
            val stateField = ImmutableField(
                timelineType,
                "patch_blockState",
                EXTENSION_STATE_CLASS,
                AccessFlags.PRIVATE.value,
                null,
                null,
                null
            )

            mutableClassDefBy(timelineType).apply {
                instanceFields.add(stateField.toMutable())

                addPatchInterface(
                    EXTENSION_TIMELINE_INTERFACE,
                    "patch_getBlockState",
                    stateField
                )

                addPatchInterface(
                    EXTENSION_TIMELINE_INTERFACE,
                    "patch_setBlockState",
                    stateField
                )

                it.method.apply {
                    addInstructions(
                        indexOfFirstInstructionReversedOrThrow(Opcode.RETURN_VOID),
                        """
                            invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->takeState(Ljava/lang/Object;)$EXTENSION_STATE_CLASS
                            move-result-object v0
                            iput-object v0, p0, $stateField
                        """
                    )
                }

                val sampler = CaptionSamplerFingerprint.method
                val windows = CaptionSamplerFingerprint.instructionMatches[0].fieldReference
                val events = it.instructionMatches.last().fieldReference
                addPatchInterface(
                    EXTENSION_TIMELINE_INTERFACE,
                    "patch_getCaptionEventTimes",
                    events
                )

                // New timeline with the windows of both timelines, and the block state of this timeline.
                addPatchInterface(
                    EXTENSION_TIMELINE_INTERFACE,
                    "patch_mergeWith",
                    """
                        check-cast p1, $timelineType
                        new-instance v0, Ljava/util/ArrayList;
                        invoke-direct { v0 }, Ljava/util/ArrayList;-><init>()V
                        iget-object v1, p0, $windows
                        invoke-virtual { v0, v1 }, Ljava/util/ArrayList;->addAll(Ljava/util/Collection;)Z
                        iget-object v1, p1, $windows
                        invoke-virtual { v0, v1 }, Ljava/util/ArrayList;->addAll(Ljava/util/Collection;)Z
                        new-instance v1, $timelineType
                        invoke-direct { v1, v0 }, $timelineType-><init>(Ljava/util/List;)V
                        iget-object v2, p0, $stateField
                        iput-object v2, v1, $stateField
                        return-object v1
                    """
                )
                run {
                    fun unavailableDarkPair(reason: String) {
                        check(!app.morphe.patches.youtube.misc.playservice.is_21_30_or_greater) {
                            "Required transparent caption history capability is missing: $reason"
                        }
                        Logger.getLogger(this::class.java.name).warning(reason)
                    }
                    val ext = "Lapp/morphe/extension/youtube/patches/captions/DarkTextCaptionPair;"
                    val history = $$"Lapp/morphe/extension/youtube/patches/captions/DarkTextCaptionPair$TextHistory;"
                    val code = sampler.implementation!!.instructions
                    val searchCalls = code.indices.filter { index ->
                        code[index].opcode == Opcode.INVOKE_VIRTUAL &&
                            code[index].getReference<MethodReference>()?.let {
                                it.parameterTypes == listOf("J", "Z") && it.returnType == "I"
                            } == true
                    }
                    // Only the non-scrolling branch reads two decoded records after the final search.
                    if (searchCalls.size != 2) unavailableDarkPair("Transparent caption capability unavailable: search count ${searchCalls.size}")
                    if (searchCalls.size == 2) run darkPairHook@{
                        val normalSearch = searchCalls.last()
                        val search = code[normalSearch].getReference<MethodReference>()!!
                        val argument = code[normalSearch - 1]
                        if (code[searchCalls.first()].getReference<MethodReference>() != search ||
                            argument.opcode != Opcode.CONST_4 ||
                            (argument as NarrowLiteralInstruction).narrowLiteral != 0 ||
                            (argument as OneRegisterInstruction).registerA !=
                                (code[normalSearch] as FiveRegisterInstruction).registerF) {
                            unavailableDarkPair("Transparent caption capability unavailable: normal search argument")
                            return@darkPairHook
                        }
                        val reads = (searchCalls.last() + 3 until code.size).filter { index ->
                            val item = code[index].getReference<MethodReference>()
                            code[index].opcode == Opcode.INVOKE_INTERFACE &&
                                item?.definingClass == "Ljava/util/List;" && item.name == "get" &&
                                code.getOrNull(index + 1)?.opcode == Opcode.MOVE_RESULT_OBJECT &&
                                code.getOrNull(index + 2)?.opcode == Opcode.CHECK_CAST &&
                                code.getOrNull(index + 3)?.getReference<MethodReference>()?.let {
                                    it.definingClass == search.definingClass &&
                                        it.parameterTypes == listOf("Ljava/lang/CharSequence;") &&
                                        it.returnType == "Ljava/lang/CharSequence;"
                                } == true
                        }
                        if (reads.size != 2) {
                            unavailableDarkPair("Transparent caption capability unavailable: decoded read count ${reads.size}")
                            return@darkPairHook
                        }
                        val first = code[reads.first()] as FiveRegisterInstruction
                        val second = code[reads.last()] as FiveRegisterInstruction
                        val textRead = code[reads.first() - 1]
                        val text = textRead.getReference<FieldReference>() ?: run { unavailableDarkPair("Missing history/window operand"); return@darkPairHook }
                        if (textRead.opcode != Opcode.IGET_OBJECT ||
                            (textRead as TwoRegisterInstruction).registerA != first.registerC ||
                            first.registerC != second.registerC ||
                            text.definingClass != search.definingClass) { unavailableDarkPair("Inconsistent history/window operand"); return@darkPairHook }
                        val window = code.mapNotNull { it.getReference<FieldReference>() }
                            .distinct().singleOrNull { it.type == search.definingClass } ?: run { unavailableDarkPair("Missing history/window operand"); return@darkPairHook }
                        val nativeHistory = mutableClassDefBy(search.definingClass)
                        val historyConstructor = nativeHistory.methods.singleOrNull {
                            it.name == "<init>" && it.parameterTypes.take(3) == List(3) { "Ljava/util/List;" } &&
                                it.parameterTypes.drop(3) in listOf(emptyList<String>(), listOf("Landroid/util/LruCache;"), listOf("Landroid/util/LruCache;", "Z"))
                        } ?: run { unavailableDarkPair("Missing history/window operand"); return@darkPairHook }
                        val fields = resolveCaptionHistoryFields(historyConstructor) ?: run {
                            unavailableDarkPair("Transparent caption capability unavailable: history constructor")
                            return@darkPairHook
                        }
                        if (fields[2] != text) { unavailableDarkPair("Inconsistent history/window operand"); return@darkPairHook }
                        val windowConstructor = mutableClassDefBy(window.definingClass).methods.singleOrNull {
                            it.name == "<init>" && it.parameterTypes.size == 3 &&
                                it.parameterTypes.take(2) == listOf("I", search.definingClass)
                        } ?: run { unavailableDarkPair("Missing history/window operand"); return@darkPairHook }
                        val timelineConstructor = CaptionWindowsConstructorFingerprint.method
                        val endWindow = windowConstructor.singleReturnIndex() ?: run { unavailableDarkPair("Missing history/window operand"); return@darkPairHook }
                        val endTimeline = timelineConstructor.singleReturnIndex() ?: run { unavailableDarkPair("Missing history/window operand"); return@darkPairHook }
                        listOf("patch_getDarkPairStarts", "patch_getDarkPairEnds", "patch_getDarkPairText")
                            .zip(fields).forEach { (name, field) ->
                                nativeHistory.addPatchInterface(history, name, field)
                            }
                        windowConstructor.addInstructionsAtControlFlowLabel(endWindow,
                            "invoke-static/range { p1 .. p2 }, $ext->bind(I${history})V")
                        timelineConstructor.addInstructionsAtControlFlowLabel(endTimeline,
                            "invoke-static {}, $ext->finish()V")
                        reads.asReversed().forEach { index ->
                            val call = code[index] as FiveRegisterInstruction
                            sampler.replaceInstruction(index, "invoke-static { v${call.registerC}, v${call.registerD} }, " +
                                "$ext->sampleText(Ljava/util/List;I)Ljava/lang/Object;")
                        }
                        setExtensionIsPatchIncluded(ext)
                    }
                }
                methods.add(sampler.cloneMutable(name = "patch_getOriginalCaptions"))

                sampler.addInstructions(
                    0,
                    """
                        # Method uses many registers, and p0 is not a 4-bit register.
                        move-object/from16 v0, p0
                        iget-object v0, v0, $stateField
                        if-eqz v0, :original
                        invoke-static/range { p0 .. p2 }, $EXTENSION_CLASS->present(${EXTENSION_TIMELINE_INTERFACE}J)Ljava/util/List;
                        move-result-object v0
                        return-object v0
                        :original
                        nop
                    """
                )
            }
        }
    }
}

private fun com.android.tools.smali.dexlib2.iface.Method.singleReturnIndex(): Int? =
    implementation?.instructions?.withIndex()?.filter { it.value.opcode == Opcode.RETURN_VOID }
        ?.singleOrNull()?.index

/** Identifies start, end and text lists by the source of each constructor assignment. */
private fun resolveCaptionHistoryFields(constructor: com.android.tools.smali.dexlib2.iface.Method): List<FieldReference>? {
    val receiver = constructor.p0Register
    val origins = mutableMapOf(receiver + 1 to 0, receiver + 2 to 1, receiver + 3 to 2)
    val fields = mutableMapOf<Int, FieldReference>()
    // Newer histories retain a native decode cache and its enable flag after the three lists.
    // They are passed through unchanged; neither field is part of the text/timing identity.
    val auxiliary = constructor.parameterTypes.drop(3).mapIndexed { index, type ->
        receiver + 4 + index to type.toString()
    }.toMap().toMutableMap()
    val auxiliaryFields = mutableSetOf<FieldReference>()
    var wrapped: Int? = null
    val code = constructor.implementation?.instructions ?: return null
    for (instruction in code) {
        if (wrapped != null && instruction.opcode != Opcode.MOVE_RESULT_OBJECT) return null
        when (instruction.opcode) {
            Opcode.INVOKE_DIRECT -> {
                val call = instruction as? FiveRegisterInstruction ?: return null
                val method = instruction.getReference<MethodReference>() ?: return null
                if (call.registerCount != 1 || call.registerC != receiver ||
                    method.definingClass != "Ljava/lang/Object;" || method.name != "<init>") return null
            }
            Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_OBJECT_16 -> {
                val move = instruction as? TwoRegisterInstruction ?: return null
                if (move.registerA == receiver) return null
                val origin = origins[move.registerB]
                val auxiliaryType = auxiliary[move.registerB]
                if (origin != null) {
                    origins[move.registerA] = origin
                    auxiliary.remove(move.registerA)
                } else {
                    if (auxiliaryType == null || auxiliaryType == "Z") return null
                    auxiliary[move.registerA] = auxiliaryType
                    origins.remove(move.registerA)
                }
            }
            Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE -> {
                val method = instruction.getReference<MethodReference>() ?: return null
                if (method.definingClass !in setOf("Ljava/util/Collections;", "Lj$/util/DesugarCollections;") ||
                    method.name != "unmodifiableList" || method.parameterTypes != listOf("Ljava/util/List;") ||
                    method.returnType != "Ljava/util/List;") return null
                val argument = when (instruction) {
                    is FiveRegisterInstruction -> instruction.registerC
                    is RegisterRangeInstruction -> instruction.startRegister
                    else -> return null
                }
                wrapped = origins[argument] ?: return null
            }
            Opcode.MOVE_RESULT_OBJECT -> {
                val dest = (instruction as? OneRegisterInstruction)?.registerA ?: return null
                if (dest == receiver) return null
                origins[dest] = wrapped ?: return null
                auxiliary.remove(dest)
                wrapped = null
            }
            Opcode.IPUT_OBJECT, Opcode.IPUT_BOOLEAN -> {
                val store = instruction as? TwoRegisterInstruction ?: return null
                val field = store.getReference<FieldReference>() ?: return null
                if (store.registerB != receiver || field.definingClass != constructor.definingClass) return null
                val origin = origins[store.registerA]
                if (origin != null) {
                    if (instruction.opcode != Opcode.IPUT_OBJECT || field.type != "Ljava/util/List;" ||
                        field in fields.values || fields.put(origin, field) != null) return null
                } else {
                    val type = auxiliary[store.registerA] ?: return null
                    if (field.type != type || (instruction.opcode == Opcode.IPUT_BOOLEAN) != (type == "Z") ||
                        !auxiliaryFields.add(field)) return null
                }
            }
            Opcode.RETURN_VOID -> return if (fields.size == 3 &&
                auxiliaryFields.size == constructor.parameterTypes.size - 3) List(3) { fields.getValue(it) } else null
            else -> return null
        }
    }
    return null
}
