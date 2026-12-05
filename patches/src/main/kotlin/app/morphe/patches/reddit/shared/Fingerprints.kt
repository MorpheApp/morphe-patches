/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5897
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.shared

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.Opcode

/**
 * Main Link constructor, the only one that sets the url.
 */
internal object LinkConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/domain/model/Link;",
    name = "<init>",
    returnType = "V",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "Lcom/reddit/domain/model/Link;",
            name = "url",
            type = "Ljava/lang/String;"
        )
    )
)

/**
 * BottomNavScreen.onNavBarStateChange(float), called with the fraction of the navigation bar
 * that is shown.
 */
internal object NavBarStateChangeFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/launch/bottomnav/BottomNavScreen;",
    returnType = "V",
    parameters = listOf("F"),
    filters = listOf(
        // The coroutine class is BottomNavScreen$onNavBarStateChange$1$1 in older app versions.
        methodCall(
            definingClass = "Lcom/reddit/launch/bottomnav/BottomNavScreen\$onNavBarStateChange\$1",
            name = "<init>"
        )
    )
)

/**
 * toString() of a modern feed element, such as `PostTitleElement`.
 */
internal fun feedElementToStringFingerprint(name: String) = Fingerprint(
    name = "toString",
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("$name(linkId=")
    )
)

/**
 * Fields that the constructor of every feed element sets first:
 * link id, unique id, promoted and identifier.
 */
internal fun feedElementFieldFilters() = listOf(
    fieldAccess(
        opcode = Opcode.IPUT_OBJECT,
        definingClass = "this",
        type = "Ljava/lang/String;"
    ),
    fieldAccess(
        opcode = Opcode.IPUT_OBJECT,
        definingClass = "this",
        type = "Ljava/lang/String;",
        location = MatchAfterImmediately()
    ),
    fieldAccess(
        opcode = Opcode.IPUT_BOOLEAN,
        definingClass = "this",
        location = MatchAfterImmediately()
    ),
    fieldAccess(
        opcode = Opcode.IPUT_OBJECT,
        definingClass = "this",
        location = MatchAfterImmediately()
    )
)
