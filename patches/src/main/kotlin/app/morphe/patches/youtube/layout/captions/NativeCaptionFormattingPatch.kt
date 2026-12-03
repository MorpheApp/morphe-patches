/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 *
 * Caption system enhancements contributed by itolkien.
 * https://github.com/itolkien
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.string
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patches.youtube.misc.playservice.is_21_30_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.findFreeRegister
import app.morphe.patcher.util.p0Register
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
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
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod

private const val EXT = "Lapp/morphe/extension/youtube/patches/captions/NativeCaptionFormatting;"
private const val CUE = $$"Lapp/morphe/extension/youtube/patches/captions/NativeCaptionFormatting$Cue;"
private const val STYLE = $$"Lapp/morphe/extension/youtube/patches/captions/NativeCaptionFormatting$Style;"
private const val WINDOW = $$"Lapp/morphe/extension/youtube/patches/captions/NativeCaptionFormatting$Window;"
private const val ALTERNATE_WINDOW = $$"Lapp/morphe/extension/youtube/patches/captions/NativeCaptionFormatting$AlternateWindow;"
private const val PEN = $$"Lapp/morphe/extension/youtube/patches/captions/NativeCaptionFormatting$Pen;"
private const val WINDOW_STYLE = $$"Lapp/morphe/extension/youtube/patches/captions/NativeCaptionFormatting$WindowStyle;"
private const val RICH_OUTLINE = $$"Lapp/morphe/extension/youtube/patches/captions/NativeCaptionFormatting$RichOutline;"
private const val SEGMENT_BACKGROUND = $$"Lapp/morphe/extension/youtube/patches/captions/NativeCaptionFormatting$SegmentBackground;"
private const val PUBLISHER_PLACEMENT = "patch_publisherPlacement"
private const val WINDOW_STYLE_FIELD = "patch_publisherWindowStyle"

internal val nativeCaptionFormattingPatch = patch {
    dependsOn(sharedExtensionPatch, stableCaptionBlocksPatch, versionCheckPatch)

    execute {
        val edits = publisherCaptionEditsOrNull()
        if (edits == null) {
            check(!is_21_30_or_greater) {
                "Required publisher caption parser/presenter capability is missing on YouTube 21.30+"
            }
            return@execute
        }
        edits.forEach { it() }
        setExtensionIsPatchIncluded("Lapp/morphe/extension/youtube/patches/captions/CaptionAppearanceStyle;")
    }
}

internal fun publisherCaptionEditsOrNull(): List<() -> Unit>? {
    val edits = mutableListOf<() -> Unit>()
    return try {
        preparePublisherCaptionFormatting(edits)
        edits
    } catch (e: Exception) {
        println("Publisher caption capability unavailable: ${e.message}")
        null
    }
}

// Resolve the complete coupled parser/presenter contract before changing any class or instruction.
private fun preparePublisherCaptionFormatting(edits: MutableList<() -> Unit>) {
    val settings = CaptionCueToStringFingerprint.instructionMatches[4].fieldReference
    val cueType = settings.definingClass
    val lineBackground = getCaptionAuthoredBackgroundFingerprint(cueType, settings.type)
    val background = lineBackground.instructionMatches
    val style = background[2].fieldReference
    val color = background[3].fieldReference
    val opacity = background[5].fieldReference
    check(style.type == color.definingClass && style.type == opacity.definingClass && color != opacity)
    val cueStyleField = ImmutableField(style.type, WINDOW_STYLE_FIELD, WINDOW_STYLE,
        AccessFlags.PUBLIC.value, null, null, null)
    edits.add {
        mutableClassDefBy(style.type).apply {
            instanceFields.add(cueStyleField.toMutable())
            addPatchInterface(STYLE, "patch_getLineColor", color)
            addPatchInterface(STYLE, "patch_getLineOpacity", opacity)
            addPatchInterface(STYLE, "patch_getPublisherWindowStyle", cueStyleField)
        }
    }
    val publisherPlacement = installPublisherWindowStyle(cueStyleField, edits)
    edits.add {
        mutableClassDefBy(cueType).addPatchInterface(
            CUE,
            "patch_hasPublisherPlacement",
            """
                iget-object v0, p0, $settings
                if-eqz v0, :absent
                iget-boolean v0, v0, $publisherPlacement
                return v0
                :absent
                const/4 v0, 0x0
                return v0
            """,
        )
    }
    installPublisherPen(edits)
    // Rows rebind during measurement using the current presentation and native edge style.
    val nativeEdge = CaptionRowLayoutFingerprint.method.implementation!!.instructions.first()
    val edge = nativeEdge.getReference<FieldReference>()
    check(nativeEdge.opcode == Opcode.IGET && edge?.type == "I")
    edits.add {
        CaptionRowSetTextFingerprint.method.addInstructions(0, """
            iget v0, p0, $edge
            invoke-static { p0, p1, v0 }, $EXT->prepareRowText(Landroid/view/View;Ljava/lang/CharSequence;I)Ljava/lang/CharSequence;
            move-result-object p1
        """)
    }
    installSegmentBackgroundDrawing(edits)
    edits.add {
        mutableClassDefBy(cueType).addPatchInterface(
            CUE,
            "patch_getCaptionStyle",
            """
                iget-object v0, p0, $settings
                if-eqz v0, :done
                iget-object v0, v0, $style
                :done
                return-object v0
            """,
        )
    }
    installWindowRowPlacementComparison(settings, edits)

    val nativeSetter = CaptionWindowSetterFingerprint
    val setter = nativeSetter.method
    val nativeCue = nativeSetter.instructionMatches[0].fieldReference
    val userLineColor = lineBackground.method.implementation!!.instructions
        .filter { it.opcode == Opcode.IGET }
        .mapNotNull { it.getReference<FieldReference>() }
        .filter { it.definingClass == setter.definingClass }
        .distinct().single()
    edits.add {
        mutableClassDefBy(setter.definingClass).apply {
            addPatchInterface(WINDOW, "patch_getStyledCue", nativeCue)
            addPatchInterface(WINDOW, "patch_getUserLineColor", userLineColor)
        }
    }
    val alternateSetter = Fingerprint(
        superclass = setter.definingClass,
        name = setter.name,
        returnType = "V",
        parameters = listOf(cueType),
        filters = listOf(
            fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", type = cueType),
            methodCall(smali = "Ljava/util/List;->clear()V"),
        ),
    )
    val alternate = alternateSetter.method
    val alternateCue = alternateSetter.instructionMatches[0].fieldReference
    installWindowDrawing(setter, edits)
    installWindowDrawing(alternate, edits)
    installAlternateAlignment(alternateCue, settings, edits)
    // The alternate native view stores its own cue and user background.
    edits.add {
        mutableClassDefBy(setter.definingClass).methods.filter {
            it.name in setOf("patch_getStyledCue", "patch_getUserLineColor", "patch_getUserWindowColor",
                "patch_setUserWindowColor")
        }.forEach { method ->
            method.accessFlags = method.accessFlags and AccessFlags.FINAL.value.inv()
        }
    }
    val backgroundUpdater = Fingerprint(
        definingClass = alternate.definingClass,
        returnType = "V",
        parameters = listOf("I"),
        filters = listOf(
            fieldAccess(opcode = Opcode.IPUT, definingClass = "this", type = "I"),
            methodCall(smali = "${CaptionRowLayoutFingerprint.classDef.type}->setBackgroundColor(I)V"),
        ),
    )
    val userColor = backgroundUpdater.instructionMatches[0].fieldReference
    val resolve = "${alternate.definingClass}->patch_resolvedLineBackground()I"
    edits.add {
        mutableClassDefBy(alternate.definingClass).apply {
            addPatchInterface(WINDOW, "patch_getStyledCue", alternateCue)
            addPatchInterface(WINDOW, "patch_getUserLineColor", userColor)
            addPatchInterface(
                ALTERNATE_WINDOW,
                "patch_resolvedLineBackground",
                """
                    iget v0, p0, $userColor
                    iget-object v1, p0, $alternateCue
                    invoke-static { p0, v0, v1 }, $EXT->resolveAlternateLineBackground(Landroid/view/View;ILjava/lang/Object;)I
                    move-result v0
                    return v0
                """,
            )
        }
    }
    // Retain the original user color for the next cue.
    edits.add {
        backgroundUpdater.method.addInstructions(
            backgroundUpdater.instructionMatches[0].index + 1,
            """
                invoke-virtual/range { p0 .. p0 }, $resolve
                move-result p1
            """,
        )
    }
    val alternateMeasure = Fingerprint(
        definingClass = alternate.definingClass,
        name = "onMeasure",
        parameters = listOf("I", "I"),
        returnType = "V",
    ).method
    val initialColor = alternateMeasure.implementation!!.instructions.withIndex().single {
        it.value.opcode == Opcode.IGET && it.value.getReference<FieldReference>() == userColor
    }
    val initialRead = initialColor.value as TwoRegisterInstruction
    edits.add {
        alternateMeasure.replaceInstruction(
            initialColor.index, "invoke-virtual/range { v${initialRead.registerB} .. v${initialRead.registerB} }, $resolve",
        )
    }
    edits.add {
        alternateMeasure.addInstruction(initialColor.index + 1, "move-result v${initialRead.registerA}")
    }
    edits.add {
        alternate.addInstruction(
            alternateSetter.instructionMatches[0].index + 1,
            "invoke-static/range { p0 .. p0 }, $EXT->refreshLineBackground(Landroid/view/ViewGroup;)V",
        )
    }

    var comparisons = 0
    val presenters = Fingerprint(
        returnType = "V",
        parameters = listOf("Ljava/util/List;"),
        filters = listOf(methodCall(definingClass = setter.definingClass, name = setter.name,
            parameters = listOf(cueType), returnType = "V")),
    )
    val presenterMethods = presenters.matchAll().map { it.method }
    installAlternatePublisherPlacement(settings, presenterMethods, edits)
    presenterMethods.forEach { method ->
        val instructions = method.implementation!!.instructions.toList()
        for (index in 4 until instructions.size) {
            val call = instructions[index].getReference<MethodReference>() ?: continue
            if (call.definingClass != setter.definingClass || call.name != setter.name
                || call.parameterTypes != listOf(cueType)) continue
            if (instructions[index - 2].opcode != Opcode.IF_NEZ
                || instructions[index - 3].opcode != Opcode.MOVE_RESULT
                || instructions[index - 4].getReference<MethodReference>()?.name != "equals"
                || instructions[index - 1].getReference<MethodReference>()?.name != "setTag") continue
            val registers = instructions[index] as FiveRegisterInstruction
            val result = (instructions[index - 3] as OneRegisterInstruction).registerA
            edits.add {
                method.addInstructions(
                    method.implementation!!.instructions.indexOf(instructions[index - 2]),
                    """
                        invoke-static { v$result, v${registers.registerC}, v${registers.registerD} }, $EXT->canReuseCue(ZLjava/lang/Object;Ljava/lang/Object;)Z
                        move-result v$result
                    """,
                )
            }
            comparisons++
            break
        }
    }
    check(comparisons == 2) { "Expected two native caption window reuse checks, found $comparisons" }
}

private fun installWindowRowPlacementComparison(settings: FieldReference, edits: MutableList<() -> Unit>) {
    val cue = settings.definingClass
    val placement = CaptionSettingsPlacementFingerprint.instructionMatches
    val anchor = placement[0].fieldReference
    val scroll = placement[4].fieldReference
    check(anchor.definingClass == settings.type && anchor.type == "I"
            && scroll.definingClass == settings.type && scroll.type == "Z")
    edits.add {
        mutableClassDefBy(cue).addPatchInterface(
            CUE,
            "patch_hasSameWindowRowPlacement",
            """
                instance-of v0, p1, $cue
                if-eqz v0, :changed
                check-cast p1, $cue
                iget-object v0, p0, $settings
                iget-object v1, p1, $settings
                if-eq v0, v1, :same
                if-eqz v0, :changed
                if-eqz v1, :changed
                # Only the low three anchor bits align rows in the window.
                # The native presenter handles the outer X/Y position.
                iget v2, v0, $anchor
                iget v3, v1, $anchor
                xor-int/2addr v2, v3
                and-int/lit8 v2, v2, 0x7
                if-nez v2, :changed
                iget-boolean v2, v0, $scroll
                iget-boolean v3, v1, $scroll
                if-ne v2, v3, :changed
                :same
                const/4 v0, 0x1
                return v0
                :changed
                const/4 v0, 0x0
                return v0
            """,
        )
    }
}

private fun installPublisherPen(edits: MutableList<() -> Unit>) {
    val definition = TimedTextPenDefinitionFingerprint.method
    val bold = definition.xmlField("b", "Z")
    val underline = definition.xmlField("u", "Z")
    val italic = definition.xmlField("i", "Z")
    val foreground = definition.xmlField("fc", "Ljava/lang/String;")
    val family = definition.xmlField("fs", "I")
    val size = definition.xmlField("sz", "I")
    val offset = definition.xmlField("of", "I")
    val edge = definition.xmlField("et", "I")
    val color = definition.xmlField("ec", "Ljava/lang/String;")
    val opacity = definition.xmlField("fo", "I")
    val backgroundOpacity = definition.xmlField("bo", "I")
    check(listOf(bold, underline, italic, foreground, offset, edge, color, opacity, backgroundOpacity, size).all { it.definingClass == family.definingClass })
    val segmentBackground = ImmutableField(family.definingClass, "patch_segmentBackground", SEGMENT_BACKGROUND,
        AccessFlags.PUBLIC.value, null, null, null)
    val ruby = ImmutableField(family.definingClass, "patch_rubyPart", "I", AccessFlags.PUBLIC.value, null, null, null)
    val horizontalGroup = ImmutableField(family.definingClass, "patch_horizontalGroup", "I",
        AccessFlags.PUBLIC.value, null, null, null)
    val legacyOpacity = ImmutableField(family.definingClass, "patch_legacyForegroundOpacity", "I",
        AccessFlags.PUBLIC.value, null, null, null)
    val penClass = mutableClassDefBy(family.definingClass)
    val copy = penClass.methods.single { it.name == "<init>" && it.parameterTypes == listOf(family.definingClass) }
    check(copy.implementation!!.instructions.first().opcode == Opcode.INVOKE_DIRECT)
    edits.add {
        penClass.apply {
            instanceFields.add(ruby.toMutable())
            instanceFields.add(horizontalGroup.toMutable())
            addPatchInterface(PEN, "patch_getHorizontalGroup", horizontalGroup)
            instanceFields.add(legacyOpacity.toMutable())
            addPatchInterface(PEN, "patch_getLegacyForegroundOpacity", legacyOpacity)
            addPatchInterface(PEN, "patch_getScriptOffset", offset)
            addPatchInterface(PEN, "patch_getRubyPart", ruby)
            addPatchInterface(PEN, "patch_isBold", bold)
            addPatchInterface(PEN, "patch_isUnderlined", underline)
            addPatchInterface(PEN, "patch_getFontFamily", family)
            addPatchInterface(PEN, "patch_getCaptionSize", size)
            addPatchInterface(PEN, "patch_getPenEdge", edge)
            addPatchInterface(PEN, "patch_getPenEdgeColor", color)
            addPatchInterface(PEN, "patch_getForegroundOpacity", opacity)
            instanceFields.add(segmentBackground.toMutable())
            addPatchInterface(PEN, "patch_getSegmentBackground", segmentBackground)
            copy.addInstructions(1, """
                iget-object v0, p1, $segmentBackground
                iput-object v0, p0, $segmentBackground
                iget v0, p1, $ruby
                iput v0, p0, $ruby
                iget v0, p1, $horizontalGroup
                iput v0, p0, $horizontalGroup
                iget v0, p1, $legacyOpacity
                iput v0, p0, $legacyOpacity
            """)
        }
    }

    installLegacyEmphasis(family.definingClass, italic, foreground, edits)
    installLegacyPenDecoders(edits)

    val put = definition.implementation!!.instructions.withIndex().single {
        it.value.opcode == Opcode.IPUT && it.value.getReference<FieldReference>() == backgroundOpacity
    }
    val store = put.value as TwoRegisterInstruction
    // Track authored fields before the stock pen's default values become indistinguishable.
    edits.add {
        definition.addInstructions(put.index + 1, """
            iget-object v${store.registerA}, v${store.registerB}, $segmentBackground
            invoke-static { p2, v${store.registerA} }, $EXT->readSegmentBackground(Lorg/xml/sax/Attributes;$SEGMENT_BACKGROUND)$SEGMENT_BACKGROUND
            move-result-object v${store.registerA}
            iput-object v${store.registerA}, v${store.registerB}, $segmentBackground
            iget v${store.registerA}, v${store.registerB}, $ruby
            invoke-static { p2, v${store.registerA} }, $EXT->readRubyPart(Lorg/xml/sax/Attributes;I)I
            move-result v${store.registerA}
            iput v${store.registerA}, v${store.registerB}, $ruby
            iget v${store.registerA}, v${store.registerB}, $horizontalGroup
            invoke-static { p2, v${store.registerA} }, $EXT->readHorizontalGroup(Lorg/xml/sax/Attributes;I)I
            move-result v${store.registerA}
            iput v${store.registerA}, v${store.registerB}, $horizontalGroup
            invoke-static { p2 }, $EXT->readLegacyForegroundOpacity(Lorg/xml/sax/Attributes;)I
            move-result v${store.registerA}
            iput v${store.registerA}, v${store.registerB}, $legacyOpacity
        """)
    }

    val parser = TimedTextSegmentElementFingerprint.instructionMatches[2].getMethodCalled().definingClass
    val spans = Fingerprint(
        definingClass = parser,
        returnType = "Ljava/lang/CharSequence;",
        parameters = listOf("Ljava/lang/String;", family.definingClass),
        filters = listOf(methodCall(smali =
            "Lapp/morphe/extension/youtube/patches/captions/TranslatedCaptionPensPatch;" +
                "->applyScriptOffset(Landroid/text/SpannableStringBuilder;I)V")),
    )
    installLegacyOutlineFactory(spans.method, edits)
    val anchor = spans.instructionMatches.single()
    val builder = anchor.getInstruction<FiveRegisterInstruction>().registerC
    edits.add {
        spans.method.addInstruction(
            anchor.index + 1,
            "invoke-static { v$builder, p2 }, $EXT->applyPen(Landroid/text/SpannableStringBuilder;Ljava/lang/Object;)V",
        )
    }
}

private fun installLegacyOutlineFactory(richSpans: MutableMethod, edits: MutableList<() -> Unit>) {
    // R8 may split the lazy span factories or extract the outline arm from invoke().
    val outline = richSpans.implementation!!.instructions
        .mapNotNull { it.getReference<MethodReference>() }
        .filter {
            it.name == "<init>" && it.parameterTypes.take(3) == listOf("Ljava/lang/Object;", "Ljava/lang/Object;", "I")
                    && it.parameterTypes.drop(3).all { parameter -> parameter == "[B" }
        }
        .map { it.definingClass }.distinct()
        .flatMap { type ->
            mutableClassDefBy(type).methods
                .filter { it.parameterTypes.isEmpty() && it.returnType == "Ljava/lang/Object;" }
                .flatMap { it.implementation?.instructions.orEmpty().mapNotNull { code -> code.getReference<MethodReference>() } }
        }
        .filter {
            it.name == "<init>" && it.parameterTypes == listOf("Ljava/lang/Integer;", "I")
                    && mutableClassDefBy(it.definingClass).superclass == "Landroid/text/style/ReplacementSpan;"
        }.distinct().singleOrNull() ?: return
    val outlineClass = mutableClassDefBy(outline.definingClass)
    val constructor = outlineClass.methods.singleOrNull {
        it.name == "<init>" && it.parameterTypes == outline.parameterTypes
    }
    val fields = constructor?.implementation?.instructions.orEmpty().mapNotNull {
        if (it.opcode == Opcode.IPUT || it.opcode == Opcode.IPUT_OBJECT) it.getReference<FieldReference>() else null
    }
    val foreground = fields.singleOrNull { it.type == "Ljava/lang/Integer;" }
    val edge = fields.singleOrNull { it.type == "I" }
    if (foreground != null && edge != null) {
        edits.add {
            outlineClass.addPatchInterface(RICH_OUTLINE, "patch_getOutlineForeground", foreground)
        }
        edits.add {
            outlineClass.addPatchInterface(RICH_OUTLINE, "patch_getOutlineColor", edge)
        }
    }
    val owner = mutableClassDefBy(EXT)
    val stub = owner.methods.single { it.name == "newNativeOutline" }
    val nativeFactory = ImmutableMethod(
        stub.definingClass, stub.name, stub.parameters, stub.returnType, stub.accessFlags, stub.annotations,
        stub.hiddenApiRestrictions, MutableMethodImplementation(3),
    ).toMutable().apply {
        addInstructions(0, """
            new-instance v0, ${outline.definingClass}
            invoke-direct { v0, p0, p1 }, $outline
            return-object v0
        """)
    }
    edits.add {
        owner.methods.remove(stub)
    }
    edits.add {
        owner.methods.add(nativeFactory)
    }
}

private fun installLegacyEmphasis(pen: String, italic: FieldReference, foreground: FieldReference, edits: MutableList<() -> Unit>) {
    for ((tag, field, closes) in listOf(Triple("<I>", italic, 0), Triple("</font>", foreground, 1))) {
        val method = Fingerprint(
            definingClass = pen,
            parameters = emptyList(),
            returnType = "Ljava/lang/String;",
            filters = listOf(string(tag)),
        ).method
        val instructions = method.implementation!!.instructions.toList()
        val anchor = instructions.withIndex().single { it.value.getReference<FieldReference>() == field }
        val register = anchor.value as TwoRegisterInstruction
        val builder = instructions.first() as OneRegisterInstruction
        check(instructions.first().opcode == Opcode.NEW_INSTANCE && builder.registerA == 0
                && register.registerA == register.registerB && register.registerA > 1)
        edits.add {
            method.addInstructionsAtControlFlowLabel(anchor.index, """
                const/4 v1, $closes
                invoke-static { v0, p0, v1 }, $EXT->appendLegacyEmphasis(Ljava/lang/StringBuilder;Ljava/lang/Object;Z)V
            """)
        }
    }
}

private fun installLegacyPenDecoders(edits: MutableList<() -> Unit>) {
    val normalizer = Fingerprint(
        parameters = listOf("Ljava/lang/String;"),
        returnType = "Ljava/lang/CharSequence;",
        filters = listOf(string("br/"), string("font"), string("color=")),
    ).method
    val legacy = "Lapp/morphe/extension/youtube/patches/captions/LegacyCaptionPen;"
    val html = "Landroid/text/Html;->fromHtml(Ljava/lang/String;)Landroid/text/Spanned;"
    val decoders = Fingerprint(filters = listOf(methodCall(smali = normalizer.toString()))).matchAll()
    check(decoders.isNotEmpty()) { "Missing native legacy HTML decoder" }
    decoders.forEach { decoder ->
        val method = decoder.method
        val call = method.implementation!!.instructions.withIndex().singleOrNull {
            it.value.getReference<MethodReference>()?.toString() == html
        } ?: return@forEach // Deferred wrappers can call the lightweight decoder directly.
        val input = (call.value as FiveRegisterInstruction).registerC
        edits.add {
            method.replaceInstruction(call.index, "invoke-static { v$input }, $legacy->fromHtml(Ljava/lang/String;)Landroid/text/Spanned;")
        }
    }
    val result = normalizer.implementation!!.instructions.withIndex().single { it.value.opcode == Opcode.RETURN_OBJECT }
    val register = (result.value as OneRegisterInstruction).registerA
    edits.add {
        normalizer.addInstructionsAtControlFlowLabel(result.index, """
            invoke-static { v$register }, $legacy->restore(Ljava/lang/CharSequence;)Ljava/lang/CharSequence;
            move-result-object v$register
        """)
    }
}

private fun installSegmentBackgroundDrawing(edits: MutableList<() -> Unit>) {
    val drawing = Fingerprint(
        classFingerprint = CaptionRowLayoutFingerprint,
        name = "onDraw",
        parameters = listOf("Landroid/graphics/Canvas;"),
        filters = listOf(
            methodCall(smali = "Landroid/graphics/Color;->alpha(I)I"),
            methodCall(smali = "Landroid/graphics/Canvas;->drawPath(Landroid/graphics/Path;Landroid/graphics/Paint;)V"),
        ),
    )
    val method = drawing.method
    val (alpha, pathDraw) = drawing.instructionMatches
    val instructions = method.implementation!!.instructions.toList()
    val pathRead = instructions[pathDraw.index - 2]
    val paintRead = instructions[pathDraw.index - 1]
    val path = (pathRead as TwoRegisterInstruction).registerA
    val paint = (paintRead as TwoRegisterInstruction).registerA
    val fillCall = instructions.withIndex().last {
        it.value.getReference<MethodReference>()?.toString() ==
            "Landroid/text/StaticLayout;->draw(Landroid/graphics/Canvas;)V"
    }
    val fill = fillCall.value as FiveRegisterInstruction
    val alphaRegister = (instructions[alpha.index + 1] as OneRegisterInstruction).registerA
    val localCount = method.implementation!!.registerCount - 2
    check(pathRead.opcode == Opcode.IGET_OBJECT && paintRead.opcode == Opcode.IGET_OBJECT
            && pathRead.registerB == localCount && paintRead.registerB == localCount
            && path == alphaRegister && paint < localCount && fill.registerC !in listOf(path, paint))
    check(fillCall.index > alpha.index && fill.registerD == localCount + 1)
    edits.add {
        method.replaceInstruction(fillCall.index,
            "invoke-static { v${fill.registerC}, v${fill.registerD} }, " +
                "Lapp/morphe/extension/youtube/patches/captions/CaptionAppearanceStyle;->drawCaptionLayout(" +
                "Landroid/text/Layout;Landroid/graphics/Canvas;)V")
    }
    edits.add {
        method.replaceInstruction(alpha.index,
            "invoke-static { p0, p1, v${fill.registerC}, v$path, v$paint }, " +
                "$EXT->drawSegmentBackgrounds(Landroid/view/View;Landroid/graphics/Canvas;" +
                "Landroid/text/Layout;Landroid/graphics/Path;Landroid/graphics/Paint;)I")
    }
    edits.add {
        method.addInstructions(alpha.index, """
            iget-object v$path, p0, ${pathRead.getReference<FieldReference>()}
            iget-object v$paint, p0, ${paintRead.getReference<FieldReference>()}
        """)
    }
}

private fun installPublisherWindowStyle(cueStyle: FieldReference, edits: MutableList<() -> Unit>): FieldReference {
    val definition = Fingerprint(
        parameters = listOf("Ljava/util/Deque;", "Lorg/xml/sax/Attributes;", "Ljava/lang/String;"),
        returnType = "V",
        filters = listOf(string("ju"), string("pd"), string("wfo"), string("wbt")),
    ).method
    val border = definition.xmlField("wbc", "I")
    val definitionStyle = ImmutableField(border.definingClass, WINDOW_STYLE_FIELD, WINDOW_STYLE,
        AccessFlags.PUBLIC.value, null, null, null)
    val definitionClass = mutableClassDefBy(border.definingClass)
    edits.add {
        definitionClass.instanceFields.add(definitionStyle.toMutable())
    }
    val copy = definitionClass.methods.single { it.name == "<init>" && it.parameterTypes == listOf(border.definingClass) }
    check(copy.implementation!!.instructions.first().opcode == Opcode.INVOKE_DIRECT)
    edits.add {
        copy.addInstructions(
            1,
            """
                iget-object v0, p1, $definitionStyle
                iput-object v0, p0, $definitionStyle
            """,
        )
    }
    val put = definition.implementation!!.instructions.withIndex().single {
        it.value.opcode == Opcode.IPUT && it.value.getReference<FieldReference>() == border
    }
    val store = put.value as TwoRegisterInstruction
    // Reuse the already consumed wbc result while reading the authored style's field presence.
    edits.add {
        definition.addInstructions(
            put.index + 1,
            """
                iget-object v${store.registerA}, v${store.registerB}, $definitionStyle
                invoke-static { p2, v${store.registerA} }, $EXT->readWindowStyle(Lorg/xml/sax/Attributes;$WINDOW_STYLE)$WINDOW_STYLE
                move-result-object v${store.registerA}
                iput-object v${store.registerA}, v${store.registerB}, $definitionStyle
            """,
        )
    }

    val parser = TimedTextSegmentElementFingerprint.instructionMatches[2].getMethodCalled().definingClass
    val create = Fingerprint(
        definingClass = parser,
        parameters = listOf("L"),
        returnType = "V",
        filters = listOf(
            fieldAccess(opcode = Opcode.IGET_OBJECT, type = border.definingClass),
            methodCall(smali = "${cueStyle.definingClass}-><init>(ILjava/lang/Integer;Ljava/lang/Integer;)V"),
        ),
    )
    val source = create.instructionMatches[0].fieldReference
    val ctor = create.instructionMatches[1]
    val regs = ctor.getInstruction<FiveRegisterInstruction>()
    val styleRegister = regs.registerC
    val alignment = regs.registerD
    val windowCtor = create.method.implementation!!.instructions.withIndex().single {
        val call = it.value.getReference<MethodReference>()
        call?.name == "<init>" && call.parameterTypes == listOf("I", "I", "I", "Z", "Z", cueStyle.definingClass)
    }
    val windowArgs = windowCtor.value as RegisterRangeInstruction
    check(windowArgs.opcode == Opcode.INVOKE_DIRECT_RANGE && windowArgs.registerCount == 7 &&
            regs.opcode == Opcode.INVOKE_DIRECT && regs.registerCount == 4)
    val windowStyle = windowArgs.startRegister + windowArgs.registerCount - 1
    val code = create.method.implementation!!.instructions
    // Find the register that supplies null to the window style on a stock bypass path.
    // The same null remains live for the segment loop, so restore it after using it.
    val nullRegister = code.take(ctor.index).withIndex().mapNotNull { (index, instruction) ->
        val move = instruction as? TwoRegisterInstruction ?: return@mapNotNull null
        if (move.opcode != Opcode.MOVE_OBJECT || move.registerA != windowStyle) return@mapNotNull null
        val init = code.subList(0, index).lastOrNull { it is OneRegisterInstruction &&
                it.registerA == move.registerB }
        if (init?.opcode == Opcode.CONST_4 && (init as NarrowLiteralInstruction).narrowLiteral == 0) {
            move.registerB
        } else null
    }.distinct().single()
    val windowRegisters = windowArgs.startRegister..windowStyle
    val nullArgument = create.method.findFreeRegister(windowCtor.index,
        windowRegisters.toList() + listOf(nullRegister, alignment, create.method.p0Register + 1))
    check(nullRegister !in windowRegisters && alignment !in windowRegisters &&
            nullRegister !in listOf(regs.registerC, regs.registerD, regs.registerE, regs.registerF) &&
            listOf(nullRegister, alignment, windowStyle, nullArgument, create.method.p0Register + 1).all { it < 16 })
    val placement = installPublisherPosition(create.method, windowCtor.index, windowArgs.startRegister,
        windowCtor.value.getReference<MethodReference>()!!.definingClass, nullRegister, edits)
    // The legacy parser passes null at this join. Retain that when the payload has no authored style.
    edits.add {
        create.method.addInstructions(windowCtor.index, """
            if-nez v$windowStyle, :existing_style
            iget-object v$nullRegister, p1, $source
            iget-object v$nullRegister, v$nullRegister, $definitionStyle
            if-eqz v$nullRegister, :existing_style
            invoke-static { v$nullRegister }, $EXT->rowAlignment($WINDOW_STYLE)I
            move-result v$alignment
            const/4 v$nullArgument, 0x0
            new-instance v$windowStyle, ${cueStyle.definingClass}
            invoke-direct { v$windowStyle, v$alignment, v$nullArgument, v$nullArgument }, ${ctor.methodReference}
            iput-object v$nullRegister, v$windowStyle, $cueStyle
            const/4 v$alignment, 0x0
            :existing_style
            const/4 v$nullRegister, 0x0
        """)
    }
    edits.add {
        create.method.addInstructions(
            ctor.index + 1,
            """
                iput-object v$nullRegister, v$styleRegister, $cueStyle
                const/4 v$nullRegister, 0x0
                const/4 v$alignment, 0x0
            """,
        )
    }
    edits.add {
        create.method.addInstructionsAtControlFlowLabel(
            ctor.index,
            """
                iget-object v$nullRegister, p1, $source
                iget-object v$nullRegister, v$nullRegister, $definitionStyle
                invoke-static { v$nullRegister }, $EXT->rowAlignment($WINDOW_STYLE)I
                move-result v$alignment
            """,
        )
    }
    return placement
}

private fun installPublisherPosition(
    create: MutableMethod,
    constructorIndex: Int,
    settingsRegister: Int,
    settingsType: String,
    scratchRegister: Int,

    edits: MutableList<() -> Unit>,
): FieldReference {
    val definition = Fingerprint(
        parameters = listOf("Ljava/util/Deque;", "Lorg/xml/sax/Attributes;", "Ljava/lang/String;"),
        returnType = "V",
        filters = listOf(string("wp"), string("ap"), string("av"), string("ah"), string("rc"), string("cc")),
    ).method
    val coordinate = definition.xmlField("ah", "I")
    val positionType = coordinate.definingClass
    val authored = ImmutableField(positionType, PUBLISHER_PLACEMENT, "Z", AccessFlags.PUBLIC.value, null, null, null)
    val positionClass = mutableClassDefBy(positionType)
    val copy = positionClass.methods.single { it.name == "<init>" && it.parameterTypes == listOf(positionType) }
    check(copy.implementation!!.instructions.first().opcode == Opcode.INVOKE_DIRECT)
    edits.add {
        positionClass.apply {
            instanceFields.add(authored.toMutable())
            copy.addInstructions(1, """
                iget-boolean v0, p1, $authored
                iput-boolean v0, p0, $authored
            """)
        }
    }
    val put = definition.implementation!!.instructions.withIndex().single {
        it.value.opcode == Opcode.IPUT && it.value.getReference<FieldReference>() == coordinate
    }
    val registers = put.value as TwoRegisterInstruction
    val scratch = registers.registerA
    val position = registers.registerB
    edits.add {
        definition.addInstructions(put.index + 1, """
            iget-boolean v$scratch, v$position, $authored
            invoke-static { p2, v$scratch }, $EXT->readPublisherPlacement(Lorg/xml/sax/Attributes;Z)Z
            move-result v$scratch
            iput-boolean v$scratch, v$position, $authored
        """)
    }
    val positionField = create.implementation!!.instructions.mapNotNull {
        it.getReference<FieldReference>()?.takeIf { field -> it.opcode == Opcode.IGET_OBJECT && field.type == positionType }
    }.distinct().single()
    val placement = ImmutableField(settingsType, PUBLISHER_PLACEMENT, "Z", AccessFlags.PUBLIC.value, null, null, null)
    edits.add {
        mutableClassDefBy(settingsType).instanceFields.add(placement.toMutable())
    }
    edits.add {
        create.addInstructions(constructorIndex + 1, """
            iget-object v$scratchRegister, p1, $positionField
            iget-boolean v$scratchRegister, v$scratchRegister, $authored
            iput-boolean v$scratchRegister, v$settingsRegister, $placement
            const/4 v$scratchRegister, 0x0
        """)
    }
    return placement
}

private fun installWindowDrawing(setter: MutableMethod, edits: MutableList<() -> Unit>) {
    val viewType = setter.definingClass
    val windowColor = ImmutableField(viewType, "patch_userWindowColor", "I", AccessFlags.PRIVATE.value,
        null, null, null)
    val viewClass = mutableClassDefBy(viewType)
    val backgroundSetter = viewClass.methods.single { it.name == "setBackgroundColor" && it.parameterTypes == listOf("I") }
    val splits = setter.implementation!!.instructions.withIndex().filter {
        val call = it.value.getReference<MethodReference>()
        call?.parameterTypes == listOf("Ljava/util/List;", "Ljava/lang/CharSequence;") && call.returnType == "V"
    }
    check(splits.size == 2)
    edits.add {
        viewClass.apply {
            instanceFields.add(windowColor.toMutable())
            addPatchInterface(WINDOW, "patch_getUserWindowColor", windowColor)
            addPatchInterface(
                WINDOW, "patch_setUserWindowColor",
                """
                    iput p1, p0, $windowColor
                    return-void
                """,
            )
            backgroundSetter.addInstructions(
                    0,
                    """
                        invoke-static/range { p0 .. p1 }, $EXT->applyWindowBackground(Landroid/view/ViewGroup;I)Z
                        move-result v0
                        if-eqz v0, :stock
                        return-void
                        :stock
                        nop
                    """,
                )
        }
    }
    val (visible, full) = splits
    val visibleList = (visible.value as FiveRegisterInstruction).registerC
    val fullList = (full.value as FiveRegisterInstruction).registerC
    edits.add {
        setter.addInstruction(full.index + 1,
            "invoke-static { p0, v$visibleList, v$fullList }, $EXT->applyWindowCue(Landroid/view/ViewGroup;Ljava/util/List;Ljava/util/List;)V")
    }
}

private fun installAlternatePublisherPlacement(settings: FieldReference, presenters: List<MutableMethod>, edits: MutableList<() -> Unit>) {
    val placement = CaptionSettingsPlacementFingerprint.instructionMatches
    val anchor = placement[0].fieldReference
    val horizontal = placement[1].fieldReference
    val scroll = placement[4].fieldReference

    // The regular presenter calls its per-window layout method. The alternate
    // one lays out its windows directly using the active cue and view maps.
    val (present, layout) = presenters
        .mapNotNull { presenter ->
            val method = mutableClassDefBy(presenter.definingClass).methods.singleOrNull {
                it.name == "onLayout" && it.parameterTypes == listOf("Z", "I", "I", "I", "I")
                    && it.implementation?.instructions.orEmpty().any { code ->
                        code.getReference<MethodReference>()?.let { call ->
                            call.name == "layout" && call.definingClass == SUBTITLE_WINDOW_VIEW_CLASS
                                && call.parameterTypes == listOf("I", "I", "I", "I")
                        } == true
                    }
            } ?: return@mapNotNull null
            presenter to method
        }.single()

    val body = layout.implementation!!.instructions
    fun mapFor(method: String): FieldReference {
        val call = body.withIndex().single { (_, instruction) ->
            instruction.getReference<MethodReference>()?.let {
                it.definingClass == "Landroid/util/SparseArray;" && it.name == method
            } == true
        }
        val receiver = (call.value as FiveRegisterInstruction).registerC
        return body.take(call.index).last {
            it.opcode == Opcode.IGET_OBJECT && (it as TwoRegisterInstruction).registerA == receiver
        }.getReference<FieldReference>()!!.also {
            check(it.definingClass == layout.definingClass && it.type == "Landroid/util/SparseArray;")
        }
    }
    val cues = mapFor("valueAt")
    val windows = mapFor("get")
    check(cues != windows)

    edits.add {
        mutableClassDefBy(settings.definingClass).apply {
            addPatchInterface(CUE, "patch_getPublisherAnchor", """
                iget-object v0, p0, $settings
                if-eqz v0, :unknown
                iget v0, v0, $anchor
                return v0
                :unknown
                const/4 v0, 0x0
                return v0
            """)
            addPatchInterface(CUE, "patch_getPublisherHorizontalPercent", """
                iget-object v0, p0, $settings
                if-eqz v0, :unknown
                iget-boolean v1, v0, $scroll
                if-nez v1, :unknown
                iget v0, v0, $horizontal
                return v0
                :unknown
                const/4 v0, -0x1
                return v0
            """)
        }
    }

    // A position-only cue can reuse its already laid out window without
    // requesting a new layout. Update it after publication as well as resize.
    for (method in listOf(present, layout)) {
        check(method.implementation!!.registerCount >= method.parameterTypes.size + 4)
        method.implementation!!.instructions.indices.reversed().filter {
            method.implementation!!.instructions[it].opcode == Opcode.RETURN_VOID
        }.forEach { index ->
            edits.add {
                method.addInstructionsAtControlFlowLabel(index, """
                    move-object/from16 v0, p0
                    iget-object v1, v0, $cues
                    iget-object v2, v0, $windows
                    invoke-static { v0, v1, v2 }, Lapp/morphe/extension/youtube/patches/captions/CaptionPosition;->applyAlternatePublisherPositions(Landroid/view/ViewGroup;Landroid/util/SparseArray;Landroid/util/SparseArray;)V
                """)
            }
        }
    }
}

private fun installAlternateAlignment(cue: FieldReference, settings: FieldReference, edits: MutableList<() -> Unit>) {
    val layout = mutableClassDefBy(cue.definingClass).methods.single { it.name == "onLayout" }
    val instructions = layout.implementation!!.instructions.toList()
    val read = instructions.single { it.opcode == Opcode.IGET_OBJECT && it.getReference<FieldReference>() == cue }
        as TwoRegisterInstruction
    val default = instructions.withIndex().single {
        it.value.opcode == Opcode.CONST_16 && (it.value as NarrowLiteralInstruction).narrowLiteral == 34
    }
    val anchor = (default.value as OneRegisterInstruction).registerA
    val settingsRead = instructions[default.index - 3] as TwoRegisterInstruction
    check(instructions[default.index - 3].getReference<FieldReference>() == settings
            && settingsRead.registerB == read.registerA
            && instructions.any {
                it.opcode == Opcode.AND_INT_LIT8 && (it as TwoRegisterInstruction).registerB == anchor
            })
    edits.add {
        layout.addInstructionsAtControlFlowLabel(
            default.index + 1,
            """
                invoke-static { v${read.registerA}, v$anchor }, $EXT->alternateRowAnchor(Ljava/lang/Object;I)I
                move-result v$anchor
            """,
        )
    }
}

private fun MutableMethod.xmlField(attribute: String, type: String): FieldReference {
    val instructions = implementation!!.instructions.toList()
    val key = instructions.indexOfFirst { it.getReference<StringReference>()?.string == attribute }
    check(key >= 0)
    val store = when (type) {
        "I" -> Opcode.IPUT
        "Z" -> Opcode.IPUT_BOOLEAN
        else -> Opcode.IPUT_OBJECT
    }
    return instructions.drop(key + 1).first { it.opcode == store }
        .getReference<FieldReference>()!!.also { check(it.type == type) }
}
