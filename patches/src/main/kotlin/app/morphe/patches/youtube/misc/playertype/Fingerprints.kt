/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.misc.playertype

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import app.morphe.patches.youtube.layout.hide.shorts.ReelWatchFragmentClassFingerprint
import app.morphe.patches.youtube.shared.LayoutConstructorFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

internal object ReelWatchPagerFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Landroid/view/View;",
    filters = listOf(
        resourceLiteral(ResourceType.ID, "reel_watch_player"),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterWithin(10))
    )
)

/**
 * onResume of the Shorts watch fragment.
 */
internal object ReelWatchFragmentOnResumeFingerprint : Fingerprint(
    classFingerprint = ReelWatchFragmentClassFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        string("r_fr")
    )
)

/**
 * onStop of the Shorts watch fragment.
 */
internal object ShortsFragmentOnStopFingerprint : Fingerprint(
    classFingerprint = ReelWatchFragmentClassFingerprint,
    // onDestroyView is similar, but it is final.
    accessFlags = listOf(AccessFlags.PUBLIC),
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        // Number of listeners, which are removed if there are any. 21.32 - 21.38 onPause does not have this.
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, parameters = listOf(), returnType = "I"),
        opcode(Opcode.INVOKE_DIRECT, location = MatchAfterWithin(5)),
        methodCall(smali = "Landroid/app/Activity;->isFinishing()Z"),
        methodCall(opcode = Opcode.INVOKE_SUPER, parameters = listOf(), returnType = "V")
    )
)

internal object VideoStateEnumFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.STATIC, AccessFlags.CONSTRUCTOR),
    parameters = listOf(),
    filters = listOf(
        string("NEW"),
        string("PLAYING"),
        string("PAUSED"),
        string("RECOVERABLE_ERROR"),
        string("UNRECOVERABLE_ERROR"),
        string("ENDED"),
        opcode(Opcode.APUT_OBJECT)
    )
)

// 20.33 and lower class name ControlsState. 20.34+ class name is obfuscated.
internal object ControlsStateToStringFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("videoState"),
        string("isBuffering")
    )
)

/**
 * Sets the play and pause button from the controls state ([ControlsStateToStringFingerprint]).
 * It reads the video state ([VideoStateEnumFingerprint]) of the controls state.
 */
internal object PlayPauseButtonControlsStateFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = { listOf(ControlsStateToStringFingerprint.originalClassDef.type) },
    filters = listOf(
        // Obfuscated parameter field name.
        fieldAccess(
            definingClass = { ControlsStateToStringFingerprint.originalClassDef.type },
            type = { VideoStateEnumFingerprint.originalClassDef.type }
        ),
        resourceLiteral(ResourceType.STRING, "accessibility_play"),
        resourceLiteral(ResourceType.STRING, "accessibility_pause")
    )
)

/**
 * Hands the controls state ([ControlsStateToStringFingerprint]) to the controls overlay,
 * which passes it on to the play and pause button ([PlayPauseButtonControlsStateFingerprint]).
 * The button gets it only after the controls are shown for the first time.
 */
internal object ControlsOverlayControlsStateFingerprint : Fingerprint(
    classFingerprint = LayoutConstructorFingerprint,
    returnType = "V",
    parameters = { listOf(ControlsStateToStringFingerprint.originalClassDef.type) }
)
