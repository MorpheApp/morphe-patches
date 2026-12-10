/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6176
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.feedcards

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.reddit.layout.autoscroll.MainActivityOnResumeFingerprint
import app.morphe.patches.reddit.misc.compose.modifierType
import app.morphe.patches.reddit.misc.feed.listFeedStateType
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

private const val LIST_STATE_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/RoundedPostCardsPatch$ListState;"

internal fun hookStackTapToScroll() {
    val scrollByMethod = Fingerprint(
        definingClass = listFeedStateType,
        returnType = "F",
        parameters = listOf("F")
    ).method

    mutableClassDefBy(listFeedStateType).addPatchInterface(
        LIST_STATE_INTERFACE,
        "patch_scrollBy",
        scrollByMethod
    )

    val method = PointerInteropFilterFingerprint.originalMethod
    val modType = method.parameterTypes.first().toString()
    val instructions = method.implementation?.instructions?.toList().orEmpty()
    val elemType = findElemType(instructions)
    val handlerField = findHandlerField(instructions, elemType)
    val thenRef = findThenRef(instructions, modType)

    NewTouchFilterFingerprint.method.addInstructions(
        0,
        """
            new-instance t0, $elemType
            invoke-direct { t0 }, $elemType-><init>()V
            iput-object p0, t0, $handlerField
            return-object t0
        """
    )

    mutableClassDefBy(modifierType).addPatchInterface(
        CARD_MODIFIER_INTERFACE,
        "patch_then",
        """
            check-cast p1, $modType
            invoke-interface { p0, p1 }, $thenRef
            move-result-object v0
            return-object v0
        """
    )

    MainActivityOnResumeFingerprint.method.addInstruction(
        0,
        "invoke-static { p0 }, $EXTENSION_CLASS->onMainActivityResumed(Landroid/app/Activity;)V"
    )
}

private fun findElemType(instructions: List<Instruction>): String = instructions
    .asSequence()
    .filter { it.opcode == Opcode.NEW_INSTANCE }
    .mapNotNull { ((it as? ReferenceInstruction)?.reference as? TypeReference)?.type }
    .firstOrNull()
    ?: throw PatchException("Could not find PointerInteropFilter element type")

private fun findHandlerField(instructions: List<Instruction>, elemType: String): String {
    val field = instructions
        .asSequence()
        .filter { it.opcode == Opcode.IPUT_OBJECT }
        .mapNotNull { (it as? ReferenceInstruction)?.reference as? FieldReference }
        .firstOrNull {
            it.definingClass == elemType && it.type == "Lkotlin/jvm/functions/Function1;"
        }
        ?: throw PatchException("Could not find Function1 field on $elemType")
    return "${field.definingClass}->${field.name}:${field.type}"
}

private fun findThenRef(instructions: List<Instruction>, modType: String): MethodReference = instructions
    .asSequence()
    .filter { it.opcode == Opcode.INVOKE_INTERFACE || it.opcode == Opcode.INVOKE_INTERFACE_RANGE }
    .mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }
    .lastOrNull {
        it.definingClass == modType &&
            it.parameterTypes.size == 1 &&
            it.parameterTypes[0].toString() == modType &&
            it.returnType == modType
    }
    ?: throw PatchException("Could not find Modifier.then on $modType")
