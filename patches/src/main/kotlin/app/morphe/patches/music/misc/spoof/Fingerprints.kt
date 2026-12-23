/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2618
 * https://github.com/MorpheApp/morphe-patches/pull/7017
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.spoof

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.methodCall
import app.morphe.patches.shared.misc.spoof.ReloadPlayerResponseFingerprint
import com.android.tools.smali.dexlib2.Opcode

internal object SongPlayerConstructorFingerprint : Fingerprint(
    classFingerprint = ReloadPlayerResponseFingerprint,
    name = "<init>",
    returnType = "V",
    filters = listOf(
        methodCall(opcode = Opcode.INVOKE_DIRECT, name = "<init>")
    )
)

internal object SongPlayerCloseFingerprint : Fingerprint(
    classFingerprint = ReloadPlayerResponseFingerprint,
    name = "close",
    returnType = "V",
    parameters = listOf()
)
