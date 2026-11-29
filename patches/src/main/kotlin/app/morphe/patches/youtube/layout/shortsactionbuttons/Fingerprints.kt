/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5546
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.shortsactionbuttons

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

private const val EXTENSION_CLASS = "Lapp/morphe/extension/youtube/patches/ShortsActionButtonsPatch;"

/**
 * The Shorts watch fragment.
 */
internal object ReelWatchFragmentClassFingerprint : Fingerprint(
    name = "<clinit>",
    filters = listOf(
        string($$"$ReelSequenceControllerStateKey")
    )
)

/**
 * Called when the view of the Shorts fragment is created.
 * Another instance of the fingerprint of the hide Shorts components patch, which changes the method by its indices.
 */
internal object ShortsFragmentViewCreatedFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/view/View;", "Landroid/os/Bundle;"),
    filters = listOf(
        string("r_pfvc")
    )
)

/**
 * Called when the Shorts watch fragment starts playback.
 */
internal object ReelWatchFragmentStartPlaybackFingerprint : Fingerprint(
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
internal fun setClearScreenStateFingerprint(controllerType: String, stateType: String) = Fingerprint(
    classFingerprint = ReelWatchFragmentClassFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(stateType),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = controllerType),
        methodCall(definingClass = controllerType, parameters = listOf(stateType), returnType = "V")
    )
)

internal object EnterClearScreenFingerprint : Fingerprint(
    definingClass = EXTENSION_CLASS,
    name = "enterClearScreen",
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
    returnType = "V",
    parameters = listOf("Ljava/lang/Object;")
)

internal object IsClearScreenIncludedFingerprint : Fingerprint(
    definingClass = EXTENSION_CLASS,
    name = "isClearScreenIncluded",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "Z",
    parameters = listOf()
)
