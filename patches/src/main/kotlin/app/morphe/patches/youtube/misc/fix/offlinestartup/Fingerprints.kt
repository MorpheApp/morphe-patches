/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7228
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.fix.offlinestartup

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * 21.30+
 *
 * Gives what the last group of startup tasks waits for: the content of the first page, or a timeout.
 * If there is nothing to wait for, a static field with a completed result is returned.
 */
internal object StartupTasksWaitFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf("L"),
    filters = listOf(
        // State of the first page.
        literal(0x100),
        methodCall(parameters = listOf("I"), returnType = "I", location = MatchAfterWithin(1)),
        literal(3, location = MatchAfterWithin(3)),
        // Timeouts.
        fieldAccess(opcode = Opcode.SGET_OBJECT, smali = "Ljava/util/concurrent/TimeUnit;->SECONDS:Ljava/util/concurrent/TimeUnit;"),
        fieldAccess(opcode = Opcode.SGET_OBJECT, smali = "Ljava/util/concurrent/TimeUnit;->SECONDS:Ljava/util/concurrent/TimeUnit;")
    )
)
