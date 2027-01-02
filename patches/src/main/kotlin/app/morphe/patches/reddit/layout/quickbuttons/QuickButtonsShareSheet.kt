/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7252
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.quickbuttons

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.smali.ExternalLabel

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

/** Request access before launching Download, which would close the sheet receiving the result. */
internal fun hookDownloadPermissionLegacy() {
    val (_, requester, requestCode, requestPermission) = DownloadPermissionLegacyFingerprint.instructionMatches
    fun getDownloadRequestCode(register: String) = """
        sget-object $register, ${requester.fieldReference}
        invoke-virtual { $register }, ${requestCode.methodReference}
        move-result $register
    """

    DownloadPermissionResultLegacyFingerprint.let {
        it.classDef.addPatchInterface(
            $$"Lapp/morphe/extension/reddit/patches/QuickButtonsPatch$LegacyDownloadSheet;",
            "patch_requestDownloadPermission",
            """
                ${getDownloadRequestCode("v0")}
                invoke-static { p0, v0 }, ${requestPermission.methodReference}
                move-result v0
                return v0
            """
        )
        // The sheet requires every grant. Reddit's media check also accepts selected photos.
        val (getViewModel, grantEvent) = it.instructionMatches
        val requesterRegister = grantEvent.instruction.registersUsed[1]
        val hasAccess = MediaPermissionGrantedLegacyFingerprint.originalMethod
        it.method.addInstructions(
            0,
            """
                ${getDownloadRequestCode("t0")}
                if-ne p1, t0, :original
                invoke-static { p0 }, $EXTENSION_CLASS->isQuickDownloadPermissionRequest(${EXTENSION_SHARE_SHEET_INTERFACE})Z
                move-result t0
                if-eqz t0, :original
                array-length t0, p3
                if-eqz t0, :denied
                invoke-static { p2, p3 }, $hasAccess
                move-result t0
                if-eqz t0, :denied
                sget-object v$requesterRegister, ${requester.fieldReference}
                goto :granted
                :denied
                invoke-interface { p0 }, $EXTENSION_SHARE_SHEET_INTERFACE->patch_close()V
                return-void
                :original
                nop
            """,
            ExternalLabel("granted", it.method.getInstruction(getViewModel.index))
        )
    }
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
