/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6665
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.shared.layout.theme

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionFilter
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.matchAllMethodIndicesForEach
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.returnEarly
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

internal const val THEME_FILTER_EXTENSION_CLASS = "Lapp/morphe/extension/shared/theme/ThemeFilterPatch;"

private const val FIX_RECYCLED_BITMAP_CLASS = "Lapp/morphe/extension/shared/patches/FixRecycledBitmapPatch;"

private const val EXTENSION_PACKAGE = "Lapp/morphe/extension/"

private const val BITMAP_CLASS = "Landroid/graphics/Bitmap;"
private const val METADATA_BUILDER_CLASS = $$"Landroid/media/MediaMetadata$Builder;"
private const val ICON_CLASS = "Landroid/graphics/drawable/Icon;"
private const val REMOTE_VIEWS_CLASS = "Landroid/widget/RemoteViews;"
private const val DIALOG_CLASS = "Landroid/app/Dialog;"
private const val POPUP_WINDOW_CLASS = "Landroid/widget/PopupWindow;"

private val VIRTUAL_CALL_OPCODES = listOf(Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_VIRTUAL_RANGE)

/**
 * Dialog classes of the framework, which are not in the app and so cannot be walked up to [DIALOG_CLASS].
 */
private val FRAMEWORK_DIALOG_CLASSES = setOf(
    DIALOG_CLASS,
    "Landroid/app/AlertDialog;",
    "Landroid/app/ProgressDialog;",
    "Landroid/app/DatePickerDialog;",
    "Landroid/app/TimePickerDialog;",
)

private val POPUP_SHOW_METHODS = listOf("showAsDropDown", "showAtLocation")

/**
 * The framework methods that decode an image, each with its class.
 */
private val BITMAP_DECODE_METHODS = listOf(
    "Landroid/graphics/BitmapFactory;" to "decodeByteArray",
    "Landroid/graphics/BitmapFactory;" to "decodeStream",
    "Landroid/graphics/BitmapFactory;" to "decodeFile",
    "Landroid/graphics/BitmapFactory;" to "decodeFileDescriptor",
    "Landroid/graphics/ImageDecoder;" to "decodeBitmap",
)

/**
 * Hooks the app for the filter of its windows. Dialogs, sheets and popups are windows of their own,
 * which the filter of the activity does not reach. Photos the app decodes get the inverse filter, and
 * images it encodes, such as into the disk cache of its image loader, get the filter back first, so they
 * are not filtered twice when they are decoded again. The artwork it hands to the media controls of the
 * system, its notifications and widgets, which are drawn outside its windows, gets the filter back as well.
 * Only an app without a light theme of its own is filtered, which inverts it for one.
 */
internal fun hookThemeFilter(activityOnCreate: MutableMethod) {
    ThemeFilterInvertAvailableFingerprint.method.returnEarly(true)

    activityOnCreate.addInstruction(
        0,
        "invoke-static { p0 }, $THEME_FILTER_EXTENSION_CLASS->onActivityCreated(Landroid/app/Activity;)V"
    )

    hookWindowsShown()
    hookBitmaps()
}

private fun hookWindowsShown() {
    val ancestorsCache = mutableMapOf<String, Set<String>>()

    // The type and its superclasses, as far as they are classes of the app.
    fun ancestors(type: String): Set<String> = ancestorsCache.getOrPut(type) {
        setOf(type) + (classDefByOrNull(type)?.superclass?.let(::ancestors) ?: emptySet())
    }

    // The extension shows dialogs of its own, which are filtered the same.
    fun hookShowCalls(filter: InstructionFilter, roots: Set<String>, extensionMethod: String) {
        filter.forEachAppCall(includeExtension = true) { index ->
            val instruction = getInstruction(index)
            val definingClass = instruction.getReference<MethodReference>()!!.definingClass
            if (ancestors(definingClass).none { it in roots }) return@forEachAppCall

            addInstruction(
                index + 1,
                "invoke-static { v${instruction.registersUsed.first()} }, " +
                        "$THEME_FILTER_EXTENSION_CLASS->$extensionMethod"
            )
        }
    }

    hookShowCalls(
        methodCall(name = "show", parameters = listOf(), returnType = "V", opcodes = VIRTUAL_CALL_OPCODES),
        FRAMEWORK_DIALOG_CLASSES,
        "onDialogShown($DIALOG_CLASS)V"
    )

    POPUP_SHOW_METHODS.forEach { name ->
        hookShowCalls(
            methodCall(name = name, returnType = "V", opcodes = VIRTUAL_CALL_OPCODES),
            setOf(POPUP_WINDOW_CLASS),
            "onPopupShown($POPUP_WINDOW_CLASS)V"
        )
    }
}

/**
 * The images the extension decodes are its own icons, such as a custom header, so only calls of the app are hooked.
 */
private fun hookBitmaps() {
    BITMAP_DECODE_METHODS.forEach { (definingClass, name) ->
        methodCall(
            definingClass = definingClass,
            name = name,
            returnType = BITMAP_CLASS,
            opcode = Opcode.INVOKE_STATIC
        ).forEachAppCall { index ->
            val moveResult = getInstruction(index + 1)
            if (moveResult.opcode != Opcode.MOVE_RESULT_OBJECT) return@forEachAppCall
            val register = (moveResult as OneRegisterInstruction).registerA

            addInstructions(
                index + 2,
                """
                    invoke-static { v$register }, $THEME_FILTER_EXTENSION_CLASS->onBitmapDecoded($BITMAP_CLASS)$BITMAP_CLASS
                    move-result-object v$register
                """
            )
        }
    }

    replaceAppCalls(
        BITMAP_CLASS, "compress",
        "compressBitmap($BITMAP_CLASS" + $$"Landroid/graphics/Bitmap$CompressFormat;ILjava/io/OutputStream;)Z"
    )

    // The fix for recycled bitmaps may have replaced the call first, and the extension calls it as well.
    listOf(METADATA_BUILDER_CLASS, FIX_RECYCLED_BITMAP_CLASS).forEach { definingClass ->
        replaceAppCalls(
            definingClass, "putBitmap",
            "putMetadataBitmap(${METADATA_BUILDER_CLASS}Ljava/lang/String;$BITMAP_CLASS)$METADATA_BUILDER_CLASS"
        )
    }

    replaceAppCalls(
        ICON_CLASS, "createWithBitmap",
        "createIconWithBitmap($BITMAP_CLASS)$ICON_CLASS"
    )

    replaceAppCalls(
        REMOTE_VIEWS_CLASS, "setImageViewBitmap",
        "setRemoteImageBitmap(${REMOTE_VIEWS_CLASS}I$BITMAP_CLASS)V"
    )
}

/**
 * Every call this filter matches, last first, outside of the filter extension, which calls the
 * replaced methods itself.
 *
 * @param includeExtension If calls of the other extension classes are included.
 */
private fun InstructionFilter.forEachAppCall(
    includeExtension: Boolean = false,
    block: MutableMethod.(Int) -> Unit
) = Fingerprint(
    filters = listOf(this),
    custom = { _, classDef ->
        classDef.type != THEME_FILTER_EXTENSION_CLASS
                && (includeExtension || !classDef.type.startsWith(EXTENSION_PACKAGE))
    }
).matchAllMethodIndicesForEach(requireMatches = false, block)

/**
 * Replaces every call of the app to a method with a static method of the extension that takes the
 * same registers, the instance first if the call has one.
 */
private fun replaceAppCalls(definingClass: String, name: String, extensionMethod: String) =
    methodCall(definingClass = definingClass, name = name).forEachAppCall { index ->
        val instruction = getInstruction(index)
        val registers = instruction.registersUsed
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
