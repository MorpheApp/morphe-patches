/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6665
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.shared.layout.theme

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.returnEarly
import app.morphe.util.findInstructionIndicesReversed
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

internal const val THEME_FILTER_EXTENSION_CLASS = "Lapp/morphe/extension/shared/theme/ThemeFilterPatch;"

private const val EXTENSION_PACKAGE = "Lapp/morphe/extension/"

private const val BITMAP_CLASS = "Landroid/graphics/Bitmap;"
private const val METADATA_BUILDER_CLASS = $$"Landroid/media/MediaMetadata$Builder;"
private const val DIALOG_CLASS = "Landroid/app/Dialog;"
private const val POPUP_WINDOW_CLASS = "Landroid/widget/PopupWindow;"

/**
 * Dialog classes of the framework, which are not in the app and so cannot be walked up to [DIALOG_CLASS].
 */
private val frameworkDialogClasses = setOf(
    DIALOG_CLASS,
    "Landroid/app/AlertDialog;",
    "Landroid/app/ProgressDialog;",
    "Landroid/app/DatePickerDialog;",
    "Landroid/app/TimePickerDialog;",
)

private val popupShowMethods = setOf("showAsDropDown", "showAtLocation")

private val bitmapDecoderClasses = setOf("Landroid/graphics/BitmapFactory;", "Landroid/graphics/ImageDecoder;")

private val bitmapDecodeMethods = setOf(
    "decodeByteArray", "decodeStream", "decodeFile", "decodeFileDescriptor", "decodeBitmap"
)

private enum class ThemeFilterCall {
    DIALOG_SHOW,
    POPUP_SHOW,
    BITMAP_DECODE,
    BITMAP_COMPRESS,
    METADATA_BITMAP,
}

/**
 * Hooks the app for the filter of its windows. Dialogs, sheets and popups are windows of their own,
 * which the filter of the activity does not reach. Photos the app decodes get the inverse filter, and
 * images it encodes, such as into the disk cache of its image loader, get the filter back first, so they
 * are not filtered twice when they are decoded again. The artwork it hands to the media controls of the
 * system, which are drawn outside its windows, gets the filter back as well. Only an app without a light theme
 * of its own is filtered, which inverts it for one.
 */
internal fun hookThemeFilter(activityOnCreate: MutableMethod) {
    ThemeFilterInvertAvailableFingerprint.method.returnEarly(true)

    activityOnCreate.addInstruction(
        0,
        "invoke-static { p0 }, $THEME_FILTER_EXTENSION_CLASS->onActivityCreated(Landroid/app/Activity;)V"
    )

    val ancestorsCache = mutableMapOf<String, Set<String>>()

    // The type and its superclasses, as far as they are classes of the app.
    fun ancestors(type: String): Set<String> = ancestorsCache.getOrPut(type) {
        setOf(type) + (classDefByOrNull(type)?.superclass?.let(::ancestors) ?: emptySet())
    }

    fun extends(type: String, roots: Set<String>) = ancestors(type).any { it in roots }

    fun callOf(instruction: Instruction): ThemeFilterCall? {
        val reference = when (instruction.opcode) {
            Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_VIRTUAL_RANGE,
            Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE -> instruction.getReference<MethodReference>()
            else -> null
        } ?: return null
        val isStatic = instruction.opcode == Opcode.INVOKE_STATIC || instruction.opcode == Opcode.INVOKE_STATIC_RANGE

        return when {
            isStatic -> ThemeFilterCall.BITMAP_DECODE.takeIf {
                reference.definingClass in bitmapDecoderClasses
                        && reference.name in bitmapDecodeMethods
                        && reference.returnType == BITMAP_CLASS
            }

            reference.definingClass == BITMAP_CLASS && reference.name == "compress" -> ThemeFilterCall.BITMAP_COMPRESS

            reference.definingClass == METADATA_BUILDER_CLASS && reference.name == "putBitmap" ->
                ThemeFilterCall.METADATA_BITMAP

            reference.returnType != "V" -> null

            reference.name == "show" -> ThemeFilterCall.DIALOG_SHOW.takeIf {
                reference.parameterTypes.isEmpty() && extends(reference.definingClass, frameworkDialogClasses)
            }

            reference.name in popupShowMethods -> ThemeFilterCall.POPUP_SHOW.takeIf {
                extends(reference.definingClass, setOf(POPUP_WINDOW_CLASS))
            }

            else -> null
        }
    }

    // The extension shows dialogs of its own, but the images it decodes are its own icons, such as a custom header.
    fun filterCallOf(classDef: ClassDef, instruction: Instruction) = callOf(instruction)?.takeIf {
        !classDef.type.startsWith(EXTENSION_PACKAGE)
                || it == ThemeFilterCall.DIALOG_SHOW || it == ThemeFilterCall.POPUP_SHOW
    }

    val classesToPatch = mutableListOf<Pair<ClassDef, List<Method>>>()
    classDefForEach { classDef ->
        if (classDef.type == THEME_FILTER_EXTENSION_CLASS) return@classDefForEach

        val methods = classDef.methods.filter { method ->
            method.implementation?.instructions?.any { filterCallOf(classDef, it) != null } == true
        }
        if (methods.isNotEmpty()) classesToPatch += classDef to methods
    }

    classesToPatch.forEach { (classDef, methods) ->
        val mutableClass = mutableClassDefBy(classDef)

        methods.map(mutableClass::findMutableMethodOf).forEach { method ->
            method.findInstructionIndicesReversed { filterCallOf(classDef, this) != null }.forEach { index ->
                val instruction = method.getInstruction(index)
                val registers = when (instruction) {
                    is FiveRegisterInstruction -> listOf(
                        instruction.registerC, instruction.registerD, instruction.registerE,
                        instruction.registerF, instruction.registerG
                    ).take(instruction.registerCount)

                    is RegisterRangeInstruction -> (0 until instruction.registerCount).map {
                        instruction.startRegister + it
                    }

                    else -> return@forEach
                }

                when (filterCallOf(classDef, instruction)!!) {
                    // The range form takes any register, unlike the 4 bit registers of the short form.
                    ThemeFilterCall.DIALOG_SHOW -> method.addInstruction(
                        index + 1,
                        "invoke-static/range { v${registers[0]} .. v${registers[0]} }, " +
                                "$THEME_FILTER_EXTENSION_CLASS->onDialogShown($DIALOG_CLASS)V"
                    )

                    ThemeFilterCall.POPUP_SHOW -> method.addInstruction(
                        index + 1,
                        "invoke-static/range { v${registers[0]} .. v${registers[0]} }, " +
                                "$THEME_FILTER_EXTENSION_CLASS->onPopupShown($POPUP_WINDOW_CLASS)V"
                    )

                    ThemeFilterCall.BITMAP_DECODE -> {
                        val moveResult = method.implementation!!.instructions.elementAtOrNull(index + 1)
                        if (moveResult?.opcode != Opcode.MOVE_RESULT_OBJECT) return@forEach
                        val register = (moveResult as OneRegisterInstruction).registerA

                        method.addInstructions(
                            index + 2,
                            """
                                invoke-static/range { v$register .. v$register }, $THEME_FILTER_EXTENSION_CLASS->onBitmapDecoded($BITMAP_CLASS)$BITMAP_CLASS
                                move-result-object v$register
                            """
                        )
                    }

                    ThemeFilterCall.BITMAP_COMPRESS -> method.replaceWithStaticCall(
                        index, instruction, registers,
                        "compressBitmap($BITMAP_CLASS" +
                                $$"Landroid/graphics/Bitmap$CompressFormat;ILjava/io/OutputStream;)Z"
                    )

                    ThemeFilterCall.METADATA_BITMAP -> method.replaceWithStaticCall(
                        index, instruction, registers,
                        "putMetadataBitmap($METADATA_BUILDER_CLASS" +
                                "Ljava/lang/String;$BITMAP_CLASS)$METADATA_BUILDER_CLASS"
                    )
                }
            }
        }
    }
}

/**
 * Replaces a call of the app with a static method of the extension that takes the same registers,
 * the instance first.
 */
private fun MutableMethod.replaceWithStaticCall(
    index: Int,
    instruction: Instruction,
    registers: List<Int>,
    extensionMethod: String
) {
    val call = "$THEME_FILTER_EXTENSION_CLASS->$extensionMethod"
    replaceInstruction(
        index,
        if (instruction is RegisterRangeInstruction) {
            "invoke-static/range { v${registers.first()} .. v${registers.last()} }, $call"
        } else {
            "invoke-static { ${registers.joinToString { "v$it" }} }, $call"
        }
    )
}
