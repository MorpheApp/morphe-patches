/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.Match
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.removeInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstructions
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_21_15_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_23_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_46_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_49_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.util.findInstructionIndicesReversed
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.indexOfFirstInstructionReversedOrThrow
import app.morphe.util.insertLiteralOverride
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction21t
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/captions/NativeCaptionFormatting;"
private const val EXTENSION_DIRECTION_CLASS =
    "Lapp/morphe/extension/youtube/patches/captions/NativeCaptionDirection;"
private const val EXTENSION_CUE_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/captions/NativeCaptionFormatting$Cue;"
private const val EXTENSION_STYLE_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/captions/NativeCaptionFormatting$Style;"
private const val EXTENSION_WINDOW_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/captions/NativeCaptionFormatting$Window;"
private const val EXTENSION_ALTERNATE_WINDOW_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/captions/NativeCaptionFormatting$AlternateWindow;"
private const val EXTENSION_PEN_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/captions/NativeCaptionFormatting$Pen;"
private const val EXTENSION_WINDOW_STYLE_CLASS =
    $$"Lapp/morphe/extension/youtube/patches/captions/NativeCaptionFormatting$WindowStyle;"
private const val EXTENSION_RICH_OUTLINE_INTERFACE =
    $$"Lapp/morphe/extension/youtube/patches/captions/NativeCaptionFormatting$RichOutline;"
private const val EXTENSION_SEGMENT_BACKGROUND_CLASS =
    $$"Lapp/morphe/extension/youtube/patches/captions/NativeCaptionFormatting$SegmentBackground;"
private const val EXTENSION_LEGACY_PEN_CLASS =
    "Lapp/morphe/extension/youtube/patches/captions/LegacyCaptionPen;"
private const val EXTENSION_APPEARANCE_STYLE_CLASS =
    "Lapp/morphe/extension/youtube/patches/captions/CaptionAppearanceStyle;"
private const val EXTENSION_POSITION_CLASS =
    "Lapp/morphe/extension/youtube/patches/captions/CaptionPosition;"
private const val EXTENSION_TRANSLATED_PENS_CLASS =
    "Lapp/morphe/extension/youtube/patches/captions/TranslatedCaptionPensPatch;"

private const val PUBLISHER_PLACEMENT_FIELD = "patch_publisherPlacement"
private const val PROTECTED_TRACK_FIELD = "patch_protectedPublisherTrack"
private const val EXTENSION_PUBLISHER_POLICY =
    "Lapp/morphe/extension/youtube/patches/captions/PublisherCaptionPolicy;"
private const val WINDOW_STYLE_FIELD = "patch_publisherWindowStyle"

private fun publicField(definingClass: String, name: String, type: String) =
    ImmutableField(definingClass, name, type, AccessFlags.PUBLIC.value, null, null, null).toMutable()

/**
 * Keeps the publisher styling and placement of captions: pen colors, opacity, fonts, sizes,
 * edges, script offsets, ruby, segment backgrounds, window style, alignment and position.
 */
internal val nativeCaptionFormattingPatch = patch {
    dependsOn(sharedExtensionPatch, versionCheckPatch, stableCaptionBlocksPatch, translatedCaptionPensPatch)

    execute {
        if (!is_21_15_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning(
                "Publisher caption formatting requires YouTube 21.15+"
            )
        }

        installNativeCaptionFormatting()
    }
}

/** Strict installation: unresolved native contracts propagate as patch failures. */
internal fun installNativeCaptionFormatting() {
    hookIndependentCaptionDefaults()
    val settingsField = CaptionCueToStringFingerprint.instructionMatches[4].fieldReference
    val cueType = settingsField.definingClass

    val lineBackground = getCaptionAuthoredBackgroundFingerprint(cueType, settingsField.type)
    val styleField = lineBackground.instructionMatches[2].fieldReference
    val lineColorField = lineBackground.instructionMatches[3].fieldReference
    val lineOpacityField = lineBackground.instructionMatches[5].fieldReference
    val userLineColorField = lineBackground.instructionMatches[6].fieldReference

    // Window style of the cue.
    val cueWindowStyleField = publicField(styleField.type, WINDOW_STYLE_FIELD, EXTENSION_WINDOW_STYLE_CLASS)
    mutableClassDefBy(styleField.type).apply {
        instanceFields.add(cueWindowStyleField)
        addPatchInterface(EXTENSION_STYLE_INTERFACE, "patch_getLineColor", lineColorField)
        addPatchInterface(EXTENSION_STYLE_INTERFACE, "patch_getLineOpacity", lineOpacityField)
        addPatchInterface(EXTENSION_STYLE_INTERFACE, "patch_getPublisherWindowStyle", cueWindowStyleField)
    }

    val publisherPlacementField = hookPublisherWindowStyle(cueWindowStyleField)
    val protectedTrackField = publicField(settingsField.type, PROTECTED_TRACK_FIELD, "Z")

    mutableClassDefBy(cueType).apply {
        for ((getter, flag) in listOf(
            "patch_hasPublisherPlacement" to publisherPlacementField,
            "patch_hasProtectedPublisherTrack" to protectedTrackField
        )) {
            addPatchInterface(EXTENSION_CUE_INTERFACE, getter, """
                iget-object v0, p0, $settingsField
                if-eqz v0, :absent
                iget-boolean v0, v0, $flag
                return v0
                :absent
                const/4 v0, 0x0
                return v0
            """)
        }

        addPatchInterface(
            EXTENSION_CUE_INTERFACE,
            "patch_getCaptionStyle",
            """
                iget-object v0, p0, $settingsField
                if-eqz v0, :done
                iget-object v0, v0, $styleField
                :done
                return-object v0
            """
        )
    }

    hookPublisherPen()

    // Rows rebind during measurement using the current presentation and native edge type.
    val edgeTypeField = CaptionRowEdgeTypeFingerprint.instructionMatches.first().fieldReference
    CaptionRowSetTextFingerprint.method.addInstructions(
        0,
        """
            iget v0, p0, $edgeTypeField
            invoke-static { p0, p1, v0 }, $EXTENSION_CLASS->prepareRowText(Landroid/view/View;Ljava/lang/CharSequence;I)Ljava/lang/CharSequence;
            move-result-object p1
        """
    )

    hookSegmentBackgroundDrawing()
    hookLineContour()
    // Keep the native row's cap, padding and width rounding. Only its desired
    // advance can be too small for a complete directional Ruby or multi-column plan.
    CaptionRowTextWidthFingerprint.method.apply {
        val calls = implementation!!.instructions.mapIndexedNotNull { index, instruction ->
            val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference
            index.takeIf { call?.definingClass == "Landroid/text/Layout;" && call.name == "getDesiredWidth"
                    && call.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/CharSequence;", "Landroid/text/TextPaint;") }
        }
        check(calls.isNotEmpty())
        calls.asReversed().forEach { index ->
            val registers = getInstruction(index).registersUsed
            replaceInstructions(index, "invoke-static { v${registers[0]}, v${registers[1]} }, $EXTENSION_DIRECTION_CLASS->desiredWidth(Ljava/lang/CharSequence;Landroid/text/TextPaint;)F")
        }
    }
    hookWindowRowPlacementComparison(settingsField)

    // Regular caption window.
    val setter = CaptionWindowSetterFingerprint
    mutableClassDefBy(SUBTITLE_WINDOW_VIEW_CLASS).apply {
        addPatchInterface(EXTENSION_WINDOW_INTERFACE, "patch_getStyledCue", setter.instructionMatches[0].fieldReference)
        addPatchInterface(EXTENSION_WINDOW_INTERFACE, "patch_getUserLineColor", userLineColorField)
        val fontSetter = CaptionWindowFontSizeFingerprint.method
        val fontCall = if (fontSetter.accessFlags and AccessFlags.PRIVATE.value != 0)
            "invoke-direct" else "invoke-virtual"
        addPatchInterface(EXTENSION_WINDOW_INTERFACE, "patch_setCaptionFontSize", """
            $fontCall/range { p0 .. p1 }, $fontSetter
            return-void
        """)
    }
    hookWindowDrawing(setter.method, setter.instructionMatches[5], setter.instructionMatches[6])

    // Alternate caption window, a subclass that stores its own cue and user background.
    val alternateSetter = getAlternateCaptionWindowSetterFingerprint(cueType, setter.method.name)
    val alternateType = alternateSetter.classDef.type
    val alternateCueField = alternateSetter.instructionMatches[0].fieldReference
    // In 21.49+ the subclass inherits the final background setter of the regular window, which is already hooked.
    hookWindowDrawing(
        alternateSetter.method, alternateSetter.instructionMatches[2], alternateSetter.instructionMatches[3],
        hookBackground = !is_21_49_or_greater
    )
    hookAlternateAlignment(alternateType, alternateCueField, settingsField)

    // The subclass overrides these methods.
    mutableClassDefBy(SUBTITLE_WINDOW_VIEW_CLASS).methods.filter {
        it.name in setOf(
            "patch_getStyledCue", "patch_getUserLineColor", "patch_getUserWindowColor", "patch_setUserWindowColor"
        )
    }.forEach { method ->
        method.accessFlags = method.accessFlags and AccessFlags.FINAL.value.inv()
    }

    val backgroundUpdater = getAlternateCaptionWindowBackgroundFingerprint(
        alternateType, CaptionRowLayoutFingerprint.classDef.type
    )
    val alternateUserColorField = backgroundUpdater.instructionMatches[0].fieldReference
    val resolveBackground = "$alternateType->patch_resolvedLineBackground()I"
    mutableClassDefBy(alternateType).apply {
        // This presenter overrides the setter without delegating to SubtitleWindowView.
        val base = CaptionWindowFontSizeFingerprint.method
        val alternate = Fingerprint(
            definingClass = alternateType,
            name = base.name,
            parameters = listOf("F"),
            returnType = "V",
            filters = listOf(
                methodCall(smali = "Ljava/lang/Math;->abs(F)F"),
                fieldAccess(definingClass = "this", opcode = Opcode.IPUT, type = "F"),
            ),
        ).method
        check(alternate.implementation!!.instructions.none {
            (it as? ReferenceInstruction)?.reference == base
        }) { "Alternate caption font setter delegates to the already scaled base setter" }
        alternate.hookWindowFontSize()

        addPatchInterface(EXTENSION_WINDOW_INTERFACE, "patch_getStyledCue", alternateCueField)
        addPatchInterface(EXTENSION_WINDOW_INTERFACE, "patch_getUserLineColor", alternateUserColorField)
        val measureRow = instanceFields.single { it.type == CaptionRowLayoutFingerprint.classDef.type }
        addPatchInterface(EXTENSION_ALTERNATE_WINDOW_INTERFACE, "patch_getDirectionalMeasureRow", measureRow)
        addPatchInterface(
            EXTENSION_ALTERNATE_WINDOW_INTERFACE,
            "patch_resolvedLineBackground",
            """
                iget v0, p0, $alternateUserColorField
                iget-object v1, p0, $alternateCueField
                invoke-static { v0, v1 }, $EXTENSION_CLASS->resolveAlternateLineBackground(ILjava/lang/Object;)I
                move-result v0
                return v0
            """
        )
    }

    // Keep the original user color for the next cue.
    backgroundUpdater.method.addInstructions(
        backgroundUpdater.instructionMatches[0].index + 1,
        """
            invoke-virtual { p0 }, $resolveBackground
            move-result p1
        """
    )

    getAlternateCaptionWindowMeasureFingerprint(alternateType, alternateUserColorField).let {
        val read = it.instructionMatches.first()
        val registers = read.getInstruction<TwoRegisterInstruction>()

        it.method.replaceInstruction(
            read.index,
            "invoke-virtual { v${registers.registerB} }, $resolveBackground"
        )
        it.method.addInstruction(read.index + 1, "move-result v${registers.registerA}")

        // The regular window already has a native measure/retry wrapper. Keep the
        // alternate presenter's own measurement and retry only a rejected directional cue.
        it.method.wrapCaptionMeasure("patch_measureNativeDirection") { nativeBody ->
            """
                    invoke-static { p0 }, $EXTENSION_DIRECTION_CLASS->prepareMultiRow(Landroid/view/View;)V
                    invoke-direct { p0, p1, p2 }, $nativeBody
                    invoke-static { p0 }, $EXTENSION_DIRECTION_CLASS->restoreMultiRowAfterMismatch(Landroid/view/View;)Z
                    move-result v0
                    if-eqz v0, :done
                    invoke-direct { p0, p1, p2 }, $nativeBody
                    :done
                    return-void
            """
        }
    }

    alternateSetter.method.addInstruction(
        alternateSetter.instructionMatches[0].index + 1,
        "invoke-static { p0 }, $EXTENSION_CLASS->refreshLineBackground(Landroid/view/ViewGroup;)V"
    )

    // A window is reused if its cue is equal, but the style or placement can still differ.
    getCaptionWindowReuseFingerprint(cueType).matchAll().forEach { match ->
        val result = match.instructionMatches[1].getInstruction<OneRegisterInstruction>().registerA
        val setterCall = match.instructionMatches.last().getInstruction<FiveRegisterInstruction>()

        match.method.addInstructions(
            match.instructionMatches[2].index,
            """
                invoke-static { v$result, v${setterCall.registerC}, v${setterCall.registerD} }, $EXTENSION_CLASS->canReuseCue(ZLjava/lang/Object;Ljava/lang/Object;)Z
                move-result v$result
            """
        )
    }

    hookAlternatePublisherPlacement(cueType, settingsField)

    setExtensionIsPatchIncluded(EXTENSION_APPEARANCE_STYLE_CLASS)
}

private const val CAPTION_BASE_STYLE_CLASS = "Lapp/morphe/extension/youtube/patches/captions/CaptionBaseStyle;"
private const val PLATFORM_CAPTION_STYLE = "Landroid/view/accessibility/CaptioningManager\$CaptionStyle;"

/**
 * Keep Android appearance out of the caption style adapter, its scale source and its listener.
 * Leave independent users of CaptioningManager (including system CC enablement) alone.
 */
private fun hookIndependentCaptionDefaults() {
    val styleFields = setOf("foregroundColor", "backgroundColor", "windowColor", "edgeType", "edgeColor")
    val manager = "Landroid/view/accessibility/CaptioningManager;"
    val typeface = "$PLATFORM_CAPTION_STYLE->getTypeface()Landroid/graphics/Typeface;"
    // A native font resolver takes the same style that the system-style adapter constructs.
    val resolver = Fingerprint(
        returnType = "Landroid/graphics/Typeface;",
        parameters = listOf("Landroid/content/Context;", "L"),
        filters = listOf(methodCall(typeface)),
    ).matchAll().single().method
    val style = resolver.parameterTypes[1].toString()
    val adapter = Fingerprint(
        definingClass = style,
        name = "<init>",
        filters = listOf(fieldAccess(smali = "$PLATFORM_CAPTION_STYLE->foregroundColor:I")),
    ).method
    adapter.apply {
        styleFields.forEach { field ->
            findInstructionIndicesReversedOrThrow(
                fieldAccess(definingClass = PLATFORM_CAPTION_STYLE, name = field, opcode = Opcode.IGET)
            ).forEach { index ->
                val register = getInstruction<TwoRegisterInstruction>(index).registerA
                replaceInstruction(index, "invoke-static {}, $CAPTION_BASE_STYLE_CLASS->$field()I")
                addInstruction(index + 1, "move-result v$register")
            }
        }
        replaceCalls(
            "$PLATFORM_CAPTION_STYLE->hasBackgroundColor()Z",
            "hasBackgroundColor()Z",
        )
    }
    resolver.replaceCalls(typeface, "typeface()Landroid/graphics/Typeface;")

    val provider = Fingerprint(
        returnType = style,
        parameters = emptyList(),
        filters = listOf(methodCall("$manager->getUserStyle()$PLATFORM_CAPTION_STYLE")),
    ).classDef.type
    val scale = "$manager->getFontScale()F"
    Fingerprint(
        definingClass = provider,
        returnType = "F",
        filters = listOf(methodCall(scale)),
    ).method.replaceCalls(scale, "fontScale()F")

    Fingerprint(
        name = "onFontScaleChanged",
        parameters = listOf("F"),
        superclass = "Landroid/view/accessibility/CaptioningManager\$CaptioningChangeListener;",
        filters = listOf(methodCall(definingClass = provider, parameters = listOf("F"), returnType = "V")),
    ).method.addInstructions(0, """
        invoke-static {}, $CAPTION_BASE_STYLE_CLASS->fontScale()F
        move-result p1
    """)
}

/**
 * Replaces every call to [platformCall] in this method, since a method can read the same preference
 * more than once. The default takes no arguments and returns the same type as the platform call.
 */
private fun MutableMethod.replaceCalls(platformCall: String, baseMethod: String) {
    findInstructionIndicesReversed(methodCall(smali = platformCall)).forEach { index ->
        replaceInstruction(index, "invoke-static {}, $CAPTION_BASE_STYLE_CLASS->$baseMethod")
    }
}

private fun hookWindowRowPlacementComparison(settingsField: FieldReference) {
    val cueType = settingsField.definingClass
    val placement = CaptionSettingsPlacementFingerprint.instructionMatches
    val anchorField = placement[0].fieldReference
    val scrollField = placement[4].fieldReference

    mutableClassDefBy(cueType).addPatchInterface(
        EXTENSION_CUE_INTERFACE,
        "patch_hasSameWindowRowPlacement",
        """
            instance-of v0, p1, $cueType
            if-eqz v0, :changed
            check-cast p1, $cueType
            iget-object v0, p0, $settingsField
            iget-object v1, p1, $settingsField
            if-eq v0, v1, :same
            if-eqz v0, :changed
            if-eqz v1, :changed
            # Only the low three anchor bits align rows in the window.
            # The native presenter handles the outer X/Y position.
            iget v2, v0, $anchorField
            iget v3, v1, $anchorField
            xor-int/2addr v2, v3
            and-int/lit8 v2, v2, 0x7
            if-nez v2, :changed
            iget-boolean v2, v0, $scrollField
            iget-boolean v3, v1, $scrollField
            if-ne v2, v3, :changed
            :same
            const/4 v0, 0x1
            return v0
            :changed
            const/4 v0, 0x0
            return v0
        """
    )
}

/**
 * Adds fields to a copy constructor that copy the same fields of the source.
 */
private fun copyFieldsInCopyConstructor(type: String, vararg fields: FieldReference) {
    getTimedTextCopyConstructorFingerprint(type).let {
        val smali = fields.joinToString("\n") { field ->
            when (field.type) {
                "I" -> "iget v0, p1, $field\niput v0, p0, $field"
                "Z" -> "iget-boolean v0, p1, $field\niput-boolean v0, p0, $field"
                else -> "iget-object v0, p1, $field\niput-object v0, p0, $field"
            }
        }
        it.method.addInstructions(it.instructionMatches.first().index + 1, smali)
    }
}

private fun hookPublisherPen() {
    val definition = TimedTextPenDefinitionFingerprint.method
    fun penField(attribute: String, type: String) =
        getTimedTextAttributeFieldFingerprint(definition, attribute, type).instructionMatches.last().fieldReference

    val boldField = penField("b", "Z")
    val underlineField = penField("u", "Z")
    val italicField = penField("i", "Z")
    val foregroundField = penField("fc", "Ljava/lang/String;")
    val fontFamilyField = penField("fs", "I")
    val sizeField = penField("sz", "I")
    val offsetField = penField("of", "I")
    val edgeTypeField = penField("et", "I")
    val edgeColorField = penField("ec", "Ljava/lang/String;")
    val foregroundOpacityField = penField("fo", "I")
    val penType = fontFamilyField.definingClass

    val segmentBackgroundField = publicField(penType, "patch_segmentBackground", EXTENSION_SEGMENT_BACKGROUND_CLASS)
    val rubyField = publicField(penType, "patch_rubyPart", "I")
    val horizontalGroupField = publicField(penType, "patch_horizontalGroup", "I")
    val legacyOpacityField = publicField(penType, "patch_legacyForegroundOpacity", "I")
    val resolvedEdgeField = publicField(penType, "patch_resolvedPublisherEdgeColor", "Ljava/lang/String;")

    mutableClassDefBy(penType).apply {
        instanceFields.addAll(listOf(segmentBackgroundField, rubyField, horizontalGroupField, legacyOpacityField, resolvedEdgeField))

        addPatchInterface(EXTENSION_PEN_INTERFACE, "patch_getHorizontalGroup", horizontalGroupField)
        addPatchInterface(EXTENSION_PEN_INTERFACE, "patch_getLegacyForegroundOpacity", legacyOpacityField)
        addPatchInterface(EXTENSION_PEN_INTERFACE, "patch_getScriptOffset", offsetField)
        addPatchInterface(EXTENSION_PEN_INTERFACE, "patch_getRubyPart", rubyField)
        addPatchInterface(EXTENSION_PEN_INTERFACE, "patch_isBold", boldField)
        addPatchInterface(EXTENSION_PEN_INTERFACE, "patch_isUnderlined", underlineField)
        addPatchInterface(EXTENSION_PEN_INTERFACE, "patch_getFontFamily", fontFamilyField)
        addPatchInterface(EXTENSION_PEN_INTERFACE, "patch_getCaptionSize", sizeField)
        addPatchInterface(EXTENSION_PEN_INTERFACE, "patch_getPenEdge", edgeTypeField)
        addPatchInterface(EXTENSION_PEN_INTERFACE, "patch_getPenEdgeColor", edgeColorField)
        addPatchInterface(EXTENSION_PEN_INTERFACE, "patch_getResolvedPublisherEdgeColor", resolvedEdgeField)
        addPatchInterface(EXTENSION_PEN_INTERFACE, "patch_getForegroundOpacity", foregroundOpacityField)
        addPatchInterface(EXTENSION_PEN_INTERFACE, "patch_getSegmentBackground", segmentBackgroundField)
    }
    copyFieldsInCopyConstructor(penType, segmentBackgroundField, rubyField, horizontalGroupField, legacyOpacityField, resolvedEdgeField)

    // Legacy captions are HTML, which has no italic or foreground opacity without the pen.
    if (is_21_49_or_greater) {
        hookLegacyPenHtml2149(penType, italicField)
    } else listOf(
        Triple("<I>", italicField, false),
        Triple("</font>", foregroundField, true),
    ).forEach { (tag, field, closes) ->
        getLegacyPenHtmlFingerprint(penType, field, tag).let {
            val builder = it.instructionMatches[0].getInstruction<OneRegisterInstruction>().registerA
            val pen = it.instructionMatches[1].getInstruction<TwoRegisterInstruction>().registerB

            it.method.addInstructionsAtControlFlowLabel(
                it.instructionMatches[1].index,
                """
                    const/4 t0, ${if (closes) "0x1" else "0x0"}
                    invoke-static { v$builder, v$pen, t0 }, $EXTENSION_CLASS->appendLegacyEmphasis(Ljava/lang/StringBuilder;Ljava/lang/Object;Z)V
                """
            )
        }
    }

    hookLegacyHtmlDecoders()
    useLazyCaptionText()

    // Read the authored attributes after the last native attribute.
    getTimedTextAttributeFieldFingerprint(definition, "bo", "I").let {
        val store = it.instructionMatches.last().getInstruction<TwoRegisterInstruction>()
        val value = store.registerA
        val pen = store.registerB

        definition.addInstructions(
            it.instructionMatches.last().index + 1,
            """
                iget-object v$value, v$pen, $segmentBackgroundField
                invoke-static { p2, v$value }, $EXTENSION_CLASS->readSegmentBackground(Lorg/xml/sax/Attributes;$EXTENSION_SEGMENT_BACKGROUND_CLASS)$EXTENSION_SEGMENT_BACKGROUND_CLASS
                move-result-object v$value
                iput-object v$value, v$pen, $segmentBackgroundField
                iget v$value, v$pen, $rubyField
                invoke-static { p2, v$value }, $EXTENSION_CLASS->readRubyPart(Lorg/xml/sax/Attributes;I)I
                move-result v$value
                iput v$value, v$pen, $rubyField
                iget v$value, v$pen, $horizontalGroupField
                invoke-static { p2, v$value }, $EXTENSION_CLASS->readHorizontalGroup(Lorg/xml/sax/Attributes;I)I
                move-result v$value
                iput v$value, v$pen, $horizontalGroupField
                invoke-static { p2 }, $EXTENSION_CLASS->readLegacyForegroundOpacity(Lorg/xml/sax/Attributes;)I
                move-result v$value
                iput v$value, v$pen, $legacyOpacityField
                invoke-static { p2 }, $EXTENSION_CLASS->readPublisherEdgeColor(Lorg/xml/sax/Attributes;)Ljava/lang/String;
                move-result-object v$value
                iput-object v$value, v$pen, $resolvedEdgeField
                if-eqz v$value, :native_edge
                iput-object v$value, v$pen, $edgeColorField
                :native_edge
                iget v$value, v$pen, $legacyOpacityField
            """
        )
    }

    hookOutlineSpan()

    // Apply the pen after the script offset of the translated pens patch.
    // 21.49+ builds the spans in a static method of another class.
    Fingerprint(
        filters = listOf(
            fieldAccess(reference = offsetField, opcode = Opcode.IGET),
            methodCall(smali = "$EXTENSION_TRANSLATED_PENS_CLASS->applyScriptOffset(Landroid/text/SpannableStringBuilder;I)V",
                location = MatchAfterImmediately()),
        ),
    ).let {
        val pen = it.instructionMatches.first().getInstruction<TwoRegisterInstruction>().registerB
        val call = it.instructionMatches.last()
        val builder = call.getInstruction<FiveRegisterInstruction>().registerC

        it.method.addInstruction(
            call.index + 1,
            "invoke-static { v$builder, v$pen }, $EXTENSION_CLASS->applyPen(Landroid/text/SpannableStringBuilder;Ljava/lang/Object;)V"
        )
        it.method.addInstructionsAtControlFlowLabel(
            call.index,
            "invoke-static { v$builder, v$pen }, $EXTENSION_CLASS->applyPublisherSize(Landroid/text/Spannable;Ljava/lang/Object;)V"
        )
    }
}

private fun hookLegacyPenHtml2149(penType: String, italicField: FieldReference) {
    listOf(false, true).forEach { closes ->
        getLegacyPenHtml2149Fingerprint(penType, italicField, closes).let {
            val method = it.method
            val builder = it.instructionMatches[0].getInstruction<OneRegisterInstruction>().registerA
            val italic = it.instructionMatches[1]
            val pen = italic.getInstruction<TwoRegisterInstruction>().registerB

            if (closes) {
                // The italic check overwrites the pen. The parameter register is free after the
                // builder is created, so it keeps the pen until the color tag is closed.
                method.addInstructionsAtControlFlowLabel(
                    it.instructionMatches[3].index,
                    """
                        const/4 t0, 0x1
                        invoke-static { v$builder, p1, t0 }, $EXTENSION_CLASS->appendLegacyEmphasis(Ljava/lang/StringBuilder;Ljava/lang/Object;Z)V
                    """
                )
                method.addInstructionsAtControlFlowLabel(italic.index, "move-object p1, v$pen")
            } else {
                method.addInstructionsAtControlFlowLabel(
                    italic.index,
                    """
                        const/4 t0, 0x0
                        invoke-static { v$builder, v$pen, t0 }, $EXTENSION_CLASS->appendLegacyEmphasis(Ljava/lang/StringBuilder;Ljava/lang/Object;Z)V
                    """
                )
            }

            // The pen can have other styles without a color or italic.
            method.addInstruction(0, "const/4 p1, 0x0")
        }
    }
}

private fun hookOutlineSpan() {
    CaptionOutlineSpanConstructorFingerprint.let {
        val outlineType = it.classDef.type

        it.classDef.apply {
            addPatchInterface(
                EXTENSION_RICH_OUTLINE_INTERFACE,
                "patch_getOutlineForeground",
                it.instructionMatches[0].fieldReference
            )
            addPatchInterface(
                EXTENSION_RICH_OUTLINE_INTERFACE,
                "patch_getOutlineColor",
                it.instructionMatches[1].fieldReference
            )
        }

        // Stub that creates the native outline span.
        val extension = mutableClassDefBy(EXTENSION_CLASS)
        val stub = extension.methods.single { method -> method.name == "newNativeOutline" }
        val factory = ImmutableMethod(
            stub.definingClass,
            stub.name,
            stub.parameters,
            stub.returnType,
            stub.accessFlags,
            stub.annotations,
            stub.hiddenApiRestrictions,
            MutableMethodImplementation(3),
        ).toMutable().apply {
            addInstructions(
                0,
                """
                    new-instance v0, $outlineType
                    invoke-direct { v0, p0, p1 }, ${it.method}
                    return-object v0
                """
            )
        }
        extension.methods.remove(stub)
        extension.methods.add(factory)
    }
}

/**
 * A caption window that adds its text over time keeps a copy of all of its earlier text for
 * every new line, and each copy is decoded when the track is parsed. A long track then takes
 * hundreds of megabytes, more with the restored pen styles, and can run out of memory.
 */
private fun useLazyCaptionText() {
    // 21.46+ replaces the linked text with a shared buffer, and caches the decoded text.
    val fingerprint = when {
        is_21_46_or_greater -> LazyCaptionTextFlagFingerprint
        is_21_23_or_greater -> LinkedCaptionTextFlagFingerprint
        else -> return
    }

    if (is_21_46_or_greater) shareStyledCaptionPrefixes(fingerprint.classDef.type)
    fingerprint.let {
        // Overrides every read of the flag. 21.49 reads the lazy text flag twice.
        it.method.insertLiteralOverride(it.instructionMatches.first().index, true)
    }
}

/**
 * Only the lazy history accepts an arbitrary Spanned without passing it through HTML.
 * Replace the two copy-and-append expressions, leaving both native timestamp paths intact.
 */
private fun shareStyledCaptionPrefixes(owner: String) {
    val builder = "Landroid/text/SpannableStringBuilder;"
    val text = "Ljava/lang/CharSequence;"
    val copyAndAppend = listOf(
        newInstance(builder),
        methodCall("$builder-><init>($text)V", location = MatchAfterImmediately()),
        methodCall("$builder->append($text)$builder", location = MatchAfterImmediately()),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
    )
    val append = Fingerprint(
        definingClass = owner,
        parameters = listOf(text, "I", "I"),
        returnType = "V",
        filters = copyAndAppend + copyAndAppend,
    )
    val sites = append.instructionMatches.chunked(copyAndAppend.size)
    val writes = append.method.findInstructionIndicesReversedOrThrow(methodCall("$builder->append($text)$builder"))
    check(writes.size == sites.size) { "Unexpected styled caption append path" }
    for ((create, copy, add) in sites.asReversed()) {
        val constructor = copy.instruction.registersUsed
        val call = add.instruction.registersUsed
        check(create.getInstruction<OneRegisterInstruction>().registerA == constructor[0] &&
                constructor[0] == call[0]) { "Styled caption append must copy the previous prefix" }
        append.method.replaceInstruction(create.index, "invoke-static { v${constructor[1]}, v${call[1]} }, " +
                "$EXTENSION_CLASS->appendStyledCaption($text$text)$text")
        append.method.removeInstruction(copy.index)
        append.method.removeInstruction(copy.index)
    }
}

private fun hookLegacyHtmlDecoders() {
    LegacyCaptionHtmlNormalizerFingerprint.method.apply {
        val returnIndex = indexOfFirstInstructionReversedOrThrow(Opcode.RETURN_OBJECT)
        val register = getInstruction<OneRegisterInstruction>(returnIndex).registerA

        addInstructionsAtControlFlowLabel(
            returnIndex,
            """
                invoke-static { v$register }, $EXTENSION_LEGACY_PEN_CLASS->restore(Ljava/lang/CharSequence;)Ljava/lang/CharSequence;
                move-result-object v$register
            """
        )
    }

    if (!is_21_46_or_greater) {
        getLegacyCaptionHtmlDecoderFingerprint(LegacyCaptionHtmlNormalizerFingerprint.originalMethod)
            .matchAll().forEach { match ->
                val call = match.instructionMatches.last()
                val input = call.getInstruction<FiveRegisterInstruction>().registerC

                match.method.replaceInstruction(
                    call.index,
                    "invoke-static { v$input }, $EXTENSION_LEGACY_PEN_CLASS->fromHtml(Ljava/lang/String;)Landroid/text/Spanned;"
                )
            }
    }
}

/** Qualify the branch between the row's existing paths. Never change the presenter's inset flags. */
private fun hookLineContour() {
    val contour = Fingerprint(
        classFingerprint = CaptionRowLayoutFingerprint,
        name = "onLayout",
        parameters = listOf("Z", "I", "I", "I", "I"),
        returnType = "V",
        filters = listOf(
            methodCall(smali = "Landroid/graphics/RectF;->set(FFFF)V"),
            fieldAccess(definingClass = "this", type = "Z", opcode = Opcode.IGET_BOOLEAN),
            opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
            methodCall(definingClass = "Landroid/graphics/Path;", name = "addRoundRect"),
            methodCall(definingClass = "Landroid/graphics/Path;", name = "addRect"),
        ),
    ).matchAll(1..1).single()
    val (_, flag, jump, round, rect) = contour.instructionMatches
    val read = flag.getInstruction<TwoRegisterInstruction>()
    val branch = contour.method.getInstruction<BuilderInstruction21t>(jump.index)
    check(read.registerA != read.registerB && branch.registerA == read.registerA &&
            branch.target.location.index in (round.index + 1)..rect.index) {
        "Caption contour flag must select the rectangular path"
    }
    contour.method.addInstructions(jump.index, """
        invoke-static { v${read.registerB}, v${read.registerA} }, $EXTENSION_CLASS->roundedLine(Landroid/view/View;Z)Z
        move-result v${read.registerA}
    """)
}

private fun hookSegmentBackgroundDrawing() {
    CaptionRowDrawFingerprint.let {
        val matches = it.instructionMatches
        val alpha = matches[0]
        val pathRead = matches[2].getInstruction<TwoRegisterInstruction>()
        val paintRead = matches[3].getInstruction<TwoRegisterInstruction>()
        val fill = matches[6].getInstruction<FiveRegisterInstruction>()

        it.method.apply {
            replaceInstruction(
                matches[6].index,
                "invoke-static { v${fill.registerC}, v${fill.registerD} }, " +
                        "$EXTENSION_APPEARANCE_STYLE_CLASS->drawCaptionLayout(Landroid/text/Layout;Landroid/graphics/Canvas;)V"
            )

            // The line background alpha is replaced with the result of drawing the segment backgrounds.
            replaceInstruction(
                alpha.index,
                "invoke-static { p0, p1, v${fill.registerC}, v${pathRead.registerA}, v${paintRead.registerA} }, " +
                        "$EXTENSION_CLASS->drawSegmentBackgrounds(Landroid/view/View;Landroid/graphics/Canvas;" +
                        "Landroid/text/Layout;Landroid/graphics/Path;Landroid/graphics/Paint;)I"
            )
            addInstructions(
                alpha.index,
                """
                    iget-object v${pathRead.registerA}, p0, ${matches[2].fieldReference}
                    iget-object v${paintRead.registerA}, p0, ${matches[3].fieldReference}
                """
            )
        }
    }
}

/**
 * @return The field of the window settings that is set if the publisher placed the window.
 */
private fun hookPublisherWindowStyle(cueWindowStyleField: FieldReference): FieldReference {
    // Authored window style of the <ws> definition.
    val definition = TimedTextWindowStyleDefinitionFingerprint.method
    val borderMatch = getTimedTextAttributeFieldFingerprint(definition, "wbc", "I").instructionMatches.last()
    val windowStyleType = borderMatch.fieldReference.definingClass
    val definitionStyleField = publicField(windowStyleType, WINDOW_STYLE_FIELD, EXTENSION_WINDOW_STYLE_CLASS)

    mutableClassDefBy(windowStyleType).instanceFields.add(definitionStyleField)
    copyFieldsInCopyConstructor(windowStyleType, definitionStyleField)

    borderMatch.getInstruction<TwoRegisterInstruction>().let { store ->
        definition.addInstructions(
            borderMatch.index + 1,
            """
                iget-object v${store.registerA}, v${store.registerB}, $definitionStyleField
                invoke-static { p2, v${store.registerA} }, $EXTENSION_CLASS->readWindowStyle(Lorg/xml/sax/Attributes;$EXTENSION_WINDOW_STYLE_CLASS)$EXTENSION_WINDOW_STYLE_CLASS
                move-result-object v${store.registerA}
                iput-object v${store.registerA}, v${store.registerB}, $definitionStyleField
            """
        )
    }

    // Authored placement of the <wp> definition.
    val positionDefinition = TimedTextWindowPositionDefinitionFingerprint.method
    val coordinateMatch = getTimedTextAttributeFieldFingerprint(positionDefinition, "ah", "I")
        .instructionMatches.last()
    val positionType = coordinateMatch.fieldReference.definingClass
    val authoredField = publicField(positionType, PUBLISHER_PLACEMENT_FIELD, "Z")

    mutableClassDefBy(positionType).instanceFields.add(authoredField)
    copyFieldsInCopyConstructor(positionType, authoredField)

    coordinateMatch.getInstruction<TwoRegisterInstruction>().let { store ->
        positionDefinition.addInstructions(
            coordinateMatch.index + 1,
            """
                iget-boolean v${store.registerA}, v${store.registerB}, $authoredField
                invoke-static { p2, v${store.registerA} }, $EXTENSION_CLASS->readPublisherPlacement(Lorg/xml/sax/Attributes;Z)Z
                move-result v${store.registerA}
                iput-boolean v${store.registerA}, v${store.registerB}, $authoredField
            """
        )
    }

    // Window settings created by the parser.
    val parserType = TimedTextSegmentElementFingerprint.instructionMatches[2].getMethodCalled().definingClass
    val create = getTimedTextWindowSettingsFingerprint(
        parserType, positionType, windowStyleType, cueWindowStyleField.definingClass
    )
    val matches = create.instructionMatches
    val positionSourceField = matches[0].fieldReference
    val windowStyleSourceField = matches[1].fieldReference
    val styleConstructor = matches[5]
    val settingsConstructor = matches[6]
    val settingsRegisters = settingsConstructor.getInstruction<RegisterRangeInstruction>()
    val settingsRegister = settingsRegisters.startRegister
    val windowStyleRegister = settingsRegister + settingsRegisters.registerCount - 1
    val settingsType = settingsConstructor.methodReference.definingClass

    create.method.apply {
        // Window settings record whether the publisher placed the window.
        val placementField = publicField(settingsType, PUBLISHER_PLACEMENT_FIELD, "Z")
        val protectedTrackField = publicField(settingsType, PROTECTED_TRACK_FIELD, "Z")
        mutableClassDefBy(settingsType).instanceFields.addAll(listOf(placementField, protectedTrackField))
        addInstructions(
            settingsConstructor.index + 1,
            """
                iget-object t0, p1, $positionSourceField
                iget-boolean t0, t0, $authoredField
                iput-boolean t0, v$settingsRegister, $placementField
                invoke-static {}, $EXTENSION_PUBLISHER_POLICY->isParsingProtectedTrack()Z
                move-result t0
                iput-boolean t0, v$settingsRegister, $protectedTrackField
            """
        )

        // Without the native window style, create one if the publisher authored a window style.
        addInstructions(
            settingsConstructor.index,
            """
                if-nez v$windowStyleRegister, :existing_style
                iget-object t0, p1, $windowStyleSourceField
                iget-object t0, t0, $definitionStyleField
                if-eqz t0, :existing_style
                invoke-static { t0 }, $EXTENSION_CLASS->rowAlignment($EXTENSION_WINDOW_STYLE_CLASS)I
                move-result t1
                const/4 t2, 0x0
                new-instance v$windowStyleRegister, ${cueWindowStyleField.definingClass}
                invoke-direct { v$windowStyleRegister, t1, t2, t2 }, ${styleConstructor.methodReference}
                iput-object t0, v$windowStyleRegister, $cueWindowStyleField
                :existing_style
            """
        )

        // The native window style uses the row alignment of the publisher window style, and keeps that style.
        val style = styleConstructor.getInstruction<FiveRegisterInstruction>()
        check(style.registerCount == 4) { "Unexpected caption window style constructor arguments" }
        replaceInstructionsAtControlFlowLabel(
            styleConstructor.index,
            1,
            """
                iget-object t0, p1, $windowStyleSourceField
                iget-object t0, t0, $definitionStyleField
                invoke-static { t0 }, $EXTENSION_CLASS->rowAlignment($EXTENSION_WINDOW_STYLE_CLASS)I
                move-result t1
                invoke-direct { v${style.registerC}, t1, v${style.registerE}, v${style.registerF} }, ${styleConstructor.methodReference}
                iput-object t0, v${style.registerC}, $cueWindowStyleField
            """
        )

        return placementField
    }
}

private fun hookWindowDrawing(
    setter: MutableMethod,
    visibleSplit: Match.InstructionMatch,
    fullSplit: Match.InstructionMatch,
    hookBackground: Boolean = true,
) {
    val viewType = setter.definingClass
    val windowColorField = ImmutableField(
        viewType, "patch_userWindowColor", "I", AccessFlags.PRIVATE.value, null, null, null
    ).toMutable()

    mutableClassDefBy(viewType).apply {
        instanceFields.add(windowColorField)
        addPatchInterface(EXTENSION_WINDOW_INTERFACE, "patch_getUserWindowColor", windowColorField)
        addPatchInterface(
            EXTENSION_WINDOW_INTERFACE,
            "patch_setUserWindowColor",
            """
                iput p1, p0, $windowColorField
                return-void
            """
        )
    }

    if (hookBackground) {
        Fingerprint(
            definingClass = viewType,
            name = "setBackgroundColor",
            returnType = "V",
            parameters = listOf("I"),
        ).method.addInstructions(
            0,
            """
                invoke-static { p0, p1 }, $EXTENSION_CLASS->applyWindowBackground(Landroid/view/ViewGroup;I)Z
                move-result v0
                if-eqz v0, :stock
                return-void
                :stock
                nop
            """
        )
    }

    val visibleLines = visibleSplit.getInstruction<FiveRegisterInstruction>().registerC
    val fullLines = fullSplit.getInstruction<FiveRegisterInstruction>().registerC
    setter.addInstruction(
        fullSplit.index + 1,
        "invoke-static { p0, v$visibleLines, v$fullLines }, " +
                "$EXTENSION_CLASS->applyWindowCue(Landroid/view/ViewGroup;Ljava/util/List;Ljava/util/List;)V"
    )
}

private fun hookAlternatePublisherPlacement(cueType: String, settingsField: FieldReference) {
    val placement = CaptionSettingsPlacementFingerprint.instructionMatches
    val anchorField = placement[0].fieldReference
    val horizontalField = placement[1].fieldReference
    val scrollField = placement[4].fieldReference

    mutableClassDefBy(cueType).apply {
        addPatchInterface(
            EXTENSION_CUE_INTERFACE,
            "patch_getPublisherAnchor",
            """
                iget-object v0, p0, $settingsField
                if-eqz v0, :unknown
                iget v0, v0, $anchorField
                return v0
                :unknown
                const/4 v0, 0x0
                return v0
            """
        )
        addPatchInterface(
            EXTENSION_CUE_INTERFACE,
            "patch_getPublisherHorizontalPercent",
            """
                iget-object v0, p0, $settingsField
                if-eqz v0, :unknown
                iget-boolean v1, v0, $scrollField
                if-nez v1, :unknown
                iget v0, v0, $horizontalField
                return v0
                :unknown
                const/4 v0, -0x1
                return v0
            """
        )
    }

    // The regular presenter calls its per window layout method. The alternate
    // presenter lays out its windows directly, using the cue and window maps.
    // A cue that only changes position can reuse its window without a new layout,
    // so positions are updated after the cues are shown and after each layout.
    val layout = AlternateCaptionPresenterLayoutFingerprint
    val cuesField = layout.instructionMatches[0].fieldReference
    val windowsField = layout.instructionMatches[2].fieldReference

    listOf(getAlternateCaptionPresenterFingerprint(cueType).method, layout.method).forEach { method ->
        method.findInstructionIndicesReversedOrThrow(Opcode.RETURN_VOID).forEach { index ->
            method.addInstructionsAtControlFlowLabel(
                index,
                """
                    move-object/from16 v0, p0
                    iget-object v1, v0, $cuesField
                    iget-object v2, v0, $windowsField
                    invoke-static { v0, v1, v2 }, $EXTENSION_POSITION_CLASS->applyAlternatePublisherPositions(Landroid/view/ViewGroup;Landroid/util/SparseArray;Landroid/util/SparseArray;)V
                """
            )
        }
    }
}

private fun hookAlternateAlignment(windowType: String, cueField: FieldReference, settingsField: FieldReference) {
    val anchorField = CaptionSettingsPlacementFingerprint.instructionMatches[0].fieldReference

    getAlternateCaptionWindowLayoutFingerprint(windowType, cueField, settingsField, anchorField).let {
        val cue = it.instructionMatches[0].getInstruction<TwoRegisterInstruction>().registerA
        val defaultAnchor = it.instructionMatches[3]
        val anchor = defaultAnchor.getInstruction<OneRegisterInstruction>().registerA

        // After both the cue anchor and the default anchor.
        it.method.addInstructionsAtControlFlowLabel(
            defaultAnchor.index + 1,
            """
                invoke-static { v$cue, v$anchor }, $EXTENSION_CLASS->alternateRowAnchor(Ljava/lang/Object;I)I
                move-result v$anchor
            """
        )
    }
}
