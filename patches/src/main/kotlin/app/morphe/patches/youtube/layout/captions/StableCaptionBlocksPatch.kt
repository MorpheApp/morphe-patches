/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/4149
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.removeInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.p0Register
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.layout.flyout.FeedBottomSheetFlyoutFingerprint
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
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/captions/StableCaptionBlocks;"
private const val EXTENSION_MENU_CLASS =
    "Lapp/morphe/extension/youtube/patches/captions/CaptionMenu;"
private const val EXTENSION_POSITION_CLASS =
    "Lapp/morphe/extension/youtube/patches/captions/CaptionPosition;"
private const val EXTENSION_VIEWPORT_CLASS =
    "Lapp/morphe/extension/youtube/patches/captions/CaptionViewportPatch;"
private const val EXTENSION_VIEWPORT_POLICY =
    "Lapp/morphe/extension/youtube/patches/captions/CaptionViewportPolicy;"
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
private const val EXTENSION_DARK_PAIR_CLASS =
    "Lapp/morphe/extension/youtube/patches/captions/DarkTextCaptionPair;"
private const val EXTENSION_DARK_PAIR_HISTORY_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/captions/DarkTextCaptionPair$TextHistory;"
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
        hookNativeCaptionSheet()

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

            getCaptionAuthoredBackgroundFingerprint(cueType, settingsField.type).let {
                val style = it.instructionMatches[2].fieldReference
                val color = it.instructionMatches[3].fieldReference
                val opacity = it.instructionMatches[5].fieldReference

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
                    """
                )
            }

            val compareAnchors = anchorFields.joinToString("\n") { field ->
                val read = if (field.type == "Z") "iget-boolean" else "iget"
                """
                    $read v2, v0, $field
                    $read v3, v1, $field
                    if-ne v2, v3, :authored
                """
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
            nativeMeasure.wrapCaptionMeasure("patch_measureNativeCaption") { nativeBody ->
                """
                        invoke-static { p0, p1 }, $EXTENSION_VIEWPORT_CLASS->limitWindowWidth(Landroid/view/View;I)I
                        move-result p1
                        invoke-static { p0, p1 }, $EXTENSION_CLASS->prepare(Landroid/view/View;I)$EXTENSION_FRAME_CLASS
                        move-result-object v0
                        if-eqz v0, :measure
                        # Complete automatic cues keep the first native measurement unless
                        # the actual rows demonstrate a correctable wrapping problem.
                        invoke-direct { p0, p1, p2 }, $nativeBody
                        invoke-static { p0, p1, v0 }, $EXTENSION_CLASS->reflow(Landroid/view/View;I$EXTENSION_FRAME_CLASS)Z
                        move-result v0
                        if-eqz v0, :overlay
                        :measure
                        invoke-direct { p0, p1, p2 }, $nativeBody
                        invoke-static { p0 }, $EXTENSION_CLASS->restoreAfterLayoutMismatch(Landroid/view/View;)Z
                        move-result v0
                        if-eqz v0, :overlay
                        invoke-direct { p0, p1, p2 }, $nativeBody
                        :overlay
                        invoke-static { p0, p1 }, $EXTENSION_VIEWPORT_CLASS->retryPublisherWidth(Landroid/view/View;I)I
                        move-result v0
                        if-eq v0, p1, :done
                        invoke-direct { p0, v0, p2 }, $nativeBody
                        :done
                        invoke-static { p0 }, $EXTENSION_OVERLAY_CLASS->afterMeasure(Landroid/view/View;)V
                        return-void
                """
            }
        }

        CaptionWindowLayoutFingerprint.method.apply {
            findInstructionIndicesReversedOrThrow(Opcode.RETURN_VOID).forEach { index ->
                addInstruction(
                    index,
                    "invoke-static { p0 }, $EXTENSION_OVERLAY_CLASS->afterLayout(Landroid/view/View;)V"
                )
            }
        }

        // Player subclasses can recreate the cue placement.
        val basePresenter = getCaptionOverlayPresenterFingerprint(cueType).method
        basePresenter.addInstructions(
            0,
            """
                invoke-static { p1 }, $EXTENSION_CLASS->centerBlocks(Ljava/util/List;)Ljava/util/List;
                move-result-object p1
            """
        )

        // Install publisher placement before the ordinary viewport layout hook.
        val viewportLayout = getCaptionOverlayLayoutFingerprint(cueType)
        installPublisherPlacement(viewportLayout.instructionMatches[4].methodReference, basePresenter)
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
        // The overlay can shrink without new caption window layouts (for example, paused PiP).
        viewportLayout.method.apply {
            findInstructionIndicesReversedOrThrow(Opcode.RETURN_VOID).forEach { index ->
                addInstructionsAtControlFlowLabel(
                    index,
                    "invoke-static { p0 }, Lapp/morphe/extension/youtube/patches/captions/CaptionPresentation;->afterViewportLayout(Landroid/view/View;)V"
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
                            invoke-static { p0 }, $EXTENSION_CLASS->takeState(Ljava/lang/Object;)$EXTENSION_STATE_CLASS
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
                hookDarkTextCaptionPair(sampler)

                methods.add(sampler.cloneMutable(name = "patch_getOriginalCaptions"))
                hookScrubPreview(sampler)

                sampler.addInstructions(
                    0,
                    """
                        iget-object v0, p0, $stateField
                        if-eqz v0, :original
                        invoke-static { p0, p1, p2 }, $EXTENSION_CLASS->present(${EXTENSION_TIMELINE_INTERFACE}J)Ljava/util/List;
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

/** Only the drag sample is posted to an executor. The other call builds cue ranges. */
private fun hookScrubPreview(sampler: MethodReference) {
    val preview = Fingerprint(
        name = "run",
        returnType = "V",
        filters = listOf(
            methodCall(smali = sampler.toString(), opcode = Opcode.INVOKE_VIRTUAL),
            opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
            opcode(Opcode.NEW_INSTANCE, location = MatchAfterWithin(3)),
            methodCall(name = "<init>", opcode = Opcode.INVOKE_DIRECT, location = MatchAfterWithin(3)),
            methodCall("Ljava/util/concurrent/Executor;->execute(Ljava/lang/Runnable;)V",
                location = MatchAfterWithin(5)),
        ),
    ).matchAll(1..1).single()
    val steps = preview.instructionMatches
    val sample = steps[0].instruction.registersUsed
    // The host can wrap the Runnable before execution. Verify the input at its constructor.
    val task = steps[2].getInstruction<OneRegisterInstruction>().registerA
    val post = steps[3].instruction.registersUsed
    check(sample.size == 3 && post.size >= 3 && post[0] == task &&
            post[2] == steps[1].getInstruction<OneRegisterInstruction>().registerA &&
            steps[3].methodReference.parameterTypes[1].toString() == "Ljava/lang/Object;") {
        "Scrub task must receive the sampled cue list"
    }
    preview.method.replaceInstruction(steps[0].index,
        "invoke-static { v${sample[0]}, v${sample[1]}, v${sample[2]} }, " +
                "$EXTENSION_CLASS->preview(${EXTENSION_TIMELINE_INTERFACE}J)Ljava/util/List;")
}

/**
 * Dark text that follows a transparent caption is shown with the text it replaces.
 */
private fun hookDarkTextCaptionPair(sampler: MutableMethod) {
    val reads = getCaptionSamplerTextReadsFingerprint(sampler).instructionMatches
    val windowType = reads[0].fieldReference.definingClass
    val historyType = reads[2].methodReference.definingClass

    validateCaptionHistoryOperands(historyType)
    val historyRead = reads[0].getInstruction<TwoRegisterInstruction>()
    val zero = reads[1].getInstruction<OneRegisterInstruction>()
    val search = reads[2].getInstruction<FiveRegisterInstruction>()
    val textRead = reads[3].getInstruction<TwoRegisterInstruction>()
    val first = reads[4].getInstruction<FiveRegisterInstruction>()
    val second = reads[8].getInstruction<FiveRegisterInstruction>()
    check(search.registerC == historyRead.registerA && search.registerF == zero.registerA &&
            textRead.registerB == historyRead.registerA && textRead.registerA == first.registerC &&
            first.registerC == second.registerC && reads[3].fieldReference ==
                getCaptionTextHistoryConstructorFingerprint(historyType).instructionMatches[8].fieldReference) {
        "Caption sampler text reads do not share the selected history"
    }

    getCaptionTextHistoryConstructorFingerprint(historyType).let {
        mutableClassDefBy(historyType).apply {
            listOf("patch_getDarkPairStarts", "patch_getDarkPairEnds", "patch_getDarkPairText")
                .zip(listOf(2, 5, 8)).forEach { (name, index) ->
                    addPatchInterface(EXTENSION_DARK_PAIR_HISTORY_INTERFACE, name, it.instructionMatches[index].fieldReference)
                }
        }
    }

    getCaptionTimelineWindowConstructorFingerprint(windowType, historyType).method.apply {
        addInstructionsAtControlFlowLabel(
            indexOfFirstInstructionReversedOrThrow(Opcode.RETURN_VOID),
            "invoke-static { p1, p2 }, $EXTENSION_DARK_PAIR_CLASS->bind(I$EXTENSION_DARK_PAIR_HISTORY_INTERFACE)V"
        )
    }

    CaptionWindowsConstructorFingerprint.method.apply {
        addInstructionsAtControlFlowLabel(
            indexOfFirstInstructionReversedOrThrow(Opcode.RETURN_VOID),
            "invoke-static {}, $EXTENSION_DARK_PAIR_CLASS->finish()V"
        )
    }

    listOf(reads[4], reads[8]).forEach { read ->
        val call = read.getInstruction<FiveRegisterInstruction>()

        sampler.replaceInstruction(
            read.index,
            "invoke-static { v${call.registerC}, v${call.registerD} }, " +
                    "$EXTENSION_DARK_PAIR_CLASS->sampleText(Ljava/util/List;I)Ljava/lang/Object;"
        )
    }

    setExtensionIsPatchIncluded(EXTENSION_DARK_PAIR_CLASS)
}

/** Keep the original measure body intact and preserve incoming specs for any retry. */
internal fun MutableMethod.wrapCaptionMeasure(bodyName: String, body: (MutableMethod) -> String) {
    val nativeBody = cloneMutable(
        name = bodyName,
        accessFlags = AccessFlags.PRIVATE.value or AccessFlags.FINAL.value,
    )
    val wrapper = ImmutableMethod(
        definingClass, name, parameters, returnType, accessFlags, annotations,
        hiddenApiRestrictions, MutableMethodImplementation(4),
    ).toMutable().apply { addInstructions(0, body(nativeBody)) }
    mutableClassDefBy(definingClass).methods.apply {
        remove(this@wrapCaptionMeasure)
        add(nativeBody)
        add(wrapper)
    }
}

/** Publisher cues retain native measurement and layout, with Web's safe-area arguments. */
private fun installPublisherPlacement(nativePlacement: MethodReference, basePresenter: MethodReference) {
    // Keep the native q/r functions and change only their per-cue safe-area arguments.
    val presenterClass = mutableClassDefBy(nativePlacement.definingClass)
    val nativePosition = presenterClass.methods.single {
        it.name == nativePlacement.name && it.parameterTypes == nativePlacement.parameterTypes
                && it.returnType == "V"
    }
    check(nativePosition.p0Register > 0) { "Native caption placement has no scratch register" }
    nativePosition.addInstructions(0, """
        invoke-static { p2 }, $EXTENSION_POSITION_CLASS->useWebPublisherPlacement(Ljava/lang/Object;)Z
        move-result v0
        if-eqz v0, :original
        invoke-virtual { p0 }, Landroid/view/View;->getWidth()I
        move-result p3
        invoke-static { p3 }, $EXTENSION_VIEWPORT_POLICY->publisherWebSafeSize(I)I
        move-result p5
        invoke-static { p3 }, $EXTENSION_VIEWPORT_POLICY->publisherWebInset(I)I
        move-result p3
        invoke-virtual { p0 }, Landroid/view/View;->getHeight()I
        move-result p4
        invoke-static { p4 }, $EXTENSION_VIEWPORT_POLICY->publisherWebSafeSize(I)I
        move-result p6
        invoke-static { p4 }, $EXTENSION_VIEWPORT_POLICY->publisherWebInset(I)I
        move-result p4
        :original
        nop
    """)
    // New presenters store left/right reservations; older presenters only store the left one.
    val measure = presenterClass.methods.single { it.name == "onMeasure" &&
            it.parameterTypes.map(CharSequence::toString) == listOf("I", "I") }
    val measureFields = measure.implementation!!.instructions.mapNotNull {
        if (it.opcode == Opcode.IGET) (it as? ReferenceInstruction)?.reference as? FieldReference else null
    }.toSet()
    val reservationSetters = presenterClass.methods.mapNotNull { method ->
        val count = method.parameterTypes.size
        if (method.returnType != "V" || count !in 1..2
                || method.parameterTypes.any { it.toString() != "I" }
                || method.accessFlags and AccessFlags.STATIC.value != 0) return@mapNotNull null
        val instructions = method.implementation?.instructions ?: return@mapNotNull null
        if (instructions.size != count + 1 || instructions.last().opcode != Opcode.RETURN_VOID
                || instructions.take(count).any { it.opcode != Opcode.IPUT }) return@mapNotNull null
        val stores = instructions.take(count).map { it as TwoRegisterInstruction }
        if (stores.any { it.registerB != method.p0Register }
                || stores.map { it.registerA }.toSet() != (1..count).map { method.p0Register + it }.toSet())
            return@mapNotNull null
        stores.sortedBy { it.registerA }.map { (it as ReferenceInstruction).reference as FieldReference }
            .takeIf { fields -> fields.distinct().size == count &&
                    fields.all { it.definingClass == presenterClass.type && it.type == "I" && it in measureFields } }
    }
    val reservations = reservationSetters.singleOrNull { it.size == 2 }
        ?: reservationSetters.singleOrNull { it.size == 1 }
    reservations?.let { fields ->
        presenterClass.addPatchInterface(EXTENSION_VIEWPORT_INTERFACE, "patch_getCaptionLeftReservation", fields[0])
        if (fields.size == 2) {
            presenterClass.addPatchInterface(EXTENSION_VIEWPORT_INTERFACE, "patch_getCaptionRightReservation", fields[1])
        } else {
            presenterClass.addPatchInterface(EXTENSION_VIEWPORT_INTERFACE, "patch_getCaptionRightReservation",
                "const/4 v0, 0x0\nreturn v0")
        }
    }
    // Read the actual native user-size field, including when a Watch subclass skips f().
    val nativeScaleFields = presenterClass.methods.filter {
        it.returnType == "V" && it.parameterTypes.map(CharSequence::toString) == listOf("F")
    }.flatMap { method ->
        val instructions = method.implementation?.instructions.orEmpty()
        val calls = instructions.mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }
        if (calls.none { it.name == "getWidth" } || calls.none { it.name == "getHeight" })
            emptyList()
        else instructions.filter { it.opcode == Opcode.IPUT }.mapNotNull { it ->
            val field = (it as? ReferenceInstruction)?.reference as? FieldReference
            field?.takeIf { it.definingClass == presenterClass.type && it.type == "F" }
        }
    }.distinct()
    val fontSetter = CaptionWindowFontSizeFingerprint.method
    val fontCalls = presenterClass.methods.flatMap { method ->
        if (method.parameterTypes.map(CharSequence::toString) != listOf(SUBTITLE_WINDOW_VIEW_CLASS)
                || method.returnType != "V" || method.accessFlags and AccessFlags.STATIC.value != 0)
            emptyList()
        else {
            val instructions = method.implementation?.instructions.orEmpty()
            instructions.mapIndexedNotNull { index, instruction ->
                val call = (instruction as? FiveRegisterInstruction) ?: return@mapIndexedNotNull null
                val reference = (instruction as? ReferenceInstruction)?.reference as? MethodReference
                // The native setter's size register must be dead after the call.
                val next = instructions.getOrNull(index + 1) as? TwoRegisterInstruction
                if (reference?.definingClass == fontSetter.definingClass && reference.name == fontSetter.name
                        && reference.parameterTypes == fontSetter.parameterTypes && reference.returnType == "V"
                        && call.registerCount == 2 && call.registerC == method.p0Register + 1
                        && method.p0Register < 15 && call.registerD < method.p0Register
                        && next?.opcode == Opcode.IGET_OBJECT && next.registerA == call.registerD
                        && next.registerB != call.registerD) Triple(method, index, call.registerD) else null
            }
        }
    }
    val scaleField = nativeScaleFields.singleOrNull()
    val fontCall = fontCalls.singleOrNull()
    if (scaleField != null && fontCall != null) {
        presenterClass.addPatchInterface(EXTENSION_VIEWPORT_INTERFACE, "patch_getCaptionUserScale",
            "iget v0, p0, $scaleField\nreturn v0")
        val (method, index, size) = fontCall
        method.addInstructionsAtControlFlowLabel(index, """
            invoke-static { p0, p1, v$size }, $EXTENSION_VIEWPORT_CLASS->publisherFontSize(Landroid/view/ViewGroup;Landroid/view/View;F)F
            move-result v$size
        """)
    }

    // Watch caches per-window vertical positions. Match that override separately from the
    // single-visible-cue rewrite. Experiment reads can live in unrelated configuration classes.
    val placement = watchOverride(nativePlacement, Fingerprint(
        name = nativePlacement.name,
        returnType = "V",
        parameters = nativePlacement.parameterTypes.map(CharSequence::toString),
        filters = listOf(
            methodCall("Landroid/util/SparseArray;->get(I)Ljava/lang/Object;"),
            methodCall("$SUBTITLE_WINDOW_VIEW_CLASS->layout(IIII)V"),
        ),
    ))
    val rewrite = watchOverride(basePresenter, Fingerprint(
        name = basePresenter.name,
        returnType = "V",
        parameters = listOf("Ljava/util/List;"),
        filters = listOf(
            methodCall("Landroid/text/TextUtils;->isEmpty(Ljava/lang/CharSequence;)Z"),
            opcode(Opcode.ADD_INT_LIT8),
            opcode(Opcode.IF_GT),
            newInstance(nativePlacement.parameterTypes[1].toString()),
            methodCall(name = basePresenter.name, parameters = listOf("Ljava/util/List;"),
                opcode = Opcode.INVOKE_SUPER),
        ),
    ))
    placement.addInstructions(0, """
        invoke-static/range { p2 .. p2 }, $EXTENSION_POSITION_CLASS->preservePublisherAnchor(Ljava/lang/Object;)Z
        move-result v0
        if-eqz v0, :original
        invoke-super/range { p0 .. p6 }, $nativePlacement
        return-void
        :original
        nop
    """)
    rewrite.addInstructions(0, """
        invoke-static/range { p1 .. p1 }, $EXTENSION_POSITION_CLASS->preserveSinglePublisherPlacement(Ljava/util/List;)Z
        move-result v0
        if-eqz v0, :original
        invoke-super/range { p0 .. p1 }, $basePresenter
        return-void
        :original
        nop
    """)
}

/** Do not silently drop publisher protection or skip an intervening override. */
private fun watchOverride(base: MethodReference, contract: Fingerprint): MutableMethod {
    val matches = contract.matchAll().filter {
        val parent = it.classDef.superclass ?: return@filter false
        parent == base.definingClass || classDefByOrNull(parent)?.let { intermediate ->
            intermediate.superclass == base.definingClass && intermediate.methods.none { method ->
                method.name == base.name && method.parameterTypes == base.parameterTypes
            }
        } == true
    }
    val override = checkNotNull(matches.singleOrNull()) {
        "Expected one Watch override of $base, found " + matches.size
    }.method
    check(override.p0Register > 0) { "Watch override needs a local register: $override" }
    return override
}

/** The three same-typed lists must retain their constructor argument identity. */
internal fun validateCaptionHistoryOperands(historyType: String) {
    val match = getCaptionTextHistoryConstructorFingerprint(historyType)
    val constructor = match.method
    check(constructor.parameterTypes.take(3) == List(3) { "Ljava/util/List;" }) {
        "Unexpected caption history arguments"
    }
    val fields = mutableSetOf<Any>()
    for (part in 0..2) {
        val call = match.instructionMatches[part * 3].getInstruction<FiveRegisterInstruction>()
        val result = match.instructionMatches[part * 3 + 1].getInstruction<OneRegisterInstruction>()
        val store = match.instructionMatches[part * 3 + 2].getInstruction<TwoRegisterInstruction>()
        check(call.registerCount == 1 && call.registerC == constructor.p0Register + part + 1 &&
                result.registerA == store.registerA && store.registerB == constructor.p0Register &&
                fields.add(match.instructionMatches[part * 3 + 2].fieldReference)) {
            "Caption history list does not originate from its matching constructor argument"
        }
    }
}
