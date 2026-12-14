/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5877
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.litho.filter

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.methodCall
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * toString of the spacing above and below a list item, which the lists add with an item decoration.
 * Not available on 20.29 and older.
 */
internal object DividerInfoToStringFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("DividerInfo(topPadding=")
    )
)

/**
 * Returns the spacing of a list item, or null if the item has no spacing.
 *
 * @param dividerInfoType Class of [DividerInfoToStringFingerprint].
 */
internal class DividerInfoLookupFingerprint(dividerInfoType: String) : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = dividerInfoType,
    parameters = listOf("Ljava/lang/Object;"),
    filters = listOf(
        methodCall(
            definingClass = "Ljava/util/HashMap;",
            name = "get"
        )
    )
)

/**
 * Reads the bytes of an element of a list, such as the feed, and returns if RenderNext draws the element
 * instead of Litho. An element without bytes is drawn with Litho.
 */
internal object RenderNextEnablementCheckFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "Z",
    filters = listOf(
        string("Failed to read Element proto passed in to RenderNextEnablementCheck: ")
    )
)

/**
 * Passes the bytes of an element to the RenderNext enablement check.
 *
 * @param checkClass The class of the method of [RenderNextEnablementCheckFingerprint].
 * @param checkName The name of the method of [RenderNextEnablementCheckFingerprint].
 */
internal fun renderNextEnablementCheckCallFingerprint(checkClass: String, checkName: String) = Fingerprint(
    filters = listOf(
        // The input stream of the bytes of the element.
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("[B", "I", "I", "Z")
        ),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            definingClass = checkClass,
            name = checkName,
            returnType = "Z",
            location = MatchAfterWithin(2)
        )
    )
)
