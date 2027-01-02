/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5546
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.shortsactionbuttons

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.string
import app.morphe.patches.youtube.layout.hide.shorts.ReelWatchFragmentClassFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * Called when the Shorts watch fragment starts playback.
 */
internal object ReelWatchFragmentStartPlaybackFingerprint : Fingerprint(
    classFingerprint = ReelWatchFragmentClassFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        string("r_fs")
    )
)

/**
 * The controller of the clear screen of the Shorts player, which sets the clear screen state of the Litho components.
 */
internal object ClearScreenControllerFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        string("shorts_clear_mode_global_key")
    )
)

/**
 * Whether the clear screen is on, which the controller keeps for every way of turning it on and off.
 * The only method of the controller without parameters that reads the state as a boolean;
 * others that return a boolean call this one.
 */
internal object IsClearScreenActiveFingerprint : Fingerprint(
    classFingerprint = ClearScreenControllerFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        checkCast("Ljava/lang/Boolean;"),
        methodCall(definingClass = "Ljava/lang/Boolean;", name = "booleanValue")
    )
)

/**
 * The enum of the clear screen states. The field match is the state of the clear screen turned on.
 */
internal object ClearScreenStateEnumFingerprint : Fingerprint(
    name = "<clinit>",
    filters = listOf(
        string("REEL_CONTENT_CLEAR_MODE_STATE_ACTIVE"),
        fieldAccess(opcode = Opcode.SPUT_OBJECT, location = MatchAfterWithin(5))
    )
)

/**
 * Sets the clear screen state of the Shorts watch fragment.
 * The command of the clear screen item of the Shorts player menu calls it.
 */
internal object SetClearScreenStateFingerprint : Fingerprint(
    classFingerprint = ReelWatchFragmentClassFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = { listOf(ClearScreenStateEnumFingerprint.originalClassDef.type) },
    filters = listOf(
        fieldAccess(type = { ClearScreenControllerFingerprint.originalClassDef }, opcode = Opcode.IGET_OBJECT),
        methodCall(definingClass = { ClearScreenControllerFingerprint.originalClassDef }, returnType = "V")
    )
)

/**
 * Shows a Short that the app saved by itself in place of the next Short, if the Short playing stays loading.
 * The first method match checks if the saved Short can be shown.
 * Only for YouTube 21.23 and newer.
 */
internal object ShowSavedShortFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        methodCall(definingClass = "this", parameters = listOf(), returnType = "Z"),
        string("triggerInjection is not ok"),
        string("triggerInjection is ok")
    )
)

internal object IsClearScreenIncludedFingerprint : Fingerprint(
    definingClass = EXTENSION_CLASS,
    name = "isClearScreenIncluded",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "Z",
    parameters = listOf()
)
