/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5993
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.interaction.keyboard

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patches.youtube.misc.playercontrols.PlayerTopControlsInflateFingerprint
import app.morphe.patches.youtube.shared.YOUTUBE_MAIN_ACTIVITY_CLASS_TYPE
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * Every key of the activity, before the focused view receives it.
 */
internal object MainActivityDispatchKeyEventFingerprint : Fingerprint(
    definingClass = YOUTUBE_MAIN_ACTIVITY_CLASS_TYPE,
    name = "dispatchKeyEvent",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf("Landroid/view/KeyEvent;")
)

/**
 * Shows the player controls, and sets the field that says they are showing to 1.
 */
internal object PlayerControlsShowFingerprint : Fingerprint(
    classFingerprint = PlayerTopControlsInflateFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Z"),
    filters = listOf(
        literal(45675069L),
        fieldAccess(opcode = Opcode.IGET, definingClass = "this", type = "I"),
        literal(1, location = MatchAfterWithin(3)),
        fieldAccess(
            opcode = Opcode.IPUT,
            definingClass = "this",
            type = "I",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * Hides the player controls the same as when they time out.
 */
internal object PlayerControlsHideFingerprint : Fingerprint(
    classFingerprint = PlayerTopControlsInflateFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT,
            reference = { PlayerControlsShowFingerprint.instructionMatches.last().fieldReference }
        )
    )
)
