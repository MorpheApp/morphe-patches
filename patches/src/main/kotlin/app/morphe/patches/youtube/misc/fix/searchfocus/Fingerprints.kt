/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5895
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.fix.searchfocus

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import com.android.tools.smali.dexlib2.Opcode

/**
 * Constructor of the toolbar controller, which reads if the server delays the updates of the toolbar,
 * and then the delay of the updates.
 * 20.51 and newer.
 */
internal object ToolbarDelayedUpdatesFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        // If the updates of the toolbar are delayed.
        literal(0x40011b6b),
        methodCall(
            parameters = listOf("I"),
            returnType = "Z",
            location = MatchAfterWithin(2)
        ),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        // Delay of the updates.
        literal(0x40041b6c, location = MatchAfterWithin(2))
    )
)
