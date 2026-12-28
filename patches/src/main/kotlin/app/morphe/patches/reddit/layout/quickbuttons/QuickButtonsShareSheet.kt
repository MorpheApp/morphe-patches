/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7252
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.quickbuttons

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.reddit.misc.version.is_2026_42_0_or_greater
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

private const val EXTENSION_SHARE_SHEET_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/QuickButtonsPatch$ShareSheet;"

/**
 * Hides the share sheet opened by a quick button and closes it once its action is started.
 */
internal fun hideShareSheet() {
    val actionSheetVmMethod = ActionSheetViewModelFingerprint.method
    val stateGetterMethod = CompositionViewModelStateFingerprint.method

    ShareSheetFingerprint.classDef.apply {
        addPatchInterface(
            EXTENSION_SHARE_SHEET_INTERFACE,
            "patch_close",
            CloseBottomSheetFingerprint.originalMethod
        )
        addPatchInterface(
            EXTENSION_SHARE_SHEET_INTERFACE,
            "patch_start",
            """
                invoke-virtual { p0 }, $actionSheetVmMethod
                move-result-object v0
                invoke-virtual { v0 }, $stateGetterMethod
                return-void
            """
        )
    }

    BottomSheetContentFingerprint.method.let { method ->
        method.addInstructions(
            0,
            """
                invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->hideShareSheetContent(Ljava/lang/Object;)Z
                move-result v0
                if-eqz v0, :show
                return-void
            """,
            ExternalLabel("show", method.getInstruction(0))
        )
    }

    hookDownloadScope()
}

private fun hookDownloadScope() {
    val launchFingerprint = if (is_2026_42_0_or_greater) {
        ShareActionLaunchDownloadFingerprint
    } else {
        ShareActionLaunchDownloadLegacyFingerprint
    }
    val launchMatch = launchFingerprint.instructionMatches.last()
    val scopeType = launchMatch.methodReference.parameterTypes.first().toString()
    val scopeRegister = launchMatch.instruction.registersUsed[0]

    launchFingerprint.method.addInstructions(
        launchMatch.index,
        """
            invoke-static/range { v$scopeRegister .. v$scopeRegister }, $EXTENSION_CLASS->getDownloadScope(Ljava/lang/Object;)Ljava/lang/Object;
            move-result-object v$scopeRegister
            check-cast v$scopeRegister, $scopeType
        """
    )

    val constructor = ShareActionHandlerScopeConstructorFingerprint.method
    val scopeFields = constructor.implementation?.instructions
        ?.mapNotNull { inst ->
            if (inst.opcode != Opcode.IPUT_OBJECT) return@mapNotNull null
            val ref = (inst as? ReferenceInstruction)?.reference as? FieldReference ?: return@mapNotNull null
            ref.takeIf { it.definingClass == constructor.definingClass && it.type == scopeType }
        }
        ?.distinctBy { it.name }
        ?: emptyList()
    if (scopeFields.size != 2) {
        throw PatchException(
            "Expected 2 scope fields of type $scopeType in ${constructor.definingClass}, found ${scopeFields.size}"
        )
    }

    ShareActionHandlerScopeConstructorFingerprint.classDef.apply {
        addPatchInterface(EXTENSION_SHARE_ACTION_HANDLER_INTERFACE, "patch_getSheetScope", scopeFields.first())
        addPatchInterface(EXTENSION_SHARE_ACTION_HANDLER_INTERFACE, "patch_getSessionScope", scopeFields.last())
    }
}
