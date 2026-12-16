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
 * A Gemini search reaches `onPlayFromSearch` with the Google app as the caller.
 * The hook checks the caller's package name so YouTube Music still handles searches
 * from other apps.
 */
internal object PlayFromSearchFingerprint : Fingerprint(
    isStatic = false,
    returnType = "V",
    parameters = listOf("Ljava/lang/String;", "Landroid/os/Bundle;"),
    filters = listOf(
        string("MSC: onPlayFromSearch(). appPkg: '%s' query: '%s'"),
        // The field read before the format string supplies the caller object logged as "appPkg".
        fieldAccess(opcode = Opcode.IGET_OBJECT, location = MatchBeforeWithin(8))
    )
)

/**
 * The patch calls `onPlayFromMediaId` on the callback that received the search
 * so YouTube Music can queue the selected result. Both methods take a `String`
 * and a `Bundle`, so the log message tells them apart.
 */
internal object PlayFromMediaIdFingerprint : Fingerprint(
    classFingerprint = PlayFromSearchFingerprint,
    isStatic = false,
    returnType = "V",
    parameters = listOf("Ljava/lang/String;", "Landroid/os/Bundle;"),
    filters = listOf(string("MSC: onPlayFromMediaId(). appPkg: '%s' mediaId: '%s'"))
)
