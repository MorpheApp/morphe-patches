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

/**
 * Gives what the last group of startup tasks waits for: the first video that plays, or a timeout.
 * Only some kinds of first pages are waited for. For all others an already completed result is returned.
 */
internal object StartupTasksWaitFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf("L"),
    filters = listOf(
        // Kind of the first page, from the startup state.
        methodCall(parameters = listOf("I"), returnType = "I"),
        literal(3, location = MatchAfterWithin(5)),
        // Timeout.
        fieldAccess("Ljava/util/concurrent/TimeUnit;->SECONDS:Ljava/util/concurrent/TimeUnit;"),
        methodCall(
            parameters = listOf("J", "Ljava/util/concurrent/TimeUnit;", "L", "L"),
            returnType = "L"
        )
    )
)
