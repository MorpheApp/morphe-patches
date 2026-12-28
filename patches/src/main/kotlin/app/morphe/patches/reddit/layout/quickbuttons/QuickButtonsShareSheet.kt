/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7252
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.quickbuttons

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.util.addPatchInterface

private const val EXTENSION_SHARE_SHEET_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/QuickButtonsPatch$ShareSheet;"

/**
 * Hides the share sheet opened by a quick button, and lets the extension close it.
 */
internal fun hideShareSheet() {
    ActionSheetViewModelFingerprint.let {
        it.classDef.apply {
            addPatchInterface(
                EXTENSION_SHARE_SHEET_INTERFACE,
                "patch_getViewModel",
                it.originalMethod
            )
            addPatchInterface(
                EXTENSION_SHARE_SHEET_INTERFACE,
                "patch_close",
                CloseBottomSheetFingerprint.originalMethod
            )
            addPatchInterface(
                EXTENSION_SHARE_SHEET_INTERFACE,
                "patch_isClosed",
                CloseBottomSheetFingerprint.instructionMatches.first().methodReference
            )
        }
    }

    BottomSheetContentFingerprint.method.addInstructions(
        0,
        """
            invoke-static { p0 }, $EXTENSION_CLASS->hideShareSheetContent(Ljava/lang/Object;)Z
            move-result t0
            if-eqz t0, :show
            return-void
            :show
            nop
        """
    )
}

/**
 * Lets the actions of a share sheet continue after it is closed, which cancels its coroutine scope.
 */
internal fun hookShareSheetScope() = ShareActionHandlerScopeConstructorFingerprint.let {
    val (_, sheetScopeField, sessionScopeField) =
        it.instructionMatches.map { match -> match.fieldReference }

    it.classDef.addPatchInterface(
        EXTENSION_SHARE_ACTION_HANDLER_INTERFACE,
        "patch_useSessionScope",
        """
            iget-object v0, p0, $sessionScopeField
            iput-object v0, p0, $sheetScopeField
            return-void
        """
    )
}
