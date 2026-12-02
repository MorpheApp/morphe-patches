/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.shared.misc.spans

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patches.shared.SpannableStringBuilderFingerprint
import app.morphe.patches.shared.misc.textcomponent.hookSpannableString
import app.morphe.patches.shared.misc.textcomponent.textComponentPatch
import app.morphe.util.fiveRegisters
import app.morphe.util.indexOfFirstInstructionReversedOrThrow
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import java.lang.ref.WeakReference

internal const val EXTENSION_SPANS_CLASS = "Lapp/morphe/extension/shared/patches/spans/InclusiveSpanPatch;"

internal const val EXTENSION_FILTER_ARRAY = "[Lapp/morphe/extension/shared/patches/spans/SpanFilter;"

// Added to the extension class in finalize, when all filters are known.
private const val FILTER_ARRAY_METHOD_NAME = "patch_getFilterArray"

private lateinit var filterArrayClassRef: WeakReference<MutableClass>
private val spanFilterClasses = mutableListOf<String>()

fun addSpanFilter(classDescriptor: String) {
    spanFilterClasses += classDescriptor
}

val inclusiveSpanPatch = patch(
    description = "Hooks SpannableString setting and filters specific span components.",
) {
    dependsOn(textComponentPatch)

    execute {
        hookSpannableString(
            classDescriptor = EXTENSION_SPANS_CLASS,
            methodName = "setConversionContext"
        )

        SpannableStringBuilderFingerprint.instructionMatches[1].getMethodCalled().apply {
            val insertIndex = indexOfFirstInstructionReversedOrThrow(
                methodCall(
                    smali = "Landroid/text/SpannableString;->setSpan(Ljava/lang/Object;III)V",
                    opcode = Opcode.INVOKE_VIRTUAL
                )
            )
            replaceInstruction(
                insertIndex,
                "invoke-static { ${fiveRegisters(insertIndex)} }, " +
                        "$EXTENSION_SPANS_CLASS->setSpan(Landroid/text/SpannableString;Ljava/lang/Object;III)V"
            )
        }


        GetSpanTypeFingerprint.let {
            val customCharacterStyle = CustomCharacterStyleFingerprint.classDef.type
            it.method.apply {
                val index = it.instructionMatches.first().index
                val instruction = getInstruction<TwoRegisterInstruction>(index)
                replaceInstruction(
                    index,
                    "instance-of v${instruction.registerA}, v${instruction.registerB}, $customCharacterStyle"
                )
            }
        }

        // Remove dummy filter from extension static field and add the filters included during patching.
        InclusiveSpanFilterFingerprint.let {
            // The filters are added by other patches, so the array is built by a helper method
            // that is added in finalize. A helper method also avoids finding multiple free registers.
            // This fixes an issue with extension compiled with Android Gradle Plugin 8.3.0+.
            spanFilterClasses.clear()
            filterArrayClassRef = WeakReference(it.classDef)

            it.method.apply {
                val insertIndex = it.instructionMatches.first().index
                val insertRegister = getInstruction<OneRegisterInstruction>(insertIndex).registerA

                addInstructions(
                    insertIndex,
                    """
                        invoke-static {}, $EXTENSION_SPANS_CLASS->$FILTER_ARRAY_METHOD_NAME()$EXTENSION_FILTER_ARRAY
                        move-result-object v$insertRegister
                    """
                )
            }
        }
    }

    finalize {
        filterArrayClassRef.get()!!.addMethod(
            name = FILTER_ARRAY_METHOD_NAME,
            accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
            returnType = EXTENSION_FILTER_ARRAY,
            smali = buildString {
                appendLine("const/16 v0, ${spanFilterClasses.size}")
                appendLine("new-array v0, v0, $EXTENSION_FILTER_ARRAY")
                spanFilterClasses.forEachIndexed { index, filterClass ->
                    appendLine("new-instance v1, $filterClass")
                    appendLine("invoke-direct { v1 }, $filterClass-><init>()V")
                    appendLine("const/16 v2, $index")
                    appendLine("aput-object v1, v0, v2")
                }
                appendLine("return-object v0")
            }
        )
    }
}
