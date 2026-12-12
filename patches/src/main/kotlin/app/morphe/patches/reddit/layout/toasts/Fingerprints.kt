/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.toasts

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.Opcode

private const val TOAST_POSITION = "Lcom/reddit/ui/compose/ds/ToastPosition;"
internal const val TOAST_WINDOW_PARAMS = $$"Landroid/view/WindowManager$LayoutParams;"

internal object ComposeToastPlacementFingerprint : Fingerprint(
    name = "invoke",
    parameters = listOf("Ljava/lang/Object;"),
    returnType = "Ljava/lang/Object;",
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = TOAST_POSITION),
        methodCall(smali = "Ljava/lang/System;->nanoTime()J"),
        methodCall(
            name = "setValue",
            parameters = listOf("Ljava/lang/Object;"),
            returnType = "V",
            location = MatchAfterWithin(12)
        ),
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            definingClass = "Lkotlin/Unit;",
            location = MatchAfterWithin(55)
        ),
        opcode(Opcode.RETURN_OBJECT, location = MatchAfterImmediately())
    )
)

internal object ToastWindowFingerprint : Fingerprint(
    parameters = listOf("L", "I"),
    returnType = "V",
    filters = listOf(
        string("Toast"),
        methodCall(definingClass = TOAST_WINDOW_PARAMS, name = "setTitle"),
        string("Can't show an already-dismissed toast")
    )
)
