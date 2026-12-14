/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6300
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

internal const val WINDOW_LAYOUT_PARAMS = $$"Landroid/view/WindowManager$LayoutParams;"

/**
 * Measure policy lambda of the Compose toast host. Up to Reddit 2026.10.0 the code
 * is in its own method, and Kotlin `Unit` is obfuscated.
 */
internal object ComposeToastPlacementFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Lcom/reddit/ui/compose/ds/ToastPosition;"),
        methodCall(smali = "Ljava/lang/System;->nanoTime()J"),
        // Stores the display start times that the auto dismiss uses.
        methodCall(
            name = "setValue",
            parameters = listOf("Ljava/lang/Object;"),
            returnType = "V",
            location = MatchAfterWithin(12)
        ),
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            smali = "Landroidx/compose/ui/unit/LayoutDirection;->Ltr:Landroidx/compose/ui/unit/LayoutDirection;"
        ),
        // Kotlin Unit.
        opcode(Opcode.SGET_OBJECT, location = MatchAfterWithin(20)),
        opcode(Opcode.RETURN_OBJECT, location = MatchAfterImmediately())
    )
)

internal object ToastWindowFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "I"),
    filters = listOf(
        string("Toast"),
        methodCall(definingClass = WINDOW_LAYOUT_PARAMS, name = "setTitle"),
        string("Can't show an already-dismissed toast")
    )
)
