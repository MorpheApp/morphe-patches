/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.gemini

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchBeforeWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.Opcode

/**
 * YouTube Music reads the caller object to log `appPkg` in `onPlayFromSearch`.
 * The hook needs the register holding that object to check which app sent the search.
 */
internal object PlayFromSearchFingerprint : Fingerprint(
    isStatic = false,
    returnType = "V",
    parameters = listOf("Ljava/lang/String;", "Landroid/os/Bundle;"),
    filters = listOf(
        string("MSC: onPlayFromSearch(). appPkg: '%s' query: '%s'"),
        fieldAccess(opcode = Opcode.IGET_OBJECT, location = MatchBeforeWithin(8))
    )
)

/**
 * YouTube Music starts playback on the session that received the search. Look for `onPlayFromMediaId`
 * on the callback class identified by [PlayFromSearchFingerprint].
 */
internal object PlayFromMediaIdFingerprint : Fingerprint(
    classFingerprint = PlayFromSearchFingerprint,
    isStatic = false,
    returnType = "V",
    parameters = listOf("Ljava/lang/String;", "Landroid/os/Bundle;"),
    filters = listOf(string("MSC: onPlayFromMediaId(). appPkg: '%s' mediaId: '%s'"))
)
