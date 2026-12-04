/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2628
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.playlistautoplay

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

internal object NavigationIntentEnumFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.STATIC, AccessFlags.CONSTRUCTOR),
    filters = listOf(
        string("NEXT"),
        string("PREVIOUS"),
        string("AUTOPLAY"),
        string("AUTONAV"),
        string("JUMP"),
        // Each value also has a value of another enum with the same names.
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            definingClass = "this",
            name = "<init>",
            parameters = listOf("Ljava/lang/String;", "I", "L")
        ),
        opcode(Opcode.RETURN_VOID),
    )
)

internal object NativeNavigationStateFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    // Previous video available, next video available, repeat mode, shuffle enabled
    parameters = listOf("Z", "Z", "I", "Z"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_BOOLEAN, definingClass = "this"),
        fieldAccess(opcode = Opcode.IPUT_BOOLEAN, definingClass = "this", location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IPUT, definingClass = "this", location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IPUT_BOOLEAN, definingClass = "this", location = MatchAfterImmediately()),
        opcode(Opcode.RETURN_VOID, location = MatchAfterImmediately()),
    ),
)

/**
 * Constructor of the navigation request, which has the navigation intent and the video to play.
 */
internal object NavigationRequestFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    parameters = { listOf(NavigationIntentEnumFingerprint.originalClassDef.type, "L", "L") }
)

/**
 * Method of the playback queue that picks the queue item for a navigation request ([NavigationRequestFingerprint]).
 * It reads the intent of the request ([NavigationIntentEnumFingerprint]).
 * A playlist from the server is loaded into this queue.
 */
internal object QueueNavigationItemFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PROTECTED, AccessFlags.FINAL),
    returnType = "L",
    parameters = { listOf(NavigationRequestFingerprint.originalClassDef.type) },
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = { NavigationRequestFingerprint.originalClassDef.type },
            type = { NavigationIntentEnumFingerprint.originalClassDef.type }
        ),
        methodCall(definingClass = { NavigationIntentEnumFingerprint.originalClassDef.type }, name = "ordinal"),
    )
)

/**
 * Each implementation of the navigation method. These share no common instructions
 * (some are empty or only delegate), so the request parameter is what identifies them.
 */
internal object NavigationMethodFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = { listOf(NavigationRequestFingerprint.originalClassDef.type) }
)
