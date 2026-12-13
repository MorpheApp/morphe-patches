/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.shared.misc.textcomponent

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.newInstance
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.cloneParameters
import app.morphe.patcher.util.findFreeRegister
import app.morphe.patcher.util.numberOfParameterRegistersLogical
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.shared.LithoSpannableStringCreationFingerprint
import app.morphe.patches.shared.SpannableStringBuilderFingerprint
import app.morphe.patches.shared.TextComponentConstructorFingerprint
import app.morphe.patches.shared.TextComponentFeatureFlagFingerprint
import app.morphe.patches.shared.TextComponentLookupFingerprint
import app.morphe.patches.shared.misc.litho.context.EXTENSION_CONTEXT_INTERFACE
import app.morphe.patches.shared.misc.litho.context.conversionContextClassDef
import app.morphe.patches.shared.misc.litho.context.conversionContextPatch
import app.morphe.patches.youtube.layout.returnyoutubedislike.TextComponentDataFingerprint
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.indexOfFirstInstructionOrThrow
import app.morphe.util.insertLiteralOverride
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Field
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import java.lang.ref.WeakReference

private var spannedContextRegister = -1

private lateinit var textComponentLookupMethodRef : WeakReference<MutableMethod>
private var textComponentLookupInsertIndex = -1
private var textComponentLookupConversionContext = -1
private var textComponentLookupConversionContextField : Field? = null
private var textComponentLookupCharSequenceRegister = -1


private lateinit var lithoSpannableStringCreationMethodRef : WeakReference<MutableMethod>
private var lithoSpannableStringCreationInsertIndex = -1
private var lithoSpannableStringCreationConversionContextRegister = -1
private var lithoSpannableStringCreationConversionContextField : String = ""
private var lithoSpannableStringCreationCharSequenceRegister = -1

private const val EXTENSION_CLASS = "Lapp/morphe/extension/shared/patches/TextComponentPatch;"

private fun matchMutableSpannableStringBuilder() = SpannableStringBuilderFingerprint.let {
    val method = it.method
    // The mutable DEX builder can normalize instructions and shift the original match indexes.
    it.clearMatch()
    it.match(method)
}

val textComponentPatch = patch(
    description = "Provides hooks into text components for extension filtering."
) {
    dependsOn(
        conversionContextPatch
    )

    execute {
        matchMutableSpannableStringBuilder().let {
            it.method.apply {
                val spannedIndex = it.instructionMatches.first().index
                val spannedRegister = getInstruction<FiveRegisterInstruction>(spannedIndex).registerC
                spannedContextRegister = findFreeRegister(spannedIndex, spannedRegister)

                addInstructionsAtControlFlowLabel(
                    spannedIndex,
                    "move-object/from16 v$spannedContextRegister, p0"
                )
            }
        }
    }
}

/**
 * Hooks the creation and cached lookup of YouTube Litho text Spans.
 */
internal val lithoSpannableStringPatch = patch(
    description = "Provides hooks into Litho text Spans for extension filtering."
) {
    dependsOn(
        conversionContextPatch
    )

    execute {
        // region Hook code for creation and cached lookup of text Spans.

        // Alternatively the hook can be made in the creation of Spans in TextComponentSpec.
        // And it works in all situations except if the likes do not such as disliking.
        // This hook handles all situations, as it's where the created Spans are stored and later reused.

        // Find the field name of the conversion context.
        val textComponentConversionContextField = TextComponentConstructorFingerprint
            .originalClassDef.fields.find {
                it.type == conversionContextClassDef.type
            } ?: throw PatchException("Could not find conversion context field")

        // Old pre 20.40 and lower hook.
        TextComponentLookupFingerprint.let {
            // 21.05 clobbers p0 (this) register.
            // Add additional registers so all parameters including p0 are free to use anywhere in the method.
            it.method.cloneParameters().apply {
                // Find the instruction for creating the text data object.
                val insertIndex = indexOfFirstInstructionOrThrow(
                    newInstance(TextComponentDataFingerprint.originalClassDef.type)
                )
                val charSequenceIndex = indexOfFirstInstructionOrThrow(
                    insertIndex,
                    fieldAccess(
                        opcode = Opcode.IPUT_OBJECT,
                        type = "Ljava/lang/CharSequence;"
                    )
                )
                val charSequenceRegister = getInstruction<TwoRegisterInstruction>(charSequenceIndex).registerA
                val conversionContext = findFreeRegister(insertIndex, charSequenceRegister)

                textComponentLookupMethodRef = WeakReference(this)
                textComponentLookupInsertIndex = insertIndex
                textComponentLookupConversionContext = conversionContext
                textComponentLookupConversionContextField = textComponentConversionContextField
                textComponentLookupCharSequenceRegister = charSequenceRegister

                addInstructionsAtControlFlowLabel(
                    textComponentLookupInsertIndex,
                    """
                        # Copy conversion context.
                        move-object/from16 v$textComponentLookupConversionContext, p0
                        iget-object v$textComponentLookupConversionContext, v$textComponentLookupConversionContext, $textComponentLookupConversionContextField
                    """
                )

                textComponentLookupInsertIndex += 2
            }
        }

        LithoSpannableStringCreationFingerprint.let {
            val conversionContextField = it.classDef.type +
                    "->" + textComponentConversionContextField.name +
                    ":" + textComponentConversionContextField.type

            // 21.05+ clobbers p0 and must clone to preserve it.
            it.method.cloneParameters().apply {
                // Must offset match indexes since cloning adds additional move instructions.
                val insertIndex = it.instructionMatches[1].index + numberOfParameterRegistersLogical
                val charSequenceRegister = getInstruction<FiveRegisterInstruction>(insertIndex).registerD
                val conversionContextRegister = findFreeRegister(insertIndex, charSequenceRegister)

                lithoSpannableStringCreationMethodRef = WeakReference(this)
                lithoSpannableStringCreationInsertIndex = insertIndex
                lithoSpannableStringCreationConversionContextRegister = conversionContextRegister
                lithoSpannableStringCreationConversionContextField = conversionContextField
                lithoSpannableStringCreationCharSequenceRegister = charSequenceRegister

                addInstructions(
                    lithoSpannableStringCreationInsertIndex,
                    """
                        move-object/from16 v$lithoSpannableStringCreationConversionContextRegister, p0
                        iget-object v$lithoSpannableStringCreationConversionContextRegister, v$lithoSpannableStringCreationConversionContextRegister, $lithoSpannableStringCreationConversionContextField
                    """
                )

                lithoSpannableStringCreationInsertIndex += 2
            }
        }

        // Hook new litho text creation code.
        TextComponentFeatureFlagFingerprint.matchAll().forEach {
            it.method.insertLiteralOverride(
                it.instructionMatches.first().index,
                "$EXTENSION_CLASS->useNewLithoTextCreation(Z)Z"
            )
        }

        // endregion
    }
}

internal fun hookSpannableString(
    classDescriptor: String,
    methodName: String = "onLithoTextLoaded",
    overrideSpan: Boolean = false
) = matchMutableSpannableStringBuilder().let {
    it.method.apply {
        val spannedIndex = it.instructionMatches.first().index
        val spannedRegister = getInstruction<FiveRegisterInstruction>(spannedIndex).registerC

        if (overrideSpan) {
            addInstructions(
                spannedIndex,
                """
                    invoke-static { v$spannedContextRegister, v$spannedRegister }, $classDescriptor->$methodName(${EXTENSION_CONTEXT_INTERFACE}Ljava/lang/CharSequence;)Ljava/lang/CharSequence;
                    move-result-object v$spannedRegister
                """
            )
        } else {
            addInstruction(
                spannedIndex,
                "invoke-static { v$spannedContextRegister, v$spannedRegister }, $classDescriptor->$methodName(${EXTENSION_CONTEXT_INTERFACE}Ljava/lang/CharSequence;)V"
            )
        }
    }
}

/**
 * Hooks the same texts as [hookSpannableString], where they are returned once their style runs
 * are applied as spans. Unlike [hookSpannableString], this also includes the texts without any
 * style runs. The extension method returns the text to use, and text it inserts with a
 * SpannableStringBuilder keeps the spans in place.
 */
internal fun hookSpannableStringResult(
    classDescriptor: String,
    methodName: String = "onLithoTextLoaded"
) = SpannableStringBuilderFingerprint.method.apply {
    findInstructionIndicesReversedOrThrow(Opcode.RETURN_OBJECT).forEach { returnIndex ->
        val textRegister = getInstruction<OneRegisterInstruction>(returnIndex).registerA

        addInstructionsAtControlFlowLabel(
            returnIndex,
            """
                invoke-static { p0, v$textRegister }, $classDescriptor->$methodName(${EXTENSION_CONTEXT_INTERFACE}Ljava/lang/CharSequence;)Ljava/lang/CharSequence;
                move-result-object v$textRegister
            """
        )
    }
}

// TODO RenderNext: the texts of RenderNext are not built here, so the patches that change texts
//  (Return YouTube Username, Copy text) do nothing on RenderNext. RenderNext builds its texts when it lays out
//  a Paragraph (elements.text.experimental.Paragraph, from the TextType proto): the method that makes the Layout
//  of a paragraph gets its plain text with Paragraph.t() (21.49), then the text with its spans from a static method
//  that takes the paragraph and that text, and makes a StaticLayout with it.
internal fun hookLithoSpannableString(
    classDescriptor: String,
    methodName: String = "onLithoTextLoaded",
) {
    textComponentLookupMethodRef.get()!!.addInstructionsAtControlFlowLabel(
        textComponentLookupInsertIndex,
        """
            invoke-static { v$textComponentLookupConversionContext, v$textComponentLookupCharSequenceRegister }, $classDescriptor->$methodName(${EXTENSION_CONTEXT_INTERFACE}Ljava/lang/CharSequence;)Ljava/lang/CharSequence;
            move-result-object v$textComponentLookupCharSequenceRegister

            :ignore
            nop
        """
    )

    textComponentLookupInsertIndex += 3

    lithoSpannableStringCreationMethodRef.get()!!.addInstructions(
        lithoSpannableStringCreationInsertIndex,
        """
            invoke-static { v$lithoSpannableStringCreationConversionContextRegister, v$lithoSpannableStringCreationCharSequenceRegister }, $classDescriptor->$methodName(${EXTENSION_CONTEXT_INTERFACE}Ljava/lang/CharSequence;)Ljava/lang/CharSequence;
            move-result-object v$lithoSpannableStringCreationCharSequenceRegister
        """
    )

    lithoSpannableStringCreationInsertIndex += 2
}
